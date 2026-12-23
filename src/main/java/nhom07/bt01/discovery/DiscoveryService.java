package nhom07.bt01.discovery;

import java.io.IOException;
import java.util.List;
import nhom07.bt01.model.PeerInfo;

/**
 * Contract implemented by TV2 for both UDP Broadcast (LAN) and UDP Registry Client (2-network Internet/VPN).
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public interface DiscoveryService extends AutoCloseable {

    void start() throws IOException;

    List<PeerInfo> getActivePeers();

    String getModeName();

    @Override
    void close();
}
