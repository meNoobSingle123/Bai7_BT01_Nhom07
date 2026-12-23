package nhom07.bt01.tcp;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.TcpFrame;

/**
 * TCP client for 1-on-1 chat messaging and TCP RTT ping probing (port 6070).
 * Uses System.nanoTime() on the sender side for accurate round-trip measurements.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public class TcpChatClient {

    public record ChatSendResult(boolean acknowledged, double rttMs) {
    }

    /**
     * Sends a 1-on-1 chat message over TCP and waits for CHAT_ACK.
     */
    public ChatSendResult sendChatMessage(String targetIp, int targetPort, String senderName, String content) throws IOException {
        long startNanos = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(targetIp, targetPort), ProtocolConstants.TCP_CONNECT_TIMEOUT_MS);
            socket.setSoTimeout(ProtocolConstants.TCP_READ_TIMEOUT_MS);

            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));

            byte[] payload = PacketCodec.encodeChatPayload(senderName, startNanos, content);
            PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_CHAT_MSG, payload);

            Optional<TcpFrame> reply = PacketCodec.readTcpFrame(in, targetIp + ":" + targetPort);
            double rttMs = (System.nanoTime() - startNanos) / 1_000_000.0;
            boolean acked = reply.isPresent() && reply.get().type() == ProtocolConstants.TCP_CHAT_ACK;
            return new ChatSendResult(acked, rttMs);
        }
    }

    /**
     * Connects over TCP and exchanges a G071 TCP_PING frame to measure handshake + RTT
     * (used by TV4 when comparing TCP discovery vs UDP discovery).
     */
    public double pingPeer(String targetIp, int targetPort, int seq, int timeoutMs) throws IOException {
        long startNanos = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(targetIp, targetPort), timeoutMs);
            socket.setSoTimeout(timeoutMs);

            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));

            byte[] pingPayload = PacketCodec.encodeTcpPingPayload(seq, startNanos);
            PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_PING, pingPayload);

            Optional<TcpFrame> echo = PacketCodec.readTcpFrame(in, targetIp + ":" + targetPort);
            if (echo.isEmpty() || echo.get().type() != ProtocolConstants.TCP_PING) {
                throw new IOException("Invalid TCP_PING reply from " + targetIp + ":" + targetPort);
            }
            return (System.nanoTime() - startNanos) / 1_000_000.0;
        }
    }

    /**
     * Sends a TCP frame with an invalid magic header ("G999") to verify that the
     * receiving TcpServer drops and logs it in InvalidPacketLogger.
     */
    public void sendInvalidMagicTest(String targetIp, int targetPort) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(targetIp, targetPort), ProtocolConstants.TCP_CONNECT_TIMEOUT_MS);
            socket.getOutputStream().write("G999_INVALID_TCP_TEST".getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
        }
    }
}
