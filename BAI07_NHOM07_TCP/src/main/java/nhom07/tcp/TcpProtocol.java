package nhom07.tcp;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Dinh nghia giao thuc khung tin (frame) TCP cho Nhom 07 - De BT01.
 * Cau truc moi frame:
 *   [4 byte ASCII Magic "G071"] [1 byte Type] [4 byte PayloadLength] [Payload bytes]
 *
 * Sinh vien phu trach: Nguyen Phan Viet Hoang
 * MSSV               : 2380600732
 * Lop                : 23DTHE4
 */
public final class TcpProtocol {

    public static final int DEFAULT_TCP_PORT = 6070;
    public static final int DEFAULT_UDP_PORT = 6071;
    public static final String MAGIC_STRING = "G071";
    public static final byte[] MAGIC_BYTES = MAGIC_STRING.getBytes(StandardCharsets.US_ASCII);

    // Kich thuoc toi da 1 frame (1 MB) de tranh tran bo nho neu gap goi loi
    public static final int MAX_PAYLOAD_SIZE = 1024 * 1024;
    // Kich thuoc moi khoi du lieu tep gui trong 1 frame FILE_CHUNK (16 KB)
    public static final int FILE_CHUNK_SIZE = 16 * 1024;

    // Cac loai goi tin TCP
    public static final byte TYPE_HELLO = 0x01;
    public static final byte TYPE_CHAT = 0x02;
    public static final byte TYPE_FILE_META = 0x03;
    public static final byte TYPE_FILE_CHUNK = 0x04;
    public static final byte TYPE_FILE_ACK = 0x05;
    public static final byte TYPE_PROBE_REQ = 0x06;
    public static final byte TYPE_PROBE_RES = 0x07;

    private TcpProtocol() {
    }

    public static final class TcpFrame {
        public final byte type;
        public final byte[] payload;

        public TcpFrame(byte type, byte[] payload) {
            this.type = type;
            this.payload = payload;
        }
    }

    public static final class InvalidMagicException extends IOException {
        private final String receivedMagic;

        public InvalidMagicException(String receivedMagic) {
            super("Sai ma dinh danh goi tin TCP. Mong doi: " + MAGIC_STRING + ", nhan duoc: " + receivedMagic);
            this.receivedMagic = receivedMagic;
        }

        public String getReceivedMagic() {
            return receivedMagic;
        }
    }

    /**
     * Ghi 1 frame hoan chinh bat dau bang 4 byte "G071".
     */
    public static void writeFrame(DataOutputStream dos, byte type, byte[] payload) throws IOException {
        byte[] safePayload = (payload != null) ? payload : new byte[0];
        if (safePayload.length > MAX_PAYLOAD_SIZE) {
            throw new IOException("Payload vuot qua kich thuoc cho phep: " + safePayload.length);
        }
        dos.write(MAGIC_BYTES);
        dos.writeByte(type);
        dos.writeInt(safePayload.length);
        if (safePayload.length > 0) {
            dos.write(safePayload);
        }
        dos.flush();
    }

    /**
     * Doc va kiem tra 4 byte dinh danh "G071" truoc khi doc noi dung frame.
     * Neu sai ma dinh danh -> nem InvalidMagicException de loai bo va ghi log.
     */
    public static TcpFrame readFrame(DataInputStream dis) throws IOException {
        byte[] magic = new byte[4];
        dis.readFully(magic);

        if (!Arrays.equals(magic, MAGIC_BYTES)) {
            String received = toPrintableAscii(magic);
            throw new InvalidMagicException(received);
        }

        byte type = dis.readByte();
        int payloadLen = dis.readInt();
        if (payloadLen < 0 || payloadLen > MAX_PAYLOAD_SIZE) {
            throw new IOException("Do dai payload khong hop le: " + payloadLen);
        }

        byte[] payload = new byte[payloadLen];
        if (payloadLen > 0) {
            dis.readFully(payload);
        }
        return new TcpFrame(type, payload);
    }

    public static byte[] buildHelloPayload(String displayName, int listenTcpPort) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeUTF(displayName);
            dos.writeInt(listenTcpPort);
        }
        return baos.toByteArray();
    }

    public static byte[] buildChatPayload(String senderName, long timestampMs, String message) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeUTF(senderName);
            dos.writeLong(timestampMs);
            dos.writeUTF(message);
        }
        return baos.toByteArray();
    }

    public static byte[] buildFileMetaPayload(String transferId, String senderName, String fileName,
                                              long fileSize, String sha256Hex) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeUTF(transferId);
            dos.writeUTF(senderName);
            dos.writeUTF(fileName);
            dos.writeLong(fileSize);
            dos.writeUTF(sha256Hex);
        }
        return baos.toByteArray();
    }

    public static byte[] buildFileChunkPayload(String transferId, int chunkIndex, byte[] data, int length) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(length + 64);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeUTF(transferId);
            dos.writeInt(chunkIndex);
            dos.writeInt(length);
            dos.write(data, 0, length);
        }
        return baos.toByteArray();
    }

    public static byte[] buildFileAckPayload(String transferId, boolean checksumValid,
                                             String computedSha256, String note) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeUTF(transferId);
            dos.writeBoolean(checksumValid);
            dos.writeUTF(computedSha256);
            dos.writeUTF(note);
        }
        return baos.toByteArray();
    }

    public static byte[] buildProbeReqPayload(int seq, long sentNanoTime) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(16);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeInt(seq);
            dos.writeLong(sentNanoTime);
        }
        return baos.toByteArray();
    }

    public static byte[] buildProbeResPayload(int seq, long sentNanoTime, String peerName) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeInt(seq);
            dos.writeLong(sentNanoTime);
            dos.writeUTF(peerName);
        }
        return baos.toByteArray();
    }

    private static String toPrintableAscii(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            int v = b & 0xFF;
            if (v >= 32 && v <= 126) {
                sb.append((char) v);
            } else {
                sb.append(String.format("\\x%02X", v));
            }
        }
        return sb.toString();
    }
}
