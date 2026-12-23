# BAI07 - NHÓM 07 - BT01: Ứng dụng Chat P2P Tự Phát Hiện Thành Viên & Đo Đạc Hiệu Năng (UI + Benchmark)

- **Thành viên phụ trách:** TV4 – Nguyễn Bùi Minh Phi
- **Nhánh Git:** `feat/ui-benchmark`
- **Môi trường:** Java SE 11+ (Ant Project), Apache NetBeans (không dùng thư viện ngoài)

## 1. Thông số bắt buộc Nhóm 07
- **Mã định danh gói tin (4 byte đầu):** `G071` (`0x47 0x30 0x37 0x31`) — Mọi gói tin TCP/UDP sai định danh đều bị loại bỏ và ghi nhật ký.
- **Cổng TCP:** `6070` (`6000 + 10 × 7`) — Chat 1–1, Truyền tệp theo chunk 32 KB có đối chiếu checksum (`SHA-256`), đo đạc TCP Probe.
- **Cổng UDP:** `6071` (`6070 + 1`) — UDP Broadcast Discovery (chu kỳ 3 giây, timeout 10 giây), UDP Registry Server/Client (2 mạng khác nhau), đo đạc UDP Probe.
- **Tỉ lệ mất gói giả lập (`clumsy`):** `10%` (`5% × ((7 mod 3) + 1)`).

## 2. Cấu trúc dự án (`BT01_Nhom07_ChatP2P/`)
```text
BT01_Nhom07_ChatP2P/
├── build.xml
├── manifest.mf
├── nbproject/
│   ├── build-impl.xml
│   ├── project.properties
│   └── project.xml
└── src/bt01/nhom07/
    ├── model/
    │   ├── MeasurementRecord.java      # Bản ghi kết quả đo RTT / Throughput / Loss
    │   ├── NetworkInterfaceInfo.java   # Thông tin card mạng (IPv4/IPv6, Prefix, Broadcast, phân loại)
    │   └── PeerInfo.java               # Thông tin thành viên trực tuyến
    ├── protocol/
    │   ├── ProtocolConstants.java      # Hằng số cổng 6070/6071, magic G071, mã gói tin
    │   ├── ChecksumUtil.java           # Tính checksum kiểm tra toàn vẹn tệp
    │   ├── InvalidMagicException.java  # Ngoại lệ khi sai 4 byte G071
    │   ├── TcpFrameCodec.java          # Đóng/mở khung tin TCP
    │   └── UdpPacketCodec.java         # Đóng/mở gói tin UDP
    ├── network/
    │   ├── NetworkDiscoveryUtil.java   # Quét giao diện mạng (NetworkInterface)
    │   ├── UdpDiscoveryService.java    # UDP Broadcast (LAN) & Registry Client
    │   ├── UdpRegistryService.java     # UDP Registry Server (2 mạng khác nhau / VPN)
    │   ├── TcpPeerService.java         # Chat 1–1, truyền tệp, TCP Probe
    │   └── CsvExporter.java            # Xuất kết quả đo đạc CSV UTF-8 (có BOM cho Excel)
    └── ui/
        ├── FrmMain.java / .form        # Giao diện chính Swing (Mạng, Peers, Chat/File, Đo đạc CSV)
        └── FrmRegistryServer.java / .form  # Giao diện Máy chủ Đăng ký UDP Registry Server
```

## 3. Cách mở và chạy trên Apache NetBeans
1. Mở **Apache NetBeans** → chọn **File → Open Project...**
2. Chọn thư mục `BT01_Nhom07_ChatP2P`.
3. Nhấn **Run Project (`F6`)** để chạy giao diện chính `bt01.nhom07.ui.FrmMain` (hoặc chạy riêng `bt01.nhom07.ui.FrmRegistryServer` khi cần bật máy chủ đăng ký độc lập).
