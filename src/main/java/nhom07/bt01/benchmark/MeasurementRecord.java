package nhom07.bt01.benchmark;

/**
 * Single measurement record captured during TCP/UDP benchmarking (0% and 10% packet loss).
 *
 * @author Nguyen Bui Minh Phi (TV4 - Group 07)
 */
public record MeasurementRecord(
        String timestamp,
        String protocol,
        int seqNum,
        int payloadBytes,
        int lost,
        double rttMs,
        double throughputKBps,
        String checksumValid,
        String condition
) {
}
