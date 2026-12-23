# NHÓM 07 - ĐỀ BT01: MODULE TCP CHAT 1-1 & TRUYỀN TỆP (SHA-256)

- **Sinh viên phụ trách:** Nguyễn Phan Việt Hoàng
- **MSSV:** `2380600732`
- **Lớp:** `23DTHE4`
- **Cổng TCP mặc định:** `6070` (UDP Discovery: `6071`)
- **Mã định danh gói tin (Magic Header):** `G071` (4 byte ASCII)

---

## 1. Kiến trúc & Giao thức Khung tin TCP (`G071`)

Mỗi gói tin truyền trên kết nối TCP song công (full-duplex) tuân thủ cấu trúc khung nhị phân:

```text
+--------------------+--------------+-----------------------+-----------------------+
| Magic "G071" (4B)  | Type (1B)    | Payload Length (4B)   | Payload (0 .. 1 MB)   |
+--------------------+--------------+-----------------------+-----------------------+
```

- **`0x01` (`TYPE_HELLO`)**: Trao đổi tên hiển thị và cổng lắng nghe TCP khi thiết lập kết nối.
- **`0x02` (`TYPE_CHAT`)**: Tin nhắn Chat 1-1 song công mã hóa `UTF-8` kèm dấu thời gian.
- **`0x03` (`TYPE_FILE_META`)**: Thông tin tệp trước khi truyền (`transferId`, tên tệp, kích thước, mã băm gốc `SHA-256`).
- **`0x04` (`TYPE_FILE_CHUNK`)**: Khối dữ liệu nhị phân `16 KB` kèm tiến trình truyền (`0% -> 100%`).
- **`0x05` (`TYPE_FILE_ACK`)**: Phản hồi kết quả đối chiếu `SHA-256` từ bên nhận về cho bên gửi.
- **`0x06` / `0x07` (`TYPE_PROBE_REQ` / `TYPE_PROBE_RES`)**: Đo thời gian bắt tay TCP (Handshake) và độ trễ khứ hồi (`RTT`) bằng `System.nanoTime()`, xuất báo cáo CSV cho Mục 2.1.
- **Xử lý gói lạ**: Mọi gói tin không bắt đầu bằng `G071` sẽ bị ném `InvalidMagicException`, hủy kết nối an toàn, cảnh báo lên giao diện và ghi nhật ký vào `tcp_invalid_packet.log`.

---

## 2. Cấu trúc thư mục

```text
BAI07_NHOM07_TCP/
├── pom.xml
├── sample_files/
│   └── test_nhom07.txt               # Tệp mẫu kiểm thử truyền tệp & SHA-256
└── src/
    ├── main/java/nhom07/tcp/
    │   ├── ChecksumUtil.java         # Tính mã băm SHA-256 theo luồng 16 KB
    │   ├── TcpProtocol.java          # Định nghĩa frame G071 & đóng/mở gói tin
    │   ├── TcpEventListener.java     # Giao diện Callback tích hợp với Swing UI / CLI
    │   ├── TcpPeerConnection.java    # Xử lý kết nối 1-1 song công, chat & truyền tệp
    │   ├── TcpChatService.java       # Dịch vụ ServerSocket (cổng 6070) & quản lý kết nối
    │   ├── TcpBenchmarkTool.java     # Đo Handshake + RTT xuất CSV & test gói sai Magic
    │   └── TcpModuleDemoCLI.java     # Chương trình chạy Console & kiểm thử tự động A->Z
    └── test/java/nhom07/tcp/
        └── TcpModuleTest.java        # Bộ kiểm thử tự động JUnit 5
```

---

## 3. Hướng dẫn Biên dịch & Chạy

### Cách 1: Mở trực tiếp trên Apache NetBeans
1. Chọn **File -> Open Project** và mở thư mục `BAI07_NHOM07_TCP`.
2. Nhấn **Run Project (`F6`)** để khởi chạy `nhom07.tcp.TcpModuleDemoCLI`.
3. Để chạy thử nhanh toàn bộ tính năng trên 1 máy, chọn mục **`7`** trong menu (hoặc mở 2 cửa sổ với cổng `6070` và `6072`).

### Cách 2: Chạy bằng Maven & Java CLI
```powershell
cd BAI07_NHOM07_TCP

# Chạy bộ kiểm thử tự động JUnit 5 và đóng gói JAR
mvn clean test package

# Chạy kiểm thử tự động toàn diện A->Z (Chat + Truyền tệp SHA-256 + Gói lỗi X999 + Xuất CSV)
java -jar target/BAI07_NHOM07_TCP-1.0-SNAPSHOT.jar --selftest

# Chạy chế độ tương tác Console (Menu 0-7)
java -jar target/BAI07_NHOM07_TCP-1.0-SNAPSHOT.jar
```
