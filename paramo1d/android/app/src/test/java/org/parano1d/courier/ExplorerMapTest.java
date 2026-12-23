package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class ExplorerMapTest {
    private static final String A = "o1testaddress";
    private static final String TX = "ab".repeat(32);

    @Test public void mapsTheOwnExplorerToNoidScansShape() throws Exception {
        JSONObject body = new JSONObject().put("ok", true).put("address", A).put("balanceMicro", "2500000").put("total", 3)
            .put("history", new JSONArray()
                .put(new JSONObject().put("txid", TX).put("height", 354100).put("receivedMicro", "2500000").put("spentMicro", 0).put("timestamp", 1764400000))
                .put(new JSONObject().put("txid", "zz").put("height", 1).put("receivedMicro", "1").put("spentMicro", "0"))      // bad txid: dropped
                .put(new JSONObject().put("txid", TX).put("height", 2).put("receivedMicro", "-1").put("spentMicro", "0")));   // bad amount: dropped
        JSONObject out = ExplorerMap.fromOwnExplorer(body, A);
        assertEquals(A, out.getString("address"));
        assertEquals("2500000", out.getString("balance_micronoid"));
        assertEquals(3, out.getJSONObject("activity").getInt("total"));
        JSONArray rows = out.getJSONObject("activity").getJSONArray("transactions");
        assertEquals(1, rows.length());
        assertEquals("2500000", rows.getJSONObject(0).getString("address_received_micronoid"));
        assertEquals("0", rows.getJSONObject(0).getString("address_spent_micronoid"));
        assertEquals(354100, rows.getJSONObject(0).getLong("height"));
    }
    @Test public void refusesAnotherAddressOrAFailedAnswer() throws Exception {
        assertNull(ExplorerMap.fromOwnExplorer(new JSONObject().put("ok", true).put("address", "o1other").put("history", new JSONArray()), A));
        assertNull(ExplorerMap.fromOwnExplorer(new JSONObject().put("ok", false).put("address", A).put("history", new JSONArray()), A));
        assertNull(ExplorerMap.fromOwnExplorer(new JSONObject().put("ok", true).put("address", A), A));
    }
    /** 17 Dec (kit 0108): kind, with, paidMicro and a well-formed nftSale are kept; anything malformed is dropped. */
    @Test public void keepsKit0108Hints() throws Exception {
        String seller = HistoryInsights.MARKET, hex = "cd".repeat(32);
        JSONObject sale = new JSONObject().put("listingRoot", hex).put("collectionId", hex).put("metadataHash", hex).put("serial", 12).put("askMicro", "33100000").put("seller", seller);
        JSONObject body = new JSONObject().put("ok", true).put("address", A).put("history", new JSONArray()
            .put(new JSONObject().put("txid", TX).put("height", 5).put("receivedMicro", "33100000").put("spentMicro", "100000")
                .put("kind", "nft_sale").put("with", seller).put("paidMicro", "33100000").put("nftSale", sale))
            .put(new JSONObject().put("txid", "ef".repeat(32)).put("height", 6).put("receivedMicro", "1").put("spentMicro", "0")
                .put("kind", "Bad Kind!").put("with", "nope").put("nftSale", new JSONObject().put("listingRoot", "x"))));
        JSONArray rows = ExplorerMap.fromOwnExplorer(body, A).getJSONObject("activity").getJSONArray("transactions");
        JSONObject r = rows.getJSONObject(0), bad = rows.getJSONObject(1);
        assertEquals("nft_sale", r.getString("kind"));
        assertEquals("33100000", r.getString("paid_micro"));
        assertEquals(seller, r.getString("with"));
        assertEquals("12", r.getJSONObject("nft_sale").getString("serial"));
        org.junit.Assert.assertFalse(bad.has("kind") || bad.has("with") || bad.has("nft_sale"));
    }

    /** 19 Dec (kit 0115): the names service's nameTx hint is kept only when it names a valid name. */
    @Test public void keepsTheNamesHint() throws Exception {
        JSONObject body = new JSONObject().put("ok", true).put("address", A).put("history", new JSONArray()
            .put(new JSONObject().put("txid", TX).put("height", 5).put("receivedMicro", "0").put("spentMicro", "0").put("kind", "name_received")
                .put("nameTx", new JSONObject().put("name", "Rocky").put("serial", 4)))
            .put(new JSONObject().put("txid", "ef".repeat(32)).put("height", 6).put("receivedMicro", "1").put("spentMicro", "0").put("kind", "name_fee")
                .put("nameTx", new JSONObject().put("name", "x"))));
        JSONArray rows = ExplorerMap.fromOwnExplorer(body, A).getJSONObject("activity").getJSONArray("transactions");
        assertEquals("rocky", rows.getJSONObject(0).getJSONObject("name_tx").getString("name"));
        assertEquals("4", rows.getJSONObject(0).getJSONObject("name_tx").getString("serial"));
        org.junit.Assert.assertFalse(rows.getJSONObject(1).has("name_tx"));
    }

    /** 23 Dec (handoff-all-1223-mining-rewards-history): our explorer's block time is `ts`; `timestamp` still works. */
    @Test public void readsTheExplorersTs() throws Exception {
        JSONObject body = new JSONObject().put("ok", true).put("address", A).put("history", new JSONArray()
            .put(new JSONObject().put("txid", TX).put("height", 421503).put("receivedMicro", "14400000").put("spentMicro", "0").put("coinbase", true).put("ts", 1798030125))
            .put(new JSONObject().put("txid", "ef".repeat(32)).put("height", 6).put("receivedMicro", "1").put("spentMicro", "0").put("timestamp", 1798000000)));
        JSONArray rows = ExplorerMap.fromOwnExplorer(body, A).getJSONObject("activity").getJSONArray("transactions");
        org.junit.Assert.assertEquals(1798030125d, rows.getJSONObject(0).getDouble("timestamp"), 0);
        org.junit.Assert.assertTrue(rows.getJSONObject(0).getBoolean("coinbase"));
        org.junit.Assert.assertEquals(1798000000d, rows.getJSONObject(1).getDouble("timestamp"), 0);
    }
}
