package nhom07.bt01.discovery;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import nhom07.bt01.model.PeerInfo;
import nhom07.bt01.network.NetworkInfoService;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.UdpPacketData;

/**
 * UDP Registry Client for Group 07 - BT01 (cross-network peer discovery over Internet/VPN).
 *
 * <p>Uses an ephemeral local UDP port ({@code new DatagramSocket()}) so it can run safely
 * on the same host as {@link UdpRegistryServer} (port 6071) without {@code BindException}.</p>
 *
 * <p>Every 3 seconds ({@link ProtocolConstants#DISCOVERY_INTERVAL_MS}), sends unicast
 * {@link ProtocolConstants#UDP_REGISTER} and {@link ProtocolConstants#UDP_LIST_REQ} datagrams
 * prefixed with {@code G071} to {@code registryHost:6071}, parses {@link ProtocolConstants#UDP_LIST_RES},
 * and notifies {@link DiscoveryListener}.</p>
 *
 * @author Nguyen Hoang Khiem (TV2 - Group 07)
 */
public class UdpRegistryClient implements DiscoveryService {

    public static final String SOURCE_TAG = "UDP_REGISTRY";
    private static final int RECEIVE_BUFFER_SIZE = 8192;
    private static final long CLEANUP_INTERVAL_MS = 1_000L;

    private final String registryHost;
    private final int registryPort;
    private final PeerInfo localPeer;
    private final long intervalMs;
    private final long peerTimeoutMs;
    private final boolean includeSelf;
    private final DiscoveryListener listener;

    private final ConcurrentHashMap<String, PeerInfo> peers = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger seqCounter = new AtomicInteger(0);
    private final AtomicInteger sentRegisterCount = new AtomicInteger(0);
    private final AtomicInteger sentListReqCount = new AtomicInteger(0);
    private final AtomicInteger receivedListResCount = new AtomicInteger(0);
    private final AtomicReference<Double> lastListRttMs = new AtomicReference<>(-1.0);

    private volatile DatagramSocket socket;
    private volatile InetAddress registryAddress;
    private ScheduledExecutorService scheduler;
    private Thread receiveThread;

    public UdpRegistryClient(String registryHost, String localName, DiscoveryListener listener) {
        this(registryHost, createLocalPeer(localName, new NetworkInfoService()), listener);
    }

    public UdpRegistryClient(String registryHost, PeerInfo localPeer, DiscoveryListener listener) {
        this(registryHost, ProtocolConstants.UDP_PORT, localPeer,
                ProtocolConstants.DISCOVERY_INTERVAL_MS, ProtocolConstants.PEER_TIMEOUT_MS,
                false, listener);
    }

    public UdpRegistryClient(
            String registryHost,
            int registryPort,
            PeerInfo localPeer,
            long intervalMs,
            long peerTimeoutMs,
            boolean includeSelf,
            DiscoveryListener listener
    ) {
        if (registryHost == null || registryHost.isBlank()) {
            throw new IllegalArgumentException("registryHost must not be blank");
        }
        this.registryHost = registryHost.trim();
        this.registryPort = registryPort;
        this.localPeer = Objects.requireNonNull(localPeer, "localPeer must not be null");
        this.intervalMs = Math.max(100L, intervalMs);
        this.peerTimeoutMs = Math.max(500L, peerTimeoutMs);
        this.includeSelf = includeSelf;
        this.listener = listener;
    }

    private static PeerInfo createLocalPeer(String localName, NetworkInfoService netService) {
        String safeName = (localName == null || localName.isBlank()) ? "Unknown" : localName.trim();
        String ip = netService.pickPreferredIpv4();
        return new PeerInfo(safeName, ip, ProtocolConstants.TCP_PORT, System.currentTimeMillis(), SOURCE_TAG);
    }

