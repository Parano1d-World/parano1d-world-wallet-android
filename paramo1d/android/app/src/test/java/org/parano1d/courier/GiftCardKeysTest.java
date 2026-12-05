package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class GiftCardKeysTest {
    private static final String MASTER = "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f";

    @Test public void matchesTheIosVectors() throws Exception {
        assertEquals("802ca22f6b76953eeeb37022ea57a54161289a38d3aed30d1edff8e46dd8932b", GiftCardKeys.keyHex(MASTER, 0));
        assertEquals("e882016566da645b66e99974aba8fbaa96f38c1d103cc4769223fb6d57a9e132", GiftCardKeys.keyHex(MASTER, 1));
        assertEquals("ebd289aee8385ad1331cf2c4219534cb03e51f725d9e4aa56c211228b7a569b3", GiftCardKeys.keyHex(MASTER, 7));
    }
    @Test public void numberingNeverReusesAndAlwaysFindsRestoredCards() {
        assertEquals(20, GiftCardKeys.start(-1));
        assertEquals(26, GiftCardKeys.start(5));
        assertFalse(GiftCardKeys.scanDone(23, -1));
        assertTrue(GiftCardKeys.scanDone(24, -1));
        assertFalse(GiftCardKeys.scanDone(48, 24));
        assertTrue(GiftCardKeys.scanDone(49, 24));
        assertTrue(GiftCardKeys.GAP > GiftCardKeys.JUMP);
    }
    @Test public void refusesBadInput() {
        for (long n : new long[] { -1, GiftCardKeys.MAX + 1 }) {
            try { GiftCardKeys.keyHex(MASTER, n); throw new AssertionError("accepted " + n); } catch (Exception expected) { }
        }
        try { GiftCardKeys.keyHex("00", 0); throw new AssertionError("accepted a short key"); } catch (Exception expected) { }
    }
    @Test public void usedMeansAnyBalanceOrActivity() throws Exception {
        assertFalse(GiftCardKeys.used(new JSONObject().put("balance_micronoid", "0")));
        assertTrue(GiftCardKeys.used(new JSONObject().put("balance_micronoid", "5")));
        assertTrue(GiftCardKeys.used(new JSONObject().put("activity", new JSONObject().put("total", 1))));
        assertTrue(GiftCardKeys.used(new JSONObject().put("archive", new JSONObject().put("tx_count", 2))));
    }
}
