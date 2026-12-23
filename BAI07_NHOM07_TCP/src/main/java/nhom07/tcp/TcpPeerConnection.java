package nhom07.tcp;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Quan ly mot ket noi TCP song cong (full-duplex) 1-1 giua hai thanh vien:
 * - Gui/nhan tin nhan Chat 1-1 (UTF-8)
 * - Gui/nhan tep tin nhi phan theo khoi 16 KB kem tien trinh & kiem tra SHA-256
 * - Ho tro goi PROBE_REQ/PROBE_RES de do RTT TCP
 *
 * Sinh vien phu trach: Nguyen Phan Viet Hoang
 * MSSV               : 2380600732
 * Lop                : 23DTHE4
 */
public class TcpPeerConnection implements Runnable {

    private final Socket socket;
    private final TcpChatService service;
    private final DataInputStream dis;
    private final DataOutputStream dos;
    private final Object sendLock = new Object();

    private final String peerId;
    private volatile String peerName;
    private volatile int peerListenPort;
    private volatile boolean running = true;
    private final AtomicBoolean peerSessionEstablished = new AtomicBoolean(false);

    // Theo doi cac phien nhan tep dang dien ra
    private final Map<String, IncomingFileState> incomingFiles = new ConcurrentHashMap<>();
    // Theo doi cac phien gui tep dang cho FILE_ACK
    private final Map<String, OutgoingFileState> outgoingFiles = new ConcurrentHashMap<>();

    private static final class IncomingFileState {
        final String transferId;
        final String fileName;
        final long totalSize;
        final String expectedSha256;
        final File targetFile;
        final BufferedOutputStream fos;
        final MessageDigest digest;
        final long startTimeMs;
        long receivedBytes = 0;
        int lastReportedPercent = -1;

        IncomingFileState(String transferId, String fileName, long totalSize,
                          String expectedSha256, File targetFile) throws IOException {
            this.transferId = transferId;
            this.fileName = fileName;
            this.totalSize = totalSize;
            this.expectedSha256 = expectedSha256;
            this.targetFile = targetFile;
            this.fos = new BufferedOutputStream(new FileOutputStream(targetFile));
            this.digest = ChecksumUtil.newSha256Digest();
            this.startTimeMs = System.currentTimeMillis();
        }
    }

    private static final class OutgoingFileState {
        final String fileName;
        final String sha256Hex;
        final long startTimeMs;

        OutgoingFileState(String fileName, String sha256Hex, long startTimeMs) {
            this.fileName = fileName;
            this.sha256Hex = sha256Hex;
            this.startTimeMs = startTimeMs;
        }
    }

    public TcpPeerConnection(Socket socket, TcpChatService service) throws IOException {
        this.socket = socket;
        this.service = service;
        this.socket.setTcpNoDelay(true);
        this.dis = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        this.dos = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        this.peerId = socket.getInetAddress().getHostAddress() + ":" + socket.getPort();
        this.peerName = peerId;
        this.peerListenPort = socket.getPort();
    }

    public String getPeerId() {
        return peerId;
    }

    public String getPeerName() {
        return peerName;
    }

    public String getRemoteIp() {
        return socket.getInetAddress().getHostAddress();
    }

    public int getRemotePort() {
        return socket.getPort();
    }

    public int getPeerListenPort() {
        return peerListenPort;
    }

    public boolean isConnected() {
        return running && !socket.isClosed();
    }

    public boolean isPeerSessionEstablished() {
        return peerSessionEstablished.get();
    }

    boolean markPeerSessionEstablished() {
        return peerSessionEstablished.compareAndSet(false, true);
    }

    public void sendHello(String localName, int localListenPort) throws IOException {
        byte[] payload = TcpProtocol.buildHelloPayload(localName, localListenPort);
        sendFrame(TcpProtocol.TYPE_HELLO, payload);
    }

    public void sendChatMessage(String localName, String message) throws IOException {
        long now = System.currentTimeMillis();
        byte[] payload = TcpProtocol.buildChatPayload(localName, now, message);
        sendFrame(TcpProtocol.TYPE_CHAT, payload);
    }

