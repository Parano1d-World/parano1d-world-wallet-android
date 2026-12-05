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
}
