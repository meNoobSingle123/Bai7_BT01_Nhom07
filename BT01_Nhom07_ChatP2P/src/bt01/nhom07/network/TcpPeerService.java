package bt01.nhom07.network;

import bt01.nhom07.model.MeasurementRecord;
import bt01.nhom07.protocol.ChecksumUtil;
import bt01.nhom07.protocol.InvalidMagicException;
import bt01.nhom07.protocol.ProtocolConstants;
import bt01.nhom07.protocol.TcpFrameCodec;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Dịch vụ TCP trên cổng 6070:
 * - Chat 1-1 tin cậy qua TCP (kèm ACK để đo RTT).
 * - Truyền tệp qua TCP theo chunk 32KB, hỗ trợ thanh tiến trình, tốc độ, ETA, hủy truyền,
 *   và kiểm tra toàn vẹn Checksum (SHA-256 & MD5).
 * - Đo đạc hiệu năng TCP (Probe Ping/Pong) để so sánh trực tiếp với UDP dưới Clumsy 10%.
 * - Kiểm tra bắt buộc 4 byte định danh G071 trên mọi khung tin; sai thì đóng kết nối & ghi log.
 */
public class TcpPeerService {

    public interface TcpEventListener {
        void onChatReceived(String peerIp, String senderName, String message);
        void onFileProgress(String direction, String fileName, long transferredBytes, long totalBytes,
                            double speedKBps, double etaSeconds, String checksumSummary);
        void onFileCompleted(String direction, String fileName, File savedFile, boolean checksumValid,
                             String sha256, String md5, String detailMessage);
        void onLog(String message);
    }

    private final TcpEventListener listener;
    private final AtomicInteger seqCounter = new AtomicInteger(1);

    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService clientPool;

    public TcpPeerService(TcpEventListener listener) {
        this.listener = listener;
    }

    public synchronized void start(int tcpPort) throws IOException {
        if (running) {
            return;
        }
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(tcpPort));
        clientPool = Executors.newCachedThreadPool();
        running = true;

        acceptThread = new Thread(this::acceptLoop, "TCP-Peer-Server");
        acceptThread.setDaemon(true);
        acceptThread.start();

