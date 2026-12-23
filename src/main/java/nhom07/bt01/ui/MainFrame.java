package nhom07.bt01.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import nhom07.bt01.benchmark.CsvExporter;
import nhom07.bt01.benchmark.DiscoveryBenchmark;
import nhom07.bt01.benchmark.MeasurementRecord;
import nhom07.bt01.discovery.DiscoveryListener;
import nhom07.bt01.discovery.DiscoveryService;
import nhom07.bt01.discovery.UdpBroadcastDiscovery;
import nhom07.bt01.discovery.UdpRegistryClient;
import nhom07.bt01.model.ChatMessage;
import nhom07.bt01.model.FileTransferMeta;
import nhom07.bt01.model.FileTransferProgress;
import nhom07.bt01.model.NetworkInterfaceInfo;
import nhom07.bt01.model.PeerInfo;
import nhom07.bt01.network.NetworkInfoService;
import nhom07.bt01.protocol.InvalidPacketLogger;
import nhom07.bt01.protocol.ProtocolConstants;
import nhom07.bt01.tcp.FileTransferService;
import nhom07.bt01.tcp.TcpChatClient;
import nhom07.bt01.tcp.TcpEventListener;
import nhom07.bt01.tcp.TcpServer;

/**
 * Main 4-tab Swing GUI integrating all Group 07 - BT01 modules:
 * - TV1 (Do Manh Duy): Protocol G071, InvalidPacketLogger, NetworkInfoService
 * - TV2 (Nguyen Hoang Khiem): UdpBroadcastDiscovery, UdpRegistryServer, UdpRegistryClient (UDP 6071)
 * - TV3 (Nguyen Phan Viet Hoang): TcpServer, TcpChatClient, FileTransferService SHA-256/MD5 (TCP 6070)
 * - TV4 (Nguyen Bui Minh Phi): MainFrame UI, RegistryServerFrame, DiscoveryBenchmark, CsvExporter
 *
 * @author Nguyen Bui Minh Phi (TV4 - Group 07)
 */
public class MainFrame extends JFrame implements DiscoveryListener, TcpEventListener {

    private static final DateTimeFormatter TIME_FMT =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    // Core services
    private final NetworkInfoService networkInfoService = new NetworkInfoService();
    private final TcpChatClient tcpChatClient = new TcpChatClient();
    private final FileTransferService fileTransferService = new FileTransferService();
    private final ExecutorService bgExecutor = Executors.newCachedThreadPool();

    private TcpServer tcpServer;
    private DiscoveryService discoveryService;
    private RegistryServerFrame registryServerFrame;

    // State
    private List<PeerInfo> currentPeers = new ArrayList<>();
    private PeerInfo selectedPeer;
    private final Map<String, StringBuilder> chatHistoryByIp = new HashMap<>();
    private final List<MeasurementRecord> measurementRecords = new ArrayList<>();
    private final AtomicBoolean fileCancelFlag = new AtomicBoolean(false);
    private final AtomicBoolean broadcastExpStopFlag = new AtomicBoolean(false);
    private final AtomicBoolean systemRunning = new AtomicBoolean(false);

    // Top bar controls
    private final JTextField txtUserName = new JTextField(defaultUserName(), 12);
    private final JComboBox<String> cboAdvertiseIp = new JComboBox<>();
    private final JComboBox<String> cboDiscoveryMode = new JComboBox<>(new String[]{
            "UDP Broadcast (Cung LAN)",
            "UDP Registry (2 mang / Tailscale)"
    });
    private final JTextField txtRegistryIp = new JTextField("127.0.0.1", 12);
    private final JCheckBox chkShowSelf = new JCheckBox("Hien chinh minh", false);
    private final JButton btnStartStop = new JButton("Khoi dong he thong");
    private final JButton btnOpenRegistryServer = new JButton("Mo Registry Server (6071)");
    private final JLabel lblSystemStatus = new JLabel("Trang thai: CHUA CHAY | TCP:6070 | UDP:6071 | Magic:G071");

    // Tab 1: NetworkInterface
    private final DefaultTableModel ifaceTableModel = new DefaultTableModel(
            new Object[]{"Card mang", "Phien ban", "Dia chi IP", "Prefix", "Broadcast", "Phan loai", "Trang thai", "MAC"}, 0) {
        @Override
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };

    // Tab 2: Peers, Chat & File
    private final DefaultTableModel peerTableModel = new DefaultTableModel(
            new Object[]{"Ten thanh vien", "IP", "Cong TCP", "Nguon", "Lan cuoi"}, 0) {
        @Override
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };
    private final JTable tblPeers = new JTable(peerTableModel);
    private final JTextField txtManualTargetIp = new JTextField("", 13);
    private final JLabel lblSelectedPeer = new JLabel("Chua chon thanh vien (chon trong bang hoac nhap IP thu cong)");
    private final JTextArea txtChatArea = new JTextArea();
    private final JTextField txtChatInput = new JTextField();
    private final JButton btnSendChat = new JButton("Gui tin nhan (TCP)");
    private final JComboBox<String> cboChecksumAlgo = new JComboBox<>(new String[]{"SHA-256", "MD5"});
    private final JButton btnSendFile = new JButton("Gui tep (TCP)");
    private final JButton btnCancelFile = new JButton("Huy");
    private final JProgressBar prgFile = new JProgressBar(0, 100);
    private final JLabel lblFileStatus = new JLabel("San sang gui/nhan tep (luu vao received_files/)");

