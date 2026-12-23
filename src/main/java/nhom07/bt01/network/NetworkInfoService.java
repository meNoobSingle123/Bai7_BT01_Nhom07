package nhom07.bt01.network;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import nhom07.bt01.model.NetworkInterfaceInfo;

/**
 * Inspects local network interfaces using java.net.NetworkInterface.
 * Reports IP, prefix length, broadcast address (safely handling null on macOS/VPN),
 * and classifies addresses as LOOPBACK, PRIVATE (including Tailscale 100.64.0.0/10), or PUBLIC.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public class NetworkInfoService {

    /**
     * Lists all network interface addresses on this machine.
     *
     * @param includeDown true to include inactive interfaces, false for UP interfaces only
     */
    public List<NetworkInterfaceInfo> listInterfaces(boolean includeDown) throws SocketException {
        List<NetworkInterfaceInfo> result = new ArrayList<>();
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        if (interfaces == null) {
            return result;
        }

        for (NetworkInterface nif : Collections.list(interfaces)) {
            boolean isUp;
            try {
                isUp = nif.isUp();
            } catch (SocketException e) {
                continue;
            }
            if (!includeDown && !isUp) {
                continue;
            }

            String mac = formatMac(nif);
            for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                InetAddress addr = ia.getAddress();
                if (addr == null) {
                    continue;
                }

                String ip = stripScopeId(addr.getHostAddress());
                String ipVersion = (addr instanceof Inet4Address) ? "IPv4" : "IPv6";
                short prefixLength = ia.getNetworkPrefixLength();

                InetAddress broadcast = ia.getBroadcast();
                String broadcastStr = (broadcast == null) ? null : stripScopeId(broadcast.getHostAddress());

                boolean isTailscale = isTailscaleCgnat(addr);
                String category = classifyAddress(addr, isTailscale);

                result.add(new NetworkInterfaceInfo(
                        nif.getName(),
                        nif.getDisplayName(),
                        ip,
                        ipVersion,
                        prefixLength,
                        broadcastStr,
                        category,
                        isTailscale,
                        isUp,
                        mac
                ));
            }
        }
        return result;
    }

    /**
     * Returns all active IPv4 broadcast addresses across UP interfaces (useful for TV2 UDP Broadcast).
     */
    public List<InetAddress> getActiveBroadcastAddresses() throws SocketException {
        Set<InetAddress> broadcasts = new LinkedHashSet<>();
        Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        if (interfaces == null) {
            return List.of();
        }
        for (NetworkInterface nif : Collections.list(interfaces)) {
            if (!nif.isUp() || nif.isLoopback()) {
                continue;
            }
            for (InterfaceAddress ia : nif.getInterfaceAddresses()) {
                if (ia.getAddress() instanceof Inet4Address && ia.getBroadcast() != null) {
                    broadcasts.add(ia.getBroadcast());
                }
            }
        }
        return new ArrayList<>(broadcasts);
    }

    /**
     * Picks the best local IPv4 to advertise to peers:
     * 1. Tailscale VPN IP (100.64.0.0/10) if connected (for 2-network Internet demo)
     * 2. First active non-loopback IPv4 (Wi-Fi/Ethernet LAN)
     * 3. Fallback 127.0.0.1
     */
    public String pickPreferredIpv4() {
        try {
            List<NetworkInterfaceInfo> infos = listInterfaces(false);
            for (NetworkInterfaceInfo info : infos) {
                if ("IPv4".equals(info.ipVersion()) && info.vpnTailscale()) {
                    return info.ipAddress();
                }
            }
            for (NetworkInterfaceInfo info : infos) {
                if ("IPv4".equals(info.ipVersion())
                        && !"LOOPBACK".equals(info.addressCategory())
                        && !info.ipAddress().startsWith("169.254.")) {
                    return info.ipAddress();
                }
            }
        } catch (SocketException ignored) {
            // Fall back to loopback below.
        }
        return "127.0.0.1";
    }

    /**
     * Classifies an InetAddress into LOOPBACK, PRIVATE, or PUBLIC.
     */
    public static String classifyAddress(InetAddress addr, boolean isTailscaleCgnat) {
        if (addr.isLoopbackAddress()) {
            return "LOOPBACK";
        }
        if (addr.isSiteLocalAddress() || addr.isLinkLocalAddress() || isTailscaleCgnat || isIpv6UniqueLocal(addr)) {
            return "PRIVATE";
        }
        return "PUBLIC";
    }

    /**
     * Checks RFC 6598 Shared Address Space 100.64.0.0/10 used by Tailscale VPN.
     */
    public static boolean isTailscaleCgnat(InetAddress addr) {
        if (!(addr instanceof Inet4Address)) {
            return false;
        }
        byte[] b = addr.getAddress();
        int first = b[0] & 0xFF;
        int second = b[1] & 0xFF;
        return first == 100 && (second >= 64 && second <= 127);
    }

    private static boolean isIpv6UniqueLocal(InetAddress addr) {
        if (!(addr instanceof Inet6Address)) {
            return false;
        }
        int firstByte = addr.getAddress()[0] & 0xFF;
        return (firstByte & 0xFE) == 0xFC; // fc00::/7
    }

    private static String stripScopeId(String hostAddress) {
        if (hostAddress == null) {
            return "";
        }
        int percentIdx = hostAddress.indexOf('%');
        return (percentIdx >= 0) ? hostAddress.substring(0, percentIdx) : hostAddress;
    }

    private static String formatMac(NetworkInterface nif) {
        try {
            byte[] mac = nif.getHardwareAddress();
            if (mac == null || mac.length == 0) {
                return "N/A";
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < mac.length; i++) {
                if (i > 0) {
                    sb.append(':');
                }
                sb.append(String.format("%02X", mac[i]));
            }
            return sb.toString();
        } catch (SocketException e) {
            return "N/A";
        }
    }

    /**
     * Formats interface entries into an aligned console table.
     */
    public String formatAsTable(List<NetworkInterfaceInfo> infos) {
        StringBuilder sb = new StringBuilder();
        String header = String.format("%-10s | %-4s | %-28s | %-6s | %-15s | %-22s | %-4s",
                "Interface", "Ver", "IP Address", "Prefix", "Broadcast", "Category", "Up");
        sb.append(header).append(System.lineSeparator());
        sb.append("-".repeat(header.length())).append(System.lineSeparator());
        for (NetworkInterfaceInfo info : infos) {
            sb.append(String.format("%-10s | %-4s | %-28s | /%-5d | %-15s | %-22s | %-4s",
                    truncate(info.interfaceName(), 10),
                    info.ipVersion(),
                    truncate(info.ipAddress(), 28),
                    info.prefixLength(),
                    truncate(info.formattedBroadcast(), 15),
                    truncate(info.formattedCategory(), 22),
                    info.up() ? "UP" : "DOWN"))
              .append(System.lineSeparator());
        }
        return sb.toString();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return (s.length() <= max) ? s : s.substring(0, max - 1) + "~";
    }
}
