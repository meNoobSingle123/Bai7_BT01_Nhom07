package nhom07.bt01.protocol;

import java.nio.charset.StandardCharsets;

/**
 * Shared protocol constants for Group 07 - BT01 (Self-Discovering Group Chat).
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public final class ProtocolConstants {

    public static final int GROUP_NUMBER = 7;
    public static final int PROTOCOL_VERSION = 1;

    /** TCP port = 6000 + 10 * 7 = 6070. */
    public static final int TCP_PORT = 6070;

    /** UDP port = TCP_PORT + 1 = 6071. */
    public static final int UDP_PORT = 6071;

    /** 4-byte ASCII magic header required at the start of every TCP & UDP packet. */
    public static final String MAGIC_HEADER = "G071";
    public static final byte[] MAGIC_BYTES = MAGIC_HEADER.getBytes(StandardCharsets.US_ASCII);
    public static final int MAGIC_LENGTH = 4;

    /** Simulated network packet loss rate = 5% * ((7 mod 3) + 1) = 10%. */
    public static final int SIMULATED_LOSS_PERCENT = 10;

    /** Peer discovery timing rules from BT01 specification. */
    public static final long DISCOVERY_INTERVAL_MS = 3_000L;
    public static final long PEER_TIMEOUT_MS = 10_000L;

    /** Binary header sizes (Big-Endian). */
    public static final int UDP_HEADER_SIZE = 19; // 4 magic + 1 type + 4 seq + 8 timestamp + 2 payloadLen
    public static final int TCP_HEADER_SIZE = 9;  // 4 magic + 1 type + 4 payloadLen

    public static final int MAX_UDP_PACKET_BYTES = 1400;
    public static final int MAX_TCP_PAYLOAD_BYTES = 16 * 1024 * 1024; // 16 MB per frame guard
    public static final int FILE_CHUNK_SIZE = 64 * 1024; // 64 KB chunks
    public static final int TCP_CONNECT_TIMEOUT_MS = 5_000;
    public static final int TCP_READ_TIMEOUT_MS = 30_000;

    public static final String DEFAULT_CHECKSUM_ALGO = "SHA-256";
    public static final String DEFAULT_RECEIVE_DIR = "received_files";

    // --- UDP Message Types (Port 6071) ---
    public static final byte UDP_HELLO = 0x01;
    public static final byte UDP_REGISTER = 0x02;
    public static final byte UDP_LIST_REQ = 0x03;
    public static final byte UDP_LIST_RES = 0x04;
    public static final byte UDP_PING_ECHO = 0x05;

    // --- TCP Frame Types (Port 6070) ---
    public static final byte TCP_CHAT_MSG = 0x10;
    public static final byte TCP_CHAT_ACK = 0x11;
    public static final byte TCP_FILE_META = 0x20;
    public static final byte TCP_FILE_DATA = 0x21;
    public static final byte TCP_FILE_ACK = 0x22;
    public static final byte TCP_PING = 0x30;

    // --- ACK Status Codes ---
    public static final byte STATUS_OK = 0x00;
    public static final byte STATUS_CHECKSUM_MISMATCH = 0x01;
    public static final byte STATUS_ERROR = 0x02;

    private ProtocolConstants() {
    }
}
