package nhom07.bt01.discovery;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import nhom07.bt01.model.PeerInfo;
import nhom07.bt01.network.NetworkInfoService;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.UdpPacketData;

/**
 * UDP Registry Server listening on port 6071 for Group 07 - BT01 (Advanced requirement).
 *
 * <p>Enables peer discovery across two physically distinct networks (e.g., Wi-Fi and 4G
 * connected via Tailscale VPN) where Layer-2/Layer-3 broadcasts do not traverse routers.</p>
 *
 * <p>Supported {@code G071} UDP message types:</p>
 * <ul>
 *   <li>{@link ProtocolConstants#UDP_REGISTER}: registers/refreshes a peer (10s timeout).</li>
 *   <li>{@link ProtocolConstants#UDP_LIST_REQ}: replies with {@link ProtocolConstants#UDP_LIST_RES}
 *       containing active peers separated by {@code '\n'}, echoing {@code seq} and {@code timestampNanos}.</li>
 *   <li>{@link ProtocolConstants#UDP_PING_ECHO}: echoes back the exact datagram for RTT &amp; loss benchmarks.</li>
 * </ul>
 *
 * @author Nguyen Hoang Khiem (TV2 - Group 07)
 */
public class UdpRegistryServer implements AutoCloseable {

    public static final String SOURCE_TAG = "UDP_REGISTRY";
    private static final int RECEIVE_BUFFER_SIZE = 4096;
    private static final long CLEANUP_INTERVAL_MS = 1_000L;

    private final int port;
    private final long peerTimeoutMs;
    private final Consumer<String> logConsumer;
    private final DiscoveryListener peerListener;

    private final ConcurrentHashMap<String, PeerInfo> registeredPeers = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong registerCount = new AtomicLong(0);
    private final AtomicLong listRequestCount = new AtomicLong(0);
    private final AtomicLong pingEchoCount = new AtomicLong(0);

    private volatile DatagramSocket socket;
    private ScheduledExecutorService cleanupScheduler;
    private Thread receiveThread;

    public UdpRegistryServer() {
        this(ProtocolConstants.UDP_PORT, ProtocolConstants.PEER_TIMEOUT_MS, null, null);
    }

    public UdpRegistryServer(Consumer<String> logConsumer) {
        this(ProtocolConstants.UDP_PORT, ProtocolConstants.PEER_TIMEOUT_MS, logConsumer, null);
    }

    public UdpRegistryServer(int port, long peerTimeoutMs, Consumer<String> logConsumer, DiscoveryListener peerListener) {
        this.port = port;
        this.peerTimeoutMs = Math.max(500L, peerTimeoutMs);
        this.logConsumer = logConsumer;
        this.peerListener = peerListener;
    }

