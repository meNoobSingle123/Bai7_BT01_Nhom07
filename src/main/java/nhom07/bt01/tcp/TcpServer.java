package nhom07.bt01.tcp;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import nhom07.bt01.model.ChatMessage;
import nhom07.bt01.model.FileTransferMeta;
import nhom07.bt01.protocol.PacketCodec;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.protocol.TcpFrame;

/**
 * Multi-threaded TCP Server on port 6070 handling 1-on-1 chat, file transfer with checksum,
 * and TCP ping frames. Drops and logs any connection that sends an invalid G071 header.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public class TcpServer implements AutoCloseable {

    private final int port;
    private final Path receiveDirectory;
    private final TcpEventListener listener;
    private final FileTransferService fileTransferService;
    private final AtomicBoolean running = new AtomicBoolean(false);

    private ServerSocket serverSocket;
    private ExecutorService workerPool;
    private Thread acceptThread;

    public TcpServer(TcpEventListener listener) {
        this(ProtocolConstants.TCP_PORT, Path.of(ProtocolConstants.DEFAULT_RECEIVE_DIR), listener);
    }

    public TcpServer(int port, Path receiveDirectory, TcpEventListener listener) {
        this.port = port;
        this.receiveDirectory = receiveDirectory;
        this.listener = listener;
        this.fileTransferService = new FileTransferService();
    }

    public void start() throws IOException {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(port));

        workerPool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "tcp-worker-" + port);
            t.setDaemon(true);
            return t;
        });

        acceptThread = new Thread(this::acceptLoop, "tcp-accept-" + port);
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    public int getPort() {
        return port;
    }

    public boolean isRunning() {
        return running.get();
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                Socket client = serverSocket.accept();
                workerPool.submit(() -> handleClient(client));
            } catch (SocketException e) {
                if (running.get() && listener != null) {
                    listener.onTcpError("ServerSocket accept", e);
                }
                break;
            } catch (IOException e) {
                if (running.get() && listener != null) {
                    listener.onTcpError("ServerSocket accept", e);
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        String remoteIp = socket.getInetAddress().getHostAddress();
        String remoteEndpoint = remoteIp + ":" + socket.getPort();
        try (socket) {
            socket.setSoTimeout(ProtocolConstants.TCP_READ_TIMEOUT_MS);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

            Optional<TcpFrame> frameOpt = PacketCodec.readTcpFrame(in, remoteEndpoint);
            if (frameOpt.isEmpty()) {
                // Invalid G071 header already logged by PacketCodec -> drop connection immediately.
                return;
            }

            TcpFrame frame = frameOpt.get();
            switch (frame.type()) {
                case ProtocolConstants.TCP_CHAT_MSG -> handleChat(frame, remoteIp, out);
                case ProtocolConstants.TCP_FILE_META -> {
                    FileTransferMeta meta = PacketCodec.decodeFileMetaPayload(frame.payload());
                    fileTransferService.handleIncomingFile(meta, in, out, remoteEndpoint, receiveDirectory, listener);
                }
                case ProtocolConstants.TCP_PING -> PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_PING, frame.payload());
                default -> {
                    // Unknown frame type after valid magic: drop cleanly.
                    nhom07.bt01.protocol.InvalidPacketLogger.logInvalidPacket(
                            "TCP", remoteEndpoint, "Unknown TCP frame type: 0x" + String.format("%02X", frame.type()),
                            ProtocolConstants.MAGIC_BYTES, ProtocolConstants.MAGIC_LENGTH);
                }
            }
        } catch (EOFException ignored) {
            // Peer closed connection cleanly.
        } catch (IOException e) {
            if (running.get() && listener != null) {
                listener.onTcpError("Client " + remoteEndpoint, e);
            }
        }
    }

    private void handleChat(TcpFrame frame, String remoteIp, DataOutputStream out) throws IOException {
        PacketCodec.DecodedChat decoded = PacketCodec.decodeChatPayload(frame.payload());
        ChatMessage msg = new ChatMessage(
                decoded.senderName(),
                remoteIp,
                decoded.message(),
                decoded.sentAtNanos(),
                System.currentTimeMillis()
        );
        if (listener != null) {
            listener.onChatMessageReceived(msg);
        }
        byte[] ackPayload = PacketCodec.encodeChatAckPayload(decoded.sentAtNanos(), ProtocolConstants.STATUS_OK);
        PacketCodec.writeTcpFrame(out, ProtocolConstants.TCP_CHAT_ACK, ackPayload);
    }

    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
        }
        if (workerPool != null) {
            workerPool.shutdownNow();
        }
    }
}
