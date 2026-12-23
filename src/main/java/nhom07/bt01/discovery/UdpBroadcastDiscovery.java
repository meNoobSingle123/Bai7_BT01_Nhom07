package nhom07.bt01.discovery;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import nhom07.bt01.model.NetworkInterfaceInfo;
import nhom07.bt01.model.PeerInfo;
import nhom07.bt01.network.NetworkInfoService;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.UdpPacketData;

/**
 * UDP Broadcast peer discovery (LAN) on port 6071 for Group 07 - BT01.
 *
 * <p>Sends a {@link ProtocolConstants#UDP_HELLO} datagram prefixed with {@code G071}
 * every 3 seconds to {@code 255.255.255.255} and all active IPv4 interface broadcast
 * addresses, listens for peer announcements, and removes peers silent for more than
 * 10 seconds.</p>
 *
 * @author Nguyen Hoang Khiem (TV2 - Group 07)
 */
public class UdpBroadcastDiscovery implements DiscoveryService {

    public static final String SOURCE_TAG = "UDP_BROADCAST";
    private static final int RECEIVE_BUFFER_SIZE = 4096;
    private static final long CLEANUP_INTERVAL_MS = 1_000L;

    private final PeerInfo localPeer;
    private final int udpPort;
    private final long intervalMs;
    private final long peerTimeoutMs;
    private final boolean includeSelf;
    private final NetworkInfoService networkInfoService;
    private final DiscoveryListener listener;

    private final ConcurrentHashMap<String, PeerInfo> peers = new ConcurrentHashMap<>();
    private final Set<String> localIpv4Addresses = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger seqCounter = new AtomicInteger(0);
    private final AtomicInteger sentPacketCount = new AtomicInteger(0);

    private volatile DatagramSocket socket;
    private ScheduledExecutorService scheduler;
    private Thread receiveThread;

    public UdpBroadcastDiscovery(String localName, DiscoveryListener listener) {
        this(createLocalPeer(localName, new NetworkInfoService()), listener);
    }

    public UdpBroadcastDiscovery(PeerInfo localPeer, DiscoveryListener listener) {
        this(localPeer, ProtocolConstants.UDP_PORT, ProtocolConstants.DISCOVERY_INTERVAL_MS,
                ProtocolConstants.PEER_TIMEOUT_MS, false, new NetworkInfoService(), listener);
    }

    public UdpBroadcastDiscovery(
            PeerInfo localPeer,
            int udpPort,
            long intervalMs,
            long peerTimeoutMs,
            boolean includeSelf,
            NetworkInfoService networkInfoService,
            DiscoveryListener listener
    ) {
        this.localPeer = Objects.requireNonNull(localPeer, "localPeer must not be null");
        this.udpPort = udpPort;
        this.intervalMs = Math.max(100L, intervalMs);
        this.peerTimeoutMs = Math.max(500L, peerTimeoutMs);
        this.includeSelf = includeSelf;
        this.networkInfoService = (networkInfoService != null) ? networkInfoService : new NetworkInfoService();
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
            refreshLocalAddresses();

            DatagramSocket ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.setBroadcast(true);
            ds.bind(new InetSocketAddress(udpPort));
            this.socket = ds;
        } catch (IOException | RuntimeException e) {
            running.set(false);
            throw e;
        }

        this.receiveThread = new Thread(this::receiveLoop, "nhom07-udp-broadcast-recv-" + udpPort);
        this.receiveThread.setDaemon(true);
        this.receiveThread.start();

        this.scheduler = Executors.newScheduledThreadPool(2, runnable -> {
            Thread t = new Thread(runnable, "nhom07-udp-broadcast-sched");
            t.setDaemon(true);
            return t;
        });

        this.scheduler.scheduleAtFixedRate(this::sendHelloBroadcast, 0L, intervalMs, TimeUnit.MILLISECONDS);
        long cleanupPeriod = Math.min(CLEANUP_INTERVAL_MS, Math.max(200L, peerTimeoutMs / 3));
        this.scheduler.scheduleAtFixedRate(this::cleanupExpiredPeers, cleanupPeriod, cleanupPeriod, TimeUnit.MILLISECONDS);

