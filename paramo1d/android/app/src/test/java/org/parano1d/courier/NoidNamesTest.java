package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** 18 Dec (Parano1d Names, called NOID Names until 20 Dec; as iOS 116/122 testNoidNameRulesAndRecord): rules, folding, tiers and resolver-answer checks. */
public class NoidNamesTest {
    private static final String HOLDER = HistoryInsights.MARKET; // any checksum-valid address
    private static final String HASH = "ab".repeat(32), COLL = NoidNames.OFFICIAL_COLLECTION, IMG = "ef".repeat(32);

    @Test public void rulesMatchTheWebsite() {
        assertEquals("neo", NoidNames.normalize("@Neo"));
        assertEquals("miner_1", NoidNames.normalize("miner_1 "));
        assertNull(NoidNames.normalize("ab"));
        assertNull(NoidNames.normalize("a".repeat(21)));
        assertNull(NoidNames.normalize("_neo"));
        assertNull(NoidNames.normalize("neo_"));
        assertNull(NoidNames.normalize("ne__o"));
        assertNull(NoidNames.normalize("né0"));
        assertNull(NoidNames.normalize("neo-x"));
        assertEquals("neo", NoidNames.typedName("@neo"));
        assertNull(NoidNames.typedName(HOLDER));
        assertNull(NoidNames.typedName("o1abc"));
        assertEquals("o1abc", NoidNames.typedName("@o1abc"));
    }
    @Test public void foldingAndTiers() {
        assertEquals(NoidNames.fold("modern"), NoidNames.fold("rnodern"));
        assertEquals(NoidNames.fold("wow"), NoidNames.fold("vvow"));
        assertEquals(NoidNames.fold("bob5"), NoidNames.fold("8ob_s"));
        assertEquals(NoidNames.fold("lil"), NoidNames.fold("1i1"));
        assertEquals("Legendary", NoidNames.tier("neo"));
        assertEquals("Epic", NoidNames.tier("neox"));
        assertEquals("Rare", NoidNames.tier("rocky"));
        assertEquals("Rare", NoidNames.tier("rockys"));
        assertEquals("Common", NoidNames.tier("rockyriver")); // 19 Dec: "Standard" became "Common"
    }
    private static JSONObject answer() throws Exception {
        return new JSONObject().put("name", "neo").put("serial", "12").put("holder", HOLDER).put("since_height", 401000)
            .put("metadata_hash", HASH.toUpperCase()).put("collection_id", COLL).put("image", IMG).put("tier", "Legendary");
    }
    @Test public void resolverAnswersAreChecked() throws Exception {
        JSONObject r = NoidNames.record(answer(), "neo");
        assertEquals("12", r.getString("serial"));
        assertEquals(HASH, r.getString("metadata_hash"));
        assertEquals(IMG, r.getString("image_hash"));
        assertEquals(401000, r.getLong("since_height"));
        assertEquals("12", NoidNames.record(answer().put("serial", 12), "neo").getString("serial"));
        assertNull(NoidNames.record(answer(), "neox"));                                 // another name
        assertNull(NoidNames.record(answer().put("holder", "o1bad"), "neo"));           // bad holder
        assertNull(NoidNames.record(answer().put("metadata_hash", "x"), "neo"));
        assertNull(NoidNames.record(answer().put("collection_id", ""), "neo"));
        assertNull(NoidNames.record(answer().put("serial", "-1"), "neo"));
        assertNull(NoidNames.record(answer().put("serial", 1.5), "neo"));
        assertFalse(NoidNames.record(answer().put("image", "nothex"), "neo").has("image_hash"));
        try { NoidNames.record(answer().put("holder", JSONObject.NULL), "neo"); fail(); } catch (Exception e) { assertEquals("notfound", e.getMessage()); }
    }
    @Test public void onlyTheExactNftCounts() throws Exception {
        JSONObject r = NoidNames.record(answer(), "neo");
        JSONObject nft = new JSONObject().put("type", "nft").put("owner", HOLDER).put("collection_id", COLL).put("serial", 12).put("metadata_hash", HASH);
        assertTrue(NoidNames.held(new JSONArray().put(nft), r));
        assertFalse(NoidNames.held(new JSONArray().put(new JSONObject(nft.toString()).put("serial", 13)), r));
        assertFalse(NoidNames.held(new JSONArray().put(new JSONObject(nft.toString()).put("metadata_hash", "00".repeat(32))), r));
        assertFalse(NoidNames.held(new JSONArray().put(new JSONObject(nft.toString()).put("collection_id", "00".repeat(32))), r));
        assertFalse(NoidNames.held(new JSONArray().put(new JSONObject(nft.toString()).put("owner", "o1someoneelse")), r));
        assertFalse(NoidNames.held(new JSONArray().put(new JSONObject(nft.toString()).put("type", "token")), r));
        assertFalse(NoidNames.held(null, r));
    }
    @Test public void picturesMustMatchTheirHash() {
        byte[] bytes = "picture".getBytes();
        String sha = "b9a2ad7bd8e5d9bc1da8cbe2e1ff1b8c4e0a3e7b0e2e6c3b3d0b0e8f6a1c4d2e"; // not the real hash
        assertFalse(NoidNames.pictureMatches(bytes, sha));
        assertTrue(NoidNames.pictureMatches(new byte[0], "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"));
        assertFalse(NoidNames.pictureMatches(null, IMG));
    }
    /** 19 Dec (outage): only the resolver's own JSON 404 means "no one holds this name". */
    @Test public void onlyAJsonNotFoundMeansUnregistered() {
        assertTrue(NoidNames.resolverSaysNotFound(404, "{\"ok\":false,\"error\":\"This name is not registered.\",\"available\":true}".getBytes()));
        assertFalse(NoidNames.resolverSaysNotFound(404, "<!doctype html><title>Not Found</title>".getBytes()));
        assertFalse(NoidNames.resolverSaysNotFound(404, new byte[0]));
        assertFalse(NoidNames.resolverSaysNotFound(404, null));
        assertFalse(NoidNames.resolverSaysNotFound(500, "{}".getBytes()));
        assertFalse(NoidNames.resolverSaysNotFound(200, "{}".getBytes()));
    }

