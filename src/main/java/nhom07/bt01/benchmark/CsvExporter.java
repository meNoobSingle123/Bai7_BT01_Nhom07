package nhom07.bt01.benchmark;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Exports benchmark measurement records to UTF-8 CSV using Locale.US decimal points
 * so Excel/Google Sheets parse numbers reliably on Vietnamese Windows/macOS locales.
 *
 * @author Nguyen Bui Minh Phi (TV4 - Group 07)
 */
public final class CsvExporter {

    private CsvExporter() {
    }

    public static void export(Path outputPath, List<MeasurementRecord> records) throws IOException {
        Path parent = outputPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (PrintWriter pw = new PrintWriter(
                new OutputStreamWriter(Files.newOutputStream(outputPath), StandardCharsets.UTF_8))) {
            pw.println("timestamp,protocol,seq,payload_bytes,lost,rtt_ms,throughput_kbps,checksum_valid,condition");
            for (MeasurementRecord r : records) {
                pw.printf(Locale.US, "%s,%s,%d,%d,%d,%.3f,%.2f,%s,%s%n",
                        csvSafe(r.timestamp()),
                        csvSafe(r.protocol()),
                        r.seqNum(),
                        r.payloadBytes(),
                        r.lost(),
                        r.rttMs(),
                        r.throughputKBps(),
                        csvSafe(r.checksumValid()),
                        csvSafe(r.condition()));
            }
        }
    }

    private static String csvSafe(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }
}
