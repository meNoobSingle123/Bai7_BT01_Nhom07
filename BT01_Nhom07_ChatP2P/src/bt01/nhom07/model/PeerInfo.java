package bt01.nhom07.model;

/**
 * Thông tin một thành viên trực tuyến được phát hiện qua UDP Broadcast hoặc Registry.
 */
public class PeerInfo {

    private String name;
    private String ip;
    private int tcpPort;
    private String source; // "Broadcast" hoặc "Registry"
    private long lastSeenMillis;

    public PeerInfo(String name, String ip, int tcpPort, String source, long lastSeenMillis) {
        this.name = name;
        this.ip = ip;
        this.tcpPort = tcpPort;
        this.source = source;
        this.lastSeenMillis = lastSeenMillis;
    }

    public String getKey() {
        return ip + ":" + tcpPort;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getIp() {
        return ip;
    }

    public void setIp(String ip) {
        this.ip = ip;
    }

    public int getTcpPort() {
        return tcpPort;
    }

    public void setTcpPort(int tcpPort) {
        this.tcpPort = tcpPort;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public long getLastSeenMillis() {
        return lastSeenMillis;
    }

    public void setLastSeenMillis(long lastSeenMillis) {
        this.lastSeenMillis = lastSeenMillis;
    }

    public long getSecondsAgo() {
        long diff = System.currentTimeMillis() - lastSeenMillis;
        return Math.max(0L, diff / 1000L);
    }

    @Override
    public String toString() {
        return name + " (" + ip + ":" + tcpPort + ")";
    }
}
