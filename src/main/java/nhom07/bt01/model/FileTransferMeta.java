package nhom07.bt01.model;

/**
 * Metadata sent prior to file chunks over TCP port 6070.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public record FileTransferMeta(
        String senderName,
        String fileName,
        long fileSize,
        String checksumAlgorithm,
        String checksumHex
) {
}
