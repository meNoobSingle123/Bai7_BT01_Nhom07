package nhom07.bt01.discovery;

import java.util.List;
import nhom07.bt01.model.PeerInfo;

/**
 * Callback interface implemented by UI (TV3) to receive live peer list updates from TV2's UDP discovery.
 *
 * @author Do Manh Duy (TV1 - Group 07 Leader)
 */
public interface DiscoveryListener {

    void onPeerListUpdated(List<PeerInfo> activePeers);

    default void onDiscoveryLog(String message) {
        System.out.println("[DISCOVERY] " + message);
    }
}
