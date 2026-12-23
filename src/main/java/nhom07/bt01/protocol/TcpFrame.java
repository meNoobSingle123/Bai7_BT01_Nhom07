package nhom07.bt01.protocol;

/**
 * Decoded TCP frame conforming to the Group 07 G071 protocol.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public record TcpFrame(
        byte type,
        byte[] payload
) {
}
