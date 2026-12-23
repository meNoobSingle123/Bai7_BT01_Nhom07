package nhom07.tcp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Bo kiem thu tu dong JUnit 5 cho Module TCP - Nhom 07 (Cong 6070, Magic G071).
 */
class TcpModuleTest {

    @TempDir
    Path tempDir;

    private TcpChatService serviceA;
    private TcpChatService serviceB;

    @AfterEach
    void tearDown() {
        if (serviceB != null) {
            serviceB.stop();
        }
        if (serviceA != null) {
            serviceA.stop();
        }
    }

    @Test
    void testBidirectionalChatUtf8() throws Exception {
        CountDownLatch connectedAtA = new CountDownLatch(1);
        CountDownLatch connectedAtB = new CountDownLatch(1);
        CountDownLatch msgAtA = new CountDownLatch(1);
        CountDownLatch msgAtB = new CountDownLatch(1);

        AtomicReference<String> receivedByA = new AtomicReference<>();
        AtomicReference<String> receivedByB = new AtomicReference<>();
        AtomicReference<String> peerIdAtA = new AtomicReference<>();

        serviceA = new TcpChatService("VietHoang_A", 0, tempDir.resolve("dl_a").toString(),
                tempDir.resolve("invalid_a.log").toString(), new EmptyListener() {
            @Override
            public void onPeerConnected(String peerId, String peerName, String remoteIp, int remotePort) {
                peerIdAtA.set(peerId);
                connectedAtA.countDown();
            }

            @Override
            public void onChatMessageReceived(String peerId, String senderName, String message, long timestampMs) {
                receivedByA.set(senderName + "|" + message);
                msgAtA.countDown();
            }
        });

        serviceB = new TcpChatService("ThanhVien_B", 0, tempDir.resolve("dl_b").toString(),
                tempDir.resolve("invalid_b.log").toString(), new EmptyListener() {
            @Override
            public void onPeerConnected(String peerId, String peerName, String remoteIp, int remotePort) {
                connectedAtB.countDown();
            }

            @Override
            public void onChatMessageReceived(String peerId, String senderName, String message, long timestampMs) {
                receivedByB.set(senderName + "|" + message);
                msgAtB.countDown();
            }
        });

        serviceA.start();
        serviceB.start();

        TcpPeerConnection connB = serviceB.connectToPeer("127.0.0.1", serviceA.getListenPort(), 5000);
        assertTrue(connectedAtA.await(5, TimeUnit.SECONDS));
        assertTrue(connectedAtB.await(5, TimeUnit.SECONDS));

        String msgFromB = "Xin chào Nhóm 07 - Nguyễn Phan Việt Hoàng (2380600732)";
        serviceB.sendChat(connB.getPeerId(), msgFromB);
        assertTrue(msgAtA.await(5, TimeUnit.SECONDS));
        assertEquals("ThanhVien_B|" + msgFromB, receivedByA.get());

        String msgFromA = "Đã nhận tin nhắn song công TCP G071!";
        serviceA.sendChat(peerIdAtA.get(), msgFromA);
        assertTrue(msgAtB.await(5, TimeUnit.SECONDS));
        assertEquals("VietHoang_A|" + msgFromA, receivedByB.get());
    }

