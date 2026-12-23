# Hướng dẫn cho TV4 – Nguyễn Bùi Minh Phi (Windows) – Package `nhom07.bt01.benchmark`

## Nhiệm vụ Đo đạc, `clumsy` 10%, Wireshark & Video của Nguyễn Bùi Minh Phi (nhánh `feat/ui-benchmark`)
Tạo `DiscoveryBenchmark.java` để đo chỉ số của **BT01** theo đúng `BAI07-BTN-HuongDan.pdf` (lưu ý dùng `Locale.US` khi xuất CSV để số thập phân dùng dấu `.`), đồng thời chạy `clumsy` 10%, chụp Wireshark và quay/dựng video demo ≤ 5 phút:

### Chỉ số bắt buộc của BT01 (Mục 2.1)
1. **Thời gian phát hiện thành viên mới (s):**
   - Đo chế độ **UDP Discovery** (Broadcast hoặc Registry qua 2 mạng) vs **TCP Discovery giả lập** (dùng `TcpChatClient.pingPeer(ip, 6070, seq, timeoutMs)` quét/kết nối lần lượt tới danh sách `N` máy).
2. **Số gói tin / số kết nối cần với `N` máy:**
   - Đếm thực tế và so sánh khi `N` tăng (UDP: $N$ gói; TCP kết nối từng cặp: $N(N-1)$ hoặc $N(N-1)/2$ kết nối).
3. *(Khuyến khích đo thêm)* Độ trễ gửi tin nhắn TCP (`TcpChatClient.sendChatMessage` trả sẵn `rttMs`) và thông lượng gửi tệp TCP (`FileTransferService.sendFile` trả sẵn `throughputMBps`) ở 0% và 10% mất gói để dẫn chứng cho Mục 2.2.

### Quy chuẩn đo bắt buộc
- Dùng `System.nanoTime()` (KHÔNG dùng `System.currentTimeMillis()`), đo RTT trên cùng 1 máy.
- Tạo mất gói **10%** ở tầng mạng bằng **`clumsy.exe` (Run as Admin) trên máy Windows**:
  - Filter: `tcp.DstPort == 6070 or tcp.SrcPort == 6070 or udp.DstPort == 6071 or udp.SrcPort == 6071`
  - Drop Chance: `10.0%`
- Đo **≥ 3 lần** mỗi trường hợp (0% và 10%), xuất log ra file `.csv` (VD: `udp_0pct_lan1.csv`, `udp_10pct_lan1.csv`, `tcp_0pct_lan1.csv`, `tcp_10pct_lan1.csv`).
- Chụp ảnh **Wireshark**: 1 gói UDP thấy 4 byte `G071` và 1 gói `TCP Retransmission` khi bật mất gói 10%.
