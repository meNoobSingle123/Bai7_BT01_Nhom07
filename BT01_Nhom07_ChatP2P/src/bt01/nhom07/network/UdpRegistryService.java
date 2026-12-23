package bt01.nhom07.network;

import bt01.nhom07.model.PeerInfo;
import bt01.nhom07.protocol.InvalidMagicException;
import bt01.nhom07.protocol.ProtocolConstants;
import bt01.nhom07.protocol.UdpPacketCodec;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Máy chủ đăng ký (UDP Registry Server) dành cho trường hợp các máy ở hai mạng khác nhau
 * (qua VPN hoặc Internet) nơi UDP Broadcast không đi qua được router.
 * - Kiểm tra bắt buộc 4 byte định danh G071; gói sai bị loại bỏ và ghi log.
 * - Nhận REG_REGISTER (0x02) và trả danh sách khi nhận REG_QUERY (0x03).
 * - Tự động xóa thành viên quá 10 giây không báo danh lại.
 */
public class UdpRegistryService {

    public interface RegistryListener {
        void onRegisteredPeersUpdated(List<PeerInfo> peers);
        void onLog(String message);
    }

    private final RegistryListener listener;
    private final Map<String, PeerInfo> registry = new ConcurrentHashMap<>();
    private final AtomicInteger seqCounter = new AtomicInteger(1);

    private volatile boolean running = false;
    private DatagramSocket socket;
    private Thread receiveThread;
    private ScheduledExecutorService cleaner;

    public UdpRegistryService(RegistryListener listener) {
        this.listener = listener;
    }

    public synchronized void start(int port) throws SocketException {
        if (running) {
            return;
        }
        socket = new DatagramSocket(null);
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(port));
        running = true;

        receiveThread = new Thread(this::receiveLoop, "UDP-Registry-Server");
        receiveThread.setDaemon(true);
        receiveThread.start();

        cleaner = Executors.newSingleThreadScheduledExecutor();
        cleaner.scheduleAtFixedRate(this::evictExpired, 1000, 1000, TimeUnit.MILLISECONDS);

        log("[REGISTRY SERVER] Đang lắng nghe trên cổng UDP " + port
                + " (Định danh bắt buộc: " + ProtocolConstants.MAGIC_STRING + ", timeout 10s).");
    }

    public synchronized void stop() {
        running = false;
        if (cleaner != null) {
            cleaner.shutdownNow();
            cleaner = null;
        }
        if (socket != null && !socket.isClosed()) {
            socket.close();
        }
        registry.clear();
        notifyUpdated();
        log("[REGISTRY SERVER] Đã dừng máy chủ Registry.");
    }

    public boolean isRunning() {
        return running;
    }

    private void receiveLoop() {
        byte[] buf = new byte[ProtocolConstants.MAX_UDP_PACKET_SIZE];
        while (running) {
            try {
                DatagramPacket dp = new DatagramPacket(buf, buf.length);
                socket.receive(dp);
                String srcIp = dp.getAddress().getHostAddress();
                int srcPort = dp.getPort();
                byte[] copy = Arrays.copyOf(dp.getData(), dp.getLength());
                handlePacket(copy, dp, srcIp, srcPort);
            } catch (SocketException se) {
                if (running) {
                    log("[REGISTRY LỖI SOCKET] " + se.getMessage());
                }
            } catch (IOException ex) {
                if (running) {
                    log("[REGISTRY LỖI] " + ex.getMessage());
                }
            }
        }
    }

    private void handlePacket(byte[] data, DatagramPacket dp, String srcIp, int srcPort) {
        UdpPacketCodec.UdpMessage msg;
        try {
            msg = UdpPacketCodec.decode(data, data.length);
        } catch (InvalidMagicException ime) {
            log("[REGISTRY DROP - SAI ĐỊNH DANH] Từ " + srcIp + ":" + srcPort + " -> " + ime.getMessage());
            return;
        } catch (IOException ex) {
            log("[REGISTRY DROP - LỖI GÓI] Từ " + srcIp + ":" + srcPort + " -> " + ex.getMessage());
            return;
        }

        try {
            if (msg.msgType == ProtocolConstants.UDP_REG_REGISTER) {
                UdpPacketCodec.PeerAnnouncement ann = UdpPacketCodec.decodePeerAnnouncement(msg.payload);
                // Ưu tiên IP thực tế từ gói tin (rất chuẩn khi đi qua VPN Tailscale/WireGuard),
                // chỉ dùng advertisedIp nếu nguồn là localhost
                String peerIp = ("127.0.0.1".equals(srcIp) && ann.advertisedIp != null && !ann.advertisedIp.isEmpty())
                        ? ann.advertisedIp
                        : srcIp;
                String key = peerIp + ":" + ann.tcpPort;
                boolean isNew = !registry.containsKey(key);
                registry.put(key, new PeerInfo(ann.name, peerIp, ann.tcpPort, "Registry", System.currentTimeMillis()));
                if (isNew) {
                    log("[REGISTRY ĐĂNG KÝ MỚI] " + ann.name + " -> " + peerIp + ":" + ann.tcpPort);
                }
                notifyUpdated();
            } else if (msg.msgType == ProtocolConstants.UDP_REG_QUERY) {
                List<PeerInfo> snapshot = new ArrayList<>(registry.values());
                byte[] payload = UdpPacketCodec.encodeRegistryList(snapshot);
                byte[] resp = UdpPacketCodec.encode(
                        ProtocolConstants.UDP_REG_RESPONSE, seqCounter.getAndIncrement(),
                        System.currentTimeMillis(), payload);
                socket.send(new DatagramPacket(resp, resp.length, dp.getAddress(), srcPort));
            }
        } catch (IOException ex) {
            log("[REGISTRY LỖI XỬ LÝ] " + ex.getMessage());
        }
    }

    private void evictExpired() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        Iterator<Map.Entry<String, PeerInfo>> it = registry.entrySet().iterator();
        while (it.hasNext()) {
            PeerInfo p = it.next().getValue();
            if (now - p.getLastSeenMillis() > ProtocolConstants.PEER_TIMEOUT_MS) {
                it.remove();
                changed = true;
                log("[REGISTRY TIMEOUT > 10s] Đã xóa: " + p);
            }
        }
        if (changed || !registry.isEmpty()) {
            notifyUpdated();
        }
    }

    private void notifyUpdated() {
        if (listener != null) {
            listener.onRegisteredPeersUpdated(new ArrayList<>(registry.values()));
        }
    }

    private void log(String msg) {
        if (listener != null) {
            listener.onLog(msg);
        }
    }
}