    @Override
    public synchronized void start() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }

        try {
            this.registryAddress = InetAddress.getByName(registryHost);
            // Ephemeral UDP port avoids BindException when running on the same machine as UdpRegistryServer (6071).
            this.socket = new DatagramSocket();
        } catch (IOException | RuntimeException e) {
            running.set(false);
            throw e;
        }

        this.receiveThread = new Thread(this::receiveLoop, "nhom07-udp-registry-client-recv");
        this.receiveThread.setDaemon(true);
        this.receiveThread.start();

        this.scheduler = Executors.newScheduledThreadPool(2, runnable -> {
            Thread t = new Thread(runnable, "nhom07-udp-registry-client-sched");
            t.setDaemon(true);
            return t;
        });

        this.scheduler.scheduleAtFixedRate(this::registerAndQuery, 0L, intervalMs, TimeUnit.MILLISECONDS);
        long cleanupPeriod = Math.min(CLEANUP_INTERVAL_MS, Math.max(200L, peerTimeoutMs / 3));
        this.scheduler.scheduleAtFixedRate(this::cleanupExpiredPeers, cleanupPeriod, cleanupPeriod, TimeUnit.MILLISECONDS);

        log("Started UDP Registry Client (local ephemeral UDP:" + socket.getLocalPort()
                + ") -> registry " + registryHost + ":" + registryPort
                + " as " + localPeer.name() + " (" + localPeer.ip() + ":" + localPeer.tcpPort() + ")");
    }

    /**
     * Sends UDP_REGISTER followed by UDP_LIST_REQ to the configured Registry Server.
     */
    public void registerAndQuery() {
        DatagramSocket ds = this.socket;
        InetAddress target = this.registryAddress;
        if (!running.get() || ds == null || ds.isClosed() || target == null) {
            return;
        }

        try {
            int regSeq = seqCounter.incrementAndGet();
            byte[] registerBytes = PacketCodec.encodeUdp(
                    ProtocolConstants.UDP_REGISTER,
                    regSeq,
                    System.nanoTime(),
                    localPeer.toWireString()
            );
            ds.send(new DatagramPacket(registerBytes, registerBytes.length, target, registryPort));
            sentRegisterCount.incrementAndGet();

            int listSeq = seqCounter.incrementAndGet();
            byte[] listReqBytes = PacketCodec.encodeUdp(
                    ProtocolConstants.UDP_LIST_REQ,
                    listSeq,
                    System.nanoTime(),
                    localPeer.key()
            );
            ds.send(new DatagramPacket(listReqBytes, listReqBytes.length, target, registryPort));
            sentListReqCount.incrementAndGet();
        } catch (IOException e) {
            if (running.get()) {
                log("Registry REGISTER/LIST_REQ failed: " + e.getMessage());
            }
        }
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
                handleIncomingPacket(packet);
            } catch (IOException e) {
                if (running.get()) {
                    log("Registry client receive error: " + e.getMessage());
                }
                break;
            }
        }
    }

    private void handleIncomingPacket(DatagramPacket packet) {
        String sourceIp = packet.getAddress().getHostAddress();
        int sourcePort = packet.getPort();

        // PacketCodec automatically validates 4-byte "G071" magic and logs invalid packets.
        Optional<UdpPacketData> decodedOpt = PacketCodec.decodeUdp(
                packet.getData(), packet.getLength(), sourceIp, sourcePort);
        if (decodedOpt.isEmpty()) {
            return;
        }

        UdpPacketData decoded = decodedOpt.get();
        if (decoded.type() == ProtocolConstants.UDP_LIST_RES) {
            handleListResponse(decoded, sourceIp);
        }
    }

    private void handleListResponse(UdpPacketData decoded, String sourceIp) {
        long nowNanos = System.nanoTime();
        long nowMillis = System.currentTimeMillis();
        if (decoded.timestampNanos() > 0 && nowNanos >= decoded.timestampNanos()) {
            double rttMs = (nowNanos - decoded.timestampNanos()) / 1_000_000.0;
            lastListRttMs.set(rttMs);
        }
        receivedListResCount.incrementAndGet();

        Map<String, PeerInfo> freshPeers = new HashMap<>();
        String payload = (decoded.payload() == null) ? "" : decoded.payload();
        if (!payload.isBlank()) {
            String[] lines = payload.split("\\r?\\n");
            for (String line : lines) {
                if (line.isBlank()) {
                    continue;
                }
                Optional<PeerInfo> peerOpt = PeerInfo.fromWireString(line, sourceIp, nowMillis, SOURCE_TAG);
                if (peerOpt.isEmpty()) {
                    continue;
                }
                PeerInfo peer = peerOpt.get();
                if (!includeSelf && isSelfPeer(peer)) {
                    continue;
                }
                freshPeers.put(peer.key(), peer);
            }
        }

        boolean changed = hasMembershipChanged(peers, freshPeers);
        peers.keySet().retainAll(freshPeers.keySet());
        peers.putAll(freshPeers);

        if (changed) {
            log("Updated peer list from Registry (" + freshPeers.size() + " peer(s), RTT="
                    + String.format("%.3f ms", lastListRttMs.get()) + ")");
            notifyPeersUpdated();
        }
    }

    private boolean isSelfPeer(PeerInfo candidate) {
        return candidate.key().equals(localPeer.key())
                || (Objects.equals(candidate.name(), localPeer.name())
                && candidate.tcpPort() == localPeer.tcpPort()
                && Objects.equals(candidate.ip(), localPeer.ip()));
    }

    private static boolean hasMembershipChanged(Map<String, PeerInfo> oldMap, Map<String, PeerInfo> newMap) {
        if (oldMap.size() != newMap.size()) {
            return true;
        }
        for (Map.Entry<String, PeerInfo> entry : newMap.entrySet()) {
            PeerInfo oldPeer = oldMap.get(entry.getKey());
            PeerInfo newPeer = entry.getValue();
            if (oldPeer == null
                    || !Objects.equals(oldPeer.name(), newPeer.name())
                    || !Objects.equals(oldPeer.ip(), newPeer.ip())
                    || oldPeer.tcpPort() != newPeer.tcpPort()) {
                return true;
            }
        }
        return false;
    }

    private void cleanupExpiredPeers() {
        long now = System.currentTimeMillis();
        List<PeerInfo> expired = new ArrayList<>();
        for (Map.Entry<String, PeerInfo> entry : peers.entrySet()) {
            if (entry.getValue().isExpired(now, peerTimeoutMs)) {
                if (peers.remove(entry.getKey(), entry.getValue())) {
                    expired.add(entry.getValue());
                }
            }
        }
        if (!expired.isEmpty()) {
            for (PeerInfo p : expired) {
                log("Peer expired locally (> " + peerTimeoutMs + " ms without registry update): " + p);
            }
            notifyPeersUpdated();
        }
    }

    /**
     * Utility to measure one UDP_PING_ECHO round-trip time (ms) against a Registry Server using System.nanoTime().
     * Returns {@code -1.0} if the packet is lost / times out. Useful for TV4 benchmark and quick tests.
     */
    public static double pingRegistry(String host, int port, int seq, int timeoutMs) throws IOException {
        InetAddress addr = InetAddress.getByName(host);
        try (DatagramSocket pingSocket = new DatagramSocket()) {
            pingSocket.setSoTimeout(Math.max(100, timeoutMs));
            long sentNanos = System.nanoTime();
            byte[] reqBytes = PacketCodec.encodeUdp(ProtocolConstants.UDP_PING_ECHO, seq, sentNanos, "PING");
            pingSocket.send(new DatagramPacket(reqBytes, reqBytes.length, addr, port));

            byte[] buf = new byte[ProtocolConstants.MAX_UDP_PACKET_BYTES];
            DatagramPacket reply = new DatagramPacket(buf, buf.length);
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(100, timeoutMs));
            while (System.nanoTime() < deadline) {
                try {
                    pingSocket.receive(reply);
                } catch (SocketTimeoutException timeout) {
                    return -1.0;
                }
                long recvNanos = System.nanoTime();
                Optional<UdpPacketData> decodedOpt = PacketCodec.decodeUdp(
                        reply.getData(), reply.getLength(),
                        reply.getAddress().getHostAddress(), reply.getPort());
                if (decodedOpt.isPresent()) {
                    UdpPacketData decoded = decodedOpt.get();
                    if (decoded.type() == ProtocolConstants.UDP_PING_ECHO && decoded.seq() == seq) {
                        return (recvNanos - decoded.timestampNanos()) / 1_000_000.0;
                    }
                }
            }
            return -1.0;
        }
    }

    private void notifyPeersUpdated() {
        if (listener == null) {
            return;
        }
        try {
            listener.onPeerListUpdated(getActivePeers());
        } catch (Exception e) {
            log("DiscoveryListener.onPeerListUpdated error: " + e.getMessage());
        }
    }

    private void log(String message) {
        if (listener != null) {
            try {
                listener.onDiscoveryLog(message);
                return;
            } catch (Exception ignored) {
                // Fall back to stdout below.
            }
        }
        System.out.println("[UDP-REGISTRY-CLIENT] " + message);
    }

    @Override
    public List<PeerInfo> getActivePeers() {
        long now = System.currentTimeMillis();
        List<PeerInfo> active = new ArrayList<>();
        for (PeerInfo peer : peers.values()) {
            if (!peer.isExpired(now, peerTimeoutMs)) {
                active.add(peer);
            }
        }
        active.sort(Comparator.comparing(PeerInfo::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(PeerInfo::ip)
                .thenComparingInt(PeerInfo::tcpPort));
        return List.copyOf(active);
    }

    @Override
    public String getModeName() {
        return "UDP Registry Client (" + registryHost + ":" + registryPort + ")";
    }

    public String getRegistryHost() {
        return registryHost;
    }

    public int getRegistryPort() {
        return registryPort;
    }

    public PeerInfo getLocalPeer() {
        return localPeer;
    }

    public int getSentRegisterCount() {
        return sentRegisterCount.get();
    }

    public int getSentListReqCount() {
        return sentListReqCount.get();
    }

    public int getReceivedListResCount() {
        return receivedListResCount.get();
    }

    public double getLastListRttMs() {
        return lastListRttMs.get();
    }

    public boolean isRunning() {
        return running.get();
    }

    @Override
    public synchronized void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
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
        peers.clear();
        log("Stopped UDP Registry Client.");
    }
}
