package bt01.nhom07.protocol;

import java.nio.charset.StandardCharsets;

/**
 * Tham số bắt buộc của Nhóm 07 theo đề bài BT01:
 * - Mã nhóm: 07
 * - Cổng TCP = 6000 + 10 * 7 = 6070
 * - Cổng UDP = 6070 + 1 = 6071
 * - 4 byte định danh: "G" + "07" + "1" = "G071" (0x47 0x30 0x37 0x31)
 * - Tỉ lệ mất gói giả lập Clumsy = 5% * ((7 mod 3) + 1) = 10%
 */
public final class ProtocolConstants {

    public static final int GROUP_ID = 7;
    public static final String GROUP_CODE = "07";
    public static final String VERSION = "1";

    public static final String MAGIC_STRING = "G" + GROUP_CODE + VERSION; // "G071"
    public static final byte[] MAGIC_BYTES = MAGIC_STRING.getBytes(StandardCharsets.US_ASCII);

    public static final int DEFAULT_TCP_PORT = 6000 + 10 * GROUP_ID; // 6070
    public static final int DEFAULT_UDP_PORT = DEFAULT_TCP_PORT + 1; // 6071
    public static final int DEFAULT_REGISTRY_PORT = DEFAULT_UDP_PORT; // 6071
    public static final int CLUMSY_LOSS_PERCENT = 5 * ((GROUP_ID % 3) + 1); // 10%

    public static final long HEARTBEAT_INTERVAL_MS = 3000L; // Gửi mỗi 3 giây
    public static final long PEER_TIMEOUT_MS = 10000L;      // Xóa sau 10 giây không nghe thấy
    public static final int FILE_CHUNK_SIZE = 32 * 1024;    // 32 KB mỗi chunk TCP
    public static final int MAX_UDP_PACKET_SIZE = 65507;
    public static final int MAX_TCP_PAYLOAD_SIZE = 16 * 1024 * 1024;

    // Mã loại gói tin UDP (1 byte)
    public static final byte UDP_HELLO = 0x01;        // Broadcast "tôi đang online"
    public static final byte UDP_REG_REGISTER = 0x02; // Báo danh lên Registry Server
    public static final byte UDP_REG_QUERY = 0x03;    // Tra cứu danh sách từ Registry
    public static final byte UDP_REG_RESPONSE = 0x04; // Danh sách thành viên trả về
    public static final byte UDP_PROBE_PING = 0x05;   // Gói đo đạc UDP (Clumsy 10%)
    public static final byte UDP_PROBE_PONG = 0x06;   // Phản hồi đo đạc UDP

    // Mã loại khung tin TCP (1 byte)
    public static final byte TCP_CHAT_MSG = 0x10;     // Tin nhắn chat 1-1
    public static final byte TCP_CHAT_ACK = 0x11;     // Xác nhận tin nhắn chat
    public static final byte TCP_FILE_META = 0x20;    // Thông tin tệp (tên, kích thước, SHA-256)
    public static final byte TCP_FILE_CHUNK = 0x21;   // Khối dữ liệu tệp
    public static final byte TCP_FILE_END = 0x22;     // Kết thúc truyền tệp
    public static final byte TCP_FILE_VERIFY = 0x23;  // Kết quả đối chiếu Checksum
    public static final byte TCP_PROBE_PING = 0x30;   // Gói đo đạc TCP (Clumsy 10%)
    public static final byte TCP_PROBE_PONG = 0x31;   // Phản hồi đo đạc TCP

    private ProtocolConstants() {
    }

    public static boolean isValidMagic(byte[] data, int offset, int length) {
        if (data == null || length < MAGIC_BYTES.length || offset + MAGIC_BYTES.length > data.length) {
            return false;
        }
        for (int i = 0; i < MAGIC_BYTES.length; i++) {
            if (data[offset + i] != MAGIC_BYTES[i]) {
                return false;
            }
        }
        return true;
    }

    public static String formatMagicPreview(byte[] data, int offset, int length) {
        if (data == null || length <= 0) {
            return "<rỗng>";
        }
        int count = Math.min(4, Math.min(length, data.length - offset));
        StringBuilder hex = new StringBuilder();
        StringBuilder ascii = new StringBuilder();
        for (int i = 0; i < count; i++) {
            byte b = data[offset + i];
            if (i > 0) {
                hex.append(' ');
            }
            hex.append(String.format("%02X", b));
            if (b >= 32 && b <= 126) {
                ascii.append((char) b);
            } else {
                ascii.append('.');
            }
        }
        return "'" + ascii + "' [HEX: " + hex + "]";
    }
}
