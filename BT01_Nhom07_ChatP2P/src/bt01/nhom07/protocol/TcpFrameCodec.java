package bt01.nhom07.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Định dạng khung tin TCP Nhóm 07 (Big-Endian / Network Byte Order):
 * [0..3]   4 bytes  Magic = "G071" (0x47 0x30 0x37 0x31)
 * [4]      1 byte   MsgType (0x10..0x31)
 * [5..8]   4 bytes  SeqNum (uint32)
 * [9..16]  8 bytes  Timestamp (int64, epoch ms)
 * [17..20] 4 bytes  PayloadLen (uint32)
 * [21..]   N bytes  Payload
 */
public final class TcpFrameCodec {

    public static final int HEADER_SIZE = 21;

    private TcpFrameCodec() {
    }

    public static class TcpFrame {
        public final byte msgType;
        public final int seqNum;
        public final long timestamp;
        public final byte[] payload;

        public TcpFrame(byte msgType, int seqNum, long timestamp, byte[] payload) {
            this.msgType = msgType;
            this.seqNum = seqNum;
            this.timestamp = timestamp;
            this.payload = payload;
        }
    }

    public static class ChatPayload {
        public final String senderName;
        public final String message;

        public ChatPayload(String senderName, String message) {
            this.senderName = senderName;
            this.message = message;
        }
    }

    public static class FileMetaPayload {
        public final String senderName;
        public final String fileName;
        public final long fileSize;
        public final String sha256Hex;
        public final String md5Hex;
        public final int chunkSize;

        public FileMetaPayload(String senderName, String fileName, long fileSize,
                               String sha256Hex, String md5Hex, int chunkSize) {
            this.senderName = senderName;
            this.fileName = fileName;
            this.fileSize = fileSize;
            this.sha256Hex = sha256Hex;
            this.md5Hex = md5Hex;
            this.chunkSize = chunkSize;
        }
    }

    public static class FileVerifyPayload {
        public final boolean valid;
        public final String computedSha256;
        public final String computedMd5;

        public FileVerifyPayload(boolean valid, String computedSha256, String computedMd5) {
            this.valid = valid;
            this.computedSha256 = computedSha256;
            this.computedMd5 = computedMd5;
        }
    }

    public static void writeFrame(DataOutputStream out, byte msgType, int seqNum,
                                  long timestamp, byte[] payload) throws IOException {
        byte[] safePayload = payload == null ? new byte[0] : payload;
        out.write(ProtocolConstants.MAGIC_BYTES);
        out.writeByte(msgType);
        out.writeInt(seqNum);
        out.writeLong(timestamp);
        out.writeInt(safePayload.length);
        if (safePayload.length > 0) {
            out.write(safePayload);
        }
        out.flush();
    }

    /**
     * Đọc một khung tin TCP. Trả về null nếu đầu kia đóng kết nối bình thường.
     */
    public static TcpFrame readFrame(DataInputStream in) throws InvalidMagicException, IOException {
        int firstByte = in.read();
        if (firstByte == -1) {
            return null;
        }
        byte[] magic = new byte[4];
        magic[0] = (byte) firstByte;
        int filled = 1;
        while (filled < 4) {
            int b = in.read();
            if (b == -1) {
                throw new InvalidMagicException(ProtocolConstants.formatMagicPreview(magic, 0, filled));
            }
            magic[filled++] = (byte) b;
        }
        if (!ProtocolConstants.isValidMagic(magic, 0, 4)) {
            throw new InvalidMagicException(ProtocolConstants.formatMagicPreview(magic, 0, 4));
        }
        byte msgType = in.readByte();
        int seqNum = in.readInt();
        long timestamp = in.readLong();
        int payloadLen = in.readInt();
        if (payloadLen < 0 || payloadLen > ProtocolConstants.MAX_TCP_PAYLOAD_SIZE) {
            throw new IOException("Kích thước payload TCP không hợp lệ: " + payloadLen);
        }
        byte[] payload = new byte[payloadLen];
        if (payloadLen > 0) {
            try {
                in.readFully(payload);
            } catch (EOFException eof) {
                throw new IOException("Kết nối TCP bị ngắt giữa chừng khi đang đọc payload", eof);
            }
        }
        return new TcpFrame(msgType, seqNum, timestamp, payload);
    }

    public static byte[] encodeChat(String senderName, String message) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        writeString(dos, senderName == null ? "Unknown" : senderName);
        writeString(dos, message == null ? "" : message);
        dos.flush();
        return baos.toByteArray();
    }

    public static ChatPayload decodeChat(byte[] payload) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(payload));
        String senderName = readString(dis);
        String message = readString(dis);
        return new ChatPayload(senderName, message);
    }

    public static byte[] encodeFileMeta(FileMetaPayload meta) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        writeString(dos, meta.senderName);
        writeString(dos, meta.fileName);
        dos.writeLong(meta.fileSize);
        writeString(dos, meta.sha256Hex);
        writeString(dos, meta.md5Hex);
        dos.writeInt(meta.chunkSize);
        dos.flush();
        return baos.toByteArray();
    }

    public static FileMetaPayload decodeFileMeta(byte[] payload) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(payload));
        String senderName = readString(dis);
        String fileName = readString(dis);
        long fileSize = dis.readLong();
        String sha256 = readString(dis);
        String md5 = readString(dis);
        int chunkSize = dis.readInt();
        return new FileMetaPayload(senderName, fileName, fileSize, sha256, md5, chunkSize);
    }

    public static byte[] encodeFileVerify(boolean valid, String sha256, String md5) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeBoolean(valid);
        writeString(dos, sha256 == null ? "" : sha256);
        writeString(dos, md5 == null ? "" : md5);
        dos.flush();
        return baos.toByteArray();
    }

    public static FileVerifyPayload decodeFileVerify(byte[] payload) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(payload));
        boolean valid = dis.readBoolean();
        String sha256 = readString(dis);
        String md5 = readString(dis);
        return new FileVerifyPayload(valid, sha256, md5);
    }

    private static void writeString(DataOutputStream dos, String s) throws IOException {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        dos.writeInt(bytes.length);
        dos.write(bytes);
    }

    private static String readString(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        byte[] bytes = new byte[len];
        dis.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
