package bt01.nhom07.network;

import bt01.nhom07.model.MeasurementRecord;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * Xuất kết quả đo đạc hiệu năng (Clumsy 10% UDP/TCP) ra tệp CSV chuẩn UTF-8 (có BOM cho Excel).
 */
public final class CsvExporter {

    private CsvExporter() {
    }

    public static void export(File outputFile, List<MeasurementRecord> records) throws IOException {
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(outputFile), StandardCharsets.UTF_8))) {
            // Ghi UTF-8 BOM để Excel hiển thị đúng tiếng Việt
            writer.write('\uFEFF');
            writer.write("Timestamp,Protocol,Seq_Num,Payload_Bytes,Lost,RTT_ms,Throughput_KBps,Checksum_Valid,Condition");
            writer.newLine();
            for (MeasurementRecord r : records) {
                String rttStr = (r.getLost() == 1 || r.getRttMs() < 0)
                        ? ""
                        : String.format(Locale.US, "%.2f", r.getRttMs());
                String tpStr = String.format(Locale.US, "%.2f", r.getThroughputKBps());
                writer.write(escape(r.getTimestamp()));
                writer.write(',');
                writer.write(escape(r.getProtocol()));
                writer.write(',');
                writer.write(String.valueOf(r.getSeqNum()));
                writer.write(',');
                writer.write(String.valueOf(r.getPayloadBytes()));
                writer.write(',');
                writer.write(String.valueOf(r.getLost()));
                writer.write(',');
                writer.write(rttStr);
                writer.write(',');
                writer.write(tpStr);
                writer.write(',');
                writer.write(escape(r.getChecksumValid()));
                writer.write(',');
                writer.write(escape(r.getCondition()));
                writer.newLine();
            }
        }
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }
}
