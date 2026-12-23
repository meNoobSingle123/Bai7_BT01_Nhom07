package nhom07.bt01.model;

import java.util.Optional;

/**
 * Represents a discovered online peer in the BT01 chat group.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public record PeerInfo(
        String name,
        String ip,
        int tcpPort,
        long lastSeenMillis,
        String discoverySource
) {

    /** Unique key used in ConcurrentHashMap to identify a peer. */
    public String key() {
        return ip + ":" + tcpPort;
    }

    public boolean isExpired(long nowMillis, long timeoutMs) {
        return (nowMillis - lastSeenMillis) > timeoutMs;
    }

    /** Wire representation for UDP payloads: name|ip|tcpPort. */
    public String toWireString() {
        String safeName = (name == null ? "Unknown" : name.replace("|", "_").replace("\n", " ").trim());
        return safeName + "|" + ip + "|" + tcpPort;
    }

    /** Parses wire representation "name|ip|tcpPort". */
    public static Optional<PeerInfo> fromWireString(String line, String fallbackIp, long nowMillis, String source) {
        if (line == null || line.isBlank()) {
            return Optional.empty();
        }
        String[] parts = line.trim().split("\\|");
        if (parts.length < 3) {
            return Optional.empty();
        }
        try {
            String peerName = parts[0].trim();
            String peerIp = parts[1].trim().isEmpty() ? fallbackIp : parts[1].trim();
            int port = Integer.parseInt(parts[2].trim());
            if (peerName.isEmpty() || peerIp.isEmpty() || port <= 0 || port > 65535) {
                return Optional.empty();
            }
            return Optional.of(new PeerInfo(peerName, peerIp, port, nowMillis, source));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    @Override
    public String toString() {
        return name + " (" + ip + ":" + tcpPort + ") [" + discoverySource + "]";
    }
}