        log("[TCP] Đã khởi động máy chủ TCP trên cổng " + tcpPort
                + " (Định danh bắt buộc: " + ProtocolConstants.MAGIC_STRING + ").");
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null && !serverSocket.isClosed()) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        if (clientPool != null) {
            clientPool.shutdownNow();
            clientPool = null;
        }
        log("[TCP] Đã dừng máy chủ TCP.");
    }

    public boolean isRunning() {
        return running;
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                clientPool.submit(() -> handleIncomingConnection(client));
            } catch (SocketException se) {
                if (running) {
                    log("[TCP LỖI ACCEPT] " + se.getMessage());
                }
            } catch (IOException ex) {
                if (running) {
                    log("[TCP LỖI] " + ex.getMessage());
                }
            }
        }
    }

    private void handleIncomingConnection(Socket socket) {
        String remoteIp = socket.getInetAddress().getHostAddress();
        int remotePort = socket.getPort();
        try (Socket s = socket;
             DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
             DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()))) {

            s.setSoTimeout(30_000);
            TcpFrameCodec.TcpFrame first = TcpFrameCodec.readFrame(in);
            if (first == null) {
                return;
            }
            switch (first.msgType) {
                case ProtocolConstants.TCP_CHAT_MSG:
                    handleIncomingChat(first, remoteIp, out);
                    break;
                case ProtocolConstants.TCP_FILE_META:
                    handleIncomingFile(first, remoteIp, in, out);
                    break;
                case ProtocolConstants.TCP_PROBE_PING:
                    handleIncomingProbeLoop(first, in, out);
                    break;
                default:
                    log("[TCP] Loại khung không xác định 0x" + String.format("%02X", first.msgType)
                            + " từ " + remoteIp + ":" + remotePort);
                    break;
            }
        } catch (InvalidMagicException ime) {
            log("[TCP DROP - SAI ĐỊNH DANH] Ngắt kết nối từ " + remoteIp + ":" + remotePort
                    + " -> " + ime.getMessage());
        } catch (IOException ex) {
            if (running) {
                log("[TCP KẾT NỐI ĐÓNG] " + remoteIp + ":" + remotePort + " -> " + ex.getMessage());
            }
        }
    }

    private void handleIncomingChat(TcpFrameCodec.TcpFrame frame, String remoteIp,
                                    DataOutputStream out) throws IOException {
        TcpFrameCodec.ChatPayload chat = TcpFrameCodec.decodeChat(frame.payload);
        TcpFrameCodec.writeFrame(out, ProtocolConstants.TCP_CHAT_ACK, frame.seqNum,
                System.currentTimeMillis(), new byte[0]);
        if (listener != null) {
            listener.onChatReceived(remoteIp, chat.senderName, chat.message);
        }
        log("[TCP CHAT NHẬN] Từ " + chat.senderName + " (" + remoteIp + "): " + chat.message);
    }

    private void handleIncomingFile(TcpFrameCodec.TcpFrame metaFrame, String remoteIp,
                                    DataInputStream in, DataOutputStream out)
            throws IOException, InvalidMagicException {
        TcpFrameCodec.FileMetaPayload meta = TcpFrameCodec.decodeFileMeta(metaFrame.payload);
        File dir = new File("received_files");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        String safeName = new File(meta.fileName).getName();
        File destFile = resolveUniqueFile(dir, safeName);

        log("[TCP FILE NHẬN] Đang nhận tệp '" + safeName + "' (" + meta.fileSize
                + " bytes) từ " + meta.senderName + " (" + remoteIp + ")...");

        MessageDigest sha256Digest = ChecksumUtil.newSha256Digest();
        MessageDigest md5Digest = ChecksumUtil.newMd5Digest();
        long received = 0;
        long startNanos = System.nanoTime();
        long lastUiUpdate = 0;

        try (FileOutputStream fos = new FileOutputStream(destFile)) {
            while (true) {
                TcpFrameCodec.TcpFrame frame = TcpFrameCodec.readFrame(in);
                if (frame == null) {
                    throw new IOException("Người gửi đã ngắt kết nối hoặc hủy truyền tệp.");
                }
                if (frame.msgType == ProtocolConstants.TCP_FILE_CHUNK) {
                    fos.write(frame.payload);
                    sha256Digest.update(frame.payload);
                    md5Digest.update(frame.payload);
                    received += frame.payload.length;

                    long now = System.currentTimeMillis();
                    if (now - lastUiUpdate >= 100 || received >= meta.fileSize) {
                        lastUiUpdate = now;
                        double elapsedSec = Math.max(0.001, (System.nanoTime() - startNanos) / 1e9);
                        double speedKBps = (received / 1024.0) / elapsedSec;
                        double etaSec = (speedKBps > 0.01)
                                ? ((meta.fileSize - received) / 1024.0) / speedKBps
                                : 0.0;
                        if (listener != null) {
                            listener.onFileProgress("NHẬN", safeName, received, meta.fileSize,
                                    speedKBps, etaSec, "SHA-256 gốc: " + meta.sha256Hex);
                        }
                    }
                } else if (frame.msgType == ProtocolConstants.TCP_FILE_END) {
                    break;
                } else {
                    throw new IOException("Khung tin không hợp lệ khi đang nhận tệp: 0x"
                            + String.format("%02X", frame.msgType));
                }
            }
        } catch (IOException ex) {
            if (destFile.exists()) {
                destFile.delete();
            }
            throw ex;
        }

        String computedSha256 = ChecksumUtil.toHex(sha256Digest.digest());
        String computedMd5 = ChecksumUtil.toHex(md5Digest.digest());
        boolean valid = computedSha256.equalsIgnoreCase(meta.sha256Hex)
                && (meta.md5Hex.isEmpty() || computedMd5.equalsIgnoreCase(meta.md5Hex));

        byte[] verifyPayload = TcpFrameCodec.encodeFileVerify(valid, computedSha256, computedMd5);
        TcpFrameCodec.writeFrame(out, ProtocolConstants.TCP_FILE_VERIFY, seqCounter.getAndIncrement(),
                System.currentTimeMillis(), verifyPayload);

        String detail = valid
                ? "Khớp hoàn toàn SHA-256 & MD5! Đã lưu tại: " + destFile.getAbsolutePath()
                : "CẢNH BÁO: Sai lệch Checksum! Gốc=" + meta.sha256Hex + ", Nhận=" + computedSha256;
        log("[TCP FILE HOÀN TẤT] " + safeName + " -> " + detail);
        if (listener != null) {
            listener.onFileCompleted("NHẬN", safeName, destFile, valid, computedSha256, computedMd5, detail);
        }
    }

    private void handleIncomingProbeLoop(TcpFrameCodec.TcpFrame first,
                                         DataInputStream in, DataOutputStream out)
            throws IOException, InvalidMagicException {
        TcpFrameCodec.TcpFrame current = first;
        while (current != null && current.msgType == ProtocolConstants.TCP_PROBE_PING) {
            TcpFrameCodec.writeFrame(out, ProtocolConstants.TCP_PROBE_PONG,
                    current.seqNum, current.timestamp, current.payload);
            current = TcpFrameCodec.readFrame(in);
        }
    }

    /**
     * Gửi tin nhắn chat 1-1 qua TCP và trả về RTT (ms).
     */
    public double sendChatMessage(String targetIp, int targetTcpPort,
                                  String senderName, String message) throws IOException, InvalidMagicException {
        long t0 = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(targetIp, targetTcpPort), 5000);
            socket.setSoTimeout(5000);
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));

            byte[] payload = TcpFrameCodec.encodeChat(senderName, message);
            TcpFrameCodec.writeFrame(out, ProtocolConstants.TCP_CHAT_MSG,
                    seqCounter.getAndIncrement(), System.currentTimeMillis(), payload);

            TcpFrameCodec.TcpFrame ack = TcpFrameCodec.readFrame(in);
            if (ack == null || ack.msgType != ProtocolConstants.TCP_CHAT_ACK) {
                throw new IOException("Không nhận được phản hồi CHAT_ACK hợp lệ.");
            }
            return (System.nanoTime() - t0) / 1_000_000.0;
        }
    }

    /**
     * Gửi tệp qua TCP kèm thanh tiến trình, tốc độ, ETA, nút hủy truyền và kiểm tra SHA-256 / MD5.
     */
    public void sendFile(String targetIp, int targetTcpPort, String senderName,
                         File file, AtomicBoolean cancelFlag) throws IOException, InvalidMagicException {
        long totalSize = file.length();
        log("[TCP FILE GỬI] Đang tính SHA-256 & MD5 cho tệp '" + file.getName() + "'...");
        String sha256 = ChecksumUtil.computeSha256(file);
        String md5 = ChecksumUtil.computeMd5(file);
        String checksumText = "SHA-256: " + sha256 + " | MD5: " + md5;

        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(targetIp, targetTcpPort), 8000);
            socket.setSoTimeout(30_000);
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));

            TcpFrameCodec.FileMetaPayload meta = new TcpFrameCodec.FileMetaPayload(
                    senderName, file.getName(), totalSize, sha256, md5, ProtocolConstants.FILE_CHUNK_SIZE);
            TcpFrameCodec.writeFrame(out, ProtocolConstants.TCP_FILE_META,
                    seqCounter.getAndIncrement(), System.currentTimeMillis(),
                    TcpFrameCodec.encodeFileMeta(meta));

            byte[] buf = new byte[ProtocolConstants.FILE_CHUNK_SIZE];
            long sent = 0;
            int chunkSeq = 1;
            long startNanos = System.nanoTime();
            long lastUiUpdate = 0;

            try (FileInputStream fis = new FileInputStream(file)) {
                int read;
                while ((read = fis.read(buf)) != -1) {
                    if (cancelFlag != null && cancelFlag.get()) {
                        log("[TCP FILE HỦY] Người dùng đã hủy gửi tệp '" + file.getName() + "'.");
                        throw new IOException("Đã hủy truyền tệp theo yêu cầu người dùng.");
                    }
                    byte[] chunk = (read == buf.length) ? buf : java.util.Arrays.copyOf(buf, read);
                    TcpFrameCodec.writeFrame(out, ProtocolConstants.TCP_FILE_CHUNK,
                            chunkSeq++, System.currentTimeMillis(), chunk);
                    sent += read;

                    long now = System.currentTimeMillis();
                    if (now - lastUiUpdate >= 100 || sent >= totalSize) {
                        lastUiUpdate = now;
                        double elapsedSec = Math.max(0.001, (System.nanoTime() - startNanos) / 1e9);
                        double speedKBps = (sent / 1024.0) / elapsedSec;
                        double etaSec = (speedKBps > 0.01)
                                ? ((totalSize - sent) / 1024.0) / speedKBps
                                : 0.0;
                        if (listener != null) {
                            listener.onFileProgress("GỬI", file.getName(), sent, totalSize,
                                    speedKBps, etaSec, checksumText);
                        }
                    }
                }
            }

            TcpFrameCodec.writeFrame(out, ProtocolConstants.TCP_FILE_END,
                    chunkSeq, System.currentTimeMillis(), new byte[0]);

            TcpFrameCodec.TcpFrame verifyFrame = TcpFrameCodec.readFrame(in);
            if (verifyFrame == null || verifyFrame.msgType != ProtocolConstants.TCP_FILE_VERIFY) {
                throw new IOException("Không nhận được xác nhận Checksum từ máy nhận.");
            }
            TcpFrameCodec.FileVerifyPayload verify = TcpFrameCodec.decodeFileVerify(verifyFrame.payload);
            String detail = verify.valid
                    ? "Máy nhận xác nhận Checksum KHỚP (SHA-256 & MD5 hợp lệ)!"
                    : "CẢNH BÁO: Máy nhận báo sai Checksum! (" + verify.computedSha256 + ")";
            log("[TCP FILE KẾT QUẢ] " + file.getName() + " -> " + detail);
            if (listener != null) {
                listener.onFileCompleted("GỬI", file.getName(), file, verify.valid,
                        sha256, md5, detail);
            }
        }
    }

    /**
     * Chạy đo đạc hiệu năng TCP (Probe Ping/Pong) dưới Clumsy 10% để so sánh với UDP.
     */
    public void runTcpBenchmark(String targetIp, int targetTcpPort, int packetCount,
                                int payloadBytes, String condition,
                                Consumer<MeasurementRecord> onRecord, Runnable onDone) {
        new Thread(() -> {
            SimpleDateFormat sdf = new SimpleDateFormat("HH:mm:ss.SSS");
            int safePayloadSize = Math.max(16, Math.min(payloadBytes, 65536));
            byte[] payload = new byte[safePayloadSize];
            for (int i = 0; i < safePayloadSize; i++) {
                payload[i] = (byte) ((i * 17 + 5) & 0xFF);
            }
            String expectedHash = ChecksumUtil.computeSha256(payload);

            log("[ĐO ĐẠC TCP] Bắt đầu gửi " + packetCount + " khung TCP (" + safePayloadSize
                    + " B) tới " + targetIp + ":" + targetTcpPort + " [" + condition + "]");
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(targetIp, targetTcpPort), 10_000);
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(15_000);
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));

                for (int i = 1; i <= packetCount; i++) {
                    String ts = sdf.format(new Date());
                    long t0 = System.nanoTime();
                    try {
                        TcpFrameCodec.writeFrame(out, ProtocolConstants.TCP_PROBE_PING,
                                i, System.currentTimeMillis(), payload);
                        TcpFrameCodec.TcpFrame pong = TcpFrameCodec.readFrame(in);
                        long t1 = System.nanoTime();
                        if (pong == null || pong.msgType != ProtocolConstants.TCP_PROBE_PONG) {
                            onRecord.accept(new MeasurementRecord(
                                    ts, "TCP", i, safePayloadSize, 1, -1.0,
                                    0.0, "Lost", condition));
                            break;
                        }
                        double rttMs = (t1 - t0) / 1_000_000.0;
                        boolean ok = expectedHash.equals(ChecksumUtil.computeSha256(pong.payload));
                        double totalKB = ((TcpFrameCodec.HEADER_SIZE + safePayloadSize) * 2.0) / 1024.0;
                        double throughputKBps = (rttMs > 0.001) ? (totalKB / (rttMs / 1000.0)) : 0.0;
                        onRecord.accept(new MeasurementRecord(
                                ts, "TCP", i, safePayloadSize, 0, rttMs,
                                throughputKBps, ok ? "Valid" : "Invalid", condition));
                    } catch (Exception ex) {
                        onRecord.accept(new MeasurementRecord(
                                ts, "TCP", i, safePayloadSize, 1, -1.0,
                                0.0, "Lost", condition));
                        log("[ĐO ĐẠC TCP LỖI GÓI #" + i + "] " + ex.getMessage());
                        break;
                    }
                    Thread.sleep(25);
                }
            } catch (Exception ex) {
                log("[ĐO ĐẠC TCP LỖI KẾT NỐI] " + ex.getMessage());
            } finally {
                log("[ĐO ĐẠC TCP] Hoàn tất phiên đo TCP.");
                if (onDone != null) {
                    onDone.run();
                }
            }
        }, "TCP-Benchmark-Thread").start();
    }

    /**
     * Gửi 1 gói TCP có định danh sai ("G999") để kiểm chứng yêu cầu loại bỏ và ghi log.
     */
    public void sendInvalidMagicTest(String targetIp, int targetTcpPort) {
        new Thread(() -> {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(targetIp, targetTcpPort), 4000);
                socket.getOutputStream().write("G999_TEST_INVALID_MAGIC_TCP".getBytes(StandardCharsets.UTF_8));
                socket.getOutputStream().flush();
                log("[TEST MAGIC] Đã gửi khung TCP sai định danh 'G999' tới " + targetIp + ":" + targetTcpPort);
            } catch (IOException ex) {
                log("[TEST MAGIC LỖI] TCP: " + ex.getMessage());
            }
        }, "TCP-InvalidMagic-Test").start();
    }

    private File resolveUniqueFile(File dir, String fileName) {
        File candidate = new File(dir, fileName);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = fileName.lastIndexOf('.');
        String base = (dot > 0) ? fileName.substring(0, dot) : fileName;
        String ext = (dot > 0) ? fileName.substring(dot) : "";
        int idx = 1;
        while (candidate.exists()) {
            candidate = new File(dir, base + "_" + idx + ext);
            idx++;
        }
        return candidate;
    }

    private void log(String msg) {
        if (listener != null) {
            listener.onLog(msg);
        }
    }
}
