package nhom07.tcp;

import java.io.File;

/**
 * Giao dien Callback de module Giao dien Swing (hoac CLI) lang nghe su kien tu module TCP.
 * Ban lam Swing chi can implement interface nay va goi SwingUtilities.invokeLater(...) de cap nhat UI.
 *
 * Sinh vien phu trach: Nguyen Phan Viet Hoang
 * MSSV               : 2380600732
 * Lop                : 23DTHE4
 */
public interface TcpEventListener {

    void onPeerConnected(String peerId, String peerName, String remoteIp, int remotePort);

    void onPeerDisconnected(String peerId, String peerName, String reason);

    void onChatMessageReceived(String peerId, String senderName, String message, long timestampMs);

    /**
     * Cap nhat thanh tien trinh (JProgressBar) khi gui hoac nhan tep.
     * @param direction "SEND" hoac "RECEIVE"
     * @param percent   0..100
     */
    void onFileProgress(String transferId, String fileName, String direction,
                        long transferredBytes, long totalBytes, int percent);

    /**
     * Thong bao khi hoan tat gui hoac nhan tep kem ket qua kiem tra SHA-256.
     */
    void onFileCompleted(String transferId, String fileName, String direction,
                         boolean checksumValid, String sha256Hex, File savedFile,
                         long elapsedMs, String message);

    /**
     * Thong bao khi co goi tin TCP sai dinh danh (khac "G071") bi loai bo.
     */
    void onInvalidPacket(String remoteAddress, String receivedMagic, String detail);

    void onLog(String message);
}
