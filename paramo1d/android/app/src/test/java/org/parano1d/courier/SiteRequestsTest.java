package org.parano1d.courier;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

/** A linked site's transfer requests: exactly iOS SiteTrades' transfer shapes; anything else is refused. */
public class SiteRequestsTest {
    static final String TO = "o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759", H = "ab".repeat(32);

    @Test public void acceptsOnlyTheTwoTransferShapes() throws Exception {
        JSONObject t = SiteRequests.clean(new JSONObject().put("action", "transfer_token").put("asset_id", H).put("units", 2500000).put("recipient", TO));
        assertNotNull(t); assertEquals("2500000", t.getString("units"));
        JSONObject n = SiteRequests.clean(new JSONObject().put("action", "transfer_nft").put("collection_id", H).put("serial", "0").put("recipient", TO));
        assertNotNull(n); assertEquals("0", n.getString("serial"));
        assertNull("swaps aren't approved on Android", SiteRequests.clean(new JSONObject().put("action", "trade").put("asset_id", H).put("buy", true).put("gross_input", "100").put("slippage_bps", 100)));
        assertEquals("trade", SiteRequests.action(new JSONObject().put("action", "trade")));
        assertNull("unknown field", SiteRequests.clean(new JSONObject().put("action", "transfer_token").put("asset_id", H).put("units", "1").put("recipient", TO).put("memo", "x")));
        assertNull("missing field", SiteRequests.clean(new JSONObject().put("action", "transfer_token").put("asset_id", H).put("recipient", TO)));
        assertNull("zero units", SiteRequests.clean(new JSONObject().put("action", "transfer_token").put("asset_id", H).put("units", "0").put("recipient", TO)));
        assertNull("fractional units", SiteRequests.clean(new JSONObject().put("action", "transfer_token").put("asset_id", H).put("units", 1.5).put("recipient", TO)));
        assertNull("true is not a number", SiteRequests.clean(new JSONObject().put("action", "transfer_nft").put("collection_id", H).put("serial", true).put("recipient", TO)));
        assertNull("bad asset id", SiteRequests.clean(new JSONObject().put("action", "transfer_token").put("asset_id", "AB".repeat(32)).put("units", "1").put("recipient", TO)));
        assertNull("bad address", SiteRequests.clean(new JSONObject().put("action", "transfer_nft").put("collection_id", H).put("serial", "1").put("recipient", "o1notanaddress")));
        assertNull("minting is never offered", SiteRequests.clean(new JSONObject().put("action", "mint").put("collection_id", H)));
        assertNull(SiteRequests.clean("not an object"));
    }

    @Test public void stakeLocksHaveOneExactShape() throws Exception {
        // 13 Dec (ONE staking): {action, asset_id, units, unlock_height} and nothing else; the lock has no recipient.
        String one = "d39e112bd3b6fb5bc3d26e9a32676a888850d11de25c8390cd8b5a18e7de4eb8";
        JSONObject good = new JSONObject().put("action", "lock_token").put("asset_id", one).put("units", "12500000").put("unlock_height", 652433);
        JSONObject clean = SiteRequests.cleanLock(good);
        assertEquals("12500000", clean.getString("units"));
        assertEquals(652433L, clean.getLong("unlock_height"));
        Object[][] bad = {
            {"units", 12500000}, {"units", "0"}, {"units", "012"}, {"units", "1.5"}, {"asset_id", one.toUpperCase()}, {"asset_id", "ab"},
            {"unlock_height", "652433"}, {"unlock_height", 0}, {"unlock_height", -1}, {"unlock_height", 1.5}, {"unlock_height", true}, {"unlock_height", 9007199254740993.0},
            {"recipient", "o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759"}, {"action", "transfer_token"}};
        for (Object[] change : bad) {
            JSONObject r = new JSONObject(good.toString()).put((String) change[0], change[1]);
            assertNull(change[0] + "=" + change[1], SiteRequests.cleanLock(r));
        }
        JSONObject missing = new JSONObject(good.toString()); missing.remove("unlock_height");
        assertNull(SiteRequests.cleanLock(missing));
        assertNull("never a transfer", SiteRequests.clean(good));
    }

