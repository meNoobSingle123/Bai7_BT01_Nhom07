package nhom07.bt01.protocol;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import nhom07.bt01.model.FileTransferMeta;

/**
 * Binary encoder/decoder (Big-Endian) for Group 07's G071 TCP and UDP protocols.
 * Validates the 4-byte "G071" magic header on every incoming packet/frame and logs drops.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public final class PacketCodec {

    private PacketCodec() {
    }

    /**
     * Checks whether the first 4 bytes equal ASCII "G071".
     */
    public static boolean hasValidMagic(byte[] data, int offset, int length) {
        if (data == null || length < ProtocolConstants.MAGIC_LENGTH || offset + ProtocolConstants.MAGIC_LENGTH > data.length) {
            return false;
        }
        for (int i = 0; i < ProtocolConstants.MAGIC_LENGTH; i++) {
            if (data[offset + i] != ProtocolConstants.MAGIC_BYTES[i]) {
                return false;
            }
        }
        return true;
    }

    // ==================== UDP CODEC (Port 6071) ====================

    /**
     * Encodes a UDP datagram:
     * [magic:4][type:1][seq:4][timestampNanos:8][payloadLen:2][payload:N]
     */
    public static byte[] encodeUdp(byte type, int seq, long timestampNanos, String payload) {
        byte[] payloadBytes = (payload == null) ? new byte[0] : payload.getBytes(StandardCharsets.UTF_8);
        if (payloadBytes.length > 0xFFFF) {
            throw new IllegalArgumentException("UDP payload exceeds 65535 bytes: " + payloadBytes.length);
        }
        ByteBuffer buffer = ByteBuffer.allocate(ProtocolConstants.UDP_HEADER_SIZE + payloadBytes.length);
        buffer.order(ByteOrder.BIG_ENDIAN);
        buffer.put(ProtocolConstants.MAGIC_BYTES);
        buffer.put(type);
        buffer.putInt(seq);
        buffer.putLong(timestampNanos);
        buffer.putShort((short) payloadBytes.length);
        buffer.put(payloadBytes);
        return buffer.array();
    }

    /**
     * Decodes and validates a UDP datagram. Invalid packets are dropped and logged.
     */
    public static Optional<UdpPacketData> decodeUdp(byte[] raw, int length, String sourceIp, int sourcePort) {
        String endpoint = sourceIp + ":" + sourcePort;
        if (raw == null || length < ProtocolConstants.UDP_HEADER_SIZE) {
            InvalidPacketLogger.logInvalidPacket("UDP", endpoint,
                    "Packet too short (" + length + " < " + ProtocolConstants.UDP_HEADER_SIZE + ")", raw, length);
            return Optional.empty();
        }
        if (!hasValidMagic(raw, 0, length)) {
            InvalidPacketLogger.logInvalidPacket("UDP", endpoint,
                    "Invalid magic header (expected " + ProtocolConstants.MAGIC_HEADER + ")", raw, length);
            return Optional.empty();
        }

        ByteBuffer buffer = ByteBuffer.wrap(raw, 0, length).order(ByteOrder.BIG_ENDIAN);
        buffer.position(ProtocolConstants.MAGIC_LENGTH);
        byte type = buffer.get();
        int seq = buffer.getInt();
        long timestampNanos = buffer.getLong();
        int payloadLen = Short.toUnsignedInt(buffer.getShort());

        if (ProtocolConstants.UDP_HEADER_SIZE + payloadLen > length) {
            InvalidPacketLogger.logInvalidPacket("UDP", endpoint,
                    "Declared payload length " + payloadLen + " exceeds datagram length " + length, raw, length);
            return Optional.empty();
        }

        byte[] payloadBytes = new byte[payloadLen];
        buffer.get(payloadBytes);
        String payload = new String(payloadBytes, StandardCharsets.UTF_8);
        return Optional.of(new UdpPacketData(type, seq, timestampNanos, payload, sourceIp, sourcePort));
    }

    // ==================== TCP FRAME CODEC (Port 6070) ====================

    /**
     * Writes a length-prefixed TCP frame:
     * [magic:4][type:1][payloadLen:4][payload:N]
     */
    public static void writeTcpFrame(DataOutputStream out, byte type, byte[] payload) throws IOException {
        byte[] safePayload = (payload == null) ? new byte[0] : payload;
        if (safePayload.length > ProtocolConstants.MAX_TCP_PAYLOAD_BYTES) {
            throw new IOException("TCP payload exceeds max allowed size: " + safePayload.length);
        }
        out.write(ProtocolConstants.MAGIC_BYTES);
        out.writeByte(type);
        out.writeInt(safePayload.length);
        if (safePayload.length > 0) {
            out.write(safePayload);
        }
        out.flush();
    }

    /**
     * Reads and validates one TCP frame.
     * Throws EOFException if the peer closed the stream cleanly before any header byte was read.
     * Returns Optional.empty() and logs when the magic header or length is invalid.
     */
    public static Optional<TcpFrame> readTcpFrame(DataInputStream in, String remoteEndpoint) throws IOException {
        byte[] magic = new byte[ProtocolConstants.MAGIC_LENGTH];
        int first = in.read();
        if (first == -1) {
            throw new EOFException("Peer closed TCP stream cleanly");
        }
        magic[0] = (byte) first;
        in.readFully(magic, 1, ProtocolConstants.MAGIC_LENGTH - 1);

        if (!hasValidMagic(magic, 0, magic.length)) {
            InvalidPacketLogger.logInvalidPacket("TCP", remoteEndpoint,
                    "Invalid magic header (expected " + ProtocolConstants.MAGIC_HEADER + ")", magic, magic.length);
            return Optional.empty();
        }

        byte type = in.readByte();
        int payloadLen = in.readInt();
        if (payloadLen < 0 || payloadLen > ProtocolConstants.MAX_TCP_PAYLOAD_BYTES) {
            InvalidPacketLogger.logInvalidPacket("TCP", remoteEndpoint,
                    "Invalid TCP payload length: " + payloadLen, magic, magic.length);
            return Optional.empty();
        }

        byte[] payload = new byte[payloadLen];
        if (payloadLen > 0) {
            in.readFully(payload);
        }
        return Optional.of(new TcpFrame(type, payload));
    }

    // ==================== TCP PAYLOAD HELPERS ====================

    public static byte[] encodeChatPayload(String senderName, long sentAtNanos, String message) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            writeUtfShort(dos, senderName);
            dos.writeLong(sentAtNanos);
            writeUtfInt(dos, message);
        }
        return baos.toByteArray();
    }

    public static DecodedChat decodeChatPayload(byte[] payload) throws IOException {
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(payload))) {
            String senderName = readUtfShort(dis);
            long sentAtNanos = dis.readLong();
            String message = readUtfInt(dis);
            return new DecodedChat(senderName, sentAtNanos, message);
        }
    }

    public static byte[] encodeChatAckPayload(long sentAtNanos, byte status) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(9).order(ByteOrder.BIG_ENDIAN);
        buf.putLong(sentAtNanos);
        buf.put(status);
        return buf.array();
    }

    public static byte[] encodeFileMetaPayload(FileTransferMeta meta) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            writeUtfShort(dos, meta.senderName());
            writeUtfShort(dos, meta.fileName());
            dos.writeLong(meta.fileSize());
            writeUtfShort(dos, meta.checksumAlgorithm());
            writeUtfShort(dos, meta.checksumHex());
        }
        return baos.toByteArray();
    }

    public static FileTransferMeta decodeFileMetaPayload(byte[] payload) throws IOException {
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(payload))) {
            String senderName = readUtfShort(dis);
            String fileName = readUtfShort(dis);
            long fileSize = dis.readLong();
            String algo = readUtfShort(dis);
            String checksumHex = readUtfShort(dis);
            return new FileTransferMeta(senderName, fileName, fileSize, algo, checksumHex);
        }
    }

    public static byte[] encodeFileAckPayload(byte status, String info) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(baos)) {
            dos.writeByte(status);
            writeUtfShort(dos, info == null ? "" : info);
        }
        return baos.toByteArray();
    }

    public static DecodedFileAck decodeFileAckPayload(byte[] payload) throws IOException {
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(payload))) {
            byte status = dis.readByte();
            String info = readUtfShort(dis);
            return new DecodedFileAck(status, info);
        }
    }

    public static byte[] encodeTcpPingPayload(int seq, long sentAtNanos) {
        ByteBuffer buf = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN);
        buf.putInt(seq);
        buf.putLong(sentAtNanos);
        return buf.array();
    }

    private static void writeUtfShort(DataOutputStream dos, String text) throws IOException {
        byte[] bytes = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 0xFFFF) {
            throw new IOException("UTF string too long for uint16: " + bytes.length);
        }
        dos.writeShort(bytes.length);
        dos.write(bytes);
    }

    private static String readUtfShort(DataInputStream dis) throws IOException {
        int len = dis.readUnsignedShort();
        byte[] bytes = new byte[len];
        dis.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void writeUtfInt(DataOutputStream dos, String text) throws IOException {
        byte[] bytes = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        dos.writeInt(bytes.length);
        dos.write(bytes);
    }

    private static String readUtfInt(DataInputStream dis) throws IOException {
        int len = dis.readInt();
        if (len < 0 || len > ProtocolConstants.MAX_TCP_PAYLOAD_BYTES) {
            throw new IOException("Invalid UTF string length: " + len);
        }
        byte[] bytes = new byte[len];
        dis.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public record DecodedChat(String senderName, long sentAtNanos, String message) {
    }

    public record DecodedFileAck(byte status, String info) {
    }
}
