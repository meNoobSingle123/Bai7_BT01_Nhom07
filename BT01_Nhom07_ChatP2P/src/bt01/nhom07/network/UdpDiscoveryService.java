package bt01.nhom07.network;

import bt01.nhom07.model.MeasurementRecord;
import bt01.nhom07.model.PeerInfo;
import bt01.nhom07.protocol.ChecksumUtil;
import bt01.nhom07.protocol.InvalidMagicException;
import bt01.nhom07.protocol.ProtocolConstants;
import bt01.nhom07.protocol.UdpPacketCodec;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Dịch vụ UDP phía máy thành viên:
 * - Gửi UDP Broadcast "tôi đang online" mỗi 3 giây (cổng 6071, Magic G071).
 * - Nhận gói từ máy khác, tự xóa thành viên sau 10 giây không nghe thấy.
 * - Hỗ trợ báo danh & tra cứu qua UDP Registry Server khi chạy khác mạng (VPN / Internet).
 * - Hỗ trợ đo đạc hiệu năng UDP (Probe Ping/Pong) dưới Clumsy 10%.
 */
public class UdpDiscoveryService {

    public interface DiscoveryListener {
        void onPeersUpdated(List<PeerInfo> peers);
        void onLog(String message);
    }

    private final DiscoveryListener listener;
    private final Map<String, PeerInfo> peers = new ConcurrentHashMap<>();
    private final Map<Integer, CompletableFuture<byte[]>> pendingProbes = new ConcurrentHashMap<>();
    private final AtomicInteger seqCounter = new AtomicInteger(1);

    private volatile boolean running = false;
    private DatagramSocket socket;
    private Thread receiveThread;
    private ScheduledExecutorService scheduler;

    private volatile String localName = "ThanhVien";
    private volatile int localTcpPort = ProtocolConstants.DEFAULT_TCP_PORT;
    private volatile int localUdpPort = ProtocolConstants.DEFAULT_UDP_PORT;
    private volatile String selectedInterfaceIp = "Tất cả giao diện";
    private volatile boolean showSelf = false;
    private volatile boolean registryEnabled = false;
    private volatile String registryHost = "";
    private volatile int registryPort = ProtocolConstants.DEFAULT_REGISTRY_PORT;

    public UdpDiscoveryService(DiscoveryListener listener) {
        this.listener = listener;
    }

    public void updateConfig(String localName, int localTcpPort, String selectedInterfaceIp,
                             boolean showSelf, boolean registryEnabled,
                             String registryHost, int registryPort) {
        this.localName = localName;
        this.localTcpPort = localTcpPort;
        this.selectedInterfaceIp = selectedInterfaceIp;
        this.showSelf = showSelf;
        this.registryEnabled = registryEnabled;
        this.registryHost = registryHost == null ? "" : registryHost.trim();
        this.registryPort = registryPort;
    }

    public synchronized void start(int udpPort) throws SocketException {
        if (running) {
            return;
        }
        this.localUdpPort = udpPort;
        socket = new DatagramSocket(null);
        socket.setReuseAddress(true);
        socket.setBroadcast(true);
        socket.bind(new InetSocketAddress(udpPort));
        running = true;

        receiveThread = new Thread(this::receiveLoop, "UDP-Discovery-Receiver");
        receiveThread.setDaemon(true);
        receiveThread.start();

        scheduler = Executors.newScheduledThreadPool(2);
        // Gửi broadcast + báo danh Registry mỗi 3 giây
        scheduler.scheduleAtFixedRate(this::sendHeartbeatAndRegistry, 200,
                ProtocolConstants.HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);
        // Kiểm tra timeout 10 giây mỗi 1 giây
        scheduler.scheduleAtFixedRate(this::evictExpiredPeers, 1000, 1000, TimeUnit.MILLISECONDS);

        log("[UDP] Đã khởi động dịch vụ tự phát hiện trên cổng UDP " + udpPort
                + " (Magic: " + ProtocolConstants.MAGIC_STRING + ", chu kỳ 3s, timeout 10s).");
    }

    public synchronized void stop() {
        running = false;
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        peers.clear();
        notifyPeersUpdated();
        log("[UDP] Đã dừng dịch vụ UDP.");
    }

    public boolean isRunning() {
        return running;
    }

    public List<PeerInfo> getPeersSnapshot() {
        return new ArrayList<>(peers.values());
    }