    @Test public void aNoidPaymentIsExactlyRecipientAndAmount() throws Exception {
        String to = "o1nlk24kspy066fhe68kukqmjv6du082utgsld48ns74mp9ar7f8dq3cndeu";
        JSONObject ok = SiteRequests.cleanNoid(new JSONObject().put("action", "transfer_noid").put("recipient", to).put("amount_micronoid", "500000001"));
        assertEquals("500000001", ok.getString("amount_micronoid")); assertEquals(to, ok.getString("recipient"));
        assertNull(SiteRequests.cleanNoid(new JSONObject().put("action", "transfer_noid").put("recipient", to).put("amount_micronoid", 5)));
        assertNull(SiteRequests.cleanNoid(new JSONObject().put("action", "transfer_noid").put("recipient", to).put("amount_micronoid", "05")));
        assertNull(SiteRequests.cleanNoid(new JSONObject().put("action", "transfer_noid").put("recipient", to).put("amount_micronoid", "123456789012345678901")));
        assertNotNull("20 digits", SiteRequests.cleanNoid(new JSONObject().put("action", "transfer_noid").put("recipient", to).put("amount_micronoid", "12345678901234567890")));
        assertNull(SiteRequests.cleanNoid(new JSONObject().put("action", "transfer_noid").put("recipient", to)));
        assertNull(SiteRequests.cleanNoid(new JSONObject().put("action", "transfer_noid").put("recipient", to).put("amount_micronoid", "5").put("memo", "x")));
        assertNull(SiteRequests.cleanNoid(new JSONObject().put("action", "transfer_token").put("recipient", to).put("amount_micronoid", "5")));
        assertNull(SiteRequests.cleanNoid("transfer_noid"));
        assertNull("not a token transfer", SiteRequests.clean(new JSONObject().put("action", "transfer_noid").put("recipient", to).put("amount_micronoid", "5")));
    }

    /** 20 Dec (as iOS 122): a site may ask to burn only a names NFT, exactly {action, collection_id, serial}. */
    @Test public void aBurnIsOnlyForNamesCollections() throws Exception {
        String names = NoidNames.OFFICIAL_COLLECTION, old = "9226462e7c871481368f5679458d437514fe67b369ce7f76ab3a2cdec2a5d73c";
        JSONObject ok = SiteRequests.cleanBurn(new JSONObject().put("action", "burn_nft").put("collection_id", names).put("serial", 3));
        assertEquals("burn_nft", ok.getString("action")); assertEquals("3", ok.getString("serial")); assertEquals(names, ok.getString("collection_id"));
        assertNotNull(SiteRequests.cleanBurn(new JSONObject().put("action", "burn_nft").put("collection_id", old).put("serial", "12")));
        assertNull("any other NFT", SiteRequests.cleanBurn(new JSONObject().put("action", "burn_nft").put("collection_id", H).put("serial", 3)));
        assertNull("upper case is not canonical", SiteRequests.cleanBurn(new JSONObject().put("action", "burn_nft").put("collection_id", names.toUpperCase()).put("serial", 3)));
        assertNull(SiteRequests.cleanBurn(new JSONObject().put("action", "burn_nft").put("collection_id", names).put("serial", 3).put("recipient", TO)));
        assertNull(SiteRequests.cleanBurn(new JSONObject().put("action", "burn_nft").put("collection_id", names)));
        assertNull(SiteRequests.cleanBurn(new JSONObject().put("action", "burn_nft").put("collection_id", names).put("serial", -1)));
        assertNull(SiteRequests.cleanBurn(new JSONObject().put("action", "transfer_nft").put("collection_id", names).put("serial", 3)));
        assertNull("a burn is never a transfer", SiteRequests.clean(new JSONObject().put("action", "burn_nft").put("collection_id", names).put("serial", 3)));
        // The planner request is rebuilt through the same check (AssetSend.request).
        assertEquals("burn_nft", AssetSend.request(new JSONObject().put("action", "burn_nft").put("collection_id", names).put("serial", "3")).getString("action"));
        try { AssetSend.request(new JSONObject().put("action", "burn_nft").put("collection_id", H).put("serial", "3")); fail(); }
        catch (Exception e) { assertTrue(e.getMessage().startsWith("Only a Parano1d Names NFT")); }
    }
}
