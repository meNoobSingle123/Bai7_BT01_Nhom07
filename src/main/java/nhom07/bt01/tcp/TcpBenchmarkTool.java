package nhom07.bt01.tcp;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.TcpFrame;

/**
 * TCP probe and handshake benchmark tool using System.nanoTime() and unified G071 framing (port 6070).
 * Exports CSV with Locale.US decimal formatting for Section 2.1 comparison (0% and 10% packet loss).
 *
 * @author Nguyen Phan Viet Hoang (TV3 - Group 07, MSSV: 2380600732)
 */
public final class TcpBenchmarkTool {

    public record ProbeSample(
            int seq,
            double handshakeMs,
            double totalRttMs,
            boolean success
    ) {
    }

    private TcpBenchmarkTool() {
    }

    /**
     * Measures TCP 3-way handshake + G071 TCP_PING round-trip time for {@code count} iterations.
     */
    public static List<ProbeSample> runTcpProbeBenchmark(
            String host,
            int port,
            int count,
            int timeoutMs,
            Path csvOutputPath
    ) throws IOException {
        List<ProbeSample> samples = new ArrayList<>(count);
        for (int seq = 1; seq <= count; seq++) {
            long t0 = System.nanoTime();
            try (Socket socket = new Socket()) {
                socket.setTcpNoDelay(true);
                socket.setSoTimeout(timeoutMs);
                socket.connect(new InetSocketAddress(host, port), timeoutMs);
                long tConnected = System.nanoTime();
                double handshakeMs = (tConnected - t0) / 1_000_000.0;

                DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
                DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));

                byte[] pingPayload = PacketCodec.encodeTcpPingPayload(seq, t0);
                PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_PING, pingPayload);

                Optional<TcpFrame> echo = PacketCodec.readTcpFrame(in, host + ":" + port);
                long tDone = System.nanoTime();
                double totalRttMs = (tDone - t0) / 1_000_000.0;
                boolean ok = echo.isPresent() && echo.get().type() == ProtocolConstants.TCP_PING;
                samples.add(new ProbeSample(seq, handshakeMs, ok ? totalRttMs : -1.0, ok));
            } catch (IOException e) {
                samples.add(new ProbeSample(seq, -1.0, -1.0, false));
            }
        }

        if (csvOutputPath != null) {
            exportCsv(csvOutputPath, samples);
        }
        return samples;
    }

    public static void exportCsv(Path csvOutputPath, List<ProbeSample> samples) throws IOException {
        Path parent = csvOutputPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (PrintWriter pw = new PrintWriter(
                new OutputStreamWriter(Files.newOutputStream(csvOutputPath), StandardCharsets.UTF_8))) {
            pw.println("seq,handshake_ms,total_rtt_ms,success");
            for (ProbeSample s : samples) {
                pw.printf(Locale.US, "%d,%.3f,%.3f,%b%n",
                        s.seq(), s.handshakeMs(), s.totalRttMs(), s.success());
            }
        }
    }
}
