package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Stores handoff (3 Dec) #8: a second payment of a paid charge's exact amount is found, never the paid one again. */
public class MerchantChargeSecondTest {
    private static JSONObject row(String txid, String micro) throws Exception {
        return new JSONObject().put("txid", txid).put("address_spent_micronoid", "0").put("address_received_micronoid", micro).put("timestamp", 0);
    }
    @Test public void findsOnlyAnotherPaymentOfTheSameAmount() throws Exception {
        String paid = "aa".repeat(32), extra = "bb".repeat(32), other = "cc".repeat(32);
        JSONObject charge = new JSONObject().put("amount_micronoid", "1250427").put("created_ms", 1L).put("paid_txid", paid);
        JSONArray rows = new JSONArray().put(row(paid, "1250427")).put(row(other, "999"));
        assertNull(MerchantCharge.secondPayment(charge, rows));
        rows.put(row(extra, "1250427"));
        assertEquals(extra, MerchantCharge.secondPayment(charge, rows));
        assertNull(MerchantCharge.secondPayment(new JSONObject().put("amount_micronoid", "1250427"), rows));
        assertEquals(false, new JSONObject(MerchantCharge.view(charge, "o1x", null).getJSONObject("charge").toString()).optBoolean("second_payment"));
        charge.put("second_txid", extra);
        assertEquals(true, MerchantCharge.view(charge, "o1x", null).getJSONObject("charge").optBoolean("second_payment"));
        assertEquals(false, MerchantCharge.view(charge, "o1x", null).getJSONObject("charge").has("second_txid"));
    }
}