    // Tab 3: Benchmark & CSV
    private final JTextField txtBenchIp = new JTextField("127.0.0.1", 13);
    private final JTextField txtBenchTcpPort = new JTextField(String.valueOf(ProtocolConstants.TCP_PORT), 5);
    private final JTextField txtBenchUdpPort = new JTextField(String.valueOf(ProtocolConstants.UDP_PORT), 5);
    private final JComboBox<String> cboBenchMode = new JComboBox<>(new String[]{
            "UDP Ping/Discovery (6071)",
            "TCP Handshake + Ping (6070)",
            "Ca 2: UDP vs TCP (So sanh N lan)",
            "BT01: Thoi gian phat hien thanh vien (s)"
    });
    private final JTextField txtBenchCount = new JTextField("30", 5);
    private final JComboBox<String> cboBenchCondition = new JComboBox<>(new String[]{
            "0% mat goi",
            "10% Clumsy (Nhom 07)"
    });
    private final JButton btnRunBench = new JButton("Chay do");
    private final JButton btnExportCsv = new JButton("Xuat CSV");
    private final JButton btnExportScalingCsv = new JButton("Xuat Bang N may (CSV)");
    private final JButton btnBroadcast60s = new JButton("Test Broadcast 60s (Cau 1 VPN)");
    private final JButton btnClearBench = new JButton("Xoa bang");
    private final JButton btnTestBadMagic = new JButton("Test goi sai G999 (UDP+TCP)");
    private final JLabel lblBenchSummary = new JLabel("Chua co so lieu do.");
    private final DefaultTableModel benchTableModel = new DefaultTableModel(
            new Object[]{"Thoi gian", "Giao thuc", "Seq", "Bytes", "Mat goi", "RTT (ms)", "KB/s", "Trang thai", "Dieu kien"}, 0) {
        @Override
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };

    // Tab 4: System & Invalid G071 Log
    private final JTextArea txtSystemLog = new JTextArea();

    public MainFrame() {
        super("BAI07 - NHOM 07 - BT01: Chat Nhom Tu Phat Hien Thanh Vien (TCP 6070 | UDP 6071 | G071)");
        initUi();
        refreshNetworkInterfaces();
        InvalidPacketLogger.addListener(entry -> SwingUtilities.invokeLater(() -> appendLog(entry)));
    }

    private static String defaultUserName() {
        try {
            String host = InetAddress.getLocalHost().getHostName();
            if (host != null && !host.isBlank()) {
                return host;
            }
        } catch (Exception ignored) {
        }
        return System.getProperty("user.name", "Member-Nhom07");
    }

