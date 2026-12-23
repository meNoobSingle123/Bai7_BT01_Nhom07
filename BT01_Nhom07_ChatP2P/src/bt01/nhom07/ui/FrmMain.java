package bt01.nhom07.ui;

import bt01.nhom07.model.MeasurementRecord;
import bt01.nhom07.model.NetworkInterfaceInfo;
import bt01.nhom07.model.PeerInfo;
import bt01.nhom07.network.CsvExporter;
import bt01.nhom07.network.NetworkDiscoveryUtil;
import bt01.nhom07.network.TcpPeerService;
import bt01.nhom07.network.UdpDiscoveryService;
import bt01.nhom07.protocol.ProtocolConstants;
import java.awt.Color;
import java.awt.Font;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;

/**
 * Cửa sổ chính ứng dụng BT01 - Nhóm 07:
 * Ứng dụng Chat nhóm tự phát hiện thành viên (UDP Broadcast 6071, TCP Chat/File 6070,
 * UDP Registry Server, Định danh G071, Đo đạc Clumsy 10% & Xuất CSV).
 */
public class FrmMain extends javax.swing.JFrame
        implements UdpDiscoveryService.DiscoveryListener, TcpPeerService.TcpEventListener {

    private final UdpDiscoveryService udpService;
    private final TcpPeerService tcpService;

    private DefaultTableModel interfaceTableModel;
    private DefaultTableModel peerTableModel;
    private DefaultTableModel measureTableModel;

    private List<PeerInfo> currentPeers = new ArrayList<>();
    private PeerInfo selectedPeer = null;
    private final Map<String, StringBuilder> chatHistoryByIp = new HashMap<>();
    private final List<MeasurementRecord> measurementRecords = new ArrayList<>();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss");
    private final AtomicBoolean fileCancelFlag = new AtomicBoolean(false);
    private volatile boolean benchmarkRunning = false;

    public FrmMain() {
        initComponents();
        this.udpService = new UdpDiscoveryService(this);
        this.tcpService = new TcpPeerService(this);
        setupCustomUI();
        refreshNetworkInterfaces();
    }

    private void setupCustomUI() {
        setSize(1160, 740);
        setLocationRelativeTo(null);

        // Banner nổi bật cho thông số Nhóm 07
        pnlBanner.setBackground(new Color(24, 58, 102));
        lblBanner.setForeground(Color.WHITE);
        lblBanner.setFont(new Font("SansSerif", Font.BOLD, 14));
        pnlBanner.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));

        // Tên mặc định lấy từ hostname máy thực tế
        try {
            txtUserName.setText(InetAddress.getLocalHost().getHostName());
        } catch (Exception ex) {
            txtUserName.setText("May_Nhom07");
        }
        txtTcpPort.setText(String.valueOf(ProtocolConstants.DEFAULT_TCP_PORT));
        txtUdpPort.setText(String.valueOf(ProtocolConstants.DEFAULT_UDP_PORT));
        txtRegPort.setText(String.valueOf(ProtocolConstants.DEFAULT_REGISTRY_PORT));
        txtBenchTcpPort.setText(String.valueOf(ProtocolConstants.DEFAULT_TCP_PORT));
        txtBenchUdpPort.setText(String.valueOf(ProtocolConstants.DEFAULT_UDP_PORT));

        cboBenchMode.setModel(new DefaultComboBoxModel<>(new String[]{
            "Cả hai (UDP + TCP)",
            "Chỉ UDP",
            "Chỉ TCP"
        }));

        // Bảng 1: Giao diện mạng (NetworkInterface) - không có dữ liệu giả
        interfaceTableModel = new DefaultTableModel(
                new Object[]{"Giao diện", "Tên hiển thị", "Địa chỉ IP", "Prefix Length", "Địa chỉ Broadcast", "Phân loại", "Trạng thái"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        tblInterfaces.setModel(interfaceTableModel);
        tblInterfaces.setRowHeight(24);

        // Bảng 2: Thành viên trực tuyến - không có dữ liệu giả
        peerTableModel = new DefaultTableModel(
                new Object[]{"Tên thành viên", "Địa chỉ IP", "Cổng TCP", "Nguồn", "Lần cuối nghe (s)"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        tblPeers.setModel(peerTableModel);
        tblPeers.setRowHeight(24);
        tblPeers.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        tblPeers.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                onPeerSelectionChanged();
            }
        });

        // Bảng 3: Đo đạc hiệu năng CSV - không có dữ liệu giả
        measureTableModel = new DefaultTableModel(
                new Object[]{"Timestamp", "Protocol", "Seq_Num", "Payload_Bytes", "Lost", "RTT_ms", "Throughput_KBps", "Checksum_Valid", "Condition"}, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        tblMeasurements.setModel(measureTableModel);
        tblMeasurements.setRowHeight(22);

        // Viền tiêu đề gọn gàng
        pnlPeersLeft.setBorder(BorderFactory.createTitledBorder("Danh sách thành viên trực tuyến (UDP Broadcast / Registry)"));
        pnlChatRight.setBorder(BorderFactory.createTitledBorder("Chat 1-1 & Truyền tệp (TCP cổng 6070)"));
        pnlFileTransfer.setBorder(BorderFactory.createTitledBorder("Truyền tệp TCP (Progress + SHA-256 / MD5)"));
        pnlMeasureTop.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        lblBenchSummary.setFont(new Font("SansSerif", Font.BOLD, 12));
        txtSystemLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        txtChatHistory.setFont(new Font("SansSerif", Font.PLAIN, 13));

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                stopAllServices();
            }
        });
    }

    private void refreshNetworkInterfaces() {
        interfaceTableModel.setRowCount(0);
        DefaultComboBoxModel<String> comboModel = new DefaultComboBoxModel<>();
        comboModel.addElement("Tất cả giao diện");
        try {
            List<NetworkInterfaceInfo> list = NetworkDiscoveryUtil.listNetworkInterfaces();
            for (NetworkInterfaceInfo info : list) {
                interfaceTableModel.addRow(new Object[]{
                    info.getInterfaceName(),
                    info.getDisplayName(),
                    info.getIpAddress(),
                    "/" + info.getPrefixLength(),
                    info.getBroadcastAddress(),
                    info.getClassification(),
                    info.getStatus()
                });
                if ("UP".equals(info.getStatus()) && !"Loopback".equals(info.getClassification())) {
                    comboModel.addElement(info.getIpAddress());
                }
            }
            cboInterfaces.setModel(comboModel);
            lblIfCount.setText("Số giao diện IPv4: " + list.size());
            appendLog("[NETWORK] Đã quét " + list.size() + " địa chỉ IPv4 từ NetworkInterface.");
        } catch (SocketException ex) {
            appendLog("[NETWORK LỖI] Không thể liệt kê giao diện mạng: " + ex.getMessage());
        }
    }

    private void syncDiscoveryConfig() {
        String name = txtUserName.getText().trim();
        if (name.isEmpty()) {
            name = "ThanhVien_Nhom07";
        }
        int tcpPort = parsePortOrDefault(txtTcpPort.getText(), ProtocolConstants.DEFAULT_TCP_PORT);
        int regPort = parsePortOrDefault(txtRegPort.getText(), ProtocolConstants.DEFAULT_REGISTRY_PORT);
        String selectedIf = cboInterfaces.getSelectedItem() != null
                ? cboInterfaces.getSelectedItem().toString()
                : "Tất cả giao diện";
        udpService.updateConfig(
                name, tcpPort, selectedIf,
                chkShowSelf.isSelected(),
                chkUseRegistry.isSelected(),
                txtRegIp.getText().trim(),
                regPort
        );
    }

    private void startAllServices() {
        try {
            int tcpPort = Integer.parseInt(txtTcpPort.getText().trim());
            int udpPort = Integer.parseInt(txtUdpPort.getText().trim());
            syncDiscoveryConfig();
            tcpService.start(tcpPort);
            udpService.start(udpPort);

            btnStartStop.setText("Dừng hệ thống");
            txtTcpPort.setEnabled(false);
            txtUdpPort.setEnabled(false);
        } catch (NumberFormatException nfe) {
            JOptionPane.showMessageDialog(this, "Cổng TCP/UDP phải là số nguyên hợp lệ!", "Lỗi", JOptionPane.ERROR_MESSAGE);
        } catch (Exception ex) {
            stopAllServices();
            JOptionPane.showMessageDialog(this,
                    "Không thể khởi động dịch vụ mạng: " + ex.getMessage(),
                    "Lỗi khởi động", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void stopAllServices() {
        udpService.stop();
        tcpService.stop();
        btnStartStop.setText("Khởi động hệ thống");
        txtTcpPort.setEnabled(true);
        txtUdpPort.setEnabled(true);
    }

    private void onPeerSelectionChanged() {
        int row = tblPeers.getSelectedRow();
        if (row < 0 || row >= currentPeers.size()) {
            return;
        }
        selectedPeer = currentPeers.get(row);
        lblChatTarget.setText("Đang chọn: " + selectedPeer.getName()
                + " (" + selectedPeer.getIp() + ":" + selectedPeer.getTcpPort() + ")");
        // Tự động điền IP đích sang tab Đo đạc cho tiện thao tác
        txtBenchIp.setText(selectedPeer.getIp());
        txtBenchTcpPort.setText(String.valueOf(selectedPeer.getTcpPort()));
        refreshChatAreaForSelectedPeer();
    }

    private void refreshChatAreaForSelectedPeer() {
        if (selectedPeer == null) {
            txtChatHistory.setText("");
            return;
        }
        StringBuilder sb = chatHistoryByIp.get(selectedPeer.getIp());
        txtChatHistory.setText(sb == null ? "" : sb.toString());
        txtChatHistory.setCaretPosition(txtChatHistory.getDocument().getLength());
    }

    private void appendChatLine(String peerIp, String line) {
        StringBuilder sb = chatHistoryByIp.computeIfAbsent(peerIp, k -> new StringBuilder());
        sb.append("[").append(timeFmt.format(new Date())).append("] ").append(line).append("\n");
        if (selectedPeer != null && selectedPeer.getIp().equals(peerIp)) {
            txtChatHistory.setText(sb.toString());
            txtChatHistory.setCaretPosition(txtChatHistory.getDocument().getLength());
        }
    }

    private void appendLog(String msg) {
        SwingUtilities.invokeLater(() -> {
            txtSystemLog.append("[" + timeFmt.format(new Date()) + "] " + msg + "\n");
            txtSystemLog.setCaretPosition(txtSystemLog.getDocument().getLength());
        });
    }

    private void updateBenchmarkSummary() {
        int udpTotal = 0, udpLost = 0;
        double udpRttSum = 0, udpTpSum = 0;
        int tcpTotal = 0, tcpLost = 0;
        double tcpRttSum = 0, tcpTpSum = 0;

        for (MeasurementRecord r : measurementRecords) {
            if ("UDP".equals(r.getProtocol())) {
                udpTotal++;
                if (r.getLost() == 1) {
                    udpLost++;
                } else {
                    udpRttSum += r.getRttMs();
                    udpTpSum += r.getThroughputKBps();
                }
            } else if ("TCP".equals(r.getProtocol())) {
                tcpTotal++;
                if (r.getLost() == 1) {
                    tcpLost++;
                } else {
                    tcpRttSum += r.getRttMs();
                    tcpTpSum += r.getThroughputKBps();
                }
            }
        }

        StringBuilder sb = new StringBuilder("Tóm tắt | ");
        if (udpTotal > 0) {
            int udpRecv = udpTotal - udpLost;
            double udpLossPct = (udpLost * 100.0) / udpTotal;
            double udpAvgRtt = udpRecv > 0 ? udpRttSum / udpRecv : 0.0;
            double udpAvgTp = udpRecv > 0 ? udpTpSum / udpRecv : 0.0;
            sb.append(String.format(Locale.US,
                    "UDP: %d gói, mất %d (%.1f%%), RTT TB %.2f ms, Tốc độ TB %.1f KB/s   |   ",
                    udpTotal, udpLost, udpLossPct, udpAvgRtt, udpAvgTp));
        }
        if (tcpTotal > 0) {
            int tcpRecv = tcpTotal - tcpLost;
            double tcpLossPct = (tcpLost * 100.0) / tcpTotal;
            double tcpAvgRtt = tcpRecv > 0 ? tcpRttSum / tcpRecv : 0.0;
            double tcpAvgTp = tcpRecv > 0 ? tcpTpSum / tcpRecv : 0.0;
            sb.append(String.format(Locale.US,
                    "TCP: %d gói, mất %d (%.1f%%), RTT TB %.2f ms, Tốc độ TB %.1f KB/s",
                    tcpTotal, tcpLost, tcpLossPct, tcpAvgRtt, tcpAvgTp));
        }
        if (udpTotal == 0 && tcpTotal == 0) {
            sb.append("Chưa có dữ liệu đo đạc.");
        }
        lblBenchSummary.setText(sb.toString());
    }

    private void addMeasurementRecord(MeasurementRecord r) {
        SwingUtilities.invokeLater(() -> {
            measurementRecords.add(r);
            String rttStr = (r.getLost() == 1 || r.getRttMs() < 0)
                    ? "---"
                    : String.format(Locale.US, "%.2f", r.getRttMs());
            String tpStr = String.format(Locale.US, "%.2f", r.getThroughputKBps());
            measureTableModel.addRow(new Object[]{
                r.getTimestamp(),
                r.getProtocol(),
                r.getSeqNum(),
                r.getPayloadBytes(),
                r.getLost(),
                rttStr,
                tpStr,
                r.getChecksumValid(),
                r.getCondition()
            });
            updateBenchmarkSummary();
        });
    }

    private int parsePortOrDefault(String text, int def) {
        try {
            return Integer.parseInt(text.trim());
        } catch (Exception ex) {
            return def;
        }
    }

    // ==================== CALLBACKS TỪ NETWORK SERVICES ====================

    @Override
    public void onPeersUpdated(List<PeerInfo> peers) {
        SwingUtilities.invokeLater(() -> {
            String previousKey = (selectedPeer != null) ? selectedPeer.getKey() : null;
            currentPeers = new ArrayList<>(peers);
            peerTableModel.setRowCount(0);
            int reselectRow = -1;
            for (int i = 0; i < currentPeers.size(); i++) {
                PeerInfo p = currentPeers.get(i);
                peerTableModel.addRow(new Object[]{
                    p.getName(),
                    p.getIp(),
                    p.getTcpPort(),
                    p.getSource(),
                    p.getSecondsAgo() + "s"
                });
                if (previousKey != null && previousKey.equals(p.getKey())) {
                    reselectRow = i;
                }
            }
            if (reselectRow >= 0) {
                tblPeers.setRowSelectionInterval(reselectRow, reselectRow);
                selectedPeer = currentPeers.get(reselectRow);
            }
        });
    }

    @Override
    public void onChatReceived(String peerIp, String senderName, String message) {
        SwingUtilities.invokeLater(() -> {
            appendChatLine(peerIp, senderName + ": " + message);
            // Nếu chưa chọn ai thì tự hiển thị tin nhắn mới nhất
            if (selectedPeer == null) {
                txtChatHistory.setText(chatHistoryByIp.get(peerIp).toString());
                lblChatTarget.setText("Tin nhắn từ: " + senderName + " (" + peerIp + ")");
            }
        });
    }

    @Override
    public void onFileProgress(String direction, String fileName, long transferredBytes, long totalBytes,
                               double speedKBps, double etaSeconds, String checksumSummary) {
        SwingUtilities.invokeLater(() -> {
            int pct = (totalBytes > 0) ? (int) Math.min(100, (transferredBytes * 100L) / totalBytes) : 100;
            prgFileTransfer.setValue(pct);
            String speedText = (speedKBps >= 1024.0)
                    ? String.format(Locale.US, "%.2f MB/s", speedKBps / 1024.0)
                    : String.format(Locale.US, "%.1f KB/s", speedKBps);
            lblFileStatus.setText(String.format(Locale.US,
                    "[%s] %s: %d%% (%.2f / %.2f MB) | Tốc độ: %s | Còn lại: %.1fs",
                    direction, fileName, pct,
                    transferredBytes / (1024.0 * 1024.0),
                    totalBytes / (1024.0 * 1024.0),
                    speedText, etaSeconds));
            txtFileChecksum.setText(checksumSummary);
        });
    }

    @Override
    public void onFileCompleted(String direction, String fileName, File savedFile, boolean checksumValid,
                                String sha256, String md5, String detailMessage) {
        SwingUtilities.invokeLater(() -> {
            prgFileTransfer.setValue(checksumValid ? 100 : 0);
            lblFileStatus.setText("[" + direction + " XONG] " + fileName + " -> "
                    + (checksumValid ? "CHECKSUM HỢP LỆ" : "SAI CHECKSUM!"));
            txtFileChecksum.setText("SHA-256: " + sha256 + " | MD5: " + md5);
            btnSendFile.setEnabled(true);
            btnCancelFile.setEnabled(false);
            if (selectedPeer != null) {
                appendChatLine(selectedPeer.getIp(), "[Hệ thống - " + direction + " tệp] " + fileName + " -> " + detailMessage);
            }
            JOptionPane.showMessageDialog(this, detailMessage,
                    checksumValid ? "Truyền tệp thành công" : "Lỗi kiểm tra Checksum",
                    checksumValid ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.ERROR_MESSAGE);
        });
    }

    @Override
    public void onLog(String message) {
        appendLog(message);
    }

    /**
     * This method is called from within the constructor to initialize the form.
     * WARNING: Do NOT modify this code. The content of this method is always
     * regenerated by the Form Editor.
     */
    @SuppressWarnings("unchecked")
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        pnlHeaderContainer = new javax.swing.JPanel();
        pnlBanner = new javax.swing.JPanel();
        lblBanner = new javax.swing.JLabel();
        pnlConfigRows = new javax.swing.JPanel();
        pnlConfigRow1 = new javax.swing.JPanel();
        lblUserName = new javax.swing.JLabel();
        txtUserName = new javax.swing.JTextField();
        lblBindInterface = new javax.swing.JLabel();
        cboInterfaces = new javax.swing.JComboBox<>();
        lblTcpPort = new javax.swing.JLabel();
        txtTcpPort = new javax.swing.JTextField();
        lblUdpPort = new javax.swing.JLabel();
        txtUdpPort = new javax.swing.JTextField();
        chkShowSelf = new javax.swing.JCheckBox();
        btnStartStop = new javax.swing.JButton();
        pnlConfigRow2 = new javax.swing.JPanel();
        chkUseRegistry = new javax.swing.JCheckBox();
        lblRegIp = new javax.swing.JLabel();
        txtRegIp = new javax.swing.JTextField();
        lblRegPort = new javax.swing.JLabel();
        txtRegPort = new javax.swing.JTextField();
        btnApplyRegistry = new javax.swing.JButton();
        btnOpenRegistryServer = new javax.swing.JButton();
        tabMain = new javax.swing.JTabbedPane();
        pnlTabInterfaces = new javax.swing.JPanel();
        pnlIfToolbar = new javax.swing.JPanel();
        btnRefreshInterfaces = new javax.swing.JButton();
        lblIfCount = new javax.swing.JLabel();
        scrInterfaces = new javax.swing.JScrollPane();
        tblInterfaces = new javax.swing.JTable();
        pnlTabChat = new javax.swing.JPanel();
        splChatMain = new javax.swing.JSplitPane();
        pnlPeersLeft = new javax.swing.JPanel();
        scrPeers = new javax.swing.JScrollPane();
        tblPeers = new javax.swing.JTable();
        pnlPeerFooter = new javax.swing.JPanel();
        lblDiscoveryStatus = new javax.swing.JLabel();
        pnlChatRight = new javax.swing.JPanel();
        pnlSelectedPeer = new javax.swing.JPanel();
        lblChatTarget = new javax.swing.JLabel();
        scrChatHistory = new javax.swing.JScrollPane();
        txtChatHistory = new javax.swing.JTextArea();
        pnlChatBottom = new javax.swing.JPanel();
        pnlMessageInput = new javax.swing.JPanel();
        txtMessage = new javax.swing.JTextField();
        btnSendChat = new javax.swing.JButton();
        pnlFileTransfer = new javax.swing.JPanel();
        lblFileStatus = new javax.swing.JLabel();
        prgFileTransfer = new javax.swing.JProgressBar();
        txtFileChecksum = new javax.swing.JTextField();
        pnlFileButtons = new javax.swing.JPanel();
        btnSendFile = new javax.swing.JButton();
        btnCancelFile = new javax.swing.JButton();
        pnlTabMeasure = new javax.swing.JPanel();
        pnlMeasureTop = new javax.swing.JPanel();
        pnlMeasureRow1 = new javax.swing.JPanel();
        lblBenchIp = new javax.swing.JLabel();
        txtBenchIp = new javax.swing.JTextField();
        lblBenchTcp = new javax.swing.JLabel();
        txtBenchTcpPort = new javax.swing.JTextField();
        lblBenchUdp = new javax.swing.JLabel();
        txtBenchUdpPort = new javax.swing.JTextField();
        lblBenchMode = new javax.swing.JLabel();
        cboBenchMode = new javax.swing.JComboBox<>();
        lblBenchCount = new javax.swing.JLabel();
        txtBenchCount = new javax.swing.JTextField();
        lblBenchSize = new javax.swing.JLabel();
        txtBenchSize = new javax.swing.JTextField();
        pnlMeasureRow2 = new javax.swing.JPanel();
        lblBenchCond = new javax.swing.JLabel();
        txtBenchCondition = new javax.swing.JTextField();
        btnRunBenchmark = new javax.swing.JButton();
        btnExportCsv = new javax.swing.JButton();
        btnClearBench = new javax.swing.JButton();
        btnTestBadMagic = new javax.swing.JButton();
        pnlMeasureSummary = new javax.swing.JPanel();
        lblBenchSummary = new javax.swing.JLabel();
        scrMeasurements = new javax.swing.JScrollPane();
        tblMeasurements = new javax.swing.JTable();
        pnlTabLog = new javax.swing.JPanel();
        pnlLogToolbar = new javax.swing.JPanel();
        btnClearLog = new javax.swing.JButton();
        btnSaveLog = new javax.swing.JButton();
        scrSystemLog = new javax.swing.JScrollPane();
        txtSystemLog = new javax.swing.JTextArea();

        setDefaultCloseOperation(javax.swing.WindowConstants.EXIT_ON_CLOSE);
        setTitle("BT01 - Nhóm 07 | Ứng dụng Chat Nhóm Tự Phát Hiện Thành Viên (TCP 6070 | UDP 6071 | G071)");

        pnlHeaderContainer.setLayout(new java.awt.BorderLayout());

        lblBanner.setText("NHÓM 07  |  Cổng TCP: 6070  |  Cổng UDP: 6071  |  Định danh: G071  |  Clumsy: 10% mất gói");
        pnlBanner.add(lblBanner);

        pnlHeaderContainer.add(pnlBanner, java.awt.BorderLayout.NORTH);

        pnlConfigRows.setLayout(new java.awt.GridLayout(2, 1));

        pnlConfigRow1.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        lblUserName.setText("Tên hiển thị:");
        pnlConfigRow1.add(lblUserName);

        txtUserName.setColumns(14);
        pnlConfigRow1.add(txtUserName);

        lblBindInterface.setText("Giao diện gửi:");
        pnlConfigRow1.add(lblBindInterface);
        pnlConfigRow1.add(cboInterfaces);

        lblTcpPort.setText("TCP:");
        pnlConfigRow1.add(lblTcpPort);

        txtTcpPort.setColumns(5);
        txtTcpPort.setText("6070");
        pnlConfigRow1.add(txtTcpPort);

        lblUdpPort.setText("UDP:");
        pnlConfigRow1.add(lblUdpPort);

        txtUdpPort.setColumns(5);
        txtUdpPort.setText("6071");
        pnlConfigRow1.add(txtUdpPort);

        chkShowSelf.setText("Hiện chính mình");
        chkShowSelf.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                chkShowSelfActionPerformed(evt);
            }
        });
        pnlConfigRow1.add(chkShowSelf);

        btnStartStop.setText("Khởi động hệ thống");
        btnStartStop.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnStartStopActionPerformed(evt);
            }
        });
        pnlConfigRow1.add(btnStartStop);

        pnlConfigRows.add(pnlConfigRow1);

        pnlConfigRow2.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        chkUseRegistry.setText("Bật UDP Registry (VPN / Internet):");
        chkUseRegistry.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                chkUseRegistryActionPerformed(evt);
            }
        });
        pnlConfigRow2.add(chkUseRegistry);

        lblRegIp.setText("IP Registry:");
        pnlConfigRow2.add(lblRegIp);

        txtRegIp.setColumns(14);
        pnlConfigRow2.add(txtRegIp);

        lblRegPort.setText("Cổng Registry:");
        pnlConfigRow2.add(lblRegPort);

        txtRegPort.setColumns(5);
        txtRegPort.setText("6071");
        pnlConfigRow2.add(txtRegPort);

        btnApplyRegistry.setText("Cập nhật & Tra cứu Registry");
        btnApplyRegistry.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnApplyRegistryActionPerformed(evt);
            }
        });
        pnlConfigRow2.add(btnApplyRegistry);

        btnOpenRegistryServer.setText("Mở máy chủ Registry Server");
        btnOpenRegistryServer.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnOpenRegistryServerActionPerformed(evt);
            }
        });
        pnlConfigRow2.add(btnOpenRegistryServer);

        pnlConfigRows.add(pnlConfigRow2);

        pnlHeaderContainer.add(pnlConfigRows, java.awt.BorderLayout.CENTER);

        getContentPane().add(pnlHeaderContainer, java.awt.BorderLayout.NORTH);

        pnlTabInterfaces.setLayout(new java.awt.BorderLayout());

        pnlIfToolbar.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        btnRefreshInterfaces.setText("Làm mới danh sách giao diện");
        btnRefreshInterfaces.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnRefreshInterfacesActionPerformed(evt);
            }
        });
        pnlIfToolbar.add(btnRefreshInterfaces);

        lblIfCount.setText("Số giao diện IPv4: 0");
        pnlIfToolbar.add(lblIfCount);

        pnlTabInterfaces.add(pnlIfToolbar, java.awt.BorderLayout.NORTH);

        scrInterfaces.setViewportView(tblInterfaces);

        pnlTabInterfaces.add(scrInterfaces, java.awt.BorderLayout.CENTER);

        tabMain.addTab("1. Giao diện mạng (NetworkInterface)", pnlTabInterfaces);

        pnlTabChat.setLayout(new java.awt.BorderLayout());

        splChatMain.setDividerLocation(430);

        pnlPeersLeft.setLayout(new java.awt.BorderLayout());

        scrPeers.setViewportView(tblPeers);

        pnlPeersLeft.add(scrPeers, java.awt.BorderLayout.CENTER);

        pnlPeerFooter.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        lblDiscoveryStatus.setText("UDP Broadcast mỗi 3s | Tự xóa sau 10s không nghe thấy");
        pnlPeerFooter.add(lblDiscoveryStatus);

        pnlPeersLeft.add(pnlPeerFooter, java.awt.BorderLayout.SOUTH);

        splChatMain.setLeftComponent(pnlPeersLeft);

        pnlChatRight.setLayout(new java.awt.BorderLayout());

        pnlSelectedPeer.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        lblChatTarget.setText("Chưa chọn thành viên (hãy chọn 1 dòng trong danh sách bên trái)");
        pnlSelectedPeer.add(lblChatTarget);

        pnlChatRight.add(pnlSelectedPeer, java.awt.BorderLayout.NORTH);

        txtChatHistory.setEditable(false);
        txtChatHistory.setColumns(20);
        txtChatHistory.setLineWrap(true);
        txtChatHistory.setRows(10);
        txtChatHistory.setWrapStyleWord(true);
        scrChatHistory.setViewportView(txtChatHistory);

        pnlChatRight.add(scrChatHistory, java.awt.BorderLayout.CENTER);

        pnlChatBottom.setLayout(new java.awt.BorderLayout());

        pnlMessageInput.setLayout(new java.awt.BorderLayout());

        txtMessage.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                txtMessageActionPerformed(evt);
            }
        });
        pnlMessageInput.add(txtMessage, java.awt.BorderLayout.CENTER);

        btnSendChat.setText("Gửi tin (TCP)");
        btnSendChat.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnSendChatActionPerformed(evt);
            }
        });
        pnlMessageInput.add(btnSendChat, java.awt.BorderLayout.EAST);

        pnlChatBottom.add(pnlMessageInput, java.awt.BorderLayout.NORTH);

        pnlFileTransfer.setLayout(new java.awt.GridLayout(4, 1, 0, 4));

        lblFileStatus.setText("Truyền tệp TCP: Sẵn sàng (tệp nhận lưu tại thư mục received_files/)");
        pnlFileTransfer.add(lblFileStatus);

        prgFileTransfer.setStringPainted(true);
        pnlFileTransfer.add(prgFileTransfer);

        txtFileChecksum.setEditable(false);
        pnlFileTransfer.add(txtFileChecksum);

        pnlFileButtons.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        btnSendFile.setText("Chọn & Gửi tệp (TCP)");
        btnSendFile.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnSendFileActionPerformed(evt);
            }
        });
        pnlFileButtons.add(btnSendFile);

        btnCancelFile.setEnabled(false);
        btnCancelFile.setText("Hủy truyền");
        btnCancelFile.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnCancelFileActionPerformed(evt);
            }
        });
        pnlFileButtons.add(btnCancelFile);

        pnlFileTransfer.add(pnlFileButtons);

        pnlChatBottom.add(pnlFileTransfer, java.awt.BorderLayout.CENTER);

        pnlChatRight.add(pnlChatBottom, java.awt.BorderLayout.SOUTH);

        splChatMain.setRightComponent(pnlChatRight);

        pnlTabChat.add(splChatMain, java.awt.BorderLayout.CENTER);

        tabMain.addTab("2. Thành viên, Chat 1-1 & Truyền tệp (TCP)", pnlTabChat);

        pnlTabMeasure.setLayout(new java.awt.BorderLayout());

        pnlMeasureTop.setLayout(new java.awt.GridLayout(3, 1));

        pnlMeasureRow1.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        lblBenchIp.setText("IP đích:");
        pnlMeasureRow1.add(lblBenchIp);

        txtBenchIp.setColumns(13);
        pnlMeasureRow1.add(txtBenchIp);

        lblBenchTcp.setText("TCP:");
        pnlMeasureRow1.add(lblBenchTcp);

        txtBenchTcpPort.setColumns(5);
        txtBenchTcpPort.setText("6070");
        pnlMeasureRow1.add(txtBenchTcpPort);

        lblBenchUdp.setText("UDP:");
        pnlMeasureRow1.add(lblBenchUdp);

        txtBenchUdpPort.setColumns(5);
        txtBenchUdpPort.setText("6071");
        pnlMeasureRow1.add(txtBenchUdpPort);

        lblBenchMode.setText("Giao thức:");
        pnlMeasureRow1.add(lblBenchMode);
        pnlMeasureRow1.add(cboBenchMode);

        lblBenchCount.setText("Số gói:");
        pnlMeasureRow1.add(lblBenchCount);

        txtBenchCount.setColumns(4);
        txtBenchCount.setText("100");
        pnlMeasureRow1.add(txtBenchCount);

        lblBenchSize.setText("Payload (B):");
        pnlMeasureRow1.add(lblBenchSize);

        txtBenchSize.setColumns(5);
        txtBenchSize.setText("1024");
        pnlMeasureRow1.add(txtBenchSize);

        pnlMeasureTop.add(pnlMeasureRow1);

        pnlMeasureRow2.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        lblBenchCond.setText("Điều kiện đo (ghi vào CSV):");
        pnlMeasureRow2.add(lblBenchCond);

        txtBenchCondition.setColumns(18);
        txtBenchCondition.setText("Clumsy_10pct");
        pnlMeasureRow2.add(txtBenchCondition);

        btnRunBenchmark.setText("Chạy đo đạc");
        btnRunBenchmark.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnRunBenchmarkActionPerformed(evt);
            }
        });
        pnlMeasureRow2.add(btnRunBenchmark);

        btnExportCsv.setText("Xuất file CSV");
        btnExportCsv.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnExportCsvActionPerformed(evt);
            }
        });
        pnlMeasureRow2.add(btnExportCsv);

        btnClearBench.setText("Xóa bảng đo");
        btnClearBench.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnClearBenchActionPerformed(evt);
            }
        });
        pnlMeasureRow2.add(btnClearBench);

        btnTestBadMagic.setText("Test gói sai định danh (G999)");
        btnTestBadMagic.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnTestBadMagicActionPerformed(evt);
            }
        });
        pnlMeasureRow2.add(btnTestBadMagic);

        pnlMeasureTop.add(pnlMeasureRow2);

        pnlMeasureSummary.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        lblBenchSummary.setText("Tóm tắt: Chưa có dữ liệu đo đạc.");
        pnlMeasureSummary.add(lblBenchSummary);

        pnlMeasureTop.add(pnlMeasureSummary);

        pnlTabMeasure.add(pnlMeasureTop, java.awt.BorderLayout.NORTH);

        scrMeasurements.setViewportView(tblMeasurements);

        pnlTabMeasure.add(scrMeasurements, java.awt.BorderLayout.CENTER);

        tabMain.addTab("3. Đo đạc Clumsy 10% & Xuất CSV", pnlTabMeasure);

        pnlTabLog.setLayout(new java.awt.BorderLayout());

        pnlLogToolbar.setLayout(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));

        btnClearLog.setText("Xóa nhật ký");
        btnClearLog.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnClearLogActionPerformed(evt);
            }
        });
        pnlLogToolbar.add(btnClearLog);

        btnSaveLog.setText("Lưu nhật ký (.txt)");
        btnSaveLog.addActionListener(new java.awt.event.ActionListener() {
            public void actionPerformed(java.awt.event.ActionEvent evt) {
                btnSaveLogActionPerformed(evt);
            }
        });
        pnlLogToolbar.add(btnSaveLog);

        pnlTabLog.add(pnlLogToolbar, java.awt.BorderLayout.NORTH);

        txtSystemLog.setEditable(false);
        txtSystemLog.setColumns(20);
        txtSystemLog.setRows(10);
        scrSystemLog.setViewportView(txtSystemLog);

        pnlTabLog.add(scrSystemLog, java.awt.BorderLayout.CENTER);

        tabMain.addTab("4. Nhật ký hệ thống & Kiểm tra G071", pnlTabLog);

        getContentPane().add(tabMain, java.awt.BorderLayout.CENTER);

        pack();
        setLocationRelativeTo(null);
    }// </editor-fold>//GEN-END:initComponents

    private void btnStartStopActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnStartStopActionPerformed
        if (udpService.isRunning() || tcpService.isRunning()) {
            stopAllServices();
        } else {
            startAllServices();
        }
    }//GEN-LAST:event_btnStartStopActionPerformed

    private void chkShowSelfActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_chkShowSelfActionPerformed
        syncDiscoveryConfig();
    }//GEN-LAST:event_chkShowSelfActionPerformed

    private void chkUseRegistryActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_chkUseRegistryActionPerformed
        syncDiscoveryConfig();
    }//GEN-LAST:event_chkUseRegistryActionPerformed

    private void btnApplyRegistryActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnApplyRegistryActionPerformed
        syncDiscoveryConfig();
        if (udpService.isRunning()) {
            udpService.queryRegistryNow();
        } else {
            JOptionPane.showMessageDialog(this, "Hãy bấm 'Khởi động hệ thống' trước!", "Thông báo", JOptionPane.INFORMATION_MESSAGE);
        }
    }//GEN-LAST:event_btnApplyRegistryActionPerformed

    private void btnOpenRegistryServerActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnOpenRegistryServerActionPerformed
        FrmRegistryServer frm = new FrmRegistryServer();
        frm.setVisible(true);
    }//GEN-LAST:event_btnOpenRegistryServerActionPerformed

    private void btnRefreshInterfacesActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnRefreshInterfacesActionPerformed
        refreshNetworkInterfaces();
    }//GEN-LAST:event_btnRefreshInterfacesActionPerformed

    private void txtMessageActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_txtMessageActionPerformed
        btnSendChatActionPerformed(evt);
    }//GEN-LAST:event_txtMessageActionPerformed

    private void btnSendChatActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnSendChatActionPerformed
        if (selectedPeer == null) {
            JOptionPane.showMessageDialog(this, "Vui lòng chọn một thành viên trong danh sách bên trái!", "Chưa chọn thành viên", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String text = txtMessage.getText().trim();
        if (text.isEmpty()) {
            return;
        }
        final PeerInfo target = selectedPeer;
        final String myName = txtUserName.getText().trim().isEmpty() ? "Tôi" : txtUserName.getText().trim();
        txtMessage.setText("");

        new Thread(() -> {
            try {
                double rttMs = tcpService.sendChatMessage(target.getIp(), target.getTcpPort(), myName, text);
                SwingUtilities.invokeLater(() -> appendChatLine(target.getIp(),
                        String.format(Locale.US, "Bạn (RTT %.1f ms): %s", rttMs, text)));
                appendLog(String.format(Locale.US, "[TCP CHAT GỬI] -> %s (%s:%d) [RTT %.2f ms]: %s",
                        target.getName(), target.getIp(), target.getTcpPort(), rttMs, text));
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> appendChatLine(target.getIp(), "[LỖI GỬI TIN] " + ex.getMessage()));
                appendLog("[TCP CHAT LỖI] " + ex.getMessage());
            }
        }, "TCP-Send-Chat").start();
    }//GEN-LAST:event_btnSendChatActionPerformed

    private void btnSendFileActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnSendFileActionPerformed
        if (selectedPeer == null) {
            JOptionPane.showMessageDialog(this, "Vui lòng chọn thành viên nhận tệp trước!", "Chưa chọn thành viên", JOptionPane.WARNING_MESSAGE);
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Chọn tệp cần gửi qua TCP (Cổng " + selectedPeer.getTcpPort() + ")");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        final File file = chooser.getSelectedFile();
        final PeerInfo target = selectedPeer;
        final String myName = txtUserName.getText().trim().isEmpty() ? "Tôi" : txtUserName.getText().trim();

        fileCancelFlag.set(false);
        btnSendFile.setEnabled(false);
        btnCancelFile.setEnabled(true);
        prgFileTransfer.setValue(0);
        lblFileStatus.setText("Đang tính Checksum SHA-256 & MD5 cho " + file.getName() + "...");

        new Thread(() -> {
            try {
                tcpService.sendFile(target.getIp(), target.getTcpPort(), myName, file, fileCancelFlag);
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    btnSendFile.setEnabled(true);
                    btnCancelFile.setEnabled(false);
                    lblFileStatus.setText("Lỗi / Đã hủy gửi tệp: " + ex.getMessage());
                    JOptionPane.showMessageDialog(FrmMain.this, ex.getMessage(), "Truyền tệp thất bại", JOptionPane.WARNING_MESSAGE);
                });
            }
        }, "TCP-Send-File").start();
    }//GEN-LAST:event_btnSendFileActionPerformed

    private void btnCancelFileActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnCancelFileActionPerformed
        fileCancelFlag.set(true);
        btnCancelFile.setEnabled(false);
    }//GEN-LAST:event_btnCancelFileActionPerformed

    private void btnRunBenchmarkActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnRunBenchmarkActionPerformed
        if (benchmarkRunning) {
            JOptionPane.showMessageDialog(this, "Đang có phiên đo đạc chạy, vui lòng chờ hoàn tất!", "Đang chạy", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        if (!udpService.isRunning() || !tcpService.isRunning()) {
            JOptionPane.showMessageDialog(this, "Vui lòng bấm 'Khởi động hệ thống' trước khi đo đạc!", "Chưa khởi động", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String targetIp = txtBenchIp.getText().trim();
        if (targetIp.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Vui lòng nhập IP đích (hoặc chọn 1 thành viên ở Tab 2)!", "Thiếu IP đích", JOptionPane.WARNING_MESSAGE);
            return;
        }
        int tcpPort = parsePortOrDefault(txtBenchTcpPort.getText(), ProtocolConstants.DEFAULT_TCP_PORT);
        int udpPort = parsePortOrDefault(txtBenchUdpPort.getText(), ProtocolConstants.DEFAULT_UDP_PORT);
        int count;
        int size;
        try {
            count = Integer.parseInt(txtBenchCount.getText().trim());
            size = Integer.parseInt(txtBenchSize.getText().trim());
            if (count <= 0 || size <= 0) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException nfe) {
            JOptionPane.showMessageDialog(this, "Số gói và kích thước Payload phải là số nguyên dương!", "Lỗi nhập liệu", JOptionPane.ERROR_MESSAGE);
            return;
        }

        String condition = txtBenchCondition.getText().trim();
        if (condition.isEmpty()) {
            condition = "Clumsy_10pct";
        }
        int modeIdx = cboBenchMode.getSelectedIndex();

        benchmarkRunning = true;
        btnRunBenchmark.setEnabled(false);

        final String finalCond = condition;
        Runnable finishAll = () -> SwingUtilities.invokeLater(() -> {
            benchmarkRunning = false;
            btnRunBenchmark.setEnabled(true);
            JOptionPane.showMessageDialog(FrmMain.this, "Đã hoàn tất phiên đo đạc! Bạn có thể bấm 'Xuất file CSV'.",
                    "Hoàn tất đo đạc", JOptionPane.INFORMATION_MESSAGE);
        });

        if (modeIdx == 0) {
            // Chạy UDP trước, xong tự động chạy tiếp TCP để so sánh công bằng
            udpService.runUdpBenchmark(targetIp, udpPort, count, size, finalCond,
                    this::addMeasurementRecord,
                    () -> tcpService.runTcpBenchmark(targetIp, tcpPort, count, size, finalCond,
                            this::addMeasurementRecord, finishAll));
        } else if (modeIdx == 1) {
            udpService.runUdpBenchmark(targetIp, udpPort, count, size, finalCond,
                    this::addMeasurementRecord, finishAll);
        } else {
            tcpService.runTcpBenchmark(targetIp, tcpPort, count, size, finalCond,
                    this::addMeasurementRecord, finishAll);
        }
    }//GEN-LAST:event_btnRunBenchmarkActionPerformed

    private void btnExportCsvActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnExportCsvActionPerformed
        if (measurementRecords.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Chưa có dữ liệu đo đạc để xuất CSV!", "Bảng trống", JOptionPane.WARNING_MESSAGE);
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Lưu kết quả đo đạc CSV (Nhóm 07 - Clumsy 10%)");
        chooser.setSelectedFile(new File("measurements_nhom07_clumsy10pct.csv"));
        chooser.setFileFilter(new FileNameExtensionFilter("CSV Files (*.csv)", "csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File out = chooser.getSelectedFile();
        if (!out.getName().toLowerCase().endsWith(".csv")) {
            out = new File(out.getAbsolutePath() + ".csv");
        }
        try {
            CsvExporter.export(out, measurementRecords);
            appendLog("[CSV] Đã xuất " + measurementRecords.size() + " dòng đo đạc ra: " + out.getAbsolutePath());
            JOptionPane.showMessageDialog(this, "Đã xuất file CSV thành công:\n" + out.getAbsolutePath(),
                    "Xuất CSV thành công", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi xuất CSV: " + ex.getMessage(), "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }//GEN-LAST:event_btnExportCsvActionPerformed

    private void btnClearBenchActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnClearBenchActionPerformed
        measurementRecords.clear();
        measureTableModel.setRowCount(0);
        updateBenchmarkSummary();
    }//GEN-LAST:event_btnClearBenchActionPerformed

    private void btnTestBadMagicActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnTestBadMagicActionPerformed
        String targetIp = txtBenchIp.getText().trim();
        if (targetIp.isEmpty()) {
            targetIp = "127.0.0.1";
        }
        int tcpPort = parsePortOrDefault(txtBenchTcpPort.getText(), ProtocolConstants.DEFAULT_TCP_PORT);
        int udpPort = parsePortOrDefault(txtBenchUdpPort.getText(), ProtocolConstants.DEFAULT_UDP_PORT);
        udpService.sendInvalidMagicTest(targetIp, udpPort);
        tcpService.sendInvalidMagicTest(targetIp, tcpPort);
        JOptionPane.showMessageDialog(this,
                "Đã gửi gói UDP & TCP mang định danh sai 'G999' tới " + targetIp
                + ".\nHãy mở Tab 4 (Nhật ký) trên máy nhận hoặc Wireshark để kiểm chứng việc loại bỏ & ghi log!",
                "Đã gửi gói Test G999", JOptionPane.INFORMATION_MESSAGE);
    }//GEN-LAST:event_btnTestBadMagicActionPerformed

    private void btnClearLogActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnClearLogActionPerformed
        txtSystemLog.setText("");
    }//GEN-LAST:event_btnClearLogActionPerformed

    private void btnSaveLogActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnSaveLogActionPerformed
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Lưu nhật ký hệ thống");
        chooser.setSelectedFile(new File("log_bt01_nhom07.txt"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File out = chooser.getSelectedFile();
        try (BufferedWriter bw = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8))) {
            bw.write(txtSystemLog.getText());
            JOptionPane.showMessageDialog(this, "Đã lưu nhật ký tại:\n" + out.getAbsolutePath(),
                    "Thành công", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi lưu nhật ký: " + ex.getMessage(), "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }//GEN-LAST:event_btnSaveLogActionPerformed

    public static void main(String args[]) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
        }
        java.awt.EventQueue.invokeLater(() -> {
            new FrmMain().setVisible(true);
        });
    }

    // Variables declaration - do not modify//GEN-BEGIN:variables
    private javax.swing.JButton btnApplyRegistry;
    private javax.swing.JButton btnCancelFile;
    private javax.swing.JButton btnClearBench;
    private javax.swing.JButton btnClearLog;
    private javax.swing.JButton btnExportCsv;
    private javax.swing.JButton btnOpenRegistryServer;
    private javax.swing.JButton btnRefreshInterfaces;
    private javax.swing.JButton btnRunBenchmark;
    private javax.swing.JButton btnSaveLog;
    private javax.swing.JButton btnSendChat;
    private javax.swing.JButton btnSendFile;
    private javax.swing.JButton btnStartStop;
    private javax.swing.JButton btnTestBadMagic;
    private javax.swing.JComboBox<String> cboBenchMode;
    private javax.swing.JComboBox<String> cboInterfaces;
    private javax.swing.JCheckBox chkShowSelf;
    private javax.swing.JCheckBox chkUseRegistry;
    private javax.swing.JLabel lblBanner;
    private javax.swing.JLabel lblBenchCond;
    private javax.swing.JLabel lblBenchCount;
    private javax.swing.JLabel lblBenchIp;
    private javax.swing.JLabel lblBenchMode;
    private javax.swing.JLabel lblBenchSize;
    private javax.swing.JLabel lblBenchSummary;
    private javax.swing.JLabel lblBenchTcp;
    private javax.swing.JLabel lblBenchUdp;
    private javax.swing.JLabel lblBindInterface;
    private javax.swing.JLabel lblChatTarget;
    private javax.swing.JLabel lblDiscoveryStatus;
    private javax.swing.JLabel lblFileStatus;
    private javax.swing.JLabel lblIfCount;
    private javax.swing.JLabel lblRegIp;
    private javax.swing.JLabel lblRegPort;
    private javax.swing.JLabel lblTcpPort;
    private javax.swing.JLabel lblUdpPort;
    private javax.swing.JLabel lblUserName;
    private javax.swing.JPanel pnlBanner;
    private javax.swing.JPanel pnlChatBottom;
    private javax.swing.JPanel pnlChatRight;
    private javax.swing.JPanel pnlConfigRow1;
    private javax.swing.JPanel pnlConfigRow2;
    private javax.swing.JPanel pnlConfigRows;
    private javax.swing.JPanel pnlFileButtons;
    private javax.swing.JPanel pnlFileTransfer;
    private javax.swing.JPanel pnlHeaderContainer;
    private javax.swing.JPanel pnlIfToolbar;
    private javax.swing.JPanel pnlLogToolbar;
    private javax.swing.JPanel pnlMeasureRow1;
    private javax.swing.JPanel pnlMeasureRow2;
    private javax.swing.JPanel pnlMeasureSummary;
    private javax.swing.JPanel pnlMeasureTop;
    private javax.swing.JPanel pnlMessageInput;
    private javax.swing.JPanel pnlPeerFooter;
    private javax.swing.JPanel pnlPeersLeft;
    private javax.swing.JPanel pnlSelectedPeer;
    private javax.swing.JPanel pnlTabChat;
    private javax.swing.JPanel pnlTabInterfaces;
    private javax.swing.JPanel pnlTabLog;
    private javax.swing.JPanel pnlTabMeasure;
    private javax.swing.JProgressBar prgFileTransfer;
    private javax.swing.JScrollPane scrChatHistory;
    private javax.swing.JScrollPane scrInterfaces;
    private javax.swing.JScrollPane scrMeasurements;
    private javax.swing.JScrollPane scrPeers;
    private javax.swing.JScrollPane scrSystemLog;
    private javax.swing.JSplitPane splChatMain;
    private javax.swing.JTabbedPane tabMain;
    private javax.swing.JTable tblInterfaces;
    private javax.swing.JTable tblMeasurements;
    private javax.swing.JTable tblPeers;
    private javax.swing.JTextField txtBenchCondition;
    private javax.swing.JTextField txtBenchCount;
    private javax.swing.JTextField txtBenchIp;
    private javax.swing.JTextField txtBenchSize;
    private javax.swing.JTextField txtBenchTcpPort;
    private javax.swing.JTextField txtBenchUdpPort;
    private javax.swing.JTextArea txtChatHistory;
    private javax.swing.JTextField txtFileChecksum;
    private javax.swing.JTextField txtMessage;
    private javax.swing.JTextField txtRegIp;
    private javax.swing.JTextField txtRegPort;
    private javax.swing.JTextArea txtSystemLog;
    private javax.swing.JTextField txtTcpPort;
    private javax.swing.JTextField txtUdpPort;
    private javax.swing.JTextField txtUserName;
    // End of variables declaration//GEN-END:variables
}
