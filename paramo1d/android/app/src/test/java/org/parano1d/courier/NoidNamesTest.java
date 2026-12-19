package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** 18 Dec (NOID Names, as iOS 116 testNoidNameRulesAndRecord): rules, folding, tiers and resolver-answer checks. */
public class NoidNamesTest {
    private static final String HOLDER = HistoryInsights.MARKET; // any checksum-valid address
    private static final String HASH = "ab".repeat(32), COLL = "cd".repeat(32), IMG = "ef".repeat(32);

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
        assertEquals("Standard", NoidNames.tier("rockyriver"));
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
}