    public void queryRegistryNow() {
        if (!running || registryHost.isEmpty()) {
            log("[REGISTRY] Chưa nhập IP máy chủ Registry hoặc dịch vụ chưa chạy.");
            return;
        }
        new Thread(() -> {
            try {
                sendRegistryRegister();
                sendRegistryQuery();
                log("[REGISTRY] Đã gửi yêu cầu báo danh & tra cứu tới " + registryHost + ":" + registryPort);
            } catch (IOException ex) {
                log("[REGISTRY LỖI] Không thể gửi tới Registry: " + ex.getMessage());
            }
        }, "UDP-Registry-Query").start();
    }

    private void sendHeartbeatAndRegistry() {
        if (!running || socket == null || socket.isClosed()) {
            return;
        }
        try {
            String advIp = NetworkDiscoveryUtil.getDefaultAdvertisedIp(selectedInterfaceIp);
            byte[] payload = UdpPacketCodec.encodePeerAnnouncement(localTcpPort, localName, advIp);
            int seq = seqCounter.getAndIncrement();
            byte[] packetData = UdpPacketCodec.encode(
                    ProtocolConstants.UDP_HELLO, seq, System.currentTimeMillis(), payload);

            List<InetAddress> targets = NetworkDiscoveryUtil.getBroadcastTargets(selectedInterfaceIp);
            for (InetAddress bcast : targets) {
                try {
                    DatagramPacket dp = new DatagramPacket(packetData, packetData.length, bcast, localUdpPort);
                    socket.send(dp);
                } catch (IOException ex) {
                    log("[UDP BROADCAST CẢNH BÁO] Không gửi được tới " + bcast.getHostAddress()
                            + ": " + ex.getMessage());
                }
            }

            if (registryEnabled && !registryHost.isEmpty()) {
                sendRegistryRegister();
                sendRegistryQuery();
            }
        } catch (IOException ex) {
            if (running) {
                log("[UDP LỖI] Lỗi gửi heartbeat: " + ex.getMessage());
            }
        }
    }

    private void sendRegistryRegister() throws IOException {
        String advIp = NetworkDiscoveryUtil.getDefaultAdvertisedIp(selectedInterfaceIp);
        byte[] payload = UdpPacketCodec.encodePeerAnnouncement(localTcpPort, localName, advIp);
        byte[] regBytes = UdpPacketCodec.encode(
                ProtocolConstants.UDP_REG_REGISTER, seqCounter.getAndIncrement(),
                System.currentTimeMillis(), payload);
        InetAddress regAddr = InetAddress.getByName(registryHost);
        socket.send(new DatagramPacket(regBytes, regBytes.length, regAddr, registryPort));
    }

    private void sendRegistryQuery() throws IOException {
        byte[] queryBytes = UdpPacketCodec.encode(
                ProtocolConstants.UDP_REG_QUERY, seqCounter.getAndIncrement(),
                System.currentTimeMillis(), new byte[0]);
        InetAddress regAddr = InetAddress.getByName(registryHost);
        socket.send(new DatagramPacket(queryBytes, queryBytes.length, regAddr, registryPort));
    }

    private void receiveLoop() {
        byte[] buf = new byte[ProtocolConstants.MAX_UDP_PACKET_SIZE];
        while (running) {
            try {
                DatagramPacket packet = new DatagramPacket(buf, buf.length);
                socket.receive(packet);
                String srcIp = packet.getAddress().getHostAddress();
                int srcPort = packet.getPort();
                byte[] copy = Arrays.copyOf(packet.getData(), packet.getLength());
                handleIncomingPacket(copy, srcIp, srcPort);
            } catch (SocketException se) {
                if (running) {
                    log("[UDP LỖI SOCKET] " + se.getMessage());
                }
            } catch (IOException ex) {
                if (running) {
                    log("[UDP LỖI NHẬN] " + ex.getMessage());
                }
            }
        }
    }