    /**
     * Gui tep tin qua TCP theo tung khoi 16 KB, tinh SHA-256 va bao tien trinh qua listener.
     */
    public String sendFile(String localName, File file) throws IOException {
        if (file == null || !file.exists() || !file.isFile()) {
            throw new IOException("Tep khong ton tai: " + file);
        }

        String transferId = UUID.randomUUID().toString().substring(0, 8);
        String fileName = file.getName();
        long totalSize = file.length();
        long startTime = System.currentTimeMillis();

        service.emitLog("[TCP-FILE] Dang tinh SHA-256 cho tep: " + fileName + " (" + totalSize + " bytes)...");
        String sha256Hex = ChecksumUtil.computeSha256(file);
        outgoingFiles.put(transferId, new OutgoingFileState(fileName, sha256Hex, startTime));

        try {
            // 1. Gui FILE_META
            byte[] metaPayload = TcpProtocol.buildFileMetaPayload(transferId, localName, fileName, totalSize, sha256Hex);
            sendFrame(TcpProtocol.TYPE_FILE_META, metaPayload);

            // 2. Gui lan luot tung khoi FILE_CHUNK
            byte[] buf = new byte[TcpProtocol.FILE_CHUNK_SIZE];
            long sentBytes = 0;
            int chunkIndex = 0;
            int lastPercent = -1;

            if (totalSize == 0) {
                service.notifyFileProgress(transferId, fileName, "SEND", 0, 0, 100);
            } else {
                try (BufferedInputStream fis = new BufferedInputStream(new FileInputStream(file))) {
                    int n;
                    while ((n = fis.read(buf)) != -1) {
                        chunkIndex++;
                        byte[] chunkPayload = TcpProtocol.buildFileChunkPayload(transferId, chunkIndex, buf, n);
                        sendFrame(TcpProtocol.TYPE_FILE_CHUNK, chunkPayload);

                        sentBytes += n;
                        int percent = (int) ((sentBytes * 100L) / totalSize);
                        if (percent != lastPercent || sentBytes == totalSize) {
                            lastPercent = percent;
                            service.notifyFileProgress(transferId, fileName, "SEND", sentBytes, totalSize, percent);
                        }
                    }
                }
            }
        } catch (IOException e) {
            outgoingFiles.remove(transferId);
            throw e;
        }

        service.emitLog("[TCP-FILE] Da gui xong du lieu tep '" + fileName + "', dang cho FILE_ACK xac nhan SHA-256...");
        return transferId;
    }

    private void sendFrame(byte type, byte[] payload) throws IOException {
        synchronized (sendLock) {
            TcpProtocol.writeFrame(dos, type, payload);
        }
    }

    @Override
    public void run() {
        String disconnectReason = "Ket noi da dong";
        try {
            while (running && !socket.isClosed()) {
                TcpProtocol.TcpFrame frame = TcpProtocol.readFrame(dis);
                handleFrame(frame);
            }
        } catch (TcpProtocol.InvalidMagicException e) {
            disconnectReason = e.getMessage();
            service.handleInvalidPacket(peerId, e.getReceivedMagic(), e.getMessage());
        } catch (EOFException e) {
            if (running) {
                disconnectReason = "Doi phuong da dong ket noi";
            }
        } catch (IOException e) {
            if (running) {
                String errMsg = e.getMessage();
                disconnectReason = "Mat ket noi" + (errMsg != null ? ": " + errMsg : "");
            }
        } finally {
            closeQuietly();
            service.onConnectionClosed(this, disconnectReason);
        }
    }

