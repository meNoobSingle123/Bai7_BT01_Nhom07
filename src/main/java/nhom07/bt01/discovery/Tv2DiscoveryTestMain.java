package nhom07.bt01.discovery;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import nhom07.bt01.model.PeerInfo;
import nhom07.bt01.network.NetworkInfoService;
import nhom07.bt01.protocol.InvalidPacketLogger;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;

/**
 * Automated self-test and interactive console runner for TV2's UDP discovery modules:
 * {@link UdpBroadcastDiscovery}, {@link UdpRegistryServer}, and {@link UdpRegistryClient}.
 *
 * <p>Run with {@code --self-test} for automated verification, or without arguments
 * for an interactive console menu (can be run directly in NetBeans via Shift+F6).</p>
 *
 * @author Nguyen Hoang Khiem (TV2 - Group 07)
 */
public class Tv2DiscoveryTestMain {

    public static void main(String[] args) throws Exception {
        System.setProperty("java.net.preferIPv4Stack", "true");

        if (args.length > 0 && "--self-test".equalsIgnoreCase(args[0])) {
            runAutomatedSelfTest();
            return;
        }
        runInteractiveConsole();
    }

    public static void runAutomatedSelfTest() throws Exception {
        System.out.println("=== BAI07 - NHOM 07 (BT01) - TV2 (Nguyen Hoang Khiem) SELF-TEST ===");
        System.out.printf("Config: UDP=%d | TCP=%d | Magic=%s | Interval=%dms | Timeout=%dms%n%n",
                ProtocolConstants.UDP_PORT,
                ProtocolConstants.TCP_PORT,
                ProtocolConstants.MAGIC_HEADER,
                ProtocolConstants.DISCOVERY_INTERVAL_MS,
                ProtocolConstants.PEER_TIMEOUT_MS);

        // TEST 1: UDP Registry Server + 2 Registry Clients on real port 6071 (verifies zero BindException)
        System.out.println("[TEST 1] UdpRegistryServer (port 6071) + 2 UdpRegistryClients (Alice & Bob)...");
        CountDownLatch aliceSawBob = new CountDownLatch(1);
        CountDownLatch bobSawAlice = new CountDownLatch(1);
        CountDownLatch aliceSawBobExpire = new CountDownLatch(1);
        AtomicReference<List<PeerInfo>> alicePeersRef = new AtomicReference<>(List.of());

        long fastIntervalMs = 300L;
        long fastTimeoutMs = 1_200L;

        PeerInfo alicePeer = new PeerInfo("Alice_Win", "100.64.0.10", ProtocolConstants.TCP_PORT, System.currentTimeMillis(), UdpRegistryClient.SOURCE_TAG);
        PeerInfo bobPeer = new PeerInfo("Bob_Mac", "100.64.0.20", ProtocolConstants.TCP_PORT, System.currentTimeMillis(), UdpRegistryClient.SOURCE_TAG);

        try (UdpRegistryServer server = new UdpRegistryServer(ProtocolConstants.UDP_PORT, fastTimeoutMs, null, null)) {
            server.start();

            DiscoveryListener aliceListener = new DiscoveryListener() {
                @Override
                public void onPeerListUpdated(List<PeerInfo> activePeers) {
                    alicePeersRef.set(activePeers);
                    boolean hasBob = activePeers.stream().anyMatch(p -> "Bob_Mac".equals(p.name()));
                    if (hasBob) {
                        aliceSawBob.countDown();
                    } else if (aliceSawBob.getCount() == 0) {
                        aliceSawBobExpire.countDown();
                    }
                }
            };

            DiscoveryListener bobListener = activePeers -> {
                if (activePeers.stream().anyMatch(p -> "Alice_Win".equals(p.name()))) {
                    bobSawAlice.countDown();
                }
            };

            try (UdpRegistryClient alice = new UdpRegistryClient(
                    "127.0.0.1", ProtocolConstants.UDP_PORT, alicePeer, fastIntervalMs, fastTimeoutMs, false, aliceListener)) {
                alice.start();

                try (UdpRegistryClient bob = new UdpRegistryClient(
                        "127.0.0.1", ProtocolConstants.UDP_PORT, bobPeer, fastIntervalMs, fastTimeoutMs, false, bobListener)) {
                    bob.start();

                    if (!aliceSawBob.await(3, TimeUnit.SECONDS)) {
                        throw new AssertionError("Alice did not discover Bob via UdpRegistryServer!");
                    }
                    if (!bobSawAlice.await(3, TimeUnit.SECONDS)) {
                        throw new AssertionError("Bob did not discover Alice via UdpRegistryServer!");
                    }

                    // Verify self-exclusion
                    if (alice.getActivePeers().stream().anyMatch(p -> "Alice_Win".equals(p.name()))) {
                        throw new AssertionError("Alice should not include herself in activePeers!");
                    }
                    System.out.printf("  Mutual discovery OK! Alice sees: %s | List RTT=%.3f ms%n",
                            alice.getActivePeers(), alice.getLastListRttMs());

                    // TEST 2: UDP_PING_ECHO RTT
                    System.out.println("\n[TEST 2] UDP_PING_ECHO on port 6071...");
                    double pingRtt = UdpRegistryClient.pingRegistry("127.0.0.1", ProtocolConstants.UDP_PORT, 42, 2000);
                    if (pingRtt < 0) {
                        throw new AssertionError("UDP_PING_ECHO timed out!");
                    }
                    System.out.printf("  UDP_PING_ECHO OK: seq=42 | RTT=%.3f ms%n", pingRtt);

                    // TEST 3: Invalid G071 header must be dropped and logged
                    System.out.println("\n[TEST 3] Sending invalid magic header 'G999' to Registry Server...");
                    int logsBefore = InvalidPacketLogger.getRecentLogs().size();
                    sendRawUdp("127.0.0.1", ProtocolConstants.UDP_PORT, "G999_FAKE_REGISTRY_PACKET");
                    Thread.sleep(200);
                    int logsAfter = InvalidPacketLogger.getRecentLogs().size();
                    if (logsAfter <= logsBefore) {
                        throw new AssertionError("Invalid G999 UDP packet was not logged by InvalidPacketLogger!");
                    }
                    System.out.println("  Invalid G999 UDP packet dropped and logged OK.");
                }

                // TEST 4: Bob closed -> verify expiry after fastTimeoutMs
                System.out.println("\n[TEST 4] Verifying peer expiry after Bob stops registering...");
                if (!aliceSawBobExpire.await(4, TimeUnit.SECONDS)) {
                    throw new AssertionError("Bob did not expire from Alice's peer list after timeout!");
                }
                System.out.println("  Peer timeout removal OK! Alice now sees: " + alicePeersRef.get());
            }
        }

        // TEST 5: UdpBroadcastDiscovery (LAN Broadcast + HELLO receive + invalid drop + expiry)
        System.out.println("\n[TEST 5] UdpBroadcastDiscovery (port 6071): HELLO receive, invalid drop & expiry...");
        CountDownLatch discoveredRemote = new CountDownLatch(1);
        CountDownLatch expiredRemote = new CountDownLatch(1);
        PeerInfo localLanPeer = new PeerInfo("Khiem_LAN", "192.168.1.50", ProtocolConstants.TCP_PORT,
                System.currentTimeMillis(), UdpBroadcastDiscovery.SOURCE_TAG);

        DiscoveryListener lanListener = new DiscoveryListener() {
            @Override
            public void onPeerListUpdated(List<PeerInfo> activePeers) {
                boolean hasTeammate = activePeers.stream().anyMatch(p -> "Teammate_LAN".equals(p.name()));
                if (hasTeammate) {
                    discoveredRemote.countDown();
                } else if (discoveredRemote.getCount() == 0) {
                    expiredRemote.countDown();
                }
            }
        };

        try (UdpBroadcastDiscovery broadcast = new UdpBroadcastDiscovery(
                localLanPeer, ProtocolConstants.UDP_PORT, fastIntervalMs, fastTimeoutMs, false,
                new NetworkInfoService(), lanListener)) {
            broadcast.start();

            // Simulate another LAN peer sending a valid G071 UDP_HELLO packet
            PeerInfo simulatedPeer = new PeerInfo("Teammate_LAN", "192.168.1.88", ProtocolConstants.TCP_PORT,
                    System.currentTimeMillis(), UdpBroadcastDiscovery.SOURCE_TAG);
            byte[] helloBytes = PacketCodec.encodeUdp(
                    ProtocolConstants.UDP_HELLO, 1, System.nanoTime(), simulatedPeer.toWireString());
            sendRawUdpBytes("127.0.0.1", ProtocolConstants.UDP_PORT, helloBytes);

            if (!discoveredRemote.await(3, TimeUnit.SECONDS)) {
                throw new AssertionError("UdpBroadcastDiscovery did not discover simulated LAN peer!");
            }
            System.out.println("  LAN Broadcast discovered peer OK: " + broadcast.getActivePeers());

            // Send invalid magic header to Broadcast listener
            int logsBefore = InvalidPacketLogger.getRecentLogs().size();
            sendRawUdp("127.0.0.1", ProtocolConstants.UDP_PORT, "BAD!_BROADCAST_PACKET");
            Thread.sleep(200);
            if (InvalidPacketLogger.getRecentLogs().size() <= logsBefore) {
                throw new AssertionError("UdpBroadcastDiscovery did not log invalid packet!");
            }
            System.out.println("  Invalid broadcast packet dropped & logged OK.");

            // Wait for simulated peer to expire
            if (!expiredRemote.await(4, TimeUnit.SECONDS)) {
                throw new AssertionError("Simulated LAN peer did not expire after timeout!");
            }
            System.out.println("  LAN peer timeout removal OK! Active peers: " + broadcast.getActivePeers());
        }

        System.out.println("\nInvalid packet log file: " + InvalidPacketLogger.getLogFilePath().toAbsolutePath());
        System.out.println("=== ALL TV2 SELF-TESTS PASSED ===");
    }

