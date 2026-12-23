package nhom07.tcp;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lop dich vu trung tam cua module TCP (Cong mac dinh 6070, Ma goi G071).
 * - Lang nghe ket noi TCP den tu cac thanh vien khac (ServerSocket)
 * - Mo ket noi TCP 1-1 toi thanh vien duoc chon tu danh sach UDP Discovery
 * - Quan ly gui/nhan tin nhan, gui/nhan tep kem SHA-256 va ghi log goi sai dinh danh
 *
 * Sinh vien phu trach: Nguyen Phan Viet Hoang
 * MSSV               : 2380600732
 * Lop                : 23DTHE4
 */
public class TcpChatService {

    private static final String INVALID_LOG_FILE = "tcp_invalid_packet.log";
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final String localName;
    private final int listenPort;
    private final File downloadDir;
    private final TcpEventListener listener;

    private ServerSocket serverSocket;
    private ExecutorService executor;
    private final AtomicInteger threadCounter = new AtomicInteger(1);
    private final Map<String, TcpPeerConnection> connections = new ConcurrentHashMap<>();
    private final Object logFileLock = new Object();
    private final File invalidLogFile;
    private volatile boolean started = false;

    public TcpChatService(String localName, int listenPort, String downloadFolder, TcpEventListener listener) {
        this(localName, listenPort, downloadFolder, INVALID_LOG_FILE, listener);
    }

    public TcpChatService(String localName, int listenPort, String downloadFolder,
                          String invalidLogPath, TcpEventListener listener) {
        this.localName = localName;
        this.listenPort = listenPort;
        this.downloadDir = new File(downloadFolder);
        this.invalidLogFile = new File(invalidLogPath);
        this.listener = listener;
    }

    public String getLocalName() {
        return localName;
    }

    public int getListenPort() {
        return (serverSocket != null && serverSocket.isBound()) ? serverSocket.getLocalPort() : listenPort;
    }

    public File getDownloadDir() {
        return downloadDir;
    }

    public File getInvalidLogFile() {
        return invalidLogFile;
    }

    /**
     * Khoi dong ServerSocket lang nghe tai cong 6070 (tren 0.0.0.0 de nhan ket noi LAN/VPN/Internet).
     */
    public synchronized void start() throws IOException {
        if (started) {
            return;
        }
        if (!downloadDir.exists()) {
            downloadDir.mkdirs();
        }
        executor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "nhom07-tcp-" + threadCounter.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(listenPort));
        started = true;

        int actualPort = getListenPort();
        emitLog("[TCP-SERVER] Dang lang nghe tai cong " + actualPort
            + " | Ma dinh danh: " + TcpProtocol.MAGIC_STRING
            + " | Thu muc nhan tep: " + downloadDir.getAbsolutePath());

