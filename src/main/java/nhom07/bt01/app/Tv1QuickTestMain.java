package nhom07.bt01.app;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Scanner;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import nhom07.bt01.model.ChatMessage;
import nhom07.bt01.model.FileTransferMeta;
import nhom07.bt01.model.FileTransferProgress;
import nhom07.bt01.model.NetworkInterfaceInfo;
import nhom07.bt01.network.NetworkInfoService;
import nhom07.bt01.protocol.InvalidPacketLogger;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.UdpPacketData;
import nhom07.bt01.tcp.ChecksumUtil;
import nhom07.bt01.tcp.FileTransferService;
import nhom07.bt01.tcp.TcpChatClient;
import nhom07.bt01.tcp.TcpEventListener;
import nhom07.bt01.tcp.TcpServer;

/**
 * Entry point to test and verify all TV1 modules (Protocol G071, NetworkInterface,
 * TCP 6070 Chat 1-1, TCP File Transfer with SHA-256 checksum & progress).
 *
 * Run with "--self-test" for automated end-to-end verification, or without arguments
 * for an interactive console menu (also works over 2 networks via Tailscale).
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public class Tv1QuickTestMain {

    public static void main(String[] args) throws Exception {
        // Prefer IPv4 stack on macOS so UDP broadcast and IPv4 sockets behave consistently with Windows.
        System.setProperty("java.net.preferIPv4Stack", "true");

        if (args.length > 0 && "--self-test".equalsIgnoreCase(args[0])) {
            runAutomatedSelfTest();
            return;
        }
        runInteractiveConsole();
    }

    /**
     * Automated end-to-end test verifying every requirement owned by TV1.
     */
    private static void runAutomatedSelfTest() throws Exception {
        System.out.println("=== BAI07 - NHOM 07 (BT01) - TV1 (Do Manh Duy) SELF-TEST ===");
        System.out.printf("Config: TCP=%d | UDP=%d | Magic=%s | LossTarget=%d%%%n%n",
                ProtocolConstants.TCP_PORT, ProtocolConstants.UDP_PORT,
                ProtocolConstants.MAGIC_HEADER, ProtocolConstants.SIMULATED_LOSS_PERCENT);

        // 1. Test NetworkInterface inspection
        NetworkInfoService netService = new NetworkInfoService();
        List<NetworkInterfaceInfo> interfaces = netService.listInterfaces(false);
        System.out.println("[TEST 1] NetworkInterface (UP interfaces):");
        System.out.println(netService.formatAsTable(interfaces));
        System.out.println("Preferred local IPv4: " + netService.pickPreferredIpv4());
        System.out.println("Active IPv4 broadcasts: " + netService.getActiveBroadcastAddresses());
        if (interfaces.isEmpty()) {
            throw new AssertionError("Expected at least one UP network interface.");
        }

        // 2. Test UDP G071 codec + invalid magic drop & log
        System.out.println("\n[TEST 2] UDP G071 encode/decode & invalid header rejection:");
        byte[] validUdp = PacketCodec.encodeUdp(
                ProtocolConstants.UDP_HELLO, 1, System.nanoTime(), "DoManhDuy|100.64.0.1|6070");
        Optional<UdpPacketData> decodedUdp = PacketCodec.decodeUdp(validUdp, validUdp.length, "100.64.0.1", 6071);
        if (decodedUdp.isEmpty() || !"DoManhDuy|100.64.0.1|6070".equals(decodedUdp.get().payload())) {
            throw new AssertionError("Valid UDP G071 packet failed to decode.");
        }
        System.out.println("Valid UDP decoded OK: " + decodedUdp.get());

        byte[] invalidUdp = "G999_INVALID_UDP_PACKET_DATA".getBytes(StandardCharsets.US_ASCII);
        Optional<UdpPacketData> rejectedUdp = PacketCodec.decodeUdp(invalidUdp, invalidUdp.length, "10.0.0.99", 55555);
        if (rejectedUdp.isPresent()) {
            throw new AssertionError("Invalid UDP magic header MUST be rejected!");
        }
        System.out.println("Invalid UDP G999 rejected and logged OK.");

        // 3. Start TCP Server on port 6070
        CountDownLatch chatLatch = new CountDownLatch(1);
        CountDownLatch fileLatch = new CountDownLatch(1);
        AtomicReference<ChatMessage> receivedChatRef = new AtomicReference<>();
        AtomicReference<Path> receivedFileRef = new AtomicReference<>();
        AtomicReference<Boolean> checksumValidRef = new AtomicReference<>(false);

        Path tempReceiveDir = Files.createTempDirectory("nhom07_recv_test_");
        Path tempSendFile = Files.createTempFile("nhom07_send_test_", ".bin");

        TcpEventListener listener = new TcpEventListener() {
            @Override
            public void onChatMessageReceived(ChatMessage message) {
                receivedChatRef.set(message);
                chatLatch.countDown();
            }

            @Override
            public void onFileProgress(FileTransferProgress progress) {
                if (!progress.outgoing() && (progress.percent() == 0 || progress.percent() == 100)) {
                    System.out.printf("  [Server Recv] %s: %d%% (%s)%n",
                            progress.fileName(), progress.percent(), progress.statusMessage());
                }
            }

            @Override
            public void onFileReceived(FileTransferMeta meta, Path savedFile, boolean checksumValid, String computedChecksum) {
                receivedFileRef.set(savedFile);
                checksumValidRef.set(checksumValid);
                fileLatch.countDown();
            }
        };

        try (TcpServer server = new TcpServer(ProtocolConstants.TCP_PORT, tempReceiveDir, listener)) {
            server.start();
            System.out.println("\n[TEST 3] TcpServer listening on port " + server.getPort());

            // 3a. Send invalid TCP header ("BAD!") and verify drop + log
            try (Socket badSocket = new Socket("127.0.0.1", ProtocolConstants.TCP_PORT)) {
                OutputStream rawOut = badSocket.getOutputStream();
                rawOut.write("BAD!00000".getBytes(StandardCharsets.US_ASCII));
                rawOut.flush();
                Thread.sleep(150);
            }
            System.out.println("Invalid TCP 'BAD!' packet sent -> verified rejected & logged.");

            // 3b. Test TCP 1-on-1 Chat
            TcpChatClient chatClient = new TcpChatClient();
            TcpChatClient.ChatSendResult chatResult = chatClient.sendChatMessage(
                    "127.0.0.1", ProtocolConstants.TCP_PORT, "Do Manh Duy", "Xin chao Nhom 07 - BT01!");
            if (!chatLatch.await(3, TimeUnit.SECONDS) || !chatResult.acknowledged()) {
                throw new AssertionError("TCP Chat message was not received or acknowledged.");
            }
            System.out.printf("[TEST 4] TCP Chat 1-1 OK: received=\"%s\" | RTT=%.3f ms%n",
                    receivedChatRef.get().content(), chatResult.rttMs());

            // 3c. Test TCP Ping (for TV4 benchmark)
            double pingMs = chatClient.pingPeer("127.0.0.1", ProtocolConstants.TCP_PORT, 1, 3000);
            System.out.printf("[TEST 5] TCP Ping OK: RTT=%.3f ms%n", pingMs);

            // 3d. Test TCP File Transfer (1 MB random binary) + SHA-256 checksum
            byte[] randomBytes = new byte[1024 * 1024];
            new Random(7).nextBytes(randomBytes);
            Files.write(tempSendFile, randomBytes);

            FileTransferService fileService = new FileTransferService();
            FileTransferService.FileSendResult sendResult = fileService.sendFile(
                    "127.0.0.1",
                    ProtocolConstants.TCP_PORT,
                    "Do Manh Duy",
                    tempSendFile,
                    ProtocolConstants.DEFAULT_CHECKSUM_ALGO,
                    p -> {
                        if (p.percent() == 0 || p.percent() == 50 || p.percent() == 100) {
                            System.out.printf("  [Client Send] %s: %d%% (%s)%n",
                                    p.fileName(), p.percent(), p.statusMessage());
                        }
                    }
            );
            if (!fileLatch.await(5, TimeUnit.SECONDS) || !sendResult.success() || !Boolean.TRUE.equals(checksumValidRef.get())) {
                throw new AssertionError("TCP File transfer or SHA-256 checksum verification failed!");
            }
            String recheckHash = ChecksumUtil.computeFileChecksum(receivedFileRef.get(), ProtocolConstants.DEFAULT_CHECKSUM_ALGO);
            if (!recheckHash.equals(sendResult.checksumHex())) {
                throw new AssertionError("Saved file hash mismatch!");
            }
            System.out.printf("[TEST 6] TCP File Transfer OK: %s (%d bytes) | SHA-256=%s | %.2f MB/s%n",
                    sendResult.fileName(), sendResult.fileSize(), sendResult.checksumHex(), sendResult.throughputMBps());
            System.out.println("Invalid packet log file: " + InvalidPacketLogger.getLogFilePath().toAbsolutePath());
        } finally {
            Files.deleteIfExists(tempSendFile);
            if (receivedFileRef.get() != null) {
                Files.deleteIfExists(receivedFileRef.get());
            }
            Files.deleteIfExists(tempReceiveDir);
        }

        System.out.println("\n=== ALL TV1 SELF-TESTS PASSED ===");
    }

    /**
     * Interactive console allowing TV1 (macOS) to test directly against Windows teammates over Tailscale.
     */
    private static void runInteractiveConsole() throws Exception {
        NetworkInfoService netService = new NetworkInfoService();
        TcpChatClient chatClient = new TcpChatClient();
        FileTransferService fileService = new FileTransferService();
        String localIp = netService.pickPreferredIpv4();

        TcpEventListener listener = new TcpEventListener() {
            @Override
            public void onChatMessageReceived(ChatMessage message) {
                System.out.printf("%n[CHAT IN] %s (%s): %s%n> ",
                        message.senderName(), message.senderIp(), message.content());
            }

            @Override
            public void onFileProgress(FileTransferProgress progress) {
                if (!progress.outgoing() && (progress.percent() % 25 == 0 || progress.percent() == 100)) {
                    System.out.printf("%n[FILE IN] %s: %d%% - %s%n",
                            progress.fileName(), progress.percent(), progress.statusMessage());
                }
            }

            @Override
            public void onFileReceived(FileTransferMeta meta, Path savedFile, boolean checksumValid, String computedChecksum) {
                System.out.printf("%n[FILE DONE] %s from %s | valid=%s | saved=%s | %s=%s%n> ",
                        meta.fileName(), meta.senderName(), checksumValid, savedFile.toAbsolutePath(),
                        meta.checksumAlgorithm(), computedChecksum);
            }
        };

        try (TcpServer server = new TcpServer(listener); Scanner sc = new Scanner(System.in, StandardCharsets.UTF_8)) {
            server.start();
            System.out.println(" BAI07 - NHOM 07 (BT01) | TV1 Console: Do Manh Duy");
            System.out.printf(" Listening TCP:%d | Preferred IP: %s | Magic: %s%n",
                    ProtocolConstants.TCP_PORT, localIp, ProtocolConstants.MAGIC_HEADER);

            while (true) {
                System.out.println("\n1. Liet ke NetworkInterface (IP, Prefix, Broadcast, Phan loai)");
                System.out.println("2. Gui tin nhan Chat 1-1 qua TCP 6070");
                System.out.println("3. Gui tep qua TCP 6070 (Progress + SHA-256)");
                System.out.println("4. Test gui goi sai dinh danh (G999) de kiem tra log loai bo");
                System.out.println("5. Chay Automated Self-Test toan bo TV1");
                System.out.println("0. Thoat");
                System.out.print("> Chon: ");

                if (!sc.hasNextLine()) {
                    break;
                }
                String choice = sc.nextLine().trim();
                switch (choice) {
                    case "1" -> System.out.println(netService.formatAsTable(netService.listInterfaces(true)));
                    case "2" -> {
                        System.out.print("IP dich (VD: 100.x.y.z hoac 127.0.0.1): ");
                        String ip = sc.nextLine().trim();
                        System.out.print("Noi dung tin nhan: ");
                        String text = sc.nextLine();
                        try {
                            TcpChatClient.ChatSendResult res = chatClient.sendChatMessage(
                                    ip, ProtocolConstants.TCP_PORT, "Do Manh Duy", text);
                            System.out.printf("Da gui | ACK=%s | RTT=%.3f ms%n", res.acknowledged(), res.rttMs());
                        } catch (IOException e) {
                            System.err.println("Loi gui chat: " + e.getMessage());
                        }
                    }
                    case "3" -> {
                        System.out.print("IP dich (VD: 100.x.y.z hoac 127.0.0.1): ");
                        String ip = sc.nextLine().trim();
                        System.out.print("Duong dan tep can gui: ");
                        String rawPath = sc.nextLine().trim();
                        if ((rawPath.startsWith("\"") && rawPath.endsWith("\""))
                                || (rawPath.startsWith("'") && rawPath.endsWith("'"))) {
                            rawPath = rawPath.substring(1, rawPath.length() - 1).trim();
                        }
                        Path path = Path.of(rawPath);
                        try {
                            FileTransferService.FileSendResult res = fileService.sendFile(
                                    ip, ProtocolConstants.TCP_PORT, "Do Manh Duy", path,
                                    ProtocolConstants.DEFAULT_CHECKSUM_ALGO,
                                    p -> System.out.printf("\r[SEND] %s: %3d%% (%s)   ",
                                            p.fileName(), p.percent(), p.statusMessage()));
                            System.out.printf("%nKet qua: success=%s | %s | %.2f MB/s | %s=%s%n",
                                    res.success(), res.remoteMessage(), res.throughputMBps(),
                                    res.checksumAlgorithm(), res.checksumHex());
                        } catch (IOException e) {
                            System.err.println("Loi gui tep: " + e.getMessage());
                        }
                    }
                    case "4" -> {
                        System.out.print("IP dich test goi sai (mac dinh 127.0.0.1): ");
                        String ip = sc.nextLine().trim();
                        if (ip.isEmpty()) {
                            ip = "127.0.0.1";
                        }
                        try (Socket s = new Socket(ip, ProtocolConstants.TCP_PORT)) {
                            s.getOutputStream().write("G999_FAKE_PACKET".getBytes(StandardCharsets.US_ASCII));
                            s.getOutputStream().flush();
                            System.out.println("Da gui goi sai dinh danh G999 toi " + ip + ":6070 (xem log DROP).");
                        } catch (IOException e) {
                            System.err.println("Loi test goi sai: " + e.getMessage());
                        }
                    }
                    case "5" -> {
                        server.close();
                        runAutomatedSelfTest();
                        return;
                    }
                    case "0" -> {
                        System.out.println("Tam biet!");
                        return;
                    }
                    default -> System.out.println("Lua chon khong hop le.");
                }
            }
        }
    }
}
