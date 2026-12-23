package nhom07.bt01.protocol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Thread-safe logger that records every dropped packet with an invalid G071 header
 * or malformed framing to both logs/invalid_packets.log and registered UI listeners.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public final class InvalidPacketLogger {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final Path DEFAULT_LOG_PATH = Path.of("logs", "invalid_packets.log");
    private static final List<String> RECENT_LOGS = new CopyOnWriteArrayList<>();
    private static final List<Consumer<String>> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Object FILE_LOCK = new Object();

    private InvalidPacketLogger() {
    }

    public static void addListener(Consumer<String> listener) {
        if (listener != null) {
            LISTENERS.add(listener);
        }
    }

    public static void removeListener(Consumer<String> listener) {
        LISTENERS.remove(listener);
    }

    public static List<String> getRecentLogs() {
        return List.copyOf(RECENT_LOGS);
    }

    public static Path getLogFilePath() {
        return DEFAULT_LOG_PATH;
    }

    /**
     * Records a rejected packet and notifies listeners.
     */
    public static void logInvalidPacket(String transport, String remoteEndpoint, String reason, byte[] previewBytes, int previewLen) {
        String timestamp = LocalDateTime.now().format(FORMATTER);
        String hexPreview = formatHeaderPreview(previewBytes, previewLen);
        String entry = String.format("[%s] [DROP-%s] from=%s | reason=%s | header=%s",
                timestamp, transport, remoteEndpoint, reason, hexPreview);

        RECENT_LOGS.add(entry);
        if (RECENT_LOGS.size() > 500) {
            RECENT_LOGS.remove(0);
        }

        System.err.println(entry);
        appendToFile(entry);

        for (Consumer<String> listener : LISTENERS) {
            try {
                listener.accept(entry);
            } catch (Exception ignored) {
                // Keep logging resilient if a UI listener fails.
            }
        }
    }

    private static void appendToFile(String entry) {
        synchronized (FILE_LOCK) {
            try {
                Path parent = DEFAULT_LOG_PATH.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.writeString(
                        DEFAULT_LOG_PATH,
                        entry + System.lineSeparator(),
                        StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND
                );
            } catch (IOException e) {
                System.err.println("Failed to write invalid packet log: " + e.getMessage());
            }
        }
    }

    private static String formatHeaderPreview(byte[] data, int len) {
        if (data == null || len <= 0) {
            return "<empty>";
        }
        int count = Math.min(Math.min(data.length, len), 8);
        StringBuilder sb = new StringBuilder();
        sb.append('"');
        for (int i = 0; i < count; i++) {
            int b = data[i] & 0xFF;
            sb.append((b >= 32 && b <= 126) ? (char) b : '.');
        }
        sb.append("\" (");
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(String.format("%02X", data[i] & 0xFF));
        }
        sb.append(')');
        return sb.toString();
    }
}