    private static void runInteractiveConsole() throws Exception {
        NetworkInfoService netService = new NetworkInfoService();
        String preferredIp = netService.pickPreferredIpv4();

        try (Scanner sc = new Scanner(System.in, StandardCharsets.UTF_8)) {
            System.out.println("============================================================");
            System.out.println(" BAI07 - NHOM 07 (BT01) | TV2 Console: Nguyen Hoang Khiem");
            System.out.printf(" UDP Port: %d | TCP Port: %d | Magic: %s | Preferred IP: %s%n",
                    ProtocolConstants.UDP_PORT, ProtocolConstants.TCP_PORT,
                    ProtocolConstants.MAGIC_HEADER, preferredIp);
            System.out.println("============================================================");

            while (true) {
                System.out.println("\n1. Chay UDP Registry Server (cong 6071 - dung cho 2 mang/Tailscale)");
                System.out.println("2. Chay UDP Broadcast Discovery (LAN - cong 6071, gui 3s/lan, timeout 10s)");
                System.out.println("3. Chay UDP Registry Client (ket noi toi Registry Server)");
                System.out.println("4. Test UDP_PING_ECHO toi Registry Server (do RTT bang nanoTime)");
                System.out.println("5. Test gui goi sai dinh danh (G999) toi cong 6071");
                System.out.println("6. Chay Automated Self-Test toan bo TV2");
                System.out.println("0. Thoat");
                System.out.print("> Chon: ");

                if (!sc.hasNextLine()) {
                    break;
                }
                String choice = sc.nextLine().trim();
                switch (choice) {
                    case "1" -> {
                        try (UdpRegistryServer server = new UdpRegistryServer()) {
                            server.start();
                            System.out.println("Nhan ENTER de dung UDP Registry Server...");
                            sc.nextLine();
                        }
                    }
                    case "2" -> {
                        System.out.print("Nhap ten hien thi cua ban (mac dinh Khiem): ");
                        String name = sc.nextLine().trim();
                        if (name.isEmpty()) {
                            name = "Khiem";
                        }
                        DiscoveryListener listener = activePeers -> {
                            System.out.println("\n--- Danh sach thanh vien LAN (" + activePeers.size() + ") ---");
                            for (PeerInfo p : activePeers) {
                                System.out.println("  * " + p);
                            }
                        };
                        try (UdpBroadcastDiscovery broadcast = new UdpBroadcastDiscovery(name, listener)) {
                            broadcast.start();
                            System.out.println("Dang quet LAN moi 3s... Nhan ENTER de dung.");
                            sc.nextLine();
                        }
                    }
                    case "3" -> {
                        System.out.print("Nhap IP Registry Server (VD: 100.x.y.z hoac 127.0.0.1): ");
                        String registryIp = sc.nextLine().trim();
                        if (registryIp.isEmpty()) {
                            registryIp = "127.0.0.1";
                        }
                        System.out.print("Nhap ten hien thi cua ban (mac dinh Khiem): ");
                        String name = sc.nextLine().trim();
                        if (name.isEmpty()) {
                            name = "Khiem";
                        }
                        DiscoveryListener listener = activePeers -> {
                            System.out.println("\n--- Danh sach thanh vien Registry (" + activePeers.size() + ") ---");
                            for (PeerInfo p : activePeers) {
                                System.out.println("  * " + p);
                            }
                        };
                        try (UdpRegistryClient client = new UdpRegistryClient(registryIp, name, listener)) {
                            client.start();
                            System.out.println("Dang bao danh & tra cuu moi 3s... Nhan ENTER de dung.");
                            sc.nextLine();
                        }
                    }
                    case "4" -> {
                        System.out.print("Nhap IP Registry Server (mac dinh 127.0.0.1): ");
                        String host = sc.nextLine().trim();
                        if (host.isEmpty()) {
                            host = "127.0.0.1";
                        }
                        for (int seq = 1; seq <= 5; seq++) {
                            double rtt = UdpRegistryClient.pingRegistry(host, ProtocolConstants.UDP_PORT, seq, 2000);
                            if (rtt < 0) {
                                System.out.printf("  Ping #%d -> TIMEOUT%n", seq);
                            } else {
                                System.out.printf("  Ping #%d -> RTT = %.3f ms%n", seq, rtt);
                            }
                        }
                    }
                    case "5" -> {
                        System.out.print("Nhap IP dich (mac dinh 127.0.0.1): ");
                        String host = sc.nextLine().trim();
                        if (host.isEmpty()) {
                            host = "127.0.0.1";
                        }
                        sendRawUdp(host, ProtocolConstants.UDP_PORT, "G999_INVALID_MAGIC_TEST");
                        System.out.println("Da gui goi sai dinh danh 'G999' toi " + host + ":" + ProtocolConstants.UDP_PORT);
                    }
                    case "6" -> runAutomatedSelfTest();
                    case "0" -> {
                        System.out.println("Tam biet!");
                        return;
                    }
                    default -> System.out.println("Lua chon khong hop le.");
                }
            }
        }
    }

    private static void sendRawUdp(String host, int port, String ascii) throws IOException {
        sendRawUdpBytes(host, port, ascii.getBytes(StandardCharsets.US_ASCII));
    }

    private static void sendRawUdpBytes(String host, int port, byte[] data) throws IOException {
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.send(new DatagramPacket(data, data.length, InetAddress.getByName(host), port));
        }
    }
}
