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
}
