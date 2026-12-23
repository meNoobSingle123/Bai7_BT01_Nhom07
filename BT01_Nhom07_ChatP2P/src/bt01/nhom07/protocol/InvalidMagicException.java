package bt01.nhom07.protocol;

/**
 * Ngoại lệ phát sinh khi gói tin UDP/TCP không bắt đầu bằng 4 byte định danh G071.
 */
public class InvalidMagicException extends Exception {

    private final String receivedPreview;

    public InvalidMagicException(String receivedPreview) {
        super("Sai định danh gói tin! Yêu cầu '" + ProtocolConstants.MAGIC_STRING
                + "', thực nhận: " + receivedPreview);
        this.receivedPreview = receivedPreview;
    }

    public String getReceivedPreview() {
        return receivedPreview;
    }
}