    private void handleFrame(TcpProtocol.TcpFrame frame) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(frame.payload))) {
            switch (frame.type) {
                case TcpProtocol.TYPE_HELLO:
                    this.peerName = in.readUTF();
                    this.peerListenPort = in.readInt();
                    service.notifyPeerConnected(this);
                    break;

                case TcpProtocol.TYPE_CHAT:
                    String sender = in.readUTF();
                    long ts = in.readLong();
                    String msg = in.readUTF();
                    if (this.peerName.equals(this.peerId) && !sender.isEmpty()) {
                        this.peerName = sender;
                    }
                    service.notifyPeerConnected(this);
                    service.notifyChatMessage(peerId, sender, msg, ts);
                    break;

                case TcpProtocol.TYPE_FILE_META:
                    service.notifyPeerConnected(this);
                    handleFileMeta(in);
                    break;

                case TcpProtocol.TYPE_FILE_CHUNK:
                    handleFileChunk(in);
                    break;

                case TcpProtocol.TYPE_FILE_ACK:
                    handleFileAck(in);
                    break;

                case TcpProtocol.TYPE_PROBE_REQ:
                    int seq = in.readInt();
                    long sentNano = in.readLong();
                    byte[] res = TcpProtocol.buildProbeResPayload(seq, sentNano, service.getLocalName());
                    sendFrame(TcpProtocol.TYPE_PROBE_RES, res);
                    break;

                case TcpProtocol.TYPE_PROBE_RES:
                    // Truong hop nhan PROBE_RES tren ket noi chat thuong
                    int rSeq = in.readInt();
                    long rSentNano = in.readLong();
                    double rttMs = (System.nanoTime() - rSentNano) / 1_000_000.0;
                    service.emitLog(String.format("[TCP-PROBE] Phan hoi tu %s | seq=%d | RTT=%.3f ms", peerName, rSeq, rttMs));
                    break;

                default:
                    service.emitLog("[TCP-WARN] Khong ro loai goi tin: 0x" + String.format("%02X", frame.type));
            }
        }
    }

    private void handleFileMeta(DataInputStream in) throws IOException {
        String transferId = in.readUTF();
        String senderName = in.readUTF();
        String rawFileName = in.readUTF();
        long fileSize = in.readLong();
        String expectedSha256 = in.readUTF();

        if (fileSize < 0) {
            throw new IOException("Kich thuoc tep khong hop le: " + fileSize);
        }

        String safeFileName = new File(rawFileName).getName();
        File saveDir = service.getDownloadDir();
        if (!saveDir.exists()) {
            saveDir.mkdirs();
        }
        File targetFile = resolveUniqueFile(saveDir, safeFileName);

        IncomingFileState oldState = incomingFiles.remove(transferId);
        if (oldState != null) {
            try {
                oldState.fos.close();
            } catch (IOException ignored) {
            }
        }

        IncomingFileState state = new IncomingFileState(transferId, safeFileName, fileSize, expectedSha256, targetFile);
        incomingFiles.put(transferId, state);
        service.emitLog("[TCP-FILE] Bat dau nhan tep '" + safeFileName + "' (" + fileSize
            + " bytes) tu " + senderName + " | SHA-256 goc: " + expectedSha256);

        if (fileSize == 0) {
            finishIncomingFile(state);
        }
    }

    private void handleFileChunk(DataInputStream in) throws IOException {
        String transferId = in.readUTF();
        int chunkIndex = in.readInt();
        int len = in.readInt();
        if (len < 0 || len > TcpProtocol.MAX_PAYLOAD_SIZE) {
            throw new IOException("Kich thuoc chunk khong hop le: " + len);
        }
        byte[] data = new byte[len];
        in.readFully(data);

        IncomingFileState state = incomingFiles.get(transferId);
        if (state == null) {
            service.emitLog("[TCP-WARN] Nhan chunk #" + chunkIndex + " cho phien khong ton tai: " + transferId);
            return;
        }

        state.fos.write(data, 0, len);
        state.digest.update(data, 0, len);
        state.receivedBytes += len;

        int percent = (state.totalSize == 0) ? 100 : (int) ((state.receivedBytes * 100L) / state.totalSize);
        if (percent != state.lastReportedPercent || state.receivedBytes >= state.totalSize) {
            state.lastReportedPercent = percent;
            service.notifyFileProgress(transferId, state.fileName, "RECEIVE",
                state.receivedBytes, state.totalSize, percent);
        }

        if (state.receivedBytes >= state.totalSize) {
            finishIncomingFile(state);
        }
    }

    private void finishIncomingFile(IncomingFileState state) throws IOException {
        incomingFiles.remove(state.transferId);
        state.fos.flush();
        state.fos.close();

        String computedSha256 = ChecksumUtil.bytesToHex(state.digest.digest());
        boolean matched = computedSha256.equalsIgnoreCase(state.expectedSha256);
        long elapsedMs = System.currentTimeMillis() - state.startTimeMs;
        String note = matched
            ? "SHA-256 KHOP - Tep nguyen ven (" + state.receivedBytes + " bytes)"
            : "SHA-256 KHONG KHOP - Tep bi loi! Mong doi: " + state.expectedSha256;

        // Gui FILE_ACK ve cho ben gui
        byte[] ackPayload = TcpProtocol.buildFileAckPayload(state.transferId, matched, computedSha256, note);
        sendFrame(TcpProtocol.TYPE_FILE_ACK, ackPayload);

        service.notifyFileCompleted(
            state.transferId, state.fileName, "RECEIVE",
            matched, computedSha256, state.targetFile, elapsedMs, note
        );
    }

    private void handleFileAck(DataInputStream in) {
        try {
            String transferId = in.readUTF();
            boolean matched = in.readBoolean();
            String remoteSha256 = in.readUTF();
            String note = in.readUTF();

            OutgoingFileState outState = outgoingFiles.remove(transferId);
            String fileName = (outState != null) ? outState.fileName : transferId;
            long elapsedMs = (outState != null) ? (System.currentTimeMillis() - outState.startTimeMs) : 0;

            service.notifyFileCompleted(
                transferId, fileName, "SEND",
                matched, remoteSha256, null, elapsedMs, note
            );
        } catch (IOException e) {
            service.emitLog("[TCP-ERR] Loi doc FILE_ACK: " + e.getMessage());
        }
    }

    private File resolveUniqueFile(File dir, String fileName) {
        File candidate = new File(dir, fileName);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = fileName.lastIndexOf('.');
        String base = (dot > 0) ? fileName.substring(0, dot) : fileName;
        String ext = (dot > 0) ? fileName.substring(dot) : "";
        int index = 1;
        while (candidate.exists()) {
            candidate = new File(dir, base + "_" + index + ext);
            index++;
        }
        return candidate;
    }

    public void closeQuietly() {
        running = false;
        for (IncomingFileState state : incomingFiles.values()) {
            try {
                state.fos.close();
            } catch (IOException ignored) {
            }
        }
        incomingFiles.clear();
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }
}