    /** 20 Dec (handoff-all-1220-parano1d-names-live, as iOS 122 testParano1dNamesCollectionRetiredIDsAndBurn). */
    @Test public void onlyThePinnedCollectionIsNames() throws Exception {
        assertEquals("abf6b83f460d38388ebb04499c82d081aba79f6d6aa97d089eb0ff569449ec23", NoidNames.OFFICIAL_COLLECTION);
        assertNotNull(NoidNames.record(answer(), "neo"));
        assertNotNull(NoidNames.record(answer().put("collection_id", NoidNames.OFFICIAL_COLLECTION.toUpperCase()), "neo"));
        for (String retired : new String[]{"9226462e7c871481368f5679458d437514fe67b369ce7f76ab3a2cdec2a5d73c", "212640a5fa1d36102074c4410cbb70017d411ac8337a3fdb06cf84655091849b", "cd".repeat(32)}) {
            try { NoidNames.record(answer().put("collection_id", retired), "neo"); fail(retired); } catch (Exception e) { assertEquals("collection", e.getMessage()); }
            assertFalse(NoidNames.official(retired));
        }
        assertEquals(2, NoidNames.RETIRED_COLLECTIONS.size());
        // A site may ask to burn only from the names collection or a retired one; never any other NFT.
        assertTrue(NoidNames.burnable(NoidNames.OFFICIAL_COLLECTION));
        assertTrue(NoidNames.burnable("9226462e7c871481368f5679458d437514fe67b369ce7f76ab3a2cdec2a5d73c"));
        assertTrue(NoidNames.burnable("212640a5fa1d36102074c4410cbb70017d411ac8337a3fdb06cf84655091849b"));
        assertFalse(NoidNames.burnable("cd".repeat(32)));
        assertFalse(NoidNames.burnable(null));
    }
    /** 19 Dec (kit 0115, as iOS 119 testNamesRowsSitePaymentsAndFundRewards): names rows only when the money moved their way. */
    @Test public void namesHistoryCardsFollowTheMoney() throws Exception {
        JSONObject tx = NoidNames.nameTx(new JSONObject().put("name", "@Rocky").put("serial", 7).put("party", "miners"));
        assertEquals("rocky", tx.getString("name"));
        assertEquals("7", tx.getString("serial"));
        assertEquals("miners", tx.getString("party"));
        assertNull(NoidNames.nameTx(new JSONObject().put("name", "a")));
        assertFalse(NoidNames.nameTx(new JSONObject().put("name", "rocky").put("serial", "0").put("party", "someone")).has("serial"));
        assertFalse(NoidNames.nameTx(new JSONObject().put("name", "rocky").put("party", "someone")).has("party"));
        // Order: money out; Paid + fee only when the hint fits inside the total.
        JSONObject order = NoidNames.historyCard("name_order", tx, 0, 10_100_000, "10000000");
        assertEquals("10100000", order.getString("total_micro"));
        assertEquals("10000000", order.getString("paid_micro"));
        assertEquals("100000", order.getString("fee_micro"));
        assertFalse(NoidNames.historyCard("name_order", tx, 0, 10_100_000, "99999999").has("paid_micro"));
        assertNull(NoidNames.historyCard("name_order", tx, 10_000_000, 0, null));          // money in is never an order
        // Refund and fee share: money in.
        assertEquals("5000000", NoidNames.historyCard("name_refund", tx, 5_000_000, 0, null).getString("amount_micro"));
        assertNull(NoidNames.historyCard("name_refund", tx, 0, 5_000_000, null));
        assertEquals("miners", NoidNames.historyCard("name_fee", tx, 250_000, 0, null).getString("party"));
        assertNull(NoidNames.historyCard("name_fee", NoidNames.nameTx(new JSONObject().put("name", "rocky")), 250_000, 0, null)); // no party
        assertNull(NoidNames.historyCard("name_fee", tx, 0, 250_000, null));
        // Name received: needs a serial, and no NOID left this wallet for it.
        assertEquals("7", NoidNames.historyCard("name_received", tx, 0, 0, null).getString("serial"));
        assertNull(NoidNames.historyCard("name_received", NoidNames.nameTx(new JSONObject().put("name", "rocky")), 0, 0, null));
        assertNull(NoidNames.historyCard("name_received", tx, 0, 100_000, null));
        assertNull(NoidNames.historyCard("token_buy", tx, 0, 100_000, null));
        assertNull(NoidNames.historyCard("name_order", null, 0, 100_000, null));
    }
}