    private void initUi() {
        setSize(1120, 740);
        setMinimumSize(new Dimension(960, 620));
        setLocationRelativeTo(null);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        // ===== TOP BAR =====
        JPanel topWrapper = new JPanel(new BorderLayout());
        topWrapper.setBorder(BorderFactory.createEmptyBorder(6, 8, 4, 8));

        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        row1.add(new JLabel("Ten:"));
        row1.add(txtUserName);
        row1.add(new JLabel("IP quang ba:"));
        cboAdvertiseIp.setPreferredSize(new Dimension(160, 26));
        row1.add(cboAdvertiseIp);
        row1.add(new JLabel("Che do:"));
        row1.add(cboDiscoveryMode);
        row1.add(new JLabel("Registry IP:"));
        row1.add(txtRegistryIp);

        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        row2.add(chkShowSelf);
        btnStartStop.setFont(btnStartStop.getFont().deriveFont(Font.BOLD));
        row2.add(btnStartStop);
        row2.add(btnOpenRegistryServer);
        lblSystemStatus.setForeground(new Color(0, 90, 160));
        row2.add(lblSystemStatus);

        topWrapper.add(row1, BorderLayout.NORTH);
        topWrapper.add(row2, BorderLayout.SOUTH);

        // ===== TABS =====
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("1. Giao dien mang (NetworkInterface)", buildTabInterfaces());
        tabs.addTab("2. Thanh vien, Chat 1-1 & Truyen tep (TCP)", buildTabChat());
        tabs.addTab("3. Do dac Clumsy 10% & Xuat CSV", buildTabBenchmark());
        tabs.addTab("4. Nhat ky & Kiem tra goi sai G071", buildTabLog());

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(topWrapper, BorderLayout.NORTH);
        getContentPane().add(tabs, BorderLayout.CENTER);

        // Event wiring
        btnStartStop.addActionListener(e -> toggleSystem());
        btnOpenRegistryServer.addActionListener(e -> openRegistryServerWindow());
        cboDiscoveryMode.addActionListener(e -> updateRegistryFieldState());
        updateRegistryFieldState();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                stopAllServices();
                if (registryServerFrame != null) {
                    registryServerFrame.dispose();
                }
                bgExecutor.shutdownNow();
            }
        });
    }

    private JPanel buildTabInterfaces() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton btnRefresh = new JButton("Lam moi danh sach NetworkInterface");
        btnRefresh.addActionListener(e -> refreshNetworkInterfaces());
        bar.add(btnRefresh);
        bar.add(new JLabel("  (Ho tro phan loai LOOPBACK / PRIVATE / PUBLIC va nhan dien VPN Tailscale 100.64.0.0/10)"));

        JTable tbl = new JTable(ifaceTableModel);
        tbl.setRowHeight(24);
        panel.add(bar, BorderLayout.NORTH);
        panel.add(new JScrollPane(tbl), BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildTabChat() {
        JPanel left = new JPanel(new BorderLayout(6, 6));
        left.setBorder(BorderFactory.createTitledBorder("Thanh vien dang online (tu xoa sau 10s)"));

        tblPeers.setRowHeight(24);
        tblPeers.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        tblPeers.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                onPeerSelected();
            }
        });
        left.add(new JScrollPane(tblPeers), BorderLayout.CENTER);

        JPanel manualPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
        manualPanel.add(new JLabel("Hoac IP truc tiep:"));
        manualPanel.add(txtManualTargetIp);
        JButton btnUseManual = new JButton("Chon IP");
        btnUseManual.addActionListener(e -> selectManualIp());
        manualPanel.add(btnUseManual);
        left.add(manualPanel, BorderLayout.SOUTH);

        JPanel right = new JPanel(new BorderLayout(6, 6));
        right.setBorder(BorderFactory.createTitledBorder("Chat 1-1 & Truyen tep qua TCP 6070"));

        lblSelectedPeer.setFont(lblSelectedPeer.getFont().deriveFont(Font.BOLD));
        lblSelectedPeer.setBorder(BorderFactory.createEmptyBorder(4, 6, 4, 6));
        right.add(lblSelectedPeer, BorderLayout.NORTH);

        txtChatArea.setEditable(false);
        txtChatArea.setLineWrap(true);
        txtChatArea.setWrapStyleWord(true);
        txtChatArea.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        right.add(new JScrollPane(txtChatArea), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new GridLayout(3, 1, 4, 4));

        JPanel chatRow = new JPanel(new BorderLayout(6, 0));
        chatRow.add(txtChatInput, BorderLayout.CENTER);
        chatRow.add(btnSendChat, BorderLayout.EAST);

        JPanel fileRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        fileRow.add(new JLabel("Checksum:"));
        fileRow.add(cboChecksumAlgo);
        fileRow.add(btnSendFile);
        btnCancelFile.setEnabled(false);
        fileRow.add(btnCancelFile);
        prgFile.setStringPainted(true);
        prgFile.setPreferredSize(new Dimension(240, 22));
        fileRow.add(prgFile);

        bottom.add(chatRow);
        bottom.add(fileRow);
        bottom.add(lblFileStatus);
        right.add(bottom, BorderLayout.SOUTH);

        txtChatInput.addActionListener(e -> sendChatAction());
        btnSendChat.addActionListener(e -> sendChatAction());
        btnSendFile.addActionListener(e -> sendFileAction());
        btnCancelFile.addActionListener(e -> fileCancelFlag.set(true));

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(0.38);

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        wrapper.add(split, BorderLayout.CENTER);
        return wrapper;
    }

    private JPanel buildTabBenchmark() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JPanel controls = new JPanel(new GridLayout(2, 1, 4, 4));
        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        row1.add(new JLabel("IP dich:"));
        row1.add(txtBenchIp);
        row1.add(new JLabel("TCP:"));
        row1.add(txtBenchTcpPort);
        row1.add(new JLabel("UDP:"));
        row1.add(txtBenchUdpPort);
        row1.add(new JLabel("Che do:"));
        row1.add(cboBenchMode);
        row1.add(new JLabel("So mau (N):"));
        row1.add(txtBenchCount);

        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        row2.add(new JLabel("Dieu kien:"));
        row2.add(cboBenchCondition);
        row2.add(btnRunBench);
        row2.add(btnExportCsv);
        row2.add(btnExportScalingCsv);
        row2.add(btnClearBench);
        row2.add(btnTestBadMagic);
        row2.add(btnBroadcast60s);

        controls.add(row1);
        controls.add(row2);

        JTable tblBench = new JTable(benchTableModel);
        tblBench.setRowHeight(23);

        lblBenchSummary.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        lblBenchSummary.setFont(lblBenchSummary.getFont().deriveFont(Font.BOLD));

        panel.add(controls, BorderLayout.NORTH);
        panel.add(new JScrollPane(tblBench), BorderLayout.CENTER);
        panel.add(lblBenchSummary, BorderLayout.SOUTH);

        btnRunBench.addActionListener(e -> runBenchmarkAction());
        btnExportCsv.addActionListener(e -> exportCsvAction());
        btnExportScalingCsv.addActionListener(e -> exportScalingCsvAction());
        btnBroadcast60s.addActionListener(e -> toggleBroadcast60sAction());
        btnClearBench.addActionListener(e -> {
            measurementRecords.clear();
            benchTableModel.setRowCount(0);
            lblBenchSummary.setText("Da xoa bang so lieu.");
        });
        btnTestBadMagic.addActionListener(e -> testInvalidMagicAction());

        return panel;
    }

    private JPanel buildTabLog() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        JButton btnClear = new JButton("Xoa nhat ky");
        JButton btnSave = new JButton("Luu nhat ky (.txt)");
        bar.add(btnClear);
        bar.add(btnSave);
        bar.add(new JLabel("  File log goi sai tu dong: " + InvalidPacketLogger.getLogFilePath()));

        txtSystemLog.setEditable(false);
        txtSystemLog.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

        btnClear.addActionListener(e -> txtSystemLog.setText(""));
        btnSave.addActionListener(e -> saveLogAction());

        panel.add(bar, BorderLayout.NORTH);
        panel.add(new JScrollPane(txtSystemLog), BorderLayout.CENTER);
        return panel;
    }

    // ==================== ACTIONS & LOGIC ====================

    private void updateRegistryFieldState() {
        boolean isRegistry = cboDiscoveryMode.getSelectedIndex() == 1;
        txtRegistryIp.setEnabled(isRegistry);
    }

    private void refreshNetworkInterfaces() {
        ifaceTableModel.setRowCount(0);
        String previousIp = (String) cboAdvertiseIp.getSelectedItem();
        cboAdvertiseIp.removeAllItems();

        try {
            List<NetworkInterfaceInfo> infos = networkInfoService.listInterfaces(true);
            String preferred = networkInfoService.pickPreferredIpv4();
            for (NetworkInterfaceInfo info : infos) {
                ifaceTableModel.addRow(new Object[]{
                        info.interfaceName(),
                        info.ipVersion(),
                        info.ipAddress(),
                        "/" + info.prefixLength(),
                        info.formattedBroadcast(),
                        info.formattedCategory(),
                        info.up() ? "UP" : "DOWN",
                        info.macAddress()
                });
                if ("IPv4".equals(info.ipVersion()) && info.up()) {
                    cboAdvertiseIp.addItem(info.ipAddress());
                }
            }
            if (previousIp != null && containsItem(cboAdvertiseIp, previousIp)) {
                cboAdvertiseIp.setSelectedItem(previousIp);
            } else if (containsItem(cboAdvertiseIp, preferred)) {
                cboAdvertiseIp.setSelectedItem(preferred);
            }
            appendLog("[NET] Da tai " + infos.size() + " dia chi giao dien mang. IP uu tien: " + preferred);
        } catch (IOException ex) {
            appendLog("[NET-ERROR] Loi liet ke NetworkInterface: " + ex.getMessage());
        }
    }

    private static boolean containsItem(JComboBox<String> combo, String value) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (value.equals(combo.getItemAt(i))) {
                return true;
            }
        }
        return false;
    }

    private void toggleSystem() {
        if (systemRunning.get()) {
            stopAllServices();
        } else {
            startAllServices();
        }
    }

    private void startAllServices() {
        String myName = txtUserName.getText().trim();
        if (myName.isEmpty()) {
            myName = defaultUserName();
            txtUserName.setText(myName);
        }
        String myIp = (String) cboAdvertiseIp.getSelectedItem();
        if (myIp == null || myIp.isBlank()) {
            myIp = networkInfoService.pickPreferredIpv4();
        }

        boolean useRegistry = cboDiscoveryMode.getSelectedIndex() == 1;
        String registryIp = txtRegistryIp.getText().trim();
        if (useRegistry && registryIp.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Vui long nhap IP cua UDP Registry Server!", "Thieu Registry IP", JOptionPane.WARNING_MESSAGE);
            return;
        }

        try {
            tcpServer = new TcpServer(ProtocolConstants.TCP_PORT, Path.of(ProtocolConstants.DEFAULT_RECEIVE_DIR), this);
            tcpServer.start();

            PeerInfo localPeer = new PeerInfo(
                    myName, myIp, ProtocolConstants.TCP_PORT,
                    System.currentTimeMillis(),
                    useRegistry ? UdpRegistryClient.SOURCE_TAG : UdpBroadcastDiscovery.SOURCE_TAG
            );

            if (useRegistry) {
                discoveryService = new UdpRegistryClient(
                        registryIp, ProtocolConstants.UDP_PORT, localPeer,
                        ProtocolConstants.DISCOVERY_INTERVAL_MS, ProtocolConstants.PEER_TIMEOUT_MS,
                        chkShowSelf.isSelected(), this
                );
            } else {
                discoveryService = new UdpBroadcastDiscovery(
                        localPeer, ProtocolConstants.UDP_PORT,
                        ProtocolConstants.DISCOVERY_INTERVAL_MS, ProtocolConstants.PEER_TIMEOUT_MS,
                        chkShowSelf.isSelected(), networkInfoService, this
                );
            }
            discoveryService.start();

            systemRunning.set(true);
            btnStartStop.setText("Dung he thong");
            cboDiscoveryMode.setEnabled(false);
            cboAdvertiseIp.setEnabled(false);
            txtUserName.setEnabled(false);
            txtRegistryIp.setEnabled(false);
            chkShowSelf.setEnabled(false);
            lblSystemStatus.setText("DANG CHAY | IP: " + myIp + " | TCP:6070 | " + discoveryService.getModeName());
            appendLog("[SYSTEM] Da khoi dong TCP:6070 & " + discoveryService.getModeName() + " voi IP " + myIp);
        } catch (IOException ex) {
            stopAllServices();
            JOptionPane.showMessageDialog(this,
                    "Khong the khoi dong he thong:\n" + ex.getMessage()
                    + "\nKiem tra lai cong 6070/6071 xem co dang bi chuong trinh khac su dung khong.",
                    "Loi khoi dong", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void stopAllServices() {
        systemRunning.set(false);
        if (discoveryService != null) {
            discoveryService.close();
            discoveryService = null;
        }
        if (tcpServer != null) {
            tcpServer.close();
            tcpServer = null;
        }
        btnStartStop.setText("Khoi dong he thong");
        cboDiscoveryMode.setEnabled(true);
        cboAdvertiseIp.setEnabled(true);
        txtUserName.setEnabled(true);
        chkShowSelf.setEnabled(true);
        updateRegistryFieldState();
        peerTableModel.setRowCount(0);
        currentPeers.clear();
        lblSystemStatus.setText("Trang thai: DA DUNG | TCP:6070 | UDP:6071 | Magic:G071");
        appendLog("[SYSTEM] Da dung TCP Server va UDP Discovery.");
    }

    private void openRegistryServerWindow() {
        if (registryServerFrame == null || !registryServerFrame.isDisplayable()) {
            registryServerFrame = new RegistryServerFrame();
        }
        registryServerFrame.setVisible(true);
        registryServerFrame.toFront();
    }

    private void onPeerSelected() {
        int row = tblPeers.getSelectedRow();
        if (row >= 0 && row < currentPeers.size()) {
            selectedPeer = currentPeers.get(row);
            lblSelectedPeer.setText("Dang chat voi: " + selectedPeer.name()
                    + " (" + selectedPeer.ip() + ":" + selectedPeer.tcpPort() + ")");
            txtBenchIp.setText(selectedPeer.ip());
            refreshChatView();
        }
    }

    private void selectManualIp() {
        String ip = txtManualTargetIp.getText().trim();
        if (ip.isEmpty()) {
            return;
        }
        selectedPeer = new PeerInfo("Peer-" + ip, ip, ProtocolConstants.TCP_PORT, System.currentTimeMillis(), "MANUAL");
        lblSelectedPeer.setText("Dang chat voi (IP thu cong): " + ip + ":" + ProtocolConstants.TCP_PORT);
        txtBenchIp.setText(ip);
        refreshChatView();
    }

    private void sendChatAction() {
        if (selectedPeer == null) {
            JOptionPane.showMessageDialog(this, "Hay chon 1 thanh vien ben trai hoac nhap IP truc tiep!", "Chua chon dich", JOptionPane.WARNING_MESSAGE);
            return;
        }
        String text = txtChatInput.getText().trim();
        if (text.isEmpty()) {
            return;
        }
        PeerInfo target = selectedPeer;
        String myName = txtUserName.getText().trim().isEmpty() ? "Toi" : txtUserName.getText().trim();
        txtChatInput.setText("");

        bgExecutor.submit(() -> {
            try {
                TcpChatClient.ChatSendResult res = tcpChatClient.sendChatMessage(target.ip(), target.tcpPort(), myName, text);
                String line = String.format(Locale.US, "[%s] Toi: %s  (ACK=%s, RTT=%.2f ms)",
                        LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")), text, res.acknowledged(), res.rttMs());
                SwingUtilities.invokeLater(() -> {
                    appendChatHistory(target.ip(), line);
                    appendLog("[TCP-CHAT-OUT] -> " + target.ip() + ":" + target.tcpPort() + " | RTT=" + String.format(Locale.US, "%.2f ms", res.rttMs()));
                });
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> {
                    appendChatHistory(target.ip(), "[LOI GUI] " + ex.getMessage());
                    appendLog("[TCP-CHAT-ERR] " + ex.getMessage());
                });
            }
        });
    }

    private void sendFileAction() {
        if (selectedPeer == null) {
            JOptionPane.showMessageDialog(this, "Hay chon 1 thanh vien ben trai hoac nhap IP truc tiep!", "Chua chon dich", JOptionPane.WARNING_MESSAGE);
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Chon tep gui qua TCP 6070");
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File file = chooser.getSelectedFile();
        PeerInfo target = selectedPeer;
        String myName = txtUserName.getText().trim().isEmpty() ? "Toi" : txtUserName.getText().trim();
        String algo = (String) cboChecksumAlgo.getSelectedItem();

        fileCancelFlag.set(false);
        btnSendFile.setEnabled(false);
        btnCancelFile.setEnabled(true);
        prgFile.setValue(0);

        bgExecutor.submit(() -> {
            try {
                FileTransferService.FileSendResult res = fileTransferService.sendFile(
                        target.ip(), target.tcpPort(), myName, file.toPath(), algo, fileCancelFlag,
                        progress -> SwingUtilities.invokeLater(() -> {
                            prgFile.setValue(progress.percent());
                            lblFileStatus.setText("[GUI] " + progress.fileName() + " - " + progress.percent() + "% (" + progress.statusMessage() + ")");
                        })
                );
                SwingUtilities.invokeLater(() -> {
                    btnSendFile.setEnabled(true);
                    btnCancelFile.setEnabled(false);
                    String summary = String.format(Locale.US, "[TEP GUI] %s (%d bytes) | %s | %.2f MB/s | %s=%s",
                            res.fileName(), res.fileSize(), res.success() ? "OK" : "LOI: " + res.remoteMessage(),
                            res.throughputMBps(), res.checksumAlgorithm(), res.checksumHex());
                    appendChatHistory(target.ip(), summary);
                    appendLog(summary);
                });
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> {
                    btnSendFile.setEnabled(true);
                    btnCancelFile.setEnabled(false);
                    lblFileStatus.setText("Loi gui tep: " + ex.getMessage());
                    appendLog("[FILE-ERR] " + ex.getMessage());
                });
            }
        });
    }

    private void runBenchmarkAction() {
        String ip = txtBenchIp.getText().trim();
        if (ip.isEmpty()) {
            ip = "127.0.0.1";
            txtBenchIp.setText(ip);
        }
        final String targetIp = ip;
        final int tcpPort = parseIntOrDefault(txtBenchTcpPort.getText(), ProtocolConstants.TCP_PORT);
        final int udpPort = parseIntOrDefault(txtBenchUdpPort.getText(), ProtocolConstants.UDP_PORT);
        final int count = Math.max(1, Math.min(2000, parseIntOrDefault(txtBenchCount.getText(), 30)));
        final int modeIdx = cboBenchMode.getSelectedIndex();
        final String condition = (String) cboBenchCondition.getSelectedItem();

        btnRunBench.setEnabled(false);
        lblBenchSummary.setText("Dang chay do " + count + " mau toi " + targetIp + "...");

        bgExecutor.submit(() -> {
            try {
                if (modeIdx == 0 || modeIdx == 2) {
                    DiscoveryBenchmark.runUdpBenchmark(targetIp, udpPort, count, 1000, condition,
                            rec -> SwingUtilities.invokeLater(() -> addBenchRecord(rec)));
                }
                if (modeIdx == 1 || modeIdx == 2) {
                    DiscoveryBenchmark.runTcpBenchmark(targetIp, tcpPort, count, 2000, condition,
                            rec -> SwingUtilities.invokeLater(() -> addBenchRecord(rec)));
                }
                if (modeIdx == 3) {
                    int trials = Math.max(3, Math.min(20, count));
                    int peersN = Math.max(4, currentPeers.size() + 1);
                    DiscoveryBenchmark.runPeerDiscoveryTimeBenchmark(
                            targetIp, udpPort, tcpPort, trials, peersN, condition,
                            rec -> SwingUtilities.invokeLater(() -> addBenchRecord(rec)));
                }
                SwingUtilities.invokeLater(() -> {
                    btnRunBench.setEnabled(true);
                    updateBenchmarkSummary();
                    appendLog("[BENCH] Hoan tat do " + count + " mau (" + condition + ") toi " + targetIp);
                });
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> {
                    btnRunBench.setEnabled(true);
                    lblBenchSummary.setText("Loi do dac: " + ex.getMessage());
                    appendLog("[BENCH-ERR] " + ex.getMessage());
                });
            }
        });
    }

    private void addBenchRecord(MeasurementRecord r) {
        measurementRecords.add(r);
        benchTableModel.addRow(new Object[]{
                r.timestamp(),
                r.protocol(),
                r.seqNum(),
                r.payloadBytes(),
                r.lost(),
                String.format(Locale.US, "%.3f", r.rttMs()),
                String.format(Locale.US, "%.2f", r.throughputKBps()),
                r.checksumValid(),
                r.condition()
        });
    }

    private void updateBenchmarkSummary() {
        DiscoveryBenchmark.BenchmarkSummary udp = DiscoveryBenchmark.summarize("UDP", measurementRecords);
        DiscoveryBenchmark.BenchmarkSummary tcp = DiscoveryBenchmark.summarize("TCP", measurementRecords);
        DiscoveryBenchmark.BenchmarkSummary udpDisc = DiscoveryBenchmark.summarize("UDP_DISCOVERY", measurementRecords);
        DiscoveryBenchmark.BenchmarkSummary tcpDisc = DiscoveryBenchmark.summarize("TCP_DISCOVERY", measurementRecords);
        if (udpDisc.totalSent() > 0 || tcpDisc.totalSent() > 0) {
            lblBenchSummary.setText(String.format(Locale.US,
                    "BT01 Phat hien -> UDP: avg=%.3f s (mat %.1f%%) | TCP: avg=%.3f s (mat %.1f%%)  ||  Ping UDP=%.2f ms, TCP=%.2f ms",
                    udpDisc.avgRttMs() / 1000.0, udpDisc.lossPercent(),
                    tcpDisc.avgRttMs() / 1000.0, tcpDisc.lossPercent(),
                    udp.avgRttMs(), tcp.avgRttMs()));
        } else {
            lblBenchSummary.setText(String.format(Locale.US,
                    "UDP: %d/%d (mat %.1f%%, avg=%.2f ms, max=%.2f ms)  |  TCP: %d/%d (mat %.1f%%, avg=%.2f ms, max=%.2f ms)",
                    udp.received(), udp.totalSent(), udp.lossPercent(), udp.avgRttMs(), udp.maxRttMs(),
                    tcp.received(), tcp.totalSent(), tcp.lossPercent(), tcp.avgRttMs(), tcp.maxRttMs()));
        }
    }

    private void exportScalingCsvAction() {
        DiscoveryBenchmark.BenchmarkSummary udp = DiscoveryBenchmark.summarize("UDP", measurementRecords);
        DiscoveryBenchmark.BenchmarkSummary tcp = DiscoveryBenchmark.summarize("TCP", measurementRecords);
        DiscoveryBenchmark.BenchmarkSummary udpDisc = DiscoveryBenchmark.summarize("UDP_DISCOVERY", measurementRecords);
        double udpAvgMs = (udpDisc.received() > 0) ? udpDisc.avgRttMs() : (udp.received() > 0 ? udp.avgRttMs() : 40.0);
        double tcpAvgMs = (tcp.received() > 0) ? tcp.avgRttMs() : 50.0;

        int[] peerCounts = {4, 10, 20, 50};
        List<DiscoveryBenchmark.PeerScalingRow> rows =
                DiscoveryBenchmark.buildNPeerScalingTable(peerCounts, udpAvgMs, tcpAvgMs);

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Luu Bang So Sanh N May (BT01 Muc 2.1 & Cau 2)");
        chooser.setSelectedFile(new File("bt01_nhom07_so_sanh_N_may.csv"));
        chooser.setFileFilter(new FileNameExtensionFilter("CSV Files (*.csv)", "csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File out = chooser.getSelectedFile();
        if (!out.getName().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            out = new File(out.getAbsolutePath() + ".csv");
        }
        try {
            DiscoveryBenchmark.exportScalingCsv(out.toPath(), rows);
            appendLog("[CSV-N-PEERS] Da xuat bang N=4,10,20,50 ra: " + out.getAbsolutePath());
            JOptionPane.showMessageDialog(this, "Da xuat Bang so sanh N may (CSV):\n" + out.getAbsolutePath());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Loi xuat CSV N may: " + ex.getMessage(), "Loi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void toggleBroadcast60sAction() {
        if ("Dung Broadcast 60s".equals(btnBroadcast60s.getText())) {
            broadcastExpStopFlag.set(true);
            return;
        }
        int udpPort = parseIntOrDefault(txtBenchUdpPort.getText(), ProtocolConstants.UDP_PORT);
        broadcastExpStopFlag.set(false);
        btnBroadcast60s.setText("Dung Broadcast 60s");
        bgExecutor.submit(() -> {
            try {
                DiscoveryBenchmark.BroadcastExperimentResult res = DiscoveryBenchmark.runBroadcastVpnExperiment(
                        udpPort, 60, broadcastExpStopFlag,
                        line -> SwingUtilities.invokeLater(() -> appendLog(line)));
                SwingUtilities.invokeLater(() -> {
                    btnBroadcast60s.setText("Test Broadcast 60s (Cau 1 VPN)");
                    JOptionPane.showMessageDialog(this,
                            "Hoan tat thu nghiem Broadcast (Cau 1):\n"
                            + "- Tong so goi UDP broadcast da gui: " + res.packetsSent()
                            + "\n- Kiem tra Wireshark / Tab 4 tren may khac mang (4G/Tailscale) de chup minh chung 0 goi nhan duoc.",
                            "Ket qua Test Broadcast 60s", JOptionPane.INFORMATION_MESSAGE);
                });
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> {
                    btnBroadcast60s.setText("Test Broadcast 60s (Cau 1 VPN)");
                    appendLog("[VPN-BROADCAST-ERR] " + ex.getMessage());
                });
            }
        });
    }

    private void exportCsvAction() {
        if (measurementRecords.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Chua co du lieu de xuat CSV!", "Thong bao", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Luu file CSV ket qua do Nhom 07");
        chooser.setSelectedFile(new File("benchmark_nhom07_bt01.csv"));
        chooser.setFileFilter(new FileNameExtensionFilter("CSV Files (*.csv)", "csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File out = chooser.getSelectedFile();
        if (!out.getName().toLowerCase(Locale.ROOT).endsWith(".csv")) {
            out = new File(out.getAbsolutePath() + ".csv");
        }
        try {
            CsvExporter.export(out.toPath(), measurementRecords);
            appendLog("[CSV] Da xuat " + measurementRecords.size() + " dong ra: " + out.getAbsolutePath());
            JOptionPane.showMessageDialog(this, "Da xuat CSV thanh cong:\n" + out.getAbsolutePath());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Loi xuat CSV: " + ex.getMessage(), "Loi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void testInvalidMagicAction() {
        String ip = txtBenchIp.getText().trim().isEmpty() ? "127.0.0.1" : txtBenchIp.getText().trim();
        int tcpPort = parseIntOrDefault(txtBenchTcpPort.getText(), ProtocolConstants.TCP_PORT);
        int udpPort = parseIntOrDefault(txtBenchUdpPort.getText(), ProtocolConstants.UDP_PORT);
        bgExecutor.submit(() -> {
            try {
                DiscoveryBenchmark.sendInvalidMagicBoth(ip, udpPort, tcpPort);
                SwingUtilities.invokeLater(() -> {
                    appendLog("[TEST-BAD-MAGIC] Da gui goi sai 'G999' qua ca UDP:" + udpPort + " va TCP:" + tcpPort + " toi " + ip);
                    JOptionPane.showMessageDialog(this,
                            "Da gui goi sai dinh danh 'G999' qua UDP:" + udpPort + " va TCP:" + tcpPort + " toi " + ip
                            + ".\nMo Tab 4 tren may nhan de xem dong [DROP-UDP] / [DROP-TCP]!",
                            "Test G999", JOptionPane.INFORMATION_MESSAGE);
                });
            } catch (IOException ex) {
                SwingUtilities.invokeLater(() -> appendLog("[TEST-BAD-MAGIC-ERR] " + ex.getMessage()));
            }
        });
    }

    private void saveLogAction() {
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("log_nhom07_bt01.txt"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            Files.writeString(chooser.getSelectedFile().toPath(), txtSystemLog.getText(), StandardCharsets.UTF_8);
            JOptionPane.showMessageDialog(this, "Da luu nhat ky thanh cong!");
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Loi luu nhat ky: " + ex.getMessage(), "Loi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void appendChatHistory(String peerIp, String line) {
        chatHistoryByIp.computeIfAbsent(peerIp, k -> new StringBuilder()).append(line).append('\n');
        if (selectedPeer != null && peerIp.equals(selectedPeer.ip())) {
            refreshChatView();
        }
    }

    private void refreshChatView() {
        if (selectedPeer == null) {
            txtChatArea.setText("");
            return;
        }
        StringBuilder sb = chatHistoryByIp.get(selectedPeer.ip());
        txtChatArea.setText(sb == null ? "" : sb.toString());
        txtChatArea.setCaretPosition(txtChatArea.getDocument().getLength());
    }

    private void appendLog(String msg) {
        String ts = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        txtSystemLog.append("[" + ts + "] " + msg + "\n");
        txtSystemLog.setCaretPosition(txtSystemLog.getDocument().getLength());
    }

    private static int parseIntOrDefault(String text, int def) {
        try {
            return Integer.parseInt(text.trim());
        } catch (Exception e) {
            return def;
        }
    }

    // ==================== DiscoveryListener (TV2) ====================

    @Override
    public void onPeerListUpdated(List<PeerInfo> activePeers) {
        SwingUtilities.invokeLater(() -> {
            String prevKey = (selectedPeer == null) ? null : selectedPeer.key();
            currentPeers = new ArrayList<>(activePeers);
            peerTableModel.setRowCount(0);
            int reselectRow = -1;
            for (int i = 0; i < currentPeers.size(); i++) {
                PeerInfo p = currentPeers.get(i);
                peerTableModel.addRow(new Object[]{
                        p.name(),
                        p.ip(),
                        p.tcpPort(),
                        p.discoverySource(),
                        TIME_FMT.format(Instant.ofEpochMilli(p.lastSeenMillis()))
                });
                if (prevKey != null && prevKey.equals(p.key())) {
                    reselectRow = i;
                }
            }
            if (reselectRow >= 0) {
                tblPeers.setRowSelectionInterval(reselectRow, reselectRow);
            }
        });
    }

    @Override
    public void onDiscoveryLog(String message) {
        SwingUtilities.invokeLater(() -> appendLog("[DISCOVERY] " + message));
    }

    // ==================== TcpEventListener (TV1/TV3) ====================

    @Override
    public void onChatMessageReceived(ChatMessage message) {
        SwingUtilities.invokeLater(() -> {
            String line = String.format("[%s] %s (%s): %s",
                    TIME_FMT.format(Instant.ofEpochMilli(message.receivedAtMillis())),
                    message.senderName(), message.senderIp(), message.content());
            appendChatHistory(message.senderIp(), line);
            appendLog("[TCP-CHAT-IN] " + message.senderName() + " (" + message.senderIp() + "): " + message.content());
            if (selectedPeer == null) {
                selectedPeer = new PeerInfo(message.senderName(), message.senderIp(),
                        ProtocolConstants.TCP_PORT, message.receivedAtMillis(), "TCP_IN");
                lblSelectedPeer.setText("Dang chat voi: " + selectedPeer.name() + " (" + selectedPeer.ip() + ")");
                refreshChatView();
            }
        });
    }

    @Override
    public void onFileProgress(FileTransferProgress progress) {
        SwingUtilities.invokeLater(() -> {
            prgFile.setValue(progress.percent());
            lblFileStatus.setText((progress.outgoing() ? "[GUI] " : "[NHAN] ")
                    + progress.fileName() + " - " + progress.percent() + "% (" + progress.statusMessage() + ")");
        });
    }

    @Override
    public void onFileReceived(FileTransferMeta meta, Path savedFile, boolean checksumValid, String computedChecksum) {
        SwingUtilities.invokeLater(() -> {
            String msg = String.format("[TEP NHAN] %s tu %s | %s=%s | Hop le=%s | Luu tai: %s",
                    meta.fileName(), meta.senderName(), meta.checksumAlgorithm(), computedChecksum,
                    checksumValid ? "OK" : "SAI CHECKSUM", savedFile.toAbsolutePath());
            appendLog(msg);
            if (selectedPeer != null) {
                appendChatHistory(selectedPeer.ip(), msg);
            }
            JOptionPane.showMessageDialog(this, msg,
                    checksumValid ? "Nhan tep thanh cong" : "Canh bao Checksum",
                    checksumValid ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.ERROR_MESSAGE);
        });
    }

    @Override
    public void onTcpError(String context, Exception error) {
        SwingUtilities.invokeLater(() -> appendLog("[TCP-ERR] " + context + ": " + error.getMessage()));
    }

    public static void main(String[] args) {
        // Must run before any InetAddress/Socket init so macOS & Windows use IPv4 consistently.
        System.setProperty("java.net.preferIPv4Stack", "true");
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
        }
        SwingUtilities.invokeLater(() -> new MainFrame().setVisible(true));
    }
}
