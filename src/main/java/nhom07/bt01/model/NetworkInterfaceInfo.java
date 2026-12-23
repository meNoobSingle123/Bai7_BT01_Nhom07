package nhom07.bt01.model;

/**
 * Snapshot of one network interface address returned by NetworkInterface.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public record NetworkInterfaceInfo(
        String interfaceName,
        String displayName,
        String ipAddress,
        String ipVersion,
        short prefixLength,
        String broadcastAddress,
        String addressCategory,
        boolean vpnTailscale,
        boolean up,
        String macAddress
) {

    public String formattedBroadcast() {
        return (broadcastAddress == null || broadcastAddress.isBlank()) ? "N/A" : broadcastAddress;
    }

    public String formattedCategory() {
        return vpnTailscale ? addressCategory + " (VPN/CGNAT)" : addressCategory;
    }
}
