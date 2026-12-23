package nhom07.bt01.ui;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import nhom07.bt01.discovery.UdpRegistryServer;
import nhom07.bt01.model.PeerInfo;
import nhom07.bt01.network.NetworkInfoService;
import nhom07.bt01.protocol.ProtocolConstants;

/**
 * Swing window to manage TV2's UdpRegistryServer (port 6071) for 2-network Internet/VPN discovery.
 *
 * @author Nguyen Bui Minh Phi (TV4 - Group 07)
 */
public class RegistryServerFrame extends JFrame {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private final JTextField txtPort = new JTextField(String.valueOf(ProtocolConstants.UDP_PORT), 6);
    private final JButton btnStartStop = new JButton("Bật Registry Server");
    private final JLabel lblStatus = new JLabel("Trạng thái: ĐÃ DỪNG");
    private final DefaultTableModel peerModel = new DefaultTableModel(
            new Object[]{"Tên máy", "IP", "Cổng TCP", "Lần cuối thấy"}, 0) {
        @Override
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };
    private final JTextArea txtLog = new JTextArea(8, 60);

    private UdpRegistryServer registryServer;

    public RegistryServerFrame() {
        super("UDP Registry Server (Cổng 6071 - Nhóm 07 BT01)");
        initUi();
    }

    private void initUi() {
        setSize(720, 480);
        setLocationRelativeTo(null);
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 8));
        top.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        String preferredIp = new NetworkInfoService().pickPreferredIpv4();
        top.add(new JLabel("IP máy này (gợi ý): " + preferredIp));
        top.add(new JLabel(" | Cổng UDP:"));
        top.add(txtPort);
        top.add(btnStartStop);
        top.add(lblStatus);

        JTable tblPeers = new JTable(peerModel);
        tblPeers.setRowHeight(24);
        JScrollPane peerScroll = new JScrollPane(tblPeers);
        peerScroll.setBorder(BorderFactory.createTitledBorder("Danh sách thành viên đang đăng ký (timeout 10s)"));

        txtLog.setEditable(false);
        txtLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane logScroll = new JScrollPane(txtLog);
        logScroll.setBorder(BorderFactory.createTitledBorder("Nhật ký Registry Server"));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, peerScroll, logScroll);
        split.setResizeWeight(0.55);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(top, BorderLayout.NORTH);
        getContentPane().add(split, BorderLayout.CENTER);

        btnStartStop.addActionListener(e -> toggleServer());
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                stopServer();
            }
        });
    }

    private void toggleServer() {
        if (registryServer != null && registryServer.isRunning()) {
            stopServer();
        } else {
            startServer();
        }
    }

    private void startServer() {
        int port;
        try {
            port = Integer.parseInt(txtPort.getText().trim());
        } catch (NumberFormatException ex) {
            JOptionPane.showMessageDialog(this, "Cổng UDP không hợp lệ!", "Lỗi", JOptionPane.ERROR_MESSAGE);
            return;
        }
        try {
            registryServer = new UdpRegistryServer(
                    port,
                    ProtocolConstants.PEER_TIMEOUT_MS,
                    msg -> SwingUtilities.invokeLater(() -> appendLog(msg)),
                    peers -> SwingUtilities.invokeLater(() -> refreshPeers(peers))
            );
            registryServer.start();
            btnStartStop.setText("Dừng Registry Server");
            txtPort.setEnabled(false);
            lblStatus.setText("Trạng thái: ĐANG CHẠY UDP:" + port);
            appendLog("Registry Server đã bật trên cổng UDP " + port + " (Magic G071).");
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this,
                    "Không mở được cổng UDP " + port + ":\n" + ex.getMessage()
                    + "\n(Nếu đang bật chế độ Broadcast trên cùng máy, hãy chuyển Client sang chế độ Registry trước.)",
                    "Lỗi cổng UDP", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void stopServer() {
        if (registryServer != null) {
            registryServer.close();
            registryServer = null;
            btnStartStop.setText("Bật Registry Server");
            txtPort.setEnabled(true);
            lblStatus.setText("Trạng thái: ĐÃ DỪNG");
            peerModel.setRowCount(0);
            appendLog("Registry Server đã dừng.");
        }
    }

    private void refreshPeers(List<PeerInfo> peers) {
        peerModel.setRowCount(0);
        for (PeerInfo p : peers) {
            peerModel.addRow(new Object[]{
                    p.name(),
                    p.ip(),
                    p.tcpPort(),
                    TIME_FMT.format(Instant.ofEpochMilli(p.lastSeenMillis()))
            });
        }
        if (registryServer != null) {
            lblStatus.setText(String.format("ĐANG CHẠY UDP:%d | Peers: %d | REG:%d LIST:%d PING:%d",
                    registryServer.getPort(), peers.size(),
                    registryServer.getRegisterCount(),
                    registryServer.getListRequestCount(),
                    registryServer.getPingEchoCount()));
        }
    }

    private void appendLog(String line) {
        txtLog.append(line + "\n");
        txtLog.setCaretPosition(txtLog.getDocument().getLength());
    }
}
