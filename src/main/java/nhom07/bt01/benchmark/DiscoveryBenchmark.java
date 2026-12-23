package nhom07.bt01.benchmark;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import nhom07.bt01.network.NetworkInfoService;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.UdpPacketData;
import nhom07.bt01.tcp.TcpChatClient;

/**
 * Benchmarks UDP (port 6071) vs TCP (port 6070) for BT01 Section 2.1, Question 1, and Question 2:
 * - UDP Ping/Discovery RTT & real packet loss (%)
 * - TCP Handshake + Ping RTT
 * - BT01 Peer Discovery Time (seconds) for UDP (3s retry on drop) vs TCP probing N peers
 * - N-peer packet/connection scaling table (N = 4, 10, 20, 50) exported to CSV
 * - 60-second UDP Broadcast experiment over VPN (Tailscale) for Question 1 proof
 *
 * @author Nguyen Bui Minh Phi (TV4 - Group 07)
 */
public final class DiscoveryBenchmark {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");

    public record BenchmarkSummary(
            String protocol,
            int totalSent,
            int received,
            int lost,
            double lossPercent,
            double avgRttMs,
            double minRttMs,
            double maxRttMs,
            double totalDurationMs
    ) {
    }

    public record PeerScalingRow(
            int peerCountN,
            int udpBroadcastPacketsPerCycle,
            int tcpUndirectedMeshConnections,
            int tcpDirectedProbeConnections,
            double estUdpDiscoverySeconds,
            double estTcpSweepSeconds
    ) {
    }

    public record BroadcastExperimentResult(
            int durationSeconds,
            int packetsSent,
            int remotePacketsReceived
    ) {
    }

    private DiscoveryBenchmark() {
    }

