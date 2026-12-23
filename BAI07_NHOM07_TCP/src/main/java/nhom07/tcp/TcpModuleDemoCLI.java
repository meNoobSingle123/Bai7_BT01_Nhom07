package nhom07.tcp;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Chuong trinh chay thu doc lap (Console) cho Module TCP - Nhom 07 (De BT01).
 * Giup ban kiem thu ngay tren NetBeans (1 may hoac 2 may qua LAN/Tailscale):
 *   1. Lang nghe TCP cong 6070 (mac dinh)
 *   2. Ket noi Chat 1-1 toi thanh vien khac
 *   3. Gui tep kem thanh tien trinh (%) va kiem tra SHA-256
 *   4. Test gui goi sai ma dinh danh (khac G071) de kiem tra log loai bo
 *   5. Chay do dac TCP (Handshake + RTT) xuat tep CSV
 *
 * Sinh vien phu trach: Nguyen Phan Viet Hoang
 * MSSV               : 2380600732
 * Lop                : 23DTHE4
 */
public class TcpModuleDemoCLI {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss")
        .withZone(ZoneId.systemDefault());

    public static void main(String[] args) {
        System.out.println("=================================================================");
        System.out.println("   NHOM 07 - BT01 - MODULE TCP CHAT 1-1 & TRUYEN TEP (SHA-256)");
        System.out.println("   Sinh vien: Nguyen Phan Viet Hoang | MSSV: 2380600732 | 23DTHE4");
        System.out.println("   Cong mac dinh: 6070 | Ma dinh danh goi tin: G071");
        System.out.println("=================================================================");

        ensureSampleFile();

        if (args != null && args.length > 0 && "--selftest".equalsIgnoreCase(args[0])) {
            boolean ok = runAutomatedSelfTest(null);
            System.exit(ok ? 0 : 1);
            return;
        }

        Scanner sc = new Scanner(System.in, StandardCharsets.UTF_8.name());

        System.out.print("Nhap ten hien thi (Enter de dung 'VietHoang_G07'): ");
        if (!sc.hasNextLine()) {
            return;
        }
        String localName = sc.nextLine().trim();
        if (localName.isEmpty()) {
            localName = "VietHoang_G07";
        }

        System.out.print("Nhap cong TCP lang nghe (Enter de dung 6070; neu test 2 cua so tren 1 may nhap 6072): ");
        String portStr = sc.hasNextLine() ? sc.nextLine().trim() : "";
        int listenPort = parsePortOrDefault(portStr, TcpProtocol.DEFAULT_TCP_PORT);

        String downloadFolder = "received_files_" + listenPort;

        TcpEventListener listener = new TcpEventListener() {
            @Override
            public void onPeerConnected(String peerId, String peerName, String remoteIp, int remotePort) {
                System.out.println("\n[SU KIEN] Da ket noi thanh vien: " + peerName
                    + " (peerId=" + peerId + ", listenPort=" + remotePort + ")");
            }

            @Override
            public void onPeerDisconnected(String peerId, String peerName, String reason) {
                System.out.println("\n[SU KIEN] Ngat ket noi voi " + peerName + " (" + peerId + "): " + reason);
            }

            @Override
            public void onChatMessageReceived(String peerId, String senderName, String message, long timestampMs) {
                String time = TIME_FMT.format(Instant.ofEpochMilli(timestampMs));
                System.out.println("\n[" + time + "] [CHAT - " + senderName + "]: " + message);
            }

            @Override
            public void onFileProgress(String transferId, String fileName, String direction,
                                       long transferredBytes, long totalBytes, int percent) {
                if (percent % 20 == 0 || percent == 100) {
                    System.out.printf("\n[TIEN TRINH %s] %s: %d%% (%d/%d bytes)%n",
                        direction, fileName, percent, transferredBytes, totalBytes);
                }
            }

            @Override
            public void onFileCompleted(String transferId, String fileName, String direction,
                                        boolean checksumValid, String sha256Hex, File savedFile,
                                        long elapsedMs, String message) {
                System.out.println("\n[HOAN TAT TEP - " + direction + "] " + fileName);
                System.out.println("  Trang thai SHA-256: " + (checksumValid ? "KHOP (OK)" : "LOI (SAI CHECKSUM)"));
                System.out.println("  SHA-256           : " + sha256Hex);
                System.out.println("  Thoi gian         : " + elapsedMs + " ms");
                if (savedFile != null) {
                    System.out.println("  Da luu tai        : " + savedFile.getAbsolutePath());
                }
                System.out.println("  Chi tiet          : " + message);
            }

            @Override
            public void onInvalidPacket(String remoteAddress, String receivedMagic, String detail) {
                System.out.println("\n[CANH BAO GOI LOI] Tu " + remoteAddress
                    + " | Magic nhan: '" + receivedMagic + "' | Da loai bo & ghi tcp_invalid_packet.log");
            }

            @Override
            public void onLog(String message) {
                System.out.println(message);
            }
        };

        TcpChatService service = new TcpChatService(localName, listenPort, downloadFolder, listener);
        try {
            service.start();
        } catch (IOException e) {
            System.err.println("Khong the mo cong TCP " + listenPort + ": " + e.getMessage());
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(service::stop, "nhom07-tcp-shutdown"));

        while (true) {
            System.out.println("\n--- MENU MODULE TCP (NHOM 07) ---");
            System.out.println("1. Ket noi TCP 1-1 toi thanh vien (nhap IP va cong)");
            System.out.println("2. Xem danh sach ket noi dang hoat dong");
            System.out.println("3. Gui tin nhan Chat 1-1");
            System.out.println("4. Gui tep tin kem tien trinh & SHA-256");
            System.out.println("5. Test gui goi sai ma dinh danh ('X999') de kiem tra log");
            System.out.println("6. Do dac TCP (Handshake + RTT) va xuat CSV");
            System.out.println("7. Chay kiem thu tu dong A->Z (Chat + Tep SHA-256 + Goi loi + CSV)");
            System.out.println("0. Thoat");
            System.out.print("Chon (0-7): ");

            if (!sc.hasNextLine()) {
                service.stop();
                return;
            }
            String choice = sc.nextLine().trim();
            try {
                switch (choice) {
                    case "1":
                        System.out.print("Nhap IP may dich (Enter = localhost): ");
                        String host = sc.nextLine().trim();
                        if (host.isEmpty()) {
                            host = "localhost";
                        }
                        System.out.print("Nhap cong TCP may dich (Enter = 6070): ");
                        String p = sc.nextLine().trim();
                        int port = p.isEmpty() ? TcpProtocol.DEFAULT_TCP_PORT : Integer.parseInt(p);
                        service.connectToPeer(host, port, 5000);
                        break;

                    case "2":
                        List<TcpPeerConnection> list = service.getActiveConnections();
                        System.out.println("Danh sach ket noi (" + list.size() + "):");
                        for (int i = 0; i < list.size(); i++) {
                            TcpPeerConnection c = list.get(i);
                            System.out.println("  [" + i + "] " + c.getPeerName() + " | peerId=" + c.getPeerId());
                        }
                        break;

                    case "3":
                        TcpPeerConnection chatTarget = choosePeer(sc, service);
                        if (chatTarget != null) {
                            System.out.print("Nhap noi dung tin nhan: ");
                            String msg = sc.nextLine();
                            service.sendChat(chatTarget.getPeerId(), msg);
                            System.out.println("Da gui tin nhan toi " + chatTarget.getPeerName());
                        }
                        break;

                    case "4":
                        TcpPeerConnection fileTarget = choosePeer(sc, service);
                        if (fileTarget != null) {
                            System.out.print("Nhap duong dan tep (Enter = sample_files/test_nhom07.txt): ");
                            String path = sc.nextLine().trim();
                            if (path.isEmpty()) {
                                path = "sample_files/test_nhom07.txt";
                            }
                            service.sendFile(fileTarget.getPeerId(), new File(path));
                        }
                        break;

                    case "5":
                        System.out.print("Nhap IP dich (Enter = localhost): ");
                        String badHost = sc.nextLine().trim();
                        if (badHost.isEmpty()) {
                            badHost = "localhost";
                        }
                        System.out.print("Nhap cong dich (Enter = " + listenPort + "): ");
                        String badPortStr = sc.nextLine().trim();
                        int badPort = badPortStr.isEmpty() ? listenPort : Integer.parseInt(badPortStr);
                        TcpBenchmarkTool.sendInvalidMagicTest(badHost, badPort, "X999");
                        break;

                    case "6":
                        System.out.print("Nhap IP server TCP dich (Enter = localhost): ");
                        String bHost = sc.nextLine().trim();
                        if (bHost.isEmpty()) {
                            bHost = "localhost";
                        }
                        System.out.print("Nhap cong TCP dich (Enter = " + service.getListenPort() + "): ");
                        String bPortStr = sc.nextLine().trim();
                        int bPort = bPortStr.isEmpty() ? service.getListenPort() : Integer.parseInt(bPortStr);
                        System.out.print("So lan do (Enter = 30): ");
                        String cntStr = sc.nextLine().trim();
                        int count = cntStr.isEmpty() ? 30 : Integer.parseInt(cntStr);
                        System.out.print("Ten tep CSV (Enter = tcp_benchmark_lan1.csv): ");
                        String csv = sc.nextLine().trim();
                        if (csv.isEmpty()) {
                            csv = "tcp_benchmark_lan1.csv";
                        }
                        TcpBenchmarkTool.runTcpProbeBenchmark(bHost, bPort, count, 5000, csv);
                        break;

                    case "7":
                        runAutomatedSelfTest(service);
                        break;

                    case "0":
                        service.stop();
                        return;

                    default:
                        System.out.println("Lua chon khong hop le.");
                }
            } catch (Exception e) {
                System.err.println("[LOI] " + e.getMessage());
            }
        }
    }