        executor.submit(() -> {
            while (started && !serverSocket.isClosed()) {
                try {
                    Socket incoming = serverSocket.accept();
                    TcpPeerConnection conn = new TcpPeerConnection(incoming, this);
                    connections.put(conn.getPeerId(), conn);
                    executor.submit(() -> {
                        try {
                            conn.sendHello(localName, actualPort);
                            conn.run();
                        } catch (IOException e) {
                            connections.remove(conn.getPeerId(), conn);
                            conn.closeQuietly();
                        }
                    });
                } catch (IOException e) {
                    if (started) {
                        emitLog("[TCP-ERR] Loi accept(): " + e.getMessage());
                    }
                }
            }
        });
    }

    /**
     * Chu dong ket noi TCP 1-1 toi mot thanh vien (lay IP va cong TCP tu module UDP).
     */
    public TcpPeerConnection connectToPeer(String host, int port, int timeoutMs) throws IOException {
        if (!started || executor == null || executor.isShutdown()) {
            throw new IOException("Dich vu TCP chua duoc khoi dong (goi start() truoc)");
        }
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), timeoutMs);
        TcpPeerConnection conn = new TcpPeerConnection(socket, this);
        connections.put(conn.getPeerId(), conn);
        try {
            conn.sendHello(localName, getListenPort());
        } catch (IOException e) {
            connections.remove(conn.getPeerId(), conn);
            conn.closeQuietly();
            throw e;
        }
        executor.submit(conn);
        emitLog("[TCP-CLIENT] Da ket noi toi " + host + ":" + port + " (peerId=" + conn.getPeerId() + ")");
        return conn;
    }

    public TcpPeerConnection getConnection(String peerId) {
        return connections.get(peerId);
    }

    public List<TcpPeerConnection> getActiveConnections() {
        List<TcpPeerConnection> active = new ArrayList<>();
        for (TcpPeerConnection conn : connections.values()) {
            if (conn.isConnected() && conn.isPeerSessionEstablished()) {
                active.add(conn);
            }
        }
        return active;
    }

    public void sendChat(String peerId, String message) throws IOException {
        TcpPeerConnection conn = requireConnection(peerId);
        conn.sendChatMessage(localName, message);
    }

    public String sendFile(String peerId, File file) throws IOException {
        TcpPeerConnection conn = requireConnection(peerId);
        return conn.sendFile(localName, file);
    }

    public void disconnectPeer(String peerId) {
        TcpPeerConnection conn = connections.remove(peerId);
        if (conn != null) {
            conn.closeQuietly();
        }
    }

    public synchronized void stop() {
        if (!started) {
            return;
        }
        started = false;
        int actualPort = getListenPort();
        for (TcpPeerConnection conn : connections.values()) {
            conn.closeQuietly();
        }
        connections.clear();
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        if (executor != null) {
            executor.shutdownNow();
        }
        emitLog("[TCP-SERVER] Da dung dich vu TCP cong " + actualPort);
    }

    private TcpPeerConnection requireConnection(String peerId) throws IOException {
        TcpPeerConnection conn = connections.get(peerId);
        if (conn == null || !conn.isConnected()) {
            throw new IOException("Khong tim thay ket noi dang hoat dong voi: " + peerId);
        }
        return conn;
    }

    // ---- Cac ham noi bo goi callback cho UI/CLI ----

    void notifyPeerConnected(TcpPeerConnection conn) {
        if (conn.markPeerSessionEstablished()) {
            emitLog("[TCP-PEER] Xac thuc ket noi thanh vien: " + conn.getPeerName() + " (" + conn.getPeerId() + ")");
            if (listener != null) {
                listener.onPeerConnected(conn.getPeerId(), conn.getPeerName(), conn.getRemoteIp(), conn.getPeerListenPort());
            }
        }
    }

    void onConnectionClosed(TcpPeerConnection conn, String reason) {
        connections.remove(conn.getPeerId(), conn);
        if (conn.isPeerSessionEstablished() && listener != null) {
            listener.onPeerDisconnected(conn.getPeerId(), conn.getPeerName(), reason);
        }
    }

    void notifyChatMessage(String peerId, String senderName, String message, long timestampMs) {
        if (listener != null) {
            listener.onChatMessageReceived(peerId, senderName, message, timestampMs);
        }
    }

    void notifyFileProgress(String transferId, String fileName, String direction,
                            long transferredBytes, long totalBytes, int percent) {
        if (listener != null) {
            listener.onFileProgress(transferId, fileName, direction, transferredBytes, totalBytes, percent);
        }
    }

    void notifyFileCompleted(String transferId, String fileName, String direction,
                             boolean checksumValid, String sha256Hex, File savedFile,
                             long elapsedMs, String message) {
        if (listener != null) {
            listener.onFileCompleted(transferId, fileName, direction, checksumValid, sha256Hex, savedFile, elapsedMs, message);
        }
    }

    /**
     * Ghi log goi tin sai dinh danh (khac G071) vao tep tcp_invalid_packet.log va bao ve giao dien.
     */
    void handleInvalidPacket(String remoteAddress, String receivedMagic, String detail) {
        String logLine = String.format("[%s] [REJECTED] Remote=%s | ReceivedMagic='%s' | Expected='%s' | %s",
            LocalDateTime.now().format(TIME_FMT), remoteAddress, receivedMagic, TcpProtocol.MAGIC_STRING, detail);

        synchronized (logFileLock) {
            File parent = invalidLogFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (BufferedWriter bw = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(invalidLogFile, true), StandardCharsets.UTF_8))) {
                bw.write(logLine);
                bw.newLine();
            } catch (IOException e) {
                emitLog("[TCP-ERR] Khong ghi duoc " + invalidLogFile.getName() + ": " + e.getMessage());
            }
        }

        if (listener != null) {
            listener.onInvalidPacket(remoteAddress, receivedMagic, detail);
        }
    }

    void emitLog(String message) {
        if (listener != null) {
            listener.onLog(message);
        }
    }
}