    /**
     * Sends {@code count} G071 UDP_PING_ECHO packets to a target running UdpRegistryServer
     * or UdpBroadcastDiscovery on port 6071, measuring RTT (ms) and real packet loss (%).
     */
    public static List<MeasurementRecord> runUdpBenchmark(
            String targetIp,
            int udpPort,
            int count,
            int timeoutMs,
            String condition,
            Consumer<MeasurementRecord> onRecord
    ) throws IOException {
        List<MeasurementRecord> results = new ArrayList<>(count);
        InetAddress targetAddr = InetAddress.getByName(targetIp);
        byte[] recvBuf = new byte[2048];

        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(timeoutMs);
            for (int seq = 1; seq <= count; seq++) {
                long sentNanos = System.nanoTime();
                byte[] outData = PacketCodec.encodeUdp(
                        ProtocolConstants.UDP_PING_ECHO, seq, sentNanos, "BENCH_UDP_" + seq);
                socket.send(new DatagramPacket(outData, outData.length, targetAddr, udpPort));

                MeasurementRecord rec = waitUdpEcho(
                        socket, recvBuf, seq, sentNanos, outData.length, condition, timeoutMs);
                results.add(rec);
                if (onRecord != null) {
                    onRecord.accept(rec);
                }
            }
        }
        return results;
    }

    private static MeasurementRecord waitUdpEcho(
            DatagramSocket socket,
            byte[] recvBuf,
            int expectedSeq,
            long sentNanos,
            int payloadBytes,
            String condition,
            int timeoutMs
    ) {
        long deadlineNanos = sentNanos + timeoutMs * 1_000_000L;
        while (System.nanoTime() < deadlineNanos) {
            try {
                int remainingMs = (int) Math.max(1L, (deadlineNanos - System.nanoTime()) / 1_000_000L);
                socket.setSoTimeout(remainingMs);
                DatagramPacket dp = new DatagramPacket(recvBuf, recvBuf.length);
                socket.receive(dp);
                Optional<UdpPacketData> decoded = PacketCodec.decodeUdp(
                        dp.getData(), dp.getLength(), dp.getAddress().getHostAddress(), dp.getPort());
                if (decoded.isPresent()
                        && decoded.get().type() == ProtocolConstants.UDP_PING_ECHO
                        && decoded.get().seq() == expectedSeq) {
                    double rttMs = (System.nanoTime() - sentNanos) / 1_000_000.0;
                    double kbps = (payloadBytes / 1024.0) / Math.max(0.0001, rttMs / 1000.0);
                    return new MeasurementRecord(
                            LocalTime.now().format(TIME_FMT),
                            "UDP",
                            expectedSeq,
                            payloadBytes,
                            0,
                            rttMs,
                            kbps,
                            "N/A",
                            condition
                    );
                }
            } catch (IOException timeout) {
                break;
            }
        }
        return new MeasurementRecord(
                LocalTime.now().format(TIME_FMT),
                "UDP",
                expectedSeq,
                payloadBytes,
                1,
                0.0,
                0.0,
                "LOST",
                condition
        );
    }

    /**
     * Performs {@code count} fresh TCP connections + G071 TCP_PING exchanges to simulate
     * TCP-based peer discovery/probing on port 6070.
     */
    public static List<MeasurementRecord> runTcpBenchmark(
            String targetIp,
            int tcpPort,
            int count,
            int timeoutMs,
            String condition,
            Consumer<MeasurementRecord> onRecord
    ) {
        List<MeasurementRecord> results = new ArrayList<>(count);
        TcpChatClient client = new TcpChatClient();
        int frameBytes = ProtocolConstants.TCP_HEADER_SIZE + 12;

        for (int seq = 1; seq <= count; seq++) {
            MeasurementRecord rec;
            try {
                double rttMs = client.pingPeer(targetIp, tcpPort, seq, timeoutMs);
                double kbps = (frameBytes / 1024.0) / Math.max(0.0001, rttMs / 1000.0);
                rec = new MeasurementRecord(
                        LocalTime.now().format(TIME_FMT),
                        "TCP",
                        seq,
                        frameBytes,
                        0,
                        rttMs,
                        kbps,
                        "OK",
                        condition
                );
            } catch (IOException e) {
                rec = new MeasurementRecord(
                        LocalTime.now().format(TIME_FMT),
                        "TCP",
                        seq,
                        frameBytes,
                        1,
                        0.0,
                        0.0,
                        "TIMEOUT",
                        condition
                );
            }
            results.add(rec);
            if (onRecord != null) {
                onRecord.accept(rec);
            }
        }
        return results;
    }

    /**
     * Measures BT01-specific metric: time to discover a new peer (ms/s).
     * - UDP_DISCOVERY: sends UDP_LIST_REQ / UDP_PING_ECHO and retries every 3s if dropped (matches BT01 3s cycle).
     * - TCP_DISCOVERY: probes {@code simulatedPeersN} peers sequentially over TCP port 6070.
     */
    public static List<MeasurementRecord> runPeerDiscoveryTimeBenchmark(
            String targetIp,
            int udpPort,
            int tcpPort,
            int trials,
            int simulatedPeersN,
            String condition,
            Consumer<MeasurementRecord> onRecord
    ) throws IOException {
        List<MeasurementRecord> results = new ArrayList<>(trials * 2);
        InetAddress targetAddr = InetAddress.getByName(targetIp);
        TcpChatClient tcpClient = new TcpChatClient();
        byte[] recvBuf = new byte[4096];

        // 1. UDP Discovery Time (with realistic 3s retry interval on packet loss)
        try (DatagramSocket ds = new DatagramSocket()) {
            for (int trial = 1; trial <= trials; trial++) {
                long trialStart = System.nanoTime();
                boolean discovered = false;
                int attempts = 0;
                int bytesSent = 0;

                while (!discovered && attempts < 3) {
                    attempts++;
                    long attemptStart = System.nanoTime();
                    byte[] req = PacketCodec.encodeUdp(
                            ProtocolConstants.UDP_PING_ECHO, 10_000 + trial * 10 + attempts, attemptStart, "DISCOVER_" + trial);
                    bytesSent += req.length;
                    ds.send(new DatagramPacket(req, req.length, targetAddr, udpPort));

                    MeasurementRecord echo = waitUdpEcho(
                            ds, recvBuf, 10_000 + trial * 10 + attempts, attemptStart, req.length, condition, 1000);
                    if (echo.lost() == 0) {
                        discovered = true;
                    } else if (attempts < 3) {
                        // Missed packet -> wait remaining time of the 3-second BT01 broadcast/registry cycle
                        try {
                            Thread.sleep(2000L);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }

                double totalMs = (System.nanoTime() - trialStart) / 1_000_000.0;
                MeasurementRecord rec = new MeasurementRecord(
                        LocalTime.now().format(TIME_FMT),
                        "UDP_DISCOVERY",
                        trial,
                        bytesSent,
                        discovered ? 0 : 1,
                        discovered ? totalMs : 0.0,
                        attempts,
                        discovered ? ("OK (" + attempts + " goi)") : "FAILED",
                        condition
                );
                results.add(rec);
                if (onRecord != null) {
                    onRecord.accept(rec);
                }
            }
        }

        // 2. TCP Discovery Time across simulatedPeersN connections (each peer requires a TCP handshake)
        int probesPerTrial = Math.max(1, simulatedPeersN);
        for (int trial = 1; trial <= trials; trial++) {
            long trialStart = System.nanoTime();
            int okProbes = 0;
            int totalBytes = 0;
            for (int p = 1; p <= probesPerTrial; p++) {
                try {
                    tcpClient.pingPeer(targetIp, tcpPort, 20_000 + trial * 100 + p, 2000);
                    okProbes++;
                    totalBytes += ProtocolConstants.TCP_HEADER_SIZE + 12;
                } catch (IOException ignored) {
                    // Timeout counted in total elapsed time.
                }
            }
            double totalMs = (System.nanoTime() - trialStart) / 1_000_000.0;
            boolean allOk = (okProbes == probesPerTrial);
            MeasurementRecord rec = new MeasurementRecord(
                    LocalTime.now().format(TIME_FMT),
                    "TCP_DISCOVERY",
                    trial,
                    totalBytes,
                    allOk ? 0 : 1,
                    totalMs,
                    probesPerTrial,
                    okProbes + "/" + probesPerTrial + " conn",
                    condition
            );
            results.add(rec);
            if (onRecord != null) {
                onRecord.accept(rec);
            }
        }

        return results;
    }

    /**
     * Builds the N-peer comparison table for BT01 Section 2.1 and Question 2
     * using actual measured average UDP discovery latency and TCP handshake+ping RTT.
     */
    public static List<PeerScalingRow> buildNPeerScalingTable(
            int[] peerCounts,
            double measuredUdpAvgMs,
            double measuredTcpAvgMs
    ) {
        List<PeerScalingRow> rows = new ArrayList<>();
        for (int n : peerCounts) {
            int udpPackets = n;
            int tcpUndirected = n * (n - 1) / 2;
            int tcpDirected = n * (n - 1);
            double estUdpSec = Math.max(0.001, measuredUdpAvgMs / 1000.0);
            double estTcpSec = Math.max(0.001, ((n - 1) * measuredTcpAvgMs) / 1000.0);
            rows.add(new PeerScalingRow(n, udpPackets, tcpUndirected, tcpDirected, estUdpSec, estTcpSec));
        }
        return rows;
    }

    public static void exportScalingCsv(Path outputPath, List<PeerScalingRow> rows) throws IOException {
        Path parent = outputPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (PrintWriter pw = new PrintWriter(
                new OutputStreamWriter(Files.newOutputStream(outputPath), StandardCharsets.UTF_8))) {
            pw.println("N_machines,udp_broadcast_packets_per_cycle,tcp_mesh_connections_N_N_1_div_2,tcp_directed_connections_N_N_1,est_udp_discover_s,est_tcp_sweep_1_node_s");
            for (PeerScalingRow r : rows) {
                pw.printf(Locale.US, "%d,%d,%d,%d,%.4f,%.4f%n",
                        r.peerCountN(),
                        r.udpBroadcastPacketsPerCycle(),
                        r.tcpUndirectedMeshConnections(),
                        r.tcpDirectedProbeConnections(),
                        r.estUdpDiscoverySeconds(),
                        r.estTcpSweepSeconds());
            }
        }
    }

    /**
     * Sends G071 UDP broadcast packets every 3 seconds for {@code durationSeconds} (default 60s)
     * to 255.255.255.255 and active IPv4 broadcast addresses to provide experimental proof for
     * BT01 Question 1 ("Does broadcast traverse router / Tailscale VPN?").
     */
    public static BroadcastExperimentResult runBroadcastVpnExperiment(
            int udpPort,
            int durationSeconds,
            AtomicBoolean stopFlag,
            Consumer<String> logCallback
    ) throws IOException {
        NetworkInfoService netService = new NetworkInfoService();
        Set<InetAddress> targets = new LinkedHashSet<>();
        targets.add(InetAddress.getByName("255.255.255.255"));
        targets.addAll(netService.getActiveBroadcastAddresses());

        int sent = 0;
        long endMillis = System.currentTimeMillis() + durationSeconds * 1000L;
        if (logCallback != null) {
            logCallback.accept("[VPN-BROADCAST-TEST] Bat dau gui UDP broadcast cong " + udpPort
                    + " trong " + durationSeconds + "s toi: " + targets);
        }

        try (DatagramSocket ds = new DatagramSocket()) {
            ds.setBroadcast(true);
            int seq = 1;
            while (System.currentTimeMillis() < endMillis && (stopFlag == null || !stopFlag.get())) {
                byte[] pkt = PacketCodec.encodeUdp(
                        ProtocolConstants.UDP_HELLO, seq, System.nanoTime(),
                        "VPN_TEST|0.0.0.0|" + ProtocolConstants.TCP_PORT);
                for (InetAddress target : targets) {
                    try {
                        ds.send(new DatagramPacket(pkt, pkt.length, target, udpPort));
                        sent++;
                    } catch (IOException e) {
                        if (logCallback != null) {
                            logCallback.accept("[VPN-BROADCAST-TEST] Loi gui toi " + target.getHostAddress() + ": " + e.getMessage());
                        }
                    }
                }
                if (logCallback != null) {
                    logCallback.accept("[VPN-BROADCAST-TEST] Chu ky #" + seq + " da gui (tong=" + sent + " goi). Kiem tra Wireshark may khac mang...");
                }
                seq++;
                long remaining = endMillis - System.currentTimeMillis();
                if (remaining > 0) {
                    try {
                        Thread.sleep(Math.min(ProtocolConstants.DISCOVERY_INTERVAL_MS, remaining));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }

        if (logCallback != null) {
            logCallback.accept("[VPN-BROADCAST-TEST] Hoan tat " + durationSeconds + "s | Tong goi da gui=" + sent);
        }
        return new BroadcastExperimentResult(durationSeconds, sent, 0);
    }

    /**
     * Computes aggregate statistics for one protocol from a list of records.
     */
    public static BenchmarkSummary summarize(String protocolFilter, List<MeasurementRecord> records) {
        int total = 0;
        int lost = 0;
        double sumRtt = 0;
        double minRtt = Double.MAX_VALUE;
        double maxRtt = 0;

        for (MeasurementRecord r : records) {
            if (protocolFilter != null && !protocolFilter.equalsIgnoreCase(r.protocol())) {
                continue;
            }
            total++;
            if (r.lost() == 1) {
                lost++;
            } else {
                sumRtt += r.rttMs();
                minRtt = Math.min(minRtt, r.rttMs());
                maxRtt = Math.max(maxRtt, r.rttMs());
            }
        }
        int received = total - lost;
        double lossPct = (total == 0) ? 0.0 : (100.0 * lost / total);
        double avgRtt = (received == 0) ? 0.0 : (sumRtt / received);
        if (received == 0) {
            minRtt = 0.0;
        }
        return new BenchmarkSummary(protocolFilter, total, received, lost, lossPct, avgRtt, minRtt, maxRtt, sumRtt);
    }

    /**
     * Sends invalid magic ("G999") packets over BOTH UDP (6071) and TCP (6070)
     * to verify drop + logging on the target machine.
     */
    public static void sendInvalidMagicBoth(String targetIp, int udpPort, int tcpPort) throws IOException {
        byte[] badUdp = "G999_INVALID_UDP_TEST_PAYLOAD".getBytes(StandardCharsets.US_ASCII);
        try (DatagramSocket ds = new DatagramSocket()) {
            InetAddress addr = InetAddress.getByName(targetIp);
            ds.send(new DatagramPacket(badUdp, badUdp.length, addr, udpPort));
        }
        new TcpChatClient().sendInvalidMagicTest(targetIp, tcpPort);
    }
}
