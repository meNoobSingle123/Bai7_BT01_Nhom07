package bt01.nhom07.network;

import bt01.nhom07.model.NetworkInterfaceInfo;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Liệt kê giao diện mạng của máy bằng java.net.NetworkInterface:
 * hiển thị IP, prefix length, địa chỉ broadcast và phân loại Loopback / Private / Public.
 */
public final class NetworkDiscoveryUtil {

    private NetworkDiscoveryUtil() {
    }

    public static List<NetworkInterfaceInfo> listNetworkInterfaces() throws SocketException {
        List<NetworkInterfaceInfo> result = new ArrayList<>();
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        if (interfaces == null) {
            return result;
        }
        while (interfaces.hasMoreElements()) {
            NetworkInterface nif = interfaces.nextElement();
            String status = nif.isUp() ? "UP" : "DOWN";
            for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                InetAddress addr = ia.getAddress();
                if (!(addr instanceof Inet4Address)) {
                    continue;
                }
                String ip = addr.getHostAddress();
                short prefix = ia.getNetworkPrefixLength();
                InetAddress bcast = ia.getBroadcast();
                String broadcastStr = (bcast != null) ? bcast.getHostAddress() : "---";
                String classification = classifyIPv4(addr);
                result.add(new NetworkInterfaceInfo(
                        nif.getName(),
                        nif.getDisplayName(),
                        ip,
                        prefix,
                        broadcastStr,
                        classification,
                        status
                ));
            }
        }
        return result;
    }

    /**
     * Phân loại địa chỉ IPv4: Loopback / Private (RFC 1918 & CGNAT VPN 100.64.0.0/10) / Public.
     */
    public static String classifyIPv4(InetAddress addr) {
        if (addr.isLoopbackAddress()) {
            return "Loopback";
        }
        if (addr.isSiteLocalAddress()) {
            return "Private";
        }
        byte[] raw = addr.getAddress();
        if (raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            // RFC 6598 Shared Address Space (100.64.0.0/10 - thường dùng cho Tailscale / CGNAT VPN)
            if (b0 == 100 && b1 >= 64 && b1 <= 127) {
                return "Private (VPN/CGNAT)";
            }
        }
        if (addr.isLinkLocalAddress()) {
            return "Private (Link-Local)";
        }
        return "Public";
    }

    public static Set<String> getLocalIPv4Addresses() {
        Set<String> ips = new HashSet<>();
        try {
            for (NetworkInterfaceInfo info : listNetworkInterfaces()) {
                ips.add(info.getIpAddress());
            }
        } catch (SocketException ignored) {
        }
        return ips;
    }

    /**
     * Trả về danh sách địa chỉ broadcast mục tiêu theo giao diện người dùng chọn (hoặc tất cả giao diện UP).
     */
    public static List<InetAddress> getBroadcastTargets(String selectedInterfaceIp) {
        Set<InetAddress> targets = new LinkedHashSet<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                    InetAddress addr = ia.getAddress();
                    if (!(addr instanceof Inet4Address)) {
                        continue;
                    }
                    if (selectedInterfaceIp != null && !selectedInterfaceIp.isEmpty()
                            && !"Tất cả giao diện".equals(selectedInterfaceIp)
                            && !addr.getHostAddress().equals(selectedInterfaceIp)) {
                        continue;
                    }
                    InetAddress bcast = ia.getBroadcast();
                    if (bcast != null) {
                        targets.add(bcast);
                    }
                }
            }
            if (targets.isEmpty() || selectedInterfaceIp == null || "Tất cả giao diện".equals(selectedInterfaceIp)) {
                targets.add(InetAddress.getByName("255.255.255.255"));
            }
        } catch (Exception ignored) {
        }
        return new ArrayList<>(targets);
    }

    public static String getDefaultAdvertisedIp(String selectedInterfaceIp) {
        if (selectedInterfaceIp != null && !selectedInterfaceIp.isEmpty()
                && !"Tất cả giao diện".equals(selectedInterfaceIp)) {
            return selectedInterfaceIp;
        }
        try {
            for (NetworkInterfaceInfo info : listNetworkInterfaces()) {
                if ("UP".equals(info.getStatus()) && !"Loopback".equals(info.getClassification())) {
                    return info.getIpAddress();
                }
            }
        } catch (SocketException ignored) {
        }
        return "127.0.0.1";
    }
}
