package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import org.json.JSONObject;
import org.junit.Test;

/** Bring-your-own VPN: the .conf import is checked on the phone and anything malformed is refused. */
public class WgConfigTest {
    private static final String KEY_A = java.util.Base64.getEncoder().encodeToString(new byte[32]);
    private static final String KEY_B = java.util.Base64.getEncoder().encodeToString(filled(7));
    private static byte[] filled(int v) { byte[] b = new byte[32]; java.util.Arrays.fill(b, (byte) v); return b; }
    private static String conf(String extraInterface, String extraPeer) {
        return "[Interface]\n# a comment\nPrivateKey = " + KEY_A + "\nAddress = 10.66.0.2/32, fd00::2/128\nDNS = 10.66.0.1\n" + extraInterface
            + "\n[Peer]\nPublicKey = " + KEY_B + "\nAllowedIPs = 0.0.0.0/0, ::/0\nEndpoint = vpn.example.net:51820\nPersistentKeepalive = 25\n" + extraPeer;
    }
    private static void refused(String text) {
        try { WgConfig.parse(text); fail("accepted: " + text); } catch (WgConfig.Invalid expected) { } catch (Exception other) { fail(other.toString()); }
    }

    @Test public void readsAStandardConfig() throws Exception {
        JSONObject c = WgConfig.parse(conf("MTU = 1380", "PresharedKey = " + KEY_B));
        assertEquals("00".repeat(32), c.getString("private_key"));
        assertEquals("07".repeat(32), c.getString("peer_public_key"));
        assertEquals("07".repeat(32), c.getString("preshared_key"));
        assertEquals("vpn.example.net:51820", c.getString("endpoint_host"));
        assertEquals(2, c.getJSONArray("addresses").length());
        assertEquals("10.66.0.1", c.getJSONArray("dns").getString(0));
        assertEquals(25, c.getInt("keepalive")); assertEquals(1380, c.getInt("mtu"));
        assertEquals("[2001:db8::1]:443", WgConfig.parse(conf("", "").replace("vpn.example.net:51820", "[2001:db8::1]:443")).getString("endpoint_host"));
        assertTrue(WgConfig.parse(conf("Jc = 4\nH1 = 12345", "")).getJSONObject("parameters").has("jc"));
    }

    @Test public void summaryNeverShowsAKey() throws Exception {
        String shown = WgConfig.summary(WgConfig.parse(conf("", ""))).toString();
        assertTrue(shown.contains("vpn.example.net"));
        assertFalse(shown.contains("00000000")); assertFalse(shown.contains("07070707")); assertFalse(shown.contains(KEY_A)); assertFalse(shown.contains(KEY_B));
    }

    @Test public void refusesMalformedConfigs() {
        refused("hello");
        refused(conf("", "").replace(KEY_A, "short"));
        refused(conf("", "").replace("PublicKey = " + KEY_B, ""));
        refused(conf("", "").replace("Endpoint = vpn.example.net:51820", ""));
        refused(conf("", "").replace("vpn.example.net:51820", "vpn.example.net:0"));
        refused(conf("", "").replace("vpn.example.net:51820", "vpn example:51820"));
        refused(conf("", "").replace("DNS = 10.66.0.1", ""));
        refused(conf("", "").replace("DNS = 10.66.0.1", "DNS = dns.example.net"));
        refused(conf("", "").replace("10.66.0.2/32", "10.66.0.999/32"));
        refused(conf("PostUp = rm -rf /", ""));
        refused(conf("", "") + "\n[Peer]\nPublicKey = " + KEY_B + "\nEndpoint = 203.0.113.9:51820\n");
        refused(conf("MTU = 9000", ""));
        refused(conf("Unknown = 1", ""));
        refused(conf("Jc = 4=5", ""));
    }
}
