# Hướng dẫn cho TV3 – Nguyễn Phan Việt Hoàng (Windows) – Package `nhom07.bt01.tcp`

## Nhiệm vụ của Nguyễn Phan Việt Hoàng (TCP cổng `6070`, nhánh `feat/tcp-chat-file`)
Phụ trách **TCP Chat 1–1 & Truyền tệp + Checksum (SHA-256 / MD5)** trên cổng TCP `6070`:

1. **Các lớp hiện có trong package `nhom07.bt01.tcp`** (khung lõi đã dựng sẵn cùng giao thức `G071` của TV1 – Đỗ Mạnh Duy):
   - `TcpServer.java`: lắng nghe `ServerSocket(6070)`, xử lý đa luồng bằng `ExecutorService`, kiểm tra 4 byte `G071` đầu stream, rẽ nhánh `TCP_CHAT_MSG`, `TCP_FILE_META`, `TCP_PING`.
   - `TcpChatClient.java`: gửi tin nhắn 1–1 (`sendChatMessage`) có `CHAT_ACK` + đo `rttMs`, và `pingPeer` hỗ trợ đo đạc.
   - `FileTransferService.java`: truyền tệp theo chunk 64 KB có callback thanh tiến trình (`FileTransferProgress`), lọc tên tệp an toàn xuyên macOS (`/`)/Windows (`\`), kiểm tra checksum và gửi `FILE_ACK`.
   - `ChecksumUtil.java`: tính checksum `SHA-256` / `MD5` bằng `MessageDigest`.
   - `TcpEventListener.java`: callback nối trực tiếp sang giao diện Swing của **Nguyễn Bùi Minh Phi**.

2. **Công việc chính cần hoàn thiện & kiểm thử:**
   - Hiểu rõ từng dòng code trong package `tcp/` để giải thích khi vấn đáp cá nhân và bổ sung/chỉnh sửa nếu UI của **Nguyễn Bùi Minh Phi** cần thêm callback (VD: hủy truyền tệp, chọn thư mục lưu tệp, hiển thị tốc độ MB/s).
   - Test thực tế **Chat 1–1** và **Gửi tệp lớn (10–50 MB)** giữa máy Windows và máy macOS (TV1) qua **Tailscale** ở cả 2 mức **0%** và **10%** mất gói; kiểm chứng checksum `SHA-256` và `MD5` khớp 100%, ghi nhận minh chứng cho báo cáo.
