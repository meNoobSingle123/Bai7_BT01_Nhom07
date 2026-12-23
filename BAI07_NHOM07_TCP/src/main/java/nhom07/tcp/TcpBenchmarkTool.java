package nhom07.tcp;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cong cu do dac chi so TCP cho Muc 2.1 (Nhom 07 - De BT01 - 0% va 10% mat goi):
 * 1. Do thoi gian bat tay TCP + tham do (RTT) bang System.nanoTime() va xuat CSV.
 * 2. Ho tro kiem thu gui goi sai dinh danh (vd "X999") de chung minh Server loai bo va ghi log.
 *
 * Sinh vien phu trach: Nguyen Phan Viet Hoang
 * MSSV               : 2380600732
 * Lop                : 23DTHE4
 */
public class TcpBenchmarkTool {

    public static final class ProbeSample {
        public final int seq;
        public final double handshakeMs;
        public final double rttMs;
        public final boolean success;

        public ProbeSample(int seq, double handshakeMs, double rttMs, boolean success) {
            this.seq = seq;
            this.handshakeMs = handshakeMs;
            this.rttMs = rttMs;
            this.success = success;
        }
    }

    /**
     * Do N lan ket noi + gui PROBE_REQ/PROBE_RES qua TCP (mo phong phat hien/kiem tra thanh vien bang TCP)
     * va xuat ket qua ra tep CSV de dung cho bao cao Muc 2.1.
     */
    public static List<ProbeSample> runTcpProbeBenchmark(String host, int port, int count,
                                                         int timeoutMs, String csvFilePath) throws IOException {
        List<ProbeSample> samples = new ArrayList<>(count);
        int okCount = 0;
        double sumHandshake = 0;
        double sumRtt = 0;
        double maxRtt = 0;

        for (int seq = 1; seq <= count; seq++) {
            long t0 = System.nanoTime();
            try (Socket socket = new Socket()) {
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(timeoutMs);
                socket.connect(new InetSocketAddress(host, port), timeoutMs);
                long tConnected = System.nanoTime();
                double handshakeMs = (tConnected - t0) / 1_000_000.0;

                DataInputStream dis = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

                // Server co the gui HELLO ngay khi accept -> doc bo qua HELLO neu co
                long tSend = System.nanoTime();
                TcpProtocol.writeFrame(dos, TcpProtocol.TYPE_PROBE_REQ,
                    TcpProtocol.buildProbeReqPayload(seq, tSend));

                double rttMs = -1;
                while (true) {
                    TcpProtocol.TcpFrame frame = TcpProtocol.readFrame(dis);
                    if (frame.type == TcpProtocol.TYPE_PROBE_RES) {
                        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(frame.payload))) {
                            int rSeq = in.readInt();
                            long sentNano = in.readLong();
                            if (rSeq == seq) {
                                rttMs = (System.nanoTime() - sentNano) / 1_000_000.0;
                                break;
                            }
                        }
                    }
                }

                samples.add(new ProbeSample(seq, handshakeMs, rttMs, true));
                okCount++;
                sumHandshake += handshakeMs;
                sumRtt += rttMs;
                if (rttMs > maxRtt) {
                    maxRtt = rttMs;
                }
            } catch (IOException e) {
                samples.add(new ProbeSample(seq, -1, -1, false));
            }
        }

        // Xuat log CSV (su dung Locale.US de dau thap phan luon la dau cham '.')
        File csvFile = new File(csvFilePath);
        File parentDir = csvFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }
        try (PrintWriter pw = new PrintWriter(
                new OutputStreamWriter(new FileOutputStream(csvFile), StandardCharsets.UTF_8))) {
            pw.println("seq,handshake_ms,rtt_ms,status");
            for (ProbeSample s : samples) {
                pw.printf(Locale.US, "%d,%.3f,%.3f,%s%n",
                    s.seq, s.handshakeMs, s.rttMs, s.success ? "OK" : "FAIL");
            }
        }

        double avgHandshake = (okCount > 0) ? (sumHandshake / okCount) : 0;
        double avgRtt = (okCount > 0) ? (sumRtt / okCount) : 0;
        System.out.printf(Locale.US,
            "[BENCHMARK TCP] Thanh cong: %d/%d | Handshake TB: %.3f ms | RTT TB: %.3f ms | RTT Max: %.3f ms%n",
            okCount, count, avgHandshake, avgRtt, maxRtt);
        System.out.println("[BENCHMARK TCP] Da luu log CSV: " + csvFile.getAbsolutePath());

        return samples;
    }

    /**
     * Gui mot goi TCP co 4 byte dinh danh sai (vd "X999") de kiem chung Server loai bo va ghi tcp_invalid_packet.log.
     */
    public static void sendInvalidMagicTest(String host, int port, String wrongMagic) throws IOException {
        if (wrongMagic == null || wrongMagic.length() != 4) {
            wrongMagic = "X999";
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 3000);
            DataOutputStream dos = new DataOutputStream(socket.getOutputStream());
            dos.write(wrongMagic.getBytes(StandardCharsets.US_ASCII));
            dos.writeByte(TcpProtocol.TYPE_CHAT);
            dos.writeInt(0);
            dos.flush();
            System.out.println("[TEST] Da gui goi TCP sai ma dinh danh '" + wrongMagic + "' toi " + host + ":" + port);
        }
    }
}
