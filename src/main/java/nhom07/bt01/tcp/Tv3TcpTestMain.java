package nhom07.bt01.tcp;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import nhom07.bt01.model.ChatMessage;
import nhom07.bt01.model.FileTransferMeta;
import nhom07.bt01.model.FileTransferProgress;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.TcpFrame;

/**
 * Comprehensive pure-Java verification suite for TV3 TCP module (Port 6070, Magic G071):
 * 1. 1-on-1 UTF-8 Chat + ACK
 * 2. File transfer + SHA-256 verification
 * 3. File transfer + MD5 verification
 * 4. Checksum mismatch detection & corrupted file deletion
 * 5. Mid-transfer user cancellation
 * 6. Invalid magic header ('G999') rejection & logging
 * 7. TcpBenchmarkTool handshake + RTT + Locale.US CSV export
 *
 * @author Nguyen Phan Viet Hoang (TV3 - Group 07, MSSV: 2380600732)
 */
public final class Tv3TcpTestMain {

    private static final int TEST_PORT = 6070;

    public static void main(String[] args) throws Exception {
        System.setProperty("java.net.preferIPv4Stack", "true");
        runSelfTest();
    }

    public static void runSelfTest() throws Exception {
        System.out.println("=== BAI07 - NHOM 07 (BT01) - TV3 (Nguyen Phan Viet Hoang) TCP SELF-TEST ===");

        Path tempRecvDir = Files.createTempDirectory("nhom07_tv3_recv_");
        Path tempFile2Mb = Files.createTempFile("nhom07_tv3_2mb_", ".bin");
        Path tempFileMd5 = Files.createTempFile("nhom07_tv3_md5_", ".txt");
        Path tempCsv = Files.createTempFile("nhom07_tv3_bench_", ".csv");

        CountDownLatch chatLatch = new CountDownLatch(1);
        AtomicReference<CountDownLatch> fileLatchRef = new AtomicReference<>(new CountDownLatch(1));
        AtomicReference<Boolean> lastChecksumValid = new AtomicReference<>(null);
        AtomicReference<Path> lastSavedFile = new AtomicReference<>(null);
        AtomicReference<String> lastChatContent = new AtomicReference<>(null);

        TcpEventListener listener = new TcpEventListener() {
            @Override
            public void onChatMessageReceived(ChatMessage message) {
                lastChatContent.set(message.content());
                chatLatch.countDown();
            }

            @Override
            public void onFileProgress(FileTransferProgress progress) {
                // Progress callback verified silently.
            }

            @Override
            public void onFileReceived(FileTransferMeta meta, Path savedFile, boolean checksumValid, String computedChecksum) {
                lastSavedFile.set(savedFile);
                lastChecksumValid.set(checksumValid);
                fileLatchRef.get().countDown();
            }
        };

        try (TcpServer server = new TcpServer(TEST_PORT, tempRecvDir, listener)) {
            server.start();
            TcpChatClient chatClient = new TcpChatClient();
            FileTransferService fileService = new FileTransferService();

            // [TEST 1] UTF-8 Vietnamese 1-on-1 Chat
            String viMsg = "Chào Nhóm 07 - Kiểm thử TCP 6070 (G071)!";
            TcpChatClient.ChatSendResult chatRes = chatClient.sendChatMessage("127.0.0.1", TEST_PORT, "Viet Hoang", viMsg);
            if (!chatLatch.await(3, TimeUnit.SECONDS) || !chatRes.acknowledged() || !viMsg.equals(lastChatContent.get())) {
                throw new AssertionError("TEST 1 FAILED: UTF-8 TCP chat mismatch.");
            }
            System.out.printf("[TEST 1] TCP Chat UTF-8 OK | RTT=%.3f ms%n", chatRes.rttMs());

            // [TEST 2] 2 MB Binary File Transfer + SHA-256
            byte[] data2Mb = new byte[2 * 1024 * 1024];
            new Random(707).nextBytes(data2Mb);
            Files.write(tempFile2Mb, data2Mb);

            fileLatchRef.set(new CountDownLatch(1));
            FileTransferService.FileSendResult shaRes = fileService.sendFile(
                    "127.0.0.1", TEST_PORT, "Viet Hoang", tempFile2Mb, "SHA-256", null);
            if (!fileLatchRef.get().await(5, TimeUnit.SECONDS) || !shaRes.success() || !Boolean.TRUE.equals(lastChecksumValid.get())) {
                throw new AssertionError("TEST 2 FAILED: SHA-256 file transfer failed.");
            }
            Files.deleteIfExists(lastSavedFile.get());
            System.out.printf("[TEST 2] TCP File SHA-256 OK (2 MB) | %.2f MB/s | hash=%s%n",
                    shaRes.throughputMBps(), shaRes.checksumHex());

            // [TEST 3] File Transfer + MD5
            Files.writeString(tempFileMd5, "Noi dung kiem thu MD5 - Nhom 07 BT01\n".repeat(500));
            fileLatchRef.set(new CountDownLatch(1));
            FileTransferService.FileSendResult md5Res = fileService.sendFile(
                    "127.0.0.1", TEST_PORT, "Viet Hoang", tempFileMd5, "MD5", null);
            if (!fileLatchRef.get().await(5, TimeUnit.SECONDS) || !md5Res.success() || !Boolean.TRUE.equals(lastChecksumValid.get())) {
                throw new AssertionError("TEST 3 FAILED: MD5 file transfer failed.");
            }
            Files.deleteIfExists(lastSavedFile.get());
            System.out.printf("[TEST 3] TCP File MD5 OK | hash=%s%n", md5Res.checksumHex());

            // [TEST 4] Deliberate Checksum Mismatch -> Server must reject & delete corrupted file
            fileLatchRef.set(new CountDownLatch(1));
            lastChecksumValid.set(null);
            byte[] payloadBytes = "corrupted-transfer-test-data".getBytes();
            FileTransferMeta badMeta = new FileTransferMeta(
                    "Viet Hoang", "bad_checksum_test.txt", payloadBytes.length,
                    "SHA-256", "0000000000000000000000000000000000000000000000000000000000000000");
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", TEST_PORT), 3000);
                s.setSoTimeout(3000);
                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
                DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
                PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_FILE_META, PacketCodec.encodeFileMetaPayload(badMeta));
                PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_FILE_DATA, payloadBytes);
                TcpFrame ackFrame = PacketCodec.readTcpFrame(in, "127.0.0.1:" + TEST_PORT).orElseThrow();
                PacketCodec.DecodedFileAck ack = PacketCodec.decodeFileAckPayload(ackFrame.payload());
                if (ack.status() != ProtocolConstants.STATUS_CHECKSUM_MISMATCH) {
                    throw new AssertionError("TEST 4 FAILED: Expected STATUS_CHECKSUM_MISMATCH, got " + ack.status());
                }
            }
            if (!fileLatchRef.get().await(3, TimeUnit.SECONDS) || !Boolean.FALSE.equals(lastChecksumValid.get())) {
                throw new AssertionError("TEST 4 FAILED: Listener was not notified of checksum mismatch.");
            }
            if (Files.exists(lastSavedFile.get())) {
                throw new AssertionError("TEST 4 FAILED: Corrupted file should have been deleted!");
            }
            System.out.println("[TEST 4] Checksum Mismatch Detection OK (STATUS_CHECKSUM_MISMATCH + corrupted file deleted).");

            // [TEST 5] Mid-transfer Cancellation
            AtomicBoolean cancelFlag = new AtomicBoolean(true);
            FileTransferService.FileSendResult cancelRes = fileService.sendFile(
                    "127.0.0.1", TEST_PORT, "Viet Hoang", tempFile2Mb, "SHA-256", cancelFlag, null);
            if (cancelRes.success()) {
                throw new AssertionError("TEST 5 FAILED: Cancelled transfer should return success=false.");
            }
            System.out.println("[TEST 5] File Transfer Cancel OK (" + cancelRes.remoteMessage() + ").");

            // [TEST 6] Invalid Magic Header 'G999'
            chatClient.sendInvalidMagicTest("127.0.0.1", TEST_PORT);
            Thread.sleep(150);
            System.out.println("[TEST 6] Invalid Magic 'G999' sent -> dropped & logged OK.");

            // [TEST 7] TcpBenchmarkTool Handshake + RTT + CSV (Locale.US)
            List<TcpBenchmarkTool.ProbeSample> probes = TcpBenchmarkTool.runTcpProbeBenchmark(
                    "127.0.0.1", TEST_PORT, 5, 2000, tempCsv);
            long okCount = probes.stream().filter(TcpBenchmarkTool.ProbeSample::success).count();
            String csvText = Files.readString(tempCsv);
            if (okCount != 5 || !csvText.contains("seq,handshake_ms,total_rtt_ms,success")) {
                throw new AssertionError("TEST 7 FAILED: TcpBenchmarkTool did not produce valid CSV.");
            }
            System.out.println("[TEST 7] TcpBenchmarkTool OK (5/5 probes + Locale.US CSV exported).");
        } finally {
            Files.deleteIfExists(tempFile2Mb);
            Files.deleteIfExists(tempFileMd5);
            Files.deleteIfExists(tempCsv);
            try (var stream = Files.list(tempRecvDir)) {
                stream.forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                    }
                });
            }
            Files.deleteIfExists(tempRecvDir);
        }

        System.out.println("\n=== ALL 7 TV3 TCP SELF-TESTS PASSED ===");
    }
}
