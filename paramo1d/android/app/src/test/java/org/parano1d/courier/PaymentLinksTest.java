package org.parano1d.courier;

import static org.junit.Assert.*;

import java.math.BigInteger;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Pay links, website checkout links and Get paid charges (the design notes). */
public class PaymentLinksTest {
    private static final String A = "o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759";

    @Test public void payLinkGivesAddressAndAmount() throws Exception {
        JSONObject r = PaymentLinks.parse("paramo1d://pay?to=" + A + "&amount=1.250427");
        assertEquals(A, r.getString("to")); assertEquals("1.250427", r.getString("amount")); assertEquals("", r.getString("label"));
        assertEquals("", PaymentLinks.parse("paramo1d://pay?to=" + A).getString("amount"));
    }
    @Test public void checkoutLinkConvertsMicroAndKeepsALabel() throws Exception {
        JSONObject r = PaymentLinks.parse("https://parano1dworld.com/#Checkout?to=" + A + "&amount=1250427&label=Coffee%20%26%20cake");
        assertEquals("1.250427", r.getString("amount")); assertEquals("Coffee & cake", r.getString("label"));
        assertNotNull(PaymentLinks.parse("https://www.parano1dworld.com#Checkout?amount=5000000&to=" + A));
        assertEquals("5", PaymentLinks.parse("https://parano1dworld.com/#Checkout?to=" + A + "&amount=5000000").getString("amount"));
    }
    @Test public void refusesLookalikesAndBadValues() {
        String[] bad = {
            null, "", A, "paramo1d://pay?to=" + A.toUpperCase(), "paramo1d://pay?to=" + A + "&amount=-1", "paramo1d://pay?to=" + A + "&amount=0",
            "paramo1d://pay?to=" + A + "&amount=1.1234567", "paramo1d://pay?to=" + A + "&to=" + A, "paramo1d://pay?to=" + A + "&amount=1 0", "paramo1d://pay?to=" + A + "&amount=1%200",
            "https://parano1dworld.com.evil.example/#Checkout?to=" + A + "&amount=5", "https://user@parano1dworld.com/#Checkout?to=" + A + "&amount=5",
            "https://parano1dworld.com:8443/#Checkout?to=" + A + "&amount=5", "https://parano1dworld.com/x#Checkout?to=" + A + "&amount=5",
            "http://parano1dworld.com/#Checkout?to=" + A + "&amount=5", "https://parano1dworld.com/#Checkout?to=" + A,
            "https://parano1dworld.com/#Checkout?to=" + A + "&amount=1.5", "https://parano1dworld.com/#Checkout?to=" + A + "&amount=0",
            "https://parano1dworld.com/#Checkout?to=" + A + "&amount=%ZZ", "https://parano1dworld.com/#Claim?k=" + "ab".repeat(32),
        };
        for (String s : bad) assertNull(s, PaymentLinks.parse(s));
    }
    @Test public void labelIsCleanedAndCut() throws Exception {
        JSONObject r = PaymentLinks.parse("https://parano1dworld.com/#Checkout?to=" + A + "&amount=1&label=" + "x".repeat(80) + "%0A%E2%80%AE");
        assertEquals(60, r.getString("label").length());
        assertEquals("a b", PaymentLinks.parse("https://parano1dworld.com/#Checkout?to=" + A + "&amount=1&label=a%0Ab").getString("label"));
    }
    @Test public void decimalDropsTrailingZeros() {
        assertEquals("0.000001", PaymentLinks.decimal(BigInteger.ONE)); assertEquals("12", PaymentLinks.decimal(BigInteger.valueOf(12_000_000)));
        assertEquals("1.25", PaymentLinks.decimal(BigInteger.valueOf(1_250_000)));
    }