        log("Started UDP Broadcast Discovery on port " + udpPort
                + " as " + localPeer.name() + " (" + localPeer.ip() + ":" + localPeer.tcpPort() + ")");
    }

    private void refreshLocalAddresses() {
        localIpv4Addresses.clear();
        localIpv4Addresses.add(localPeer.ip());
        localIpv4Addresses.add("127.0.0.1");
        try {
            List<NetworkInterfaceInfo> infos = networkInfoService.listInterfaces(false);
            for (NetworkInterfaceInfo info : infos) {
                if ("IPv4".equals(info.ipVersion()) && info.ipAddress() != null && !info.ipAddress().isBlank()) {
                    localIpv4Addresses.add(info.ipAddress());
                }
            }
        } catch (SocketException e) {
            log("Could not enumerate local addresses: " + e.getMessage());
        }
    }

    private void sendHelloBroadcast() {
        DatagramSocket ds = this.socket;
        if (!running.get() || ds == null || ds.isClosed()) {
            return;
        }

        int seq = seqCounter.incrementAndGet();
        byte[] payload = PacketCodec.encodeUdp(
                ProtocolConstants.UDP_HELLO,
                seq,
                System.nanoTime(),
                localPeer.toWireString()
        );

        Set<InetAddress> targets = new LinkedHashSet<>();
        try {
            targets.addAll(networkInfoService.getActiveBroadcastAddresses());
        } catch (SocketException e) {
            log("Could not list active broadcast addresses: " + e.getMessage());
        }
        try {
            targets.add(InetAddress.getByName("255.255.255.255"));
        } catch (IOException ignored) {
            // Standard global broadcast address is always valid.
        }

        for (InetAddress target : targets) {
            try {
                DatagramPacket packet = new DatagramPacket(payload, payload.length, target, udpPort);
                ds.send(packet);
                sentPacketCount.incrementAndGet();
            } catch (IOException e) {
                if (running.get()) {
                    log("Broadcast send failed to " + target.getHostAddress() + ":" + udpPort + " - " + e.getMessage());
                }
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
                    log("UDP receive error: " + e.getMessage());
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
        if (decoded.type() == ProtocolConstants.UDP_HELLO) {
            handleHello(decoded, sourceIp);
        } else if (decoded.type() == ProtocolConstants.UDP_PING_ECHO && sourcePort != udpPort) {
            // Echo back valid G071 ping packets to support TV4 RTT/loss measurement.
            try {
                DatagramPacket echo = new DatagramPacket(
                        packet.getData(), packet.getOffset(), packet.getLength(),
                        packet.getAddress(), sourcePort);
                DatagramSocket ds = this.socket;
                if (ds != null && !ds.isClosed()) {
                    ds.send(echo);
                }
            } catch (IOException e) {
                log("Failed to reply UDP_PING_ECHO to " + sourceIp + ":" + sourcePort + " - " + e.getMessage());
            }
        }
    }

    private void handleHello(UdpPacketData decoded, String sourceIp) {
        long now = System.currentTimeMillis();
        Optional<PeerInfo> peerOpt = PeerInfo.fromWireString(decoded.payload(), sourceIp, now, SOURCE_TAG);
        if (peerOpt.isEmpty()) {
            log("Ignored malformed UDP_HELLO payload from " + sourceIp + ": " + decoded.payload());
            return;
        }

        PeerInfo incoming = peerOpt.get();
        if (!includeSelf && isSelfPeer(incoming, sourceIp)) {
            return;
        }

        PeerInfo previous = peers.put(incoming.key(), incoming);
        boolean changed = (previous == null)
                || !Objects.equals(previous.name(), incoming.name())
                || !Objects.equals(previous.discoverySource(), incoming.discoverySource());
        if (changed) {
            log((previous == null ? "Discovered peer: " : "Updated peer: ") + incoming);
            notifyPeersUpdated();
        }
    }

    private boolean isSelfPeer(PeerInfo candidate, String sourceIp) {
        if (candidate.key().equals(localPeer.key())) {
            return true;
        }
        return localIpv4Addresses.contains(sourceIp)
                && candidate.tcpPort() == localPeer.tcpPort()
                && Objects.equals(candidate.name(), localPeer.name());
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
                log("Peer timed out (> " + peerTimeoutMs + " ms): " + p);
            }
            notifyPeersUpdated();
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
        System.out.println("[UDP-BROADCAST] " + message);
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
        return "UDP Broadcast (LAN - Port " + udpPort + ")";
    }

    public PeerInfo getLocalPeer() {
        return localPeer;
    }

    public int getUdpPort() {
        return udpPort;
    }

    public int getSentPacketCount() {
        return sentPacketCount.get();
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
        log("Stopped UDP Broadcast Discovery.");
    }
}
