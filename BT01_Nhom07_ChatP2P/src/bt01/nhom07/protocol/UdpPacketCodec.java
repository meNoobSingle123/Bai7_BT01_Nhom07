package bt01.nhom07.protocol;

import bt01.nhom07.model.PeerInfo;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Định dạng gói tin UDP Nhóm 07 (Big-Endian / Network Byte Order):
 * [0..3]   4 bytes  Magic = "G071" (0x47 0x30 0x37 0x31)
 * [4]      1 byte   MsgType (0x01..0x06)
 * [5..8]   4 bytes  SeqNum (uint32)
 * [9..16]  8 bytes  Timestamp (int64, epoch ms)
 * [17..18] 2 bytes  PayloadLen (uint16)
 * [19..]   N bytes  Payload
 */
public final class UdpPacketCodec {

    public static final int HEADER_SIZE = 19;

    private UdpPacketCodec() {
    }

    public static class UdpMessage {
        public final byte msgType;
        public final int seqNum;
        public final long timestamp;
        public final byte[] payload;

        public UdpMessage(byte msgType, int seqNum, long timestamp, byte[] payload) {
            this.msgType = msgType;
            this.seqNum = seqNum;
            this.timestamp = timestamp;
            this.payload = payload;
        }
    }

    public static class PeerAnnouncement {
        public final int tcpPort;
        public final String name;
        public final String advertisedIp;

        public PeerAnnouncement(int tcpPort, String name, String advertisedIp) {
            this.tcpPort = tcpPort;
            this.name = name;
            this.advertisedIp = advertisedIp;
        }
    }

    public static byte[] encode(byte msgType, int seqNum, long timestamp, byte[] payload) throws IOException {
        byte[] safePayload = payload == null ? new byte[0] : payload;
        if (safePayload.length > 65000) {
            throw new IllegalArgumentException("UDP payload quá lớn: " + safePayload.length);
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream(HEADER_SIZE + safePayload.length);
        DataOutputStream dos = new DataOutputStream(baos);
        dos.write(ProtocolConstants.MAGIC_BYTES);
        dos.writeByte(msgType);
        dos.writeInt(seqNum);
        dos.writeLong(timestamp);
        dos.writeShort(safePayload.length);
        dos.write(safePayload);
        dos.flush();
        return baos.toByteArray();
    }

    public static UdpMessage decode(byte[] raw, int length) throws InvalidMagicException, IOException {
        if (!ProtocolConstants.isValidMagic(raw, 0, length)) {
            throw new InvalidMagicException(ProtocolConstants.formatMagicPreview(raw, 0, length));
        }
        if (length < HEADER_SIZE) {
            throw new IOException("Gói UDP quá ngắn (" + length + " bytes < " + HEADER_SIZE + ")");
        }
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(raw, 0, length));
        dis.skipBytes(4); // Đã kiểm tra Magic G071
        byte msgType = dis.readByte();
        int seqNum = dis.readInt();
        long timestamp = dis.readLong();
        int payloadLen = dis.readUnsignedShort();
        if (HEADER_SIZE + payloadLen > length) {
            throw new IOException("Độ dài payload UDP không khớp: khai báo " + payloadLen
                    + ", thực tế còn " + (length - HEADER_SIZE));
        }
        byte[] payload = new byte[payloadLen];
        dis.readFully(payload);
        return new UdpMessage(msgType, seqNum, timestamp, payload);
    }

    public static byte[] encodePeerAnnouncement(int tcpPort, String name, String advertisedIp) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeShort(tcpPort);
        writeShortString(dos, name == null ? "Unknown" : name);
        writeShortString(dos, advertisedIp == null ? "" : advertisedIp);
        dos.flush();
        return baos.toByteArray();
    }

    public static PeerAnnouncement decodePeerAnnouncement(byte[] payload) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(payload));
        int tcpPort = dis.readUnsignedShort();
        String name = readShortString(dis);
        String advertisedIp = readShortString(dis);
        return new PeerAnnouncement(tcpPort, name, advertisedIp);
    }

    public static byte[] encodeRegistryList(List<PeerInfo> peers) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeShort(peers.size());
        long now = System.currentTimeMillis();
        for (PeerInfo p : peers) {
            writeShortString(dos, p.getName());
            writeShortString(dos, p.getIp());
            dos.writeShort(p.getTcpPort());
            long ageMs = Math.max(0L, now - p.getLastSeenMillis());
            dos.writeInt((int) Math.min(ageMs, Integer.MAX_VALUE));
        }
        dos.flush();
        return baos.toByteArray();
    }

    public static List<PeerInfo> decodeRegistryList(byte[] payload) throws IOException {
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(payload));
        int count = dis.readUnsignedShort();
        List<PeerInfo> list = new ArrayList<>(count);
        long now = System.currentTimeMillis();
        for (int i = 0; i < count; i++) {
            String name = readShortString(dis);
            String ip = readShortString(dis);
            int tcpPort = dis.readUnsignedShort();
            int ageMs = dis.readInt();
            list.add(new PeerInfo(name, ip, tcpPort, "Registry", now - Math.max(0, ageMs)));
        }
        return list;
    }

    private static void writeShortString(DataOutputStream dos, String s) throws IOException {
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        dos.writeShort(bytes.length);
        dos.write(bytes);
    }

    private static String readShortString(DataInputStream dis) throws IOException {
        int len = dis.readUnsignedShort();
        byte[] bytes = new byte[len];
        dis.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
