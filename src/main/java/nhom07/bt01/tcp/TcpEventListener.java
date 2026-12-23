package nhom07.bt01.tcp;

import java.nio.file.Path;
import nhom07.bt01.model.ChatMessage;
import nhom07.bt01.model.FileTransferMeta;
import nhom07.bt01.model.FileTransferProgress;

/**
 * Callback interface delivered by TcpServer to the UI layer (TV3) or console test runner.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public interface TcpEventListener {

    void onChatMessageReceived(ChatMessage message);

    void onFileProgress(FileTransferProgress progress);

    void onFileReceived(FileTransferMeta meta, Path savedFile, boolean checksumValid, String computedChecksum);

    default void onTcpError(String context, Exception error) {
        System.err.println("[TCP-ERROR] " + context + ": " + error.getMessage());
    }
}