    @Test
    void testMultiChunkFileTransferAndSha256Integrity() throws Exception {
        CountDownLatch recvDone = new CountDownLatch(1);
        CountDownLatch sendAckDone = new CountDownLatch(1);
        AtomicBoolean recvValid = new AtomicBoolean(false);
        AtomicBoolean sendAckValid = new AtomicBoolean(false);
        AtomicReference<File> savedFileRef = new AtomicReference<>();
        List<Integer> recvProgress = new CopyOnWriteArrayList<>();

        serviceA = new TcpChatService("Receiver_A", 0, tempDir.resolve("downloads").toString(),
                tempDir.resolve("invalid.log").toString(), new EmptyListener() {
            @Override
            public void onFileProgress(String transferId, String fileName, String direction,
                                       long transferredBytes, long totalBytes, int percent) {
                if ("RECEIVE".equals(direction)) {
                    recvProgress.add(percent);
                }
            }

            @Override
            public void onFileCompleted(String transferId, String fileName, String direction,
                                        boolean checksumValid, String sha256Hex, File savedFile,
                                        long elapsedMs, String message) {
                if ("RECEIVE".equals(direction)) {
                    recvValid.set(checksumValid);
                    savedFileRef.set(savedFile);
                    recvDone.countDown();
                }
            }
        });

        serviceB = new TcpChatService("Sender_B", 0, tempDir.resolve("downloads_b").toString(),
                tempDir.resolve("invalid_b.log").toString(), new EmptyListener() {
            @Override
            public void onFileCompleted(String transferId, String fileName, String direction,
                                        boolean checksumValid, String sha256Hex, File savedFile,
                                        long elapsedMs, String message) {
                if ("SEND".equals(direction)) {
                    sendAckValid.set(checksumValid);
                    sendAckDone.countDown();
                }
            }
        });

        serviceA.start();
        serviceB.start();

        // Tao tep nhi phan 75 KB (> 4 chunks 16 KB)
        byte[] content = new byte[75 * 1024 + 123];
        new Random(2380600732L).nextBytes(content);
        Path srcPath = tempDir.resolve("payload_75kb.bin");
        Files.write(srcPath, content);
        String expectedSha = ChecksumUtil.computeSha256(srcPath.toFile());

        TcpPeerConnection conn = serviceB.connectToPeer("127.0.0.1", serviceA.getListenPort(), 5000);
        serviceB.sendFile(conn.getPeerId(), srcPath.toFile());

        assertTrue(recvDone.await(10, TimeUnit.SECONDS));
        assertTrue(sendAckDone.await(10, TimeUnit.SECONDS));
        assertTrue(recvValid.get());
        assertTrue(sendAckValid.get());
        assertNotNull(savedFileRef.get());
        assertEquals(expectedSha, ChecksumUtil.computeSha256(savedFileRef.get()));
        assertArrayEquals(content, Files.readAllBytes(savedFileRef.get().toPath()));
        assertTrue(recvProgress.contains(100));
    }

    @Test
    void testCorruptedFileDetectedBySha256() throws Exception {
        CountDownLatch recvDone = new CountDownLatch(1);
        AtomicBoolean recvValid = new AtomicBoolean(true);

        serviceA = new TcpChatService("Receiver_A", 0, tempDir.resolve("dl_corrupt").toString(),
                tempDir.resolve("invalid.log").toString(), new EmptyListener() {
            @Override
            public void onFileCompleted(String transferId, String fileName, String direction,
                                        boolean checksumValid, String sha256Hex, File savedFile,
                                        long elapsedMs, String message) {
                recvValid.set(checksumValid);
                recvDone.countDown();
            }
        });
        serviceA.start();

        // Mo phong ben gui truyen ma bam SHA-256 sai so voi du lieu thuc te
        try (Socket raw = new Socket()) {
            raw.connect(new InetSocketAddress("127.0.0.1", serviceA.getListenPort()), 5000);
            DataInputStream dis = new DataInputStream(raw.getInputStream());
            DataOutputStream dos = new DataOutputStream(raw.getOutputStream());

            byte[] data = "Du lieu bi thay doi tren duong truyen".getBytes(StandardCharsets.UTF_8);
            String wrongHash = "0000000000000000000000000000000000000000000000000000000000000000";

            TcpProtocol.writeFrame(dos, TcpProtocol.TYPE_FILE_META,
                TcpProtocol.buildFileMetaPayload("txbad01", "Tester", "tampered.txt", data.length, wrongHash));
            TcpProtocol.writeFrame(dos, TcpProtocol.TYPE_FILE_CHUNK,
                TcpProtocol.buildFileChunkPayload("txbad01", 1, data, data.length));

            // Doc bo qua HELLO va kiem tra FILE_ACK tra ve false
            while (true) {
                TcpProtocol.TcpFrame frame = TcpProtocol.readFrame(dis);
                if (frame.type == TcpProtocol.TYPE_FILE_ACK) {
                    break;
                }
            }
        }

        assertTrue(recvDone.await(5, TimeUnit.SECONDS));
        assertFalse(recvValid.get(), "Phai phat hien SHA-256 khong khop");
    }

