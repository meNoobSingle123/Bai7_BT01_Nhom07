package nhom07.bt01.model;

/**
 * Progress snapshot reported during TCP file sending or receiving.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public record FileTransferProgress(
        String fileName,
        long bytesTransferred,
        long totalBytes,
        boolean outgoing,
        String statusMessage
) {

    public int percent() {
        if (totalBytes <= 0) {
            return 100;
        }
        return (int) Math.min(100L, (bytesTransferred * 100L) / totalBytes);
    }
}