    public synchronized void start() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }

        try {
            DatagramSocket ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.bind(new InetSocketAddress(port));
            this.socket = ds;
        } catch (IOException | RuntimeException e) {
            running.set(false);
            throw e;
        }

        this.receiveThread = new Thread(this::receiveLoop, "nhom07-udp-registry-server-" + port);
        this.receiveThread.setDaemon(true);
        this.receiveThread.start();

        this.cleanupScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread t = new Thread(runnable, "nhom07-udp-registry-cleaner");
            t.setDaemon(true);
            return t;
        });
        long cleanupPeriod = Math.min(CLEANUP_INTERVAL_MS, Math.max(200L, peerTimeoutMs / 3));
        this.cleanupScheduler.scheduleAtFixedRate(this::cleanupExpiredPeers, cleanupPeriod, cleanupPeriod, TimeUnit.MILLISECONDS);

        String preferredIp = new NetworkInfoService().pickPreferredIpv4();
        log("UDP Registry Server started on port " + port
                + " | Preferred IP: " + preferredIp
                + " | Magic: " + ProtocolConstants.MAGIC_HEADER
                + " | Peer timeout: " + peerTimeoutMs + " ms");
    }

    private void receiveLoop() {
        byte[] buffer = new byte[RECEIVE_BUFFER_SIZE];
        while (running.get()) {
            DatagramSocket ds = this.socket;
            if (ds == null || ds.isClosed()) {
                break;
            }
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                ds.receive(packet);
                handlePacket(packet);
            } catch (IOException e) {
                if (running.get()) {
                    log("Registry receive error: " + e.getMessage());
                }
                break;
            }
        }
    }

    private void handlePacket(DatagramPacket packet) {
        String sourceIp = packet.getAddress().getHostAddress();
        int sourcePort = packet.getPort();

        // Validates 4-byte "G071" header; drops and logs invalid packets via InvalidPacketLogger.
        Optional<UdpPacketData> decodedOpt = PacketCodec.decodeUdp(
                packet.getData(), packet.getLength(), sourceIp, sourcePort);
        if (decodedOpt.isEmpty()) {
            return;
        }

        UdpPacketData decoded = decodedOpt.get();
        switch (decoded.type()) {
            case ProtocolConstants.UDP_REGISTER -> handleRegister(decoded, sourceIp, sourcePort);
            case ProtocolConstants.UDP_LIST_REQ -> handleListRequest(decoded, packet);
            case ProtocolConstants.UDP_PING_ECHO -> handlePingEcho(packet, sourceIp, sourcePort);
            default -> {
                // Ignore unrelated valid G071 UDP types (e.g., LAN UDP_HELLO arriving on port 6071).
            }
        }
    }

    private void handleRegister(UdpPacketData decoded, String sourceIp, int sourcePort) {
        long now = System.currentTimeMillis();
        PeerInfo registered;

        String rawPayload = (decoded.payload() == null) ? "" : decoded.payload().trim();
        if (rawPayload.isEmpty()) {
            registered = new PeerInfo("Peer-" + sourceIp, sourceIp, ProtocolConstants.TCP_PORT, now, SOURCE_TAG);
        } else {
            Optional<PeerInfo> parsedOpt = PeerInfo.fromWireString(rawPayload, sourceIp, now, SOURCE_TAG);
            if (parsedOpt.isEmpty()) {
                log("Ignored malformed UDP_REGISTER payload from " + sourceIp + ":" + sourcePort + " -> " + rawPayload);
                return;
            }
            PeerInfo parsed = parsedOpt.get();
            // If a cross-network client accidentally advertised loopback/unspecified IP, use the real packet source IP.
            String resolvedIp = parsed.ip();
            if (isLoopbackOrUnspecified(resolvedIp) && !isLoopbackOrUnspecified(sourceIp)) {
                resolvedIp = sourceIp;
            }
            registered = new PeerInfo(parsed.name(), resolvedIp, parsed.tcpPort(), now, SOURCE_TAG);
        }

        PeerInfo previous = registeredPeers.put(registered.key(), registered);
        registerCount.incrementAndGet();

        boolean changed = (previous == null) || !Objects.equals(previous.name(), registered.name());
        if (changed) {
            log("REGISTER " + (previous == null ? "(NEW) " : "(UPDATED) ")
                    + registered + " from " + sourceIp + ":" + sourcePort
                    + " | active=" + registeredPeers.size());
            notifyPeersUpdated();
        }
    }

    private void handleListRequest(UdpPacketData decoded, DatagramPacket requestPacket) {
        cleanupExpiredPeers();
        listRequestCount.incrementAndGet();

        List<PeerInfo> active = getRegisteredPeers();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < active.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append(active.get(i).toWireString());
        }

        // Echo seq and timestampNanos so client/TV4 can compute exact RTT using System.nanoTime().
        byte[] responseBytes = PacketCodec.encodeUdp(
                ProtocolConstants.UDP_LIST_RES,
                decoded.seq(),
                decoded.timestampNanos(),
                sb.toString()
        );

        DatagramSocket ds = this.socket;
        if (ds == null || ds.isClosed()) {
            return;
        }
        try {
            DatagramPacket responsePacket = new DatagramPacket(
                    responseBytes,
                    responseBytes.length,
                    requestPacket.getAddress(),
                    requestPacket.getPort()
            );
            ds.send(responsePacket);
        } catch (IOException e) {
            log("Failed to send UDP_LIST_RES to "
                    + requestPacket.getAddress().getHostAddress() + ":" + requestPacket.getPort()
                    + " - " + e.getMessage());
        }
    }

    private void handlePingEcho(DatagramPacket requestPacket, String sourceIp, int sourcePort) {
        DatagramSocket ds = this.socket;
        if (ds == null || ds.isClosed()) {
            return;
        }
        try {
            // Reply with the exact original datagram bytes (already verified as valid G071).
            DatagramPacket echoPacket = new DatagramPacket(
                    requestPacket.getData(),
                    requestPacket.getOffset(),
                    requestPacket.getLength(),
                    requestPacket.getAddress(),
                    sourcePort
            );
            ds.send(echoPacket);
            pingEchoCount.incrementAndGet();
        } catch (IOException e) {
            log("Failed to echo UDP_PING_ECHO to " + sourceIp + ":" + sourcePort + " - " + e.getMessage());
        }
    }

    private void cleanupExpiredPeers() {
        long now = System.currentTimeMillis();
        List<PeerInfo> expired = new ArrayList<>();
        for (Map.Entry<String, PeerInfo> entry : registeredPeers.entrySet()) {
            if (entry.getValue().isExpired(now, peerTimeoutMs)) {
                if (registeredPeers.remove(entry.getKey(), entry.getValue())) {
                    expired.add(entry.getValue());
                }
            }
        }
        if (!expired.isEmpty()) {
            for (PeerInfo p : expired) {
                log("EXPIRED peer (> " + peerTimeoutMs + " ms): " + p + " | active=" + registeredPeers.size());
            }
            notifyPeersUpdated();
        }
    }

    private static boolean isLoopbackOrUnspecified(String ip) {
        return ip == null || ip.isBlank() || "127.0.0.1".equals(ip) || "0.0.0.0".equals(ip) || "::1".equals(ip);
    }

    private void notifyPeersUpdated() {
        if (peerListener == null) {
            return;
        }
        try {
            peerListener.onPeerListUpdated(getRegisteredPeers());
        } catch (Exception e) {
            log("Registry peerListener error: " + e.getMessage());
        }
    }

    private void log(String message) {
        if (logConsumer != null) {
            try {
                logConsumer.accept(message);
                return;
            } catch (Exception ignored) {
                // Fall back to stdout below.
            }
        }
        if (peerListener != null) {
            try {
                peerListener.onDiscoveryLog("[REGISTRY-SERVER] " + message);
                return;
            } catch (Exception ignored) {
                // Fall back to stdout below.
            }
        }
        System.out.println("[REGISTRY-SERVER] " + message);
    }

    public List<PeerInfo> getRegisteredPeers() {
        long now = System.currentTimeMillis();
        List<PeerInfo> active = new ArrayList<>();
        for (PeerInfo peer : registeredPeers.values()) {
            if (!peer.isExpired(now, peerTimeoutMs)) {
                active.add(peer);
            }
        }
        active.sort(Comparator.comparing(PeerInfo::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(PeerInfo::ip)
                .thenComparingInt(PeerInfo::tcpPort));
        return List.copyOf(active);
    }

    public int getPort() {
        return port;
    }

    public boolean isRunning() {
        return running.get();
    }

    public long getRegisterCount() {
        return registerCount.get();
    }

    public long getListRequestCount() {
        return listRequestCount.get();
    }

    public long getPingEchoCount() {
        return pingEchoCount.get();
    }

    @Override
    public synchronized void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (cleanupScheduler != null) {
            cleanupScheduler.shutdownNow();
            cleanupScheduler = null;
        }
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        if (receiveThread != null) {
            receiveThread.interrupt();
            try {
                receiveThread.join(1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            receiveThread = null;
        }
        registeredPeers.clear();
        log("UDP Registry Server stopped.");
    }

    /**
     * Standalone entry point to run UDP Registry Server on port 6071 (or custom port via args[0]).
     */
    public static void main(String[] args) throws Exception {
        System.setProperty("java.net.preferIPv4Stack", "true");
        int port = ProtocolConstants.UDP_PORT;
        if (args.length > 0) {
            port = Integer.parseInt(args[0].trim());
        }

        UdpRegistryServer server = new UdpRegistryServer(port, ProtocolConstants.PEER_TIMEOUT_MS, null, null);
        server.start();
        System.out.println("Press ENTER to stop UDP Registry Server...");
        System.in.read();
        server.close();
    }
}