    @Test
    void testInvalidMagicRejectedAndLogged() throws Exception {
        CountDownLatch invalidLatch = new CountDownLatch(1);
        AtomicReference<String> magicRef = new AtomicReference<>();
        AtomicBoolean spuriousDisconnect = new AtomicBoolean(false);
        Path invalidLog = tempDir.resolve("tcp_invalid_packet.log");

        serviceA = new TcpChatService("Server_A", 0, tempDir.resolve("dl").toString(),
                invalidLog.toString(), new EmptyListener() {
            @Override
            public void onPeerDisconnected(String peerId, String peerName, String reason) {
                spuriousDisconnect.set(true);
            }

            @Override
            public void onInvalidPacket(String remoteAddress, String receivedMagic, String detail) {
                magicRef.set(receivedMagic);
                invalidLatch.countDown();
            }
        });
        serviceA.start();

        TcpBenchmarkTool.sendInvalidMagicTest("127.0.0.1", serviceA.getListenPort(), "X999");

        assertTrue(invalidLatch.await(5, TimeUnit.SECONDS));
        assertEquals("X999", magicRef.get());
        assertTrue(Files.exists(invalidLog));
        String logContent = Files.readString(invalidLog, StandardCharsets.UTF_8);
        assertTrue(logContent.contains("[REJECTED]"));
        assertTrue(logContent.contains("ReceivedMagic='X999'"));
        assertTrue(logContent.contains("Expected='G071'"));
        assertFalse(spuriousDisconnect.get(), "Goi sai dinh danh khong duoc phat su kien onPeerDisconnected gia");
    }

    @Test
    void testBenchmarkCsvFormatUnderVietnameseLocale() throws Exception {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("vi-VN"));
        try {
            serviceA = new TcpChatService("Server_Bench", 0, tempDir.resolve("dl_bench").toString(),
                    tempDir.resolve("invalid.log").toString(), new EmptyListener());
            serviceA.start();

            Path csvPath = tempDir.resolve("benchmark_vi_locale.csv");
            List<TcpBenchmarkTool.ProbeSample> samples = TcpBenchmarkTool.runTcpProbeBenchmark(
                "127.0.0.1", serviceA.getListenPort(), 10, 5000, csvPath.toString());

            assertEquals(10, samples.size());
            assertTrue(samples.stream().allMatch(s -> s.success && s.handshakeMs >= 0 && s.rttMs >= 0));

            List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);
            assertEquals(11, lines.size());
            assertEquals("seq,handshake_ms,rtt_ms,status", lines.get(0));
            for (int i = 1; i < lines.size(); i++) {
                String[] cols = lines.get(i).split(",");
                assertEquals(4, cols.length, "Moi dong CSV phai dung 4 cot ngay ca khi Locale la vi-VN: " + lines.get(i));
                assertEquals("OK", cols[3]);
                assertDoesNotThrow(() -> Double.parseDouble(cols[1]));
                assertDoesNotThrow(() -> Double.parseDouble(cols[2]));
            }
        } finally {
            Locale.setDefault(previous);
        }
    }

    private static class EmptyListener implements TcpEventListener {
        @Override
        public void onPeerConnected(String peerId, String peerName, String remoteIp, int remotePort) {
        }

        @Override
        public void onPeerDisconnected(String peerId, String peerName, String reason) {
        }

        @Override
        public void onChatMessageReceived(String peerId, String senderName, String message, long timestampMs) {
        }

        @Override
        public void onFileProgress(String transferId, String fileName, String direction,
                                   long transferredBytes, long totalBytes, int percent) {
        }

        @Override
        public void onFileCompleted(String transferId, String fileName, String direction,
                                    boolean checksumValid, String sha256Hex, File savedFile,
                                    long elapsedMs, String message) {
        }

        @Override
        public void onInvalidPacket(String remoteAddress, String receivedMagic, String detail) {
        }

        @Override
        public void onLog(String message) {
        }
    }
}
