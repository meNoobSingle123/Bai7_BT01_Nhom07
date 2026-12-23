# Hướng dẫn cho TV2 – Nguyễn Hoàng Khiêm (Windows) – Package `nhom07.bt01.discovery`

## Nhiệm vụ code của Nguyễn Hoàng Khiêm (UDP cổng `6071`, nhánh `feat/udp-discovery`)
Tạo 3 lớp sau trong thư mục này (không sửa file ở `protocol/`, `model/`, `network/`, `tcp/`):

1. `UdpBroadcastDiscovery.java` (implements `DiscoveryService`):
   - Mở `DatagramSocket(ProtocolConstants.UDP_PORT)` (`6071`), gọi `setBroadcast(true)`.
   - Dùng `ScheduledExecutorService` gửi gói `PacketCodec.encodeUdp(ProtocolConstants.UDP_HELLO, seq++, System.nanoTime(), localPeer.toWireString())` mỗi **3000 ms** (`ProtocolConstants.DISCOVERY_INTERVAL_MS`) tới `255.255.255.255:6071` và danh sách `networkInfoService.getActiveBroadcastAddresses()`.
   - Luồng nhận gọi `PacketCodec.decodeUdp(...)` (tự động kiểm tra 4 byte `G071`, loại bỏ và ghi log gói sai!).
   - Parse payload bằng `PeerInfo.fromWireString(...)`, lưu vào `ConcurrentHashMap<String, PeerInfo>`.
   - Bộ quét mỗi 1s: xóa peer thỏa `peer.isExpired(now, ProtocolConstants.PEER_TIMEOUT_MS)` (> **10 giây**) rồi gọi `listener.onPeerListUpdated(...)`.

2. `UdpRegistryServer.java` (Yêu cầu nâng cao – chạy khi 2 máy ở 2 mạng khác nhau qua Tailscale):
   - Lắng nghe UDP cổng `6071` trên máy có IP Tailscale.
   - Nhận `UDP_REGISTER` → cập nhật bảng peer (lấy IP thực từ `packet.getAddress().getHostAddress()` nếu payload trống, timeout 10s).
   - Nhận `UDP_LIST_REQ` → trả về `UDP_LIST_RES` với payload gồm nhiều dòng `PeerInfo.toWireString()` cách nhau bởi `\n`.
   - Nhận `UDP_PING_ECHO` → gửi trả nguyên gói (hỗ trợ TV4 đo RTT & tỉ lệ mất gói).

3. `UdpRegistryClient.java` (implements `DiscoveryService`):
   - Mở `new DatagramSocket()` (cổng ephemeral để không bị `BindException` nếu chạy cùng máy với `UdpRegistryServer`!).
   - Mỗi **3 giây** gửi unicast `UDP_REGISTER` + `UDP_LIST_REQ` tới `registryIp:6071`.
   - Nhận `UDP_LIST_RES`, parse từng dòng `PeerInfo.fromWireString(...)` và gọi `listener.onPeerListUpdated(...)`.
