package bt01.nhom07.model;

/**
 * Một dòng dữ liệu đo đạc hiệu năng mạng để hiển thị bảng và xuất CSV.
 */
public class MeasurementRecord {

    private final String timestamp;
    private final String protocol;
    private final int seqNum;
    private final int payloadBytes;
    private final int lost; // 0 = nhận được, 1 = mất gói
    private final double rttMs; // -1 nếu mất gói
    private final double throughputKBps;
    private final String checksumValid; // "Valid", "Invalid", "Lost"
    private final String condition;

    public MeasurementRecord(String timestamp, String protocol, int seqNum, int payloadBytes,
                             int lost, double rttMs, double throughputKBps,
                             String checksumValid, String condition) {
        this.timestamp = timestamp;
        this.protocol = protocol;
        this.seqNum = seqNum;
        this.payloadBytes = payloadBytes;
        this.lost = lost;
        this.rttMs = rttMs;
        this.throughputKBps = throughputKBps;
        this.checksumValid = checksumValid;
        this.condition = condition;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public String getProtocol() {
        return protocol;
    }

    public int getSeqNum() {
        return seqNum;
    }

    public int getPayloadBytes() {
        return payloadBytes;
    }

    public int getLost() {
        return lost;
    }

    public double getRttMs() {
        return rttMs;
    }

    public double getThroughputKBps() {
        return throughputKBps;
    }

    public String getChecksumValid() {
        return checksumValid;
    }

    public String getCondition() {
        return condition;
    }
}
