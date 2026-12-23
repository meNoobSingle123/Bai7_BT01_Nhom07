package nhom07.bt01.tcp;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import nhom07.bt01.model.FileTransferMeta;
import nhom07.bt01.model.FileTransferProgress;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.TcpFrame;

/**
 * Handles reliable TCP file sending and receiving with progress reporting and
 * SHA-256 / MD5 checksum verification (BT01 Advanced Requirement).
 * Uses safe basename sanitization so transfers between macOS and Windows never fail on path separators.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public class FileTransferService {

    public record FileSendResult(
            boolean success,
            String fileName,
            long fileSize,
            String checksumAlgorithm,
            String checksumHex,
            String remoteMessage,
            double durationSeconds,
            double throughputMBps
    ) {
    }

    /**
     * Sends a file over TCP port 6070 with progress updates and waits for checksum ACK.
     */
    public FileSendResult sendFile(
            String targetIp,
            int targetPort,
            String senderName,
            Path filePath,
            String checksumAlgorithm,
            Consumer<FileTransferProgress> progressCallback
    ) throws IOException {
        return sendFile(targetIp, targetPort, senderName, filePath, checksumAlgorithm, null, progressCallback);
    }

    /**
     * Sends a file over TCP port 6070 with optional cancellation flag, progress updates, and checksum ACK.
     */
    public FileSendResult sendFile(
            String targetIp,
            int targetPort,
            String senderName,
            Path filePath,
            String checksumAlgorithm,
            AtomicBoolean cancelFlag,
            Consumer<FileTransferProgress> progressCallback
    ) throws IOException {
        if (filePath == null || !Files.isRegularFile(filePath)) {
            throw new IOException("File does not exist or is not a regular file: " + filePath);
        }

        String algo = (checksumAlgorithm == null || checksumAlgorithm.isBlank())
                ? ProtocolConstants.DEFAULT_CHECKSUM_ALGO
                : checksumAlgorithm;
        String safeFileName = sanitizeFileName(filePath.getFileName().toString());
        long fileSize = Files.size(filePath);

        notifyProgress(progressCallback, new FileTransferProgress(
                safeFileName, 0, fileSize, true, "Calculating " + algo + " checksum..."));
        String expectedChecksum = ChecksumUtil.computeFileChecksum(filePath, algo);

        FileTransferMeta meta = new FileTransferMeta(senderName, safeFileName, fileSize, algo, expectedChecksum);
        long startNanos = System.nanoTime();

        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(targetIp, targetPort), ProtocolConstants.TCP_CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(ProtocolConstants.TCP_READ_TIMEOUT_MS);

            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            String remoteEndpoint = targetIp + ":" + targetPort;

            // 1. Send FILE_META frame (with G071 header)
            byte[] metaPayload = PacketCodec.encodeFileMetaPayload(meta);
            PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_FILE_META, metaPayload);

            // 2. Stream FILE_DATA chunks
            long totalSent = 0;
            byte[] buffer = new byte[ProtocolConstants.FILE_CHUNK_SIZE];
            try (InputStream fileIn = Files.newInputStream(filePath)) {
                int bytesRead;
                while ((bytesRead = fileIn.read(buffer)) != -1) {
                    if (cancelFlag != null && cancelFlag.get()) {
                        long elapsedNanos = Math.max(1L, System.nanoTime() - startNanos);
                        double durationSec = elapsedNanos / 1_000_000_000.0;
                        double throughputMBps = (totalSent / (1024.0 * 1024.0)) / durationSec;
                        notifyProgress(progressCallback, new FileTransferProgress(
                                safeFileName, totalSent, fileSize, true, "Cancelled by user"));
                        return new FileSendResult(false, safeFileName, fileSize, algo, expectedChecksum,
                                "Cancelled by user", durationSec, throughputMBps);
                    }
                    byte[] chunk = (bytesRead == buffer.length) ? buffer : java.util.Arrays.copyOf(buffer, bytesRead);
                    PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_FILE_DATA, chunk);
                    totalSent += bytesRead;
                    notifyProgress(progressCallback, new FileTransferProgress(
                            safeFileName, totalSent, fileSize, true, "Sending..."));
                }
            }

            // 3. Wait for receiver's checksum verification ACK
            Optional<TcpFrame> ackOpt = PacketCodec.readTcpFrame(in, remoteEndpoint);
            long elapsedNanos = Math.max(1L, System.nanoTime() - startNanos);
            double durationSec = elapsedNanos / 1_000_000_000.0;
            double throughputMBps = (fileSize / (1024.0 * 1024.0)) / durationSec;

            if (ackOpt.isEmpty() || ackOpt.get().type() != ProtocolConstants.TCP_FILE_ACK) {
                notifyProgress(progressCallback, new FileTransferProgress(
                        safeFileName, totalSent, fileSize, true, "Failed: invalid ACK from receiver"));
                return new FileSendResult(false, safeFileName, fileSize, algo, expectedChecksum,
                        "Invalid or missing FILE_ACK", durationSec, throughputMBps);
            }

            PacketCodec.DecodedFileAck ack = PacketCodec.decodeFileAckPayload(ackOpt.get().payload());
            boolean ok = (ack.status() == ProtocolConstants.STATUS_OK);
            notifyProgress(progressCallback, new FileTransferProgress(
                    safeFileName, totalSent, fileSize, true,
                    ok ? "Completed (" + algo + " OK)" : "Failed: " + ack.info()));

            return new FileSendResult(ok, safeFileName, fileSize, algo, expectedChecksum,
                    ack.info(), durationSec, throughputMBps);
        }
    }

    /**
     * Receives file chunks on an open TCP connection after FILE_META has been parsed,
     * verifies the checksum, sends FILE_ACK, and notifies TcpEventListener.
     */
    void handleIncomingFile(
            FileTransferMeta meta,
            DataInputStream in,
            DataOutputStream out,
            String remoteEndpoint,
            Path receiveDirectory,
            TcpEventListener listener
    ) throws IOException {
        Files.createDirectories(receiveDirectory);
        String safeFileName = sanitizeFileName(meta.fileName());
        Path outputPath = resolveUniquePath(receiveDirectory, safeFileName);

        MessageDigest digest = ChecksumUtil.createDigest(meta.checksumAlgorithm());
        long totalReceived = 0;

        if (listener != null) {
            listener.onFileProgress(new FileTransferProgress(
                    safeFileName, 0, meta.fileSize(), false, "Receiving from " + meta.senderName() + "..."));
        }

        try (OutputStream fileOut = new BufferedOutputStream(Files.newOutputStream(outputPath))) {
            while (totalReceived < meta.fileSize()) {
                Optional<TcpFrame> frameOpt = PacketCodec.readTcpFrame(in, remoteEndpoint);
                if (frameOpt.isEmpty()) {
                    sendFileAck(out, ProtocolConstants.STATUS_ERROR, "Invalid G071 frame during file transfer");
                    Files.deleteIfExists(outputPath);
                    return;
                }
                TcpFrame frame = frameOpt.get();
                if (frame.type() != ProtocolConstants.TCP_FILE_DATA) {
                    sendFileAck(out, ProtocolConstants.STATUS_ERROR, "Unexpected frame type: " + frame.type());
                    Files.deleteIfExists(outputPath);
                    return;
                }

                byte[] chunk = frame.payload();
                fileOut.write(chunk);
                digest.update(chunk);
                totalReceived += chunk.length;

                if (listener != null) {
                    listener.onFileProgress(new FileTransferProgress(
                            safeFileName, totalReceived, meta.fileSize(), false, "Receiving..."));
                }
            }
            fileOut.flush();
        } catch (IOException e) {
            Files.deleteIfExists(outputPath);
            throw e;
        }

        String computedHex = ChecksumUtil.bytesToHex(digest.digest());
        boolean checksumValid = computedHex.equalsIgnoreCase(meta.checksumHex());

        if (checksumValid) {
            String msg = "Checksum " + meta.checksumAlgorithm() + " matched (" + computedHex + ")";
            sendFileAck(out, ProtocolConstants.STATUS_OK, msg);
            if (listener != null) {
                listener.onFileProgress(new FileTransferProgress(
                        safeFileName, totalReceived, meta.fileSize(), false, "Received (" + meta.checksumAlgorithm() + " OK)"));
                listener.onFileReceived(meta, outputPath, true, computedHex);
            }
        } else {
            Files.deleteIfExists(outputPath);
            String msg = "Checksum mismatch! expected=" + meta.checksumHex() + ", actual=" + computedHex;
            sendFileAck(out, ProtocolConstants.STATUS_CHECKSUM_MISMATCH, msg);
            if (listener != null) {
                listener.onFileProgress(new FileTransferProgress(
                        safeFileName, totalReceived, meta.fileSize(), false, "Checksum FAILED"));
                listener.onFileReceived(meta, outputPath, false, computedHex);
            }
        }
    }

    private void sendFileAck(DataOutputStream out, byte status, String info) throws IOException {
        byte[] ackPayload = PacketCodec.encodeFileAckPayload(status, info);
        PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_FILE_ACK, ackPayload);
    }

    private static void notifyProgress(Consumer<FileTransferProgress> cb, FileTransferProgress progress) {
        if (cb != null) {
            cb.accept(progress);
        }
    }

    /**
     * Strips both Unix '/' and Windows '\' separators to keep cross-OS transfers safe.
     */
    public static String sanitizeFileName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "unnamed_file.bin";
        }
        String normalized = rawName.replace('\\', '/');
        int lastSlash = normalized.lastIndexOf('/');
        String base = (lastSlash >= 0) ? normalized.substring(lastSlash + 1) : normalized;
        base = base.replaceAll("[\\r\\n\\t]", "_").trim();
        if (base.isEmpty() || ".".equals(base) || "..".equals(base)) {
            return "unnamed_file.bin";
        }
        return base;
    }

    private static Path resolveUniquePath(Path dir, String fileName) {
        Path candidate = dir.resolve(fileName);
        if (!Files.exists(candidate)) {
            return candidate;
        }
        int dotIdx = fileName.lastIndexOf('.');
        String stem = (dotIdx > 0) ? fileName.substring(0, dotIdx) : fileName;
        String ext = (dotIdx > 0) ? fileName.substring(dotIdx) : "";
        int counter = 1;
        while (Files.exists(candidate)) {
            candidate = dir.resolve(stem + "_" + counter + ext);
            counter++;
        }
        return candidate;
    }
}