    private static TcpPeerConnection choosePeer(Scanner sc, TcpChatService service) {
        List<TcpPeerConnection> list = service.getActiveConnections();
        if (list.isEmpty()) {
            System.out.println("Chua co ket noi nao. Hay chon muc 1 de ket noi truoc.");
            return null;
        }
        if (list.size() == 1) {
            return list.get(0);
        }
        for (int i = 0; i < list.size(); i++) {
            System.out.println("  [" + i + "] " + list.get(i).getPeerName() + " (" + list.get(i).getPeerId() + ")");
        }
        System.out.print("Chon chi so thanh vien: ");
        int idx = Integer.parseInt(sc.nextLine().trim());
        if (idx < 0 || idx >= list.size()) {
            System.out.println("Chi so khong hop le.");
            return null;
        }
        return list.get(idx);
    }

    private static int parsePortOrDefault(String portStr, int defaultPort) {
        if (portStr == null || portStr.isEmpty()) {
            return defaultPort;
        }
        try {
            int p = Integer.parseInt(portStr);
            if (p >= 1 && p <= 65535) {
                return p;
            }
        } catch (NumberFormatException ignored) {
        }
        System.out.println("Cong khong hop le, su dung cong mac dinh: " + defaultPort);
        return defaultPort;
    }

    /**
     * Chay kiem thu tu dong A->Z toan bo tinh nang Module TCP (Nhom 07 - Cong 6070 - Magic G071).
     */
    public static boolean runAutomatedSelfTest(TcpChatService existingServer) {
        System.out.println("\n================ BAT DAU KIEM THU TU DONG MODULE TCP ================");
        CountDownLatch chatLatch = new CountDownLatch(1);
        CountDownLatch fileAckLatch = new CountDownLatch(1);
        CountDownLatch invalidLatch = new CountDownLatch(1);
        AtomicBoolean fileChecksumOk = new AtomicBoolean(false);

        boolean ownsPrimaryServer = (existingServer == null);
        TcpChatService serverA = existingServer;
        TcpChatService peerB = null;

        try {
            if (ownsPrimaryServer) {
                TcpEventListener serverAListener = new TcpEventListener() {
                    @Override
                    public void onPeerConnected(String peerId, String peerName, String remoteIp, int remotePort) {
                        System.out.println("[PEER-A] Da ket noi voi " + peerName + " (" + peerId + ")");
                    }

                    @Override
                    public void onPeerDisconnected(String peerId, String peerName, String reason) {
                        System.out.println("[PEER-A] Da ngat ket noi voi " + peerName + ": " + reason);
                    }

                    @Override
                    public void onChatMessageReceived(String peerId, String senderName, String message, long timestampMs) {
                        System.out.println("[PEER-A NHAN CHAT] " + senderName + ": " + message);
                        chatLatch.countDown();
                    }

                    @Override
                    public void onFileProgress(String transferId, String fileName, String direction,
                                               long transferredBytes, long totalBytes, int percent) {
                        if (percent == 100) {
                            System.out.println("[PEER-A TIEN TRINH " + direction + "] " + fileName + ": 100% (" + transferredBytes + " bytes)");
                        }
                    }

                    @Override
                    public void onFileCompleted(String transferId, String fileName, String direction,
                                                boolean checksumValid, String sha256Hex, File savedFile,
                                                long elapsedMs, String message) {
                        System.out.println("[PEER-A HOAN TAT TEP - " + direction + "] " + fileName + " | " + message);
                    }

                    @Override
                    public void onInvalidPacket(String remoteAddress, String receivedMagic, String detail) {
                        System.out.println("[PEER-A LOAI GOI SAI MAGIC] Magic='" + receivedMagic + "' | Da ghi tcp_invalid_packet.log");
                        invalidLatch.countDown();
                    }

                    @Override
                    public void onLog(String message) {
                        System.out.println(message);
                    }
                };
                int portA = TcpProtocol.DEFAULT_TCP_PORT;
                serverA = new TcpChatService("VietHoang_G07_A", portA, "received_files_" + portA, serverAListener);
                try {
                    serverA.start();
                } catch (IOException bindEx) {
                    // Neu cong 6070 dang duoc mo boi cua so khac, dung cong dong
                    serverA = new TcpChatService("VietHoang_G07_A", 0, "received_files_selftest", serverAListener);
                    serverA.start();
                }
            }

            int targetPort = serverA.getListenPort();

            peerB = new TcpChatService("ThanhVien_G07_B", 0, "received_files_peerB", new TcpEventListener() {
                @Override
                public void onPeerConnected(String peerId, String peerName, String remoteIp, int remotePort) {
                    System.out.println("[PEER-B] Da ket noi toi " + peerName + " (" + peerId + ")");
                }

                @Override
                public void onPeerDisconnected(String peerId, String peerName, String reason) {
                }

                @Override
                public void onChatMessageReceived(String peerId, String senderName, String message, long timestampMs) {
                    System.out.println("[PEER-B NHAN CHAT] " + senderName + ": " + message);
                }

                @Override
                public void onFileProgress(String transferId, String fileName, String direction,
                                           long transferredBytes, long totalBytes, int percent) {
                }

                @Override
                public void onFileCompleted(String transferId, String fileName, String direction,
                                            boolean checksumValid, String sha256Hex, File savedFile,
                                            long elapsedMs, String message) {
                    System.out.println("[PEER-B NHAN FILE_ACK] " + fileName + " | SHA-256=" + sha256Hex + " | Valid=" + checksumValid);
                    fileChecksumOk.set(checksumValid);
                    fileAckLatch.countDown();
                }

                @Override
                public void onInvalidPacket(String remoteAddress, String receivedMagic, String detail) {
                }

                @Override
                public void onLog(String message) {
                }
            });
            peerB.start();

            // 1. Ket noi 1-1 & Chat UTF-8
            System.out.println("\n[BUOC 1/4] Kiem thu ket noi TCP 1-1 & Chat UTF-8...");
            TcpPeerConnection connBtoA = peerB.connectToPeer("127.0.0.1", targetPort, 5000);
            peerB.sendChat(connBtoA.getPeerId(), "Xin chao Nhom 07! Kiem thu Chat TCP 1-1 tieng Viet UTF-8 thanh cong.");
            if (ownsPrimaryServer && !chatLatch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timeout cho tin nhan Chat 1-1");
            }

            // 2. Truyen tep 16KB chunks + kiem tra SHA-256 + FILE_ACK
            System.out.println("\n[BUOC 2/4] Kiem thu truyen tep 16KB chunks & xac thuc SHA-256...");
            File sample = new File("sample_files/test_nhom07.txt");
            peerB.sendFile(connBtoA.getPeerId(), sample);
            if (!fileAckLatch.await(10, TimeUnit.SECONDS) || !fileChecksumOk.get()) {
                throw new IllegalStateException("Kiem thu truyen tep & SHA-256 that bai");
            }

            // 3. Gui goi sai ma dinh danh 'X999' (khac 'G071')
            System.out.println("\n[BUOC 3/4] Kiem thu tu choi goi sai ma dinh danh ('X999' != 'G071')...");
            TcpBenchmarkTool.sendInvalidMagicTest("127.0.0.1", targetPort, "X999");
            if (ownsPrimaryServer && !invalidLatch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timeout kiem thu loai bo goi sai dinh danh");
            }
            Thread.sleep(150);

            // 4. Do dac TCP Handshake + RTT va xuat CSV
            System.out.println("\n[BUOC 4/4] Chay Benchmark TCP Handshake & RTT (30 mau)...");
            List<TcpBenchmarkTool.ProbeSample> samples = TcpBenchmarkTool.runTcpProbeBenchmark(
                "127.0.0.1", targetPort, 30, 5000, "tcp_benchmark_lan1.csv");
            long okSamples = samples.stream().filter(s -> s.success).count();
            if (okSamples != 30) {
                throw new IllegalStateException("Benchmark TCP khong dat 30/30 mau thanh cong");
            }

            System.out.println("================ KIEM THU TU DONG HOAN TAT: PASS 100% ================\n");
            return true;
        } catch (Exception e) {
            System.err.println("[SELF-TEST FAIL] " + e.getMessage());
            return false;
        } finally {
            if (peerB != null) {
                peerB.stop();
            }
            if (ownsPrimaryServer && serverA != null) {
                serverA.stop();
            }
        }
    }

    private static void ensureSampleFile() {
        File file = new File("sample_files/test_nhom07.txt");
        if (!file.exists()) {
            File parent = file.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(file)) {
                StringBuilder sb = new StringBuilder();
                sb.append("Nhom 07 - De BT01 - Kiem thu truyen tep TCP + SHA-256\n");
                sb.append("Sinh vien: Nguyen Phan Viet Hoang | MSSV: 2380600732 | Lop: 23DTHE4\n");
                for (int i = 1; i <= 2000; i++) {
                    sb.append("Dong du lieu kiem thu truyen tep TCP #").append(i)
                      .append(" - Ma dinh danh G071 - Cong 6070.\n");
                }
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
            }
        }
    }
}
