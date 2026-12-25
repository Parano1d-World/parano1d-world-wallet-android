package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** 24 Dec 2026: a gift card that holds an NFT (a Parano1d name sent as a gift card) is never swept for its NOID alone. */
public class GiftCardGuardTest {
    private static final String CARD = "o1card00000000000000000000000000000000", OTHER = "o1other0000000000000000000000000000000";
    private static byte[] b(String s) { return s.getBytes(java.nio.charset.StandardCharsets.UTF_8); }
    private static JSONObject state(String... owners) throws Exception {
        JSONArray items = new JSONArray();
        for (String o : owners) items.put(new JSONObject().put("type", "nft").put("owner", o).put("collection_id", "ab").put("serial", "7").put("metadata_hash", "cd"));
        items.put(new JSONObject().put("type", "token").put("owner", CARD).put("asset_id", "ee"));
        return new JSONObject().put("installed", true).put("holdings", new JSONObject().put("items", items));
    }

    @Test public void verifiedStateFindsOnlyTheCardsOwnNfts() throws Exception {
        assertNull("no State on this phone is unknown, not clean", GiftCardGuard.verifiedNfts(new JSONObject().put("installed", false), CARD));
        assertNull(GiftCardGuard.verifiedNfts(null, CARD));
        assertEquals(0, GiftCardGuard.verifiedNfts(state(OTHER), CARD).length());
        assertEquals("a token on the card is not an NFT", 0, GiftCardGuard.verifiedNfts(state(), CARD).length());
        assertEquals(2, GiftCardGuard.verifiedNfts(state(CARD, OTHER, CARD), CARD).length());
    }

    @Test public void theWebsitePointerIsAnAnswerOnlyWhenItIsJson() {
        assertEquals("neo", GiftCardGuard.pointerName(200, b("{\"name\":\"neo\"}")));
        assertEquals("neo", GiftCardGuard.pointerName(200, b("{\"name\":\"@Neo\"}")));
        assertEquals("", GiftCardGuard.pointerName(200, b("{\"name\":null}")));
        assertEquals("", GiftCardGuard.pointerName(200, b("{}")));
        assertEquals("", GiftCardGuard.pointerName(404, b("{\"error\":\"none\"}")));
        assertNull("an outage page is not an answer", GiftCardGuard.pointerName(404, b("<html>down</html>")));
        assertNull(GiftCardGuard.pointerName(502, b("{\"error\":\"gateway\"}")));
        assertNull(GiftCardGuard.pointerName(200, b("not json")));
        assertNull(GiftCardGuard.pointerName(200, null));
        assertNull("a name that isn't a name is not trusted either way", GiftCardGuard.pointerName(200, b("{\"name\":\"<script>\"}")));
    }

    @Test public void theWebsiteHoldingsCountNftsOnlyFromARealAnswer() {
        assertEquals(Integer.valueOf(0), GiftCardGuard.explorerNftCount(200, b("{\"assets\":[]}")));
        assertEquals(Integer.valueOf(0), GiftCardGuard.explorerNftCount(200, b("{\"assets\":[{\"type\":\"token\"}]}")));
        assertEquals(Integer.valueOf(2), GiftCardGuard.explorerNftCount(200, b("{\"assets\":[{\"type\":\"nft\"},{\"type\":\"token\"},{\"type\":\"nft\"}]}")));
        assertNull("no assets list is no answer", GiftCardGuard.explorerNftCount(200, b("{\"ok\":true}")));
        assertNull(GiftCardGuard.explorerNftCount(200, b("{\"assets\":[],\"unavailable\":true}")));
        assertNull(GiftCardGuard.explorerNftCount(502, b("{\"assets\":[]}")));
        assertNull(GiftCardGuard.explorerNftCount(200, b("<html>")));
        assertNull(GiftCardGuard.explorerNftCount(200, null));
    }

    @Test public void aCardWithAnNftIsNeverCleared() throws Exception {
        JSONObject held = GiftCardGuard.verdict(GiftCardGuard.verifiedNfts(state(CARD), CARD), null, null);
        assertTrue(held.getBoolean("holds_nft")); assertEquals(1, held.getInt("nft_count")); assertEquals("7", held.getString("nft_serial"));
        JSONObject named = GiftCardGuard.verdict(GiftCardGuard.verifiedNfts(state(CARD), CARD), "neo", null);
        assertTrue(named.getBoolean("holds_nft")); assertEquals("neo", named.getString("nft_name"));
        // The phone's State can be a few blocks behind a card that was just made: the pointer still stops the sweep.
        JSONObject behind = GiftCardGuard.verdict(new JSONArray(), "neo", null);
        assertTrue(behind.getBoolean("holds_nft")); assertEquals(1, behind.getInt("nft_count"));
        assertTrue(GiftCardGuard.verdict(null, "neo", null).getBoolean("holds_nft"));
        JSONObject listed = GiftCardGuard.verdict(null, "", 3);
        assertTrue(listed.getBoolean("holds_nft")); assertEquals(3, listed.getInt("nft_count"));
    }

    @Test public void aCleanCardIsClearedAndAnUnknownOneWaits() throws Exception {
        assertFalse(GiftCardGuard.verdict(new JSONArray(), null, null).getBoolean("holds_nft"));   // verified, website unreachable (Parano1d mode)
        assertFalse(GiftCardGuard.verdict(new JSONArray(), "", null).getBoolean("holds_nft"));
        assertFalse(GiftCardGuard.verdict(null, "", 0).getBoolean("holds_nft"));                   // no State: the website's holdings answered "no NFT"
        assertFalse(GiftCardGuard.verdict(null, null, 0).getBoolean("holds_nft"));
        // 24 Dec (website reply): "no name" from the pointer alone never clears a card; before kit 0134 an outage reads the same.
        for (String pointer : new String[]{ null, "" }) {
            try { GiftCardGuard.verdict(null, pointer, null); fail("nothing could say the card is clean"); }
            catch (Exception waits) { assertEquals(GiftCardGuard.UNKNOWN, waits.getMessage()); assertTrue(waits.getMessage().contains("Nothing was moved")); }
        }
    }

    @Test public void theNamesServiceBeingDownIsNotAnAnswer() {
        assertNull(GiftCardGuard.pointerName(200, b("{\"ok\":true,\"name\":null,\"unavailable\":true}")));
        assertEquals("", GiftCardGuard.pointerName(200, b("{\"ok\":true,\"name\":null}")));
        assertEquals("neo", GiftCardGuard.pointerName(200, b("{\"ok\":true,\"address\":\"o1x\",\"name\":\"neo\",\"serial\":4,\"names\":[\"neo\"]}")));
    }
}