    private void handleIncomingPacket(byte[] data, String srcIp, int srcPort) {
        UdpPacketCodec.UdpMessage msg;
        try {
            msg = UdpPacketCodec.decode(data, data.length);
        } catch (InvalidMagicException ime) {
            // Bắt buộc theo đề bài: gói sai định danh G071 phải bị loại bỏ và ghi log
            log("[UDP DROP - SAI ĐỊNH DANH] Loại bỏ gói từ " + srcIp + ":" + srcPort
                    + " (" + data.length + " bytes) -> " + ime.getMessage());
            return;
        } catch (IOException ex) {
            log("[UDP DROP - LỖI CẤU TRÚC] Từ " + srcIp + ":" + srcPort + " -> " + ex.getMessage());
            return;
        }

        try {
            switch (msg.msgType) {
                case ProtocolConstants.UDP_HELLO:
                    handleHello(msg.payload, srcIp);
                    break;
                case ProtocolConstants.UDP_REG_RESPONSE:
                    handleRegistryResponse(msg.payload);
                    break;
                case ProtocolConstants.UDP_PROBE_PING:
                    handleProbePing(msg, srcIp, srcPort);
                    break;
                case ProtocolConstants.UDP_PROBE_PONG:
                    handleProbePong(msg);
                    break;
                default:
                    log("[UDP] Bỏ qua MsgType không hỗ trợ phía Client: 0x"
                            + String.format("%02X", msg.msgType) + " từ " + srcIp + ":" + srcPort);
                    break;
            }
        } catch (IOException ex) {
            log("[UDP LỖI XỬ LÝ] Từ " + srcIp + ":" + srcPort + ": " + ex.getMessage());
        }
    }

    private void handleHello(byte[] payload, String srcIp) throws IOException {
        UdpPacketCodec.PeerAnnouncement ann = UdpPacketCodec.decodePeerAnnouncement(payload);
        if (!showSelf && isSelf(srcIp, ann.tcpPort)) {
            return;
        }
        String key = srcIp + ":" + ann.tcpPort;
        boolean isNew = !peers.containsKey(key);
        peers.put(key, new PeerInfo(ann.name, srcIp, ann.tcpPort, "Broadcast", System.currentTimeMillis()));
        if (isNew) {
            log("[UDP PHÁT HIỆN] Thành viên mới qua Broadcast: " + ann.name
                    + " (" + srcIp + ":" + ann.tcpPort + ")");
        }
        notifyPeersUpdated();
    }

    private void handleRegistryResponse(byte[] payload) throws IOException {
        List<PeerInfo> list = UdpPacketCodec.decodeRegistryList(payload);
        boolean changed = false;
        for (PeerInfo p : list) {
            if (!showSelf && isSelf(p.getIp(), p.getTcpPort())) {
                continue;
            }
            String key = p.getKey();
            if (!peers.containsKey(key)) {
                log("[REGISTRY PHÁT HIỆN] Thành viên từ Registry: " + p.getName()
                        + " (" + p.getIp() + ":" + p.getTcpPort() + ")");
            }
            peers.put(key, p);
            changed = true;
        }
        if (changed) {
            notifyPeersUpdated();
        }
    }

    private void handleProbePing(UdpPacketCodec.UdpMessage msg, String srcIp, int srcPort) throws IOException {
        // Phản hồi ngay gói PONG kèm nguyên vẹn seqNum, timestamp và payload
        byte[] pong = UdpPacketCodec.encode(
                ProtocolConstants.UDP_PROBE_PONG, msg.seqNum, msg.timestamp, msg.payload);
        DatagramPacket dp = new DatagramPacket(pong, pong.length, InetAddress.getByName(srcIp), srcPort);
        socket.send(dp);
    }

    private void handleProbePong(UdpPacketCodec.UdpMessage msg) {
        CompletableFuture<byte[]> fut = pendingProbes.remove(msg.seqNum);
        if (fut != null) {
            fut.complete(msg.payload);
        }
    }

    private boolean isSelf(String ip, int tcpPort) {
        if (tcpPort != localTcpPort) {
            return false;
        }
        Set<String> localIps = NetworkDiscoveryUtil.getLocalIPv4Addresses();
        return localIps.contains(ip) || "127.0.0.1".equals(ip);
    }

