package nhom07.bt01.model;

/**
 * One 1-on-1 chat message exchanged over TCP port 6070.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public record ChatMessage(
        String senderName,
        String senderIp,
        String content,
        long sentAtNanos,
        long receivedAtMillis
) {
}
