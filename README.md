# BAI07 - NHÓM 07 - BT01: Ứng dụng Chat Nhóm Tự Phát Hiện Thành Viên

## 1. Thông số bắt buộc Nhóm 07
- **Đề bài:** BT01 – Ứng dụng chat nhóm tự phát hiện thành viên (`(07 % 7) + 1 = 1`)
- **Cổng TCP:** `6070` (`6000 + 10 × 7`) — Chat 1–1 & Truyền tệp (SHA-256/MD5)
- **Cổng UDP:** `6071` (`6070 + 1`) — UDP Broadcast (LAN) & UDP Registry Server (2 mạng khác nhau)
- **Định danh gói tin (4 byte đầu):** `G071` (ASCII) — Mọi gói tin TCP & UDP sai định danh đều bị loại bỏ và ghi log vào `logs/invalid_packets.log`
- **Tỉ lệ mất gói giả lập:** `10%` (`5% × ((7 mod 3) + 1)`) — Đo bằng `clumsy` trên Windows
- **Ngôn ngữ & IDE:** Java SE 17+ (Maven), Apache NetBeans (không dùng thư viện ngoài)

## 2. Phân công mã nguồn theo thư mục (4 thành viên)
| Thư mục (`src/main/java/nhom07/bt01/...`) | Phụ trách | Máy | Nhánh Git | Nội dung phụ trách |
|---|---|---|---|---|
| `protocol/`, `model/`, `network/`, `app/` | **TV1 – Đỗ Mạnh Duy (Trưởng nhóm)** | macOS | `duy-tv1` | Khung Maven NetBeans, giao thức `G071` (`PacketCodec`, `InvalidPacketLogger`), `NetworkInterface` (`NetworkInfoService`), bộ test `Tv1QuickTestMain`, cấu hình Tailscale & review/merge Git |
| `discovery/` | **TV2 – Nguyễn Hoàng Khiêm** | Windows | `feat/udp-discovery` | **UDP Broadcast (3s/10s) & UDP Registry Server (`6071`)**: `UdpBroadcastDiscovery`, `UdpRegistryServer`, `UdpRegistryClient`, thử nghiệm chứng minh Broadcast trên VPN (xem `discovery/README_TV2.md`) |
| `tcp/` | **TV3 – Nguyễn Phan Việt Hoàng** | Windows | `feat/tcp-chat-file` | **TCP Chat 1–1 & Truyền tệp + Checksum (`6070`)**: `TcpServer`, `TcpChatClient`, `FileTransferService`, `ChecksumUtil` (tiếp nhận khung lõi, hoàn thiện/kiểm thử Chat & File SHA-256/MD5 xuyên 2 mạng; xem `tcp/README_TV3.md`) |
| `ui/`, `benchmark/` | **TV4 – Nguyễn Bùi Minh Phi** | Windows | `feat/ui-benchmark` | **Giao diện Swing (`MainFrame`), Đo đạc CSV (`DiscoveryBenchmark`), `clumsy` 10%, Wireshark & Video demo ≤ 5 phút** (xem `ui/README_TV3.md` và `benchmark/README_TV4.md`) |

## 3. Cách mở và chạy trên Apache NetBeans (macOS & Windows)
1. Cài **JDK 17 trở lên** (khuyên dùng JDK 17/21/25) và **Apache NetBeans**.
2. Trong NetBeans chọn **File → Open Project...** → chọn thư mục `BAI07-NHOM07-BT01-ChatDiscovery`.
3. (Khuyên dùng cho macOS) Chuột phải project → **Properties → Run → VM Options**, thêm:
   `-Djava.net.preferIPv4Stack=true`
4. Biên dịch và chạy bằng dòng lệnh (hoặc bấm nút **Run** trong NetBeans để mở giao diện Swing `MainFrame`):
   ```bash
   mvn compile
   # Chạy ứng dụng giao diện chính (4 tab: NetworkInterface, Chat/File, Benchmark CSV, Log G071)
   mvn exec:java -Dexec.mainClass="nhom07.bt01.ui.MainFrame"

   # Hoặc chạy riêng UDP Registry Server (trên 1 máy khi demo 2 mạng qua Tailscale)
   mvn exec:java -Dexec.mainClass="nhom07.bt01.discovery.UdpRegistryServer"

   # Chạy bộ tự kiểm thử tự động (TV1 Core, TV2 UDP Discovery, TV3 TCP 7 kịch bản)
   java -Djava.net.preferIPv4Stack=true -cp target/classes nhom07.bt01.app.Tv1QuickTestMain --self-test
   java -Djava.net.preferIPv4Stack=true -cp target/classes nhom07.bt01.discovery.Tv2DiscoveryTestMain --self-test
   java -Djava.net.preferIPv4Stack=true -cp target/classes nhom07.bt01.tcp.Tv3TcpTestMain
   ```

## 4. Cấu hình mạng & Tường lửa (2 mạng vật lý khác nhau)
- **Kết nối 2 mạng (Wi-Fi + 4G):** Cài **Tailscale** trên máy macOS (Wi-Fi) và máy Windows (4G), đăng nhập chung tài khoản để lấy IP VPN dạng `100.x.y.z`.
- **Mở cổng trên Windows Defender Firewall (TV2, TV3, TV4):**
  ```powershell
  netsh advfirewall firewall add rule name="Nhom07 TCP 6070" dir=in action=allow protocol=TCP localport=6070
  netsh advfirewall firewall add rule name="Nhom07 UDP 6071" dir=in action=allow protocol=UDP localport=6071
  ```
- **Bộ lọc `clumsy` (Windows, Run as Administrator) cho Nhóm 07:**
  - Filter: `tcp.DstPort == 6070 or tcp.SrcPort == 6070 or udp.DstPort == 6071 or udp.SrcPort == 6071`
  - Tích **Drop**, **Chance (%) = `10.0`**

## 5. Đặc tả nhanh định dạng gói tin `G071` (Big-Endian)
### Gói UDP (cổng `6071`)
| Offset | Trường | Kích thước | Kiểu | Ý nghĩa |
|---|---|---|---|---|
| 0 | `magic` | 4 byte | ASCII | `G071` |
| 4 | `type` | 1 byte | `byte` | `0x01` HELLO, `0x02` REGISTER, `0x03` LIST_REQ, `0x04` LIST_RES, `0x05` PING_ECHO |
| 5 | `seq` | 4 byte | `int32` | Số thứ tự gói tin |
| 9 | `timestampNanos` | 8 byte | `int64` | Thời điểm gửi (`System.nanoTime()`) |
| 17 | `payloadLength` | 2 byte | `uint16` | Độ dài payload (byte) |
| 19 | `payload` | `N` byte | UTF-8 | Dữ liệu (VD: `name|ip|tcpPort`) |

### Khung TCP (cổng `6070`)
| Offset | Trường | Kích thước | Kiểu | Ý nghĩa |
|---|---|---|---|---|
| 0 | `magic` | 4 byte | ASCII | `G071` |
| 4 | `type` | 1 byte | `byte` | `0x10` CHAT_MSG, `0x11` CHAT_ACK, `0x20` FILE_META, `0x21` FILE_DATA, `0x22` FILE_ACK, `0x30` TCP_PING |
| 5 | `payloadLength` | 4 byte | `int32` | Độ dài payload (byte) |
| 9 | `payload` | `N` byte | Binary/UTF-8 | Nội dung tin nhắn, metadata tệp (chỉ tên tệp, kích thước, checksum SHA-256), hoặc chunk dữ liệu 64 KB |