    private void evictExpiredPeers() {
        long now = System.currentTimeMillis();
        boolean removedAny = false;
        Iterator<Map.Entry<String, PeerInfo>> it = peers.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, PeerInfo> entry = it.next();
            PeerInfo peer = entry.getValue();
            if (now - peer.getLastSeenMillis() > ProtocolConstants.PEER_TIMEOUT_MS) {
                it.remove();
                removedAny = true;
                log("[UDP TIMEOUT > 10s] Đã xóa thành viên mất tín hiệu: " + peer);
            }
        }
        if (removedAny || !peers.isEmpty()) {
            notifyPeersUpdated();
        }
    }

    /**
     * Chạy đo đạc hiệu năng UDP (Probe Ping/Pong) để thu thập số liệu thực tế dưới Clumsy 10%.
     */
    public void runUdpBenchmark(String targetIp, int targetUdpPort, int packetCount,
                                int payloadBytes, String condition,
                                Consumer<MeasurementRecord> onRecord, Runnable onDone) {
        new Thread(() -> {
            SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss.SSS");
            int safePayloadSize = Math.max(16, Math.min(payloadBytes, 60000));
            byte[] payload = new byte[safePayloadSize];
            for (int i = 0; i < safePayloadSize; i++) {
                payload[i] = (byte) ((i * 31 + 7) & 0xFF);
            }
            String expectedHash = ChecksumUtil.computeSha256(payload);

            log("[ĐO ĐẠC UDP] Bắt đầu gửi " + packetCount + " gói UDP (" + safePayloadSize
                    + " B) tới " + targetIp + ":" + targetUdpPort + " [" + condition + "]");
            try {
                InetAddress addr = InetAddress.getByName(targetIp);
                for (int i = 1; i <= packetCount && running; i++) {
                    int seq = seqCounter.getAndIncrement();
                    CompletableFuture<byte[]> fut = new CompletableFuture<>();
                    pendingProbes.put(seq, fut);

                    long t0 = System.nanoTime();
                    byte[] raw = UdpPacketCodec.encode(
                            ProtocolConstants.UDP_PROBE_PING, seq, System.currentTimeMillis(), payload);
                    socket.send(new DatagramPacket(raw, raw.length, addr, targetUdpPort));

                    String ts = sdf.format(new Date());
                    try {
                        byte[] respPayload = fut.get(800, TimeUnit.MILLISECONDS);
                        long t1 = System.nanoTime();
                        double rttMs = (t1 - t0) / 1_000_000.0;
                        boolean ok = expectedHash.equals(ChecksumUtil.computeSha256(respPayload));
                        // Tổng lượng byte trao đổi khứ hồi (header + payload) / thời gian RTT
                        double totalKB = ((UdpPacketCodec.HEADER_SIZE + safePayloadSize) * 2.0) / 1024.0;
                        double throughputKBps = (rttMs > 0.001) ? (totalKB / (rttMs / 1000.0)) : 0.0;
                        onRecord.accept(new MeasurementRecord(
                                ts, "UDP", i, safePayloadSize, 0, rttMs,
                                throughputKBps, ok ? "Valid" : "Invalid", condition));
                    } catch (TimeoutException te) {
                        pendingProbes.remove(seq);
                        onRecord.accept(new MeasurementRecord(
                                ts, "UDP", i, safePayloadSize, 1, -1.0,
                                0.0, "Lost", condition));
                    }

                    // Giãn cách nhẹ 25ms giữa các gói để Wireshark và Clumsy dễ quan sát
                    Thread.sleep(25);
                }
            } catch (Exception ex) {
                log("[ĐO ĐẠC UDP LỖI] " + ex.getMessage());
            } finally {
                log("[ĐO ĐẠC UDP] Hoàn tất phiên đo UDP.");
                if (onDone != null) {
                    onDone.run();
                }
            }
        }, "UDP-Benchmark-Thread").start();
    }

    /**
     * Gửi 1 gói UDP có định danh sai ("G999") để kiểm chứng yêu cầu loại bỏ và ghi log.
     */
    public void sendInvalidMagicTest(String targetIp, int targetUdpPort) {
        new Thread(() -> {
            try {
                byte[] bad = "G999_TEST_INVALID_MAGIC_UDP".getBytes(StandardCharsets.UTF_8);
                InetAddress addr = InetAddress.getByName(targetIp);
                DatagramPacket dp = new DatagramPacket(bad, bad.length, addr, targetUdpPort);
                if (socket != null && !socket.isClosed()) {
                    socket.send(dp);
                } else {
                    try (DatagramSocket tmp = new DatagramSocket()) {
                        tmp.send(dp);
                    }
                }
                log("[TEST MAGIC] Đã gửi gói UDP sai định danh 'G999' tới " + targetIp + ":" + targetUdpPort);
            } catch (IOException ex) {
                log("[TEST MAGIC LỖI] UDP: " + ex.getMessage());
            }
        }, "UDP-InvalidMagic-Test").start();
    }

    private void notifyPeersUpdated() {
        if (listener != null) {
            listener.onPeersUpdated(getPeersSnapshot());
        }
    }

    private void log(String msg) {
        if (listener != null) {
            listener.onLog(msg);
        }
    }
}
