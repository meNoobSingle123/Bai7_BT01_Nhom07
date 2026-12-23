package bt01.nhom07.model;

/**
 * Thông tin một giao diện mạng (NetworkInterface) của máy.
 */
public class NetworkInterfaceInfo {

    private final String interfaceName;
    private final String displayName;
    private final String ipAddress;
    private final short prefixLength;
    private final String broadcastAddress;
    private final String classification;
    private final String status;

    public NetworkInterfaceInfo(String interfaceName, String displayName, String ipAddress,
                                short prefixLength, String broadcastAddress,
                                String classification, String status) {
        this.interfaceName = interfaceName;
        this.displayName = displayName;
        this.ipAddress = ipAddress;
        this.prefixLength = prefixLength;
        this.broadcastAddress = broadcastAddress;
        this.classification = classification;
        this.status = status;
    }

    public String getInterfaceName() {
        return interfaceName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getIpAddress() {
        return ipAddress;
    }

    public short getPrefixLength() {
        return prefixLength;
    }

    public String getBroadcastAddress() {
        return broadcastAddress;
    }

    public String getClassification() {
        return classification;
    }

    public String getStatus() {
        return status;
    }
}
