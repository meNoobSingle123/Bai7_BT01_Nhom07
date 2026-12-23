package nhom07.bt01.protocol;

/**
 * Decoded UDP packet conforming to the Group 07 G071 protocol.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public record UdpPacketData(
        byte type,
        int seq,
        long timestampNanos,
        String payload,
        String sourceIp,
        int sourcePort
) {
}