    // ---- Get paid (iOS MerchantChargeTests port) ----
    private static JSONObject row(String txid, String received, String spent, boolean coinbase, double time) throws Exception {
        return new JSONObject().put("txid", txid).put("address_received_micronoid", received).put("address_spent_micronoid", spent).put("coinbase", coinbase).put("timestamp", time);
    }
    @Test public void chargeHasThreeUniqueDigitsACleanLabelAndKnownHistory() throws Exception {
        JSONArray history = new JSONArray().put(row("aa".repeat(32), "5", "0", false, 1)).put(row("bad", "5", "0", false, 1));
        JSONObject c = MerchantCharge.make(A, new JSONObject().put("amount_micronoid", "1250999").put("label", "Coffee\n" + "x".repeat(80)).put("usd", "2.50"), history, 100, 427);
        assertEquals("1250427", c.getString("amount_micronoid")); assertEquals("1.250427", c.getString("amount"));
        assertEquals(60, c.getString("label").length()); assertFalse(c.getString("label").contains("\n"));
        assertEquals(1, c.getJSONArray("known").length()); assertEquals("2.50", c.getString("usd"));
        assertEquals(MerchantCharge.HOLD_MS, c.getLong("hold_until_ms") - c.getLong("created_ms"));
        for (int unique : new int[]{0, 1000}) try { MerchantCharge.make(A, new JSONObject().put("amount_micronoid", "1000000"), history, 100, unique); fail(); } catch (Exception expected) { }
        try { MerchantCharge.make(A, new JSONObject().put("amount_micronoid", "999"), history, 100, 5); fail(); } catch (Exception expected) { }
        try { MerchantCharge.make(A, new JSONObject().put("amount_micronoid", "1000000"), null, 100, 5); fail(); } catch (Exception expected) { }
        for (int n = 0; n < 200; n++) { long m = Long.parseLong(MerchantCharge.make(A, new JSONObject().put("amount_micronoid", "1000000"), history, 1).getString("amount_micronoid")); assertTrue(m > 1_000_000 && m < 1_001_000); }
    }
    @Test public void candidateIgnoresKnownSpentRewardsWrongAmountsAndOldRows() throws Exception {
        JSONObject c = MerchantCharge.make(A, new JSONObject().put("amount_micronoid", "1000000"), new JSONArray().put(row("aa".repeat(32), "1000104", "0", false, 1)), 100, 104);
        double now = System.currentTimeMillis() / 1000.0;
        JSONArray rows = new JSONArray()
            .put(row("aa".repeat(32), "1000104", "0", false, now))      // already in the history
            .put(row("bb".repeat(32), "1000104", "5", false, now))      // own spend
            .put(row("cc".repeat(32), "1000104", "0", true, now))       // mining reward
            .put(row("dd".repeat(32), "1000100", "0", false, now))      // missing the digits
            .put(row("ee".repeat(32), "1000104", "0", false, now - 3600)); // older than the charge
        assertNull(MerchantCharge.candidate(c, rows));
        rows.put(row("ff".repeat(32), "1000104", "0", false, now));
        assertEquals("ff".repeat(32), MerchantCharge.candidate(c, rows));
    }
    @Test public void paidOnlyFromAVerifiedReceiptAfterTheChargeAndConfirmationsNeverGoBack() throws Exception {
        JSONObject c = MerchantCharge.make(A, new JSONObject().put("amount_micronoid", "1000000"), new JSONArray(), 100, 7);
        JSONObject r = new JSONObject().put("verified", true).put("txid", "ab".repeat(32)).put("height", 100).put("confirmations", 3).put("finalized", false);
        assertFalse(MerchantCharge.apply(c, r));                                   // not newer than the charge
        assertFalse(MerchantCharge.apply(c, new JSONObject(r.toString()).put("height", 101).put("verified", false)));
        assertFalse(MerchantCharge.view(c, A, null).getJSONObject("charge").getBoolean("paid"));
        assertTrue(MerchantCharge.apply(c, r.put("height", 101)));
        JSONObject v = MerchantCharge.view(c, A, null).getJSONObject("charge");
        assertTrue(v.getBoolean("paid")); assertEquals(3, v.getInt("confirmations")); assertFalse(v.getBoolean("final")); assertFalse(v.has("known"));
        assertTrue(MerchantCharge.apply(c, new JSONObject(r.toString()).put("confirmations", 2)));
        assertEquals(3, c.getLong("confirmations"));                               // never backwards
        assertFalse(MerchantCharge.apply(c, new JSONObject(r.toString()).put("txid", "cd".repeat(32)).put("confirmations", 9)));
        assertTrue(MerchantCharge.apply(c, new JSONObject(r.toString()).put("confirmations", 18)));
        assertTrue(MerchantCharge.view(c, A, null).getJSONObject("charge").getBoolean("final"));
        assertTrue(MerchantCharge.view(c, "o1other", null).getJSONObject("charge").getBoolean("other_account"));
        assertFalse(MerchantCharge.stale(c));
        assertTrue(MerchantCharge.stale(new JSONObject().put("created_ms", 1)));
    }
}
