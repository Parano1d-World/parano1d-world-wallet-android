package org.parano1d.courier;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.junit.Test;

/** iOS 61 testParano1dModeKeepsWalletDataOffServers: fails if any wallet lookup is allowed while the mode is on. */
public class ParanoidNetworkTest {
    private static final String ADDRESS = "o1" + "q".repeat(58);
    @Test public void parano1dModeKeepsWalletDataOffServers() {
        String[] wallet = {
            "https://parano1d-scan.com/api/address/" + ADDRESS,
            "https://parano1d-scan.com/api/tx/" + "ab".repeat(32),
            "https://parano1d-scan.com/api/stats",
            "https://parano1dworld.com/api/explorer/address?id=" + ADDRESS + "&page=1",
            "https://parano1dworld.com/api/explorer/tx?id=" + "ab".repeat(32),
            "https://tradedata.parano1d.org/metadata/" + "cd".repeat(32) + ".json",
            "https://tradedata.parano1d.org/history/abc.json",
        };
        for (String url : wallet) {
            assertFalse("allowed in Parano1d mode: " + url, ParanoidNetwork.allows(url, true));
            assertTrue("off: unchanged", ParanoidNetwork.allows(url, false));
        }
        assertTrue(ParanoidNetwork.allows("https://parano1dworld.com/api/explorer/price", true));
        assertTrue(ParanoidNetwork.allows("https://parano1dworld.com/api/explorer/status", true));
        assertTrue(ParanoidNetwork.allows("https://chat.parano1d.org/v1/inbox", true));
    }
}
