# Hướng dẫn cho TV4 – Nguyễn Bùi Minh Phi (Windows) – Package `nhom07.bt01.ui`

## Nhiệm vụ code Giao diện Swing của Nguyễn Bùi Minh Phi (nhánh `feat/ui-benchmark`)
Tạo `MainFrame.java` (và `.form` nếu dùng NetBeans GUI Builder — **chỉ mình Nguyễn Bùi Minh Phi chỉnh file `.form`**).

### 4 khu vực bắt buộc trên giao diện
1. **Tab/Panel Giao diện mạng (`NetworkInterface`):**
   - Gọi `new NetworkInfoService().listInterfaces(true)` hiển thị `JTable` các cột: Tên card, IPv4/IPv6, IP, Prefix (`/`), Broadcast, Phân loại (`LOOPBACK` / `PRIVATE` / `PUBLIC` + `(VPN/CGNAT)`).
2. **Panel Danh sách thành viên (Discovery):**
   - Nút chọn chế độ: **UDP Broadcast (LAN)** hoặc **UDP Registry (2 mạng / Tailscale)** + ô nhập `Registry IP` + nút bật/tắt `UdpRegistryServer` (gọi code của TV2 qua `DiscoveryService`).
   - Hiển thị `JList<PeerInfo>` / `JTable` danh sách thành viên online (cập nhật qua `DiscoveryListener.onPeerListUpdated` bọc trong `SwingUtilities.invokeLater(...)`).
3. **Panel Chat 1–1 & Truyền tệp (TCP `6070`):**
   - Khởi chạy `new TcpServer(tcpEventListener).start()` khi mở app.
   - Chọn 1 `PeerInfo` trong danh sách → gửi tin nhắn bằng `tcpChatClient.sendChatMessage(peer.ip(), peer.tcpPort(), myName, text)` (chạy trên background thread / `SwingWorker` để không đơ UI).
   - Nút chọn tệp (`JFileChooser`) + chọn thuật toán `SHA-256` / `MD5` → gọi `fileTransferService.sendFile(...)`, cập nhật `JProgressBar` qua callback `FileTransferProgress::percent`.
4. **Panel Log gói sai `G071`:**
   - Đăng ký `InvalidPacketLogger.addListener(line -> SwingUtilities.invokeLater(() -> logArea.append(line + "\n")))`.

*(Khi `MainFrame` hoàn thiện, đổi `<exec.mainClass>` trong `pom.xml` sang `nhom07.bt01.ui.MainFrame`.)*
