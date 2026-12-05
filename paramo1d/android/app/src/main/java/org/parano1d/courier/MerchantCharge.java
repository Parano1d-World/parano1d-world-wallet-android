package org.parano1d.courier;

import java.math.BigInteger;
import java.security.SecureRandom;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Receive › Get paid (the shared merchant-payment rules; ported from iOS App/MerchantCharge.swift, TestFlight 207).
 * - No fee; the buyer pays this wallet's address directly. Refunds are new payments.
 * - Each charge gets 3 unique last digits (1–999 micro-NOID) so its payment can be told apart.
 * - A USD price is only a guide: the NOID amount is held for 10 minutes; after that the charge still watches for the
 *   exact amount.
 * - Payments already in the address history when the charge was made never count. A history row is only a hint of
 *   where to look: Paid ✓ comes only from this phone verifying the payment's receipt (`charge_check`) in a block of its
 *   own accepted verified chain, newer than the verified height when the charge was made.
 * In both editions (owner, 27 Nov: keep Get paid in the Play edition).
 */
final class MerchantCharge {
    private MerchantCharge() {}
    static final long HOLD_MS = 10 * 60_000L, UNPAID_MAX_MS = 86_400_000L;
    static final int FINAL = 18, MAX_LABEL = 60;
    private static final SecureRandom random = new SecureRandom();
    private static final BigInteger MILLI = BigInteger.valueOf(1000), MAX = BigInteger.valueOf(21_000_000L * 1_000_000L);

    static String cleanLabel(String text) {
        String label = String.valueOf(text == null ? "" : text).replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
        return label.length() > MAX_LABEL ? label.substring(0, MAX_LABEL).trim() : label;
    }

    private static boolean txid(String id) { return id != null && id.matches("[0-9a-f]{64}"); }

    /** A new open charge. `history` is the address's transactions when it was made; `startHeight` the verified height. */
    static JSONObject make(String address, JSONObject request, JSONArray history, long startHeight, int unique) throws Exception {
        if (!WalletKeys.validAddress(address)) throw new Exception("Create or restore your wallet first.");
        String raw = request.optString("amount_micronoid");
        if (!raw.matches("[0-9]{1,17}")) throw new Exception("Enter an amount.");
        BigInteger base = new BigInteger(raw);
        if (base.compareTo(MILLI) < 0) throw new Exception("Enter at least 0.001 NOID.");
        if (base.compareTo(MAX) > 0) throw new Exception("That amount is too large.");
        if (unique < 1 || unique > 999) throw new Exception("Invalid unique digits.");
        if (history == null) throw new Exception("Couldn't read this address's history. Try again in a moment.");
        BigInteger amount = base.divide(MILLI).multiply(MILLI).add(BigInteger.valueOf(unique));
        JSONArray known = new JSONArray();
        java.util.Set<String> seen = new java.util.TreeSet<>();
        for (int i = 0; i < history.length() && i < 4096; i++) { JSONObject row = history.optJSONObject(i); if (row != null && txid(row.optString("txid"))) seen.add(row.optString("txid")); }
        for (String id : seen) known.put(id);
        String usd = request.optString("usd");
        long now = System.currentTimeMillis();
        JSONObject charge = new JSONObject().put("id", Long.toHexString(random.nextLong())).put("address", address)
            .put("amount_micronoid", amount.toString()).put("amount", PaymentLinks.decimal(amount)).put("label", cleanLabel(request.optString("label")))
            .put("created_ms", now).put("hold_until_ms", now + HOLD_MS).put("start_height", startHeight).put("known", known);
        if (usd.matches("[0-9]{1,9}(\\.[0-9]{1,2})?")) charge.put("usd", usd);
        return charge;
    }
    static JSONObject make(String address, JSONObject request, JSONArray history, long startHeight) throws Exception {
        return make(address, request, history, startHeight, 1 + random.nextInt(999));
    }

    /**
     * A history row that could be this charge's payment (iOS `candidate`): not already known, not a mining reward,
     * nothing spent from the address, exactly the amount received, and not older than the charge (2 minutes' slack).
     */
    static String candidate(JSONObject charge, JSONArray rows) {
        java.util.Set<String> known = new java.util.HashSet<>(); JSONArray list = charge.optJSONArray("known");
        for (int i = 0; list != null && i < list.length(); i++) known.add(list.optString(i));
        String amount = charge.optString("amount_micronoid");
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i); if (row == null) continue;
            String id = row.optString("txid");
            if (!txid(id) || known.contains(id) || row.optBoolean("coinbase")) continue;
            if (!"0".equals(row.optString("address_spent_micronoid")) || !amount.equals(row.optString("address_received_micronoid"))) continue;
            double time = row.optDouble("timestamp", 0);
            if (time > 0 && time * 1000 < charge.optLong("created_ms") - 120_000) continue;
            return id;
        }
        return null;
    }

    /** Stores handoff (3 Dec) #8: another payment of this exact amount after the charge was paid (explorer hint only). */
    static String secondPayment(JSONObject charge, JSONArray rows) throws Exception {
        if (charge == null || !charge.has("paid_txid")) return null;
        JSONObject probe = new JSONObject(charge.toString());
        JSONArray known = probe.optJSONArray("known"); if (known == null) { known = new JSONArray(); probe.put("known", known); }
        known.put(charge.getString("paid_txid"));
        return candidate(probe, rows);
    }

    /** Applies a receipt this phone verified; false (and nothing changes) for one from before the charge or another payment. */
    static boolean apply(JSONObject charge, JSONObject receipt) throws Exception {
        if (receipt == null || !receipt.optBoolean("verified")) return false;
        long height = receipt.optLong("height", 0);
        if (height <= charge.optLong("start_height", 0)) return false;
        String id = receipt.optString("txid");
        if (!txid(id)) return false;
        if (charge.has("paid_txid") && !charge.getString("paid_txid").equals(id)) return false;
        charge.put("paid_txid", id).put("paid_height", height)
            .put("confirmations", Math.max(receipt.optLong("confirmations", 0), charge.optLong("confirmations", 0)))
            .put("finalized", charge.optBoolean("finalized") || receipt.optBoolean("finalized"));
        if (!charge.has("paid_ms")) charge.put("paid_ms", System.currentTimeMillis());
        charge.remove("seen_txid");
        return true;
    }

    /** True when an unpaid charge is over a day old (it's then dropped; a paid one stays until ended). */
    static boolean stale(JSONObject charge) {
        return charge != null && !charge.has("paid_txid") && System.currentTimeMillis() - charge.optLong("created_ms") > UNPAID_MAX_MS;
    }

    /** What the page sees: no history list. */
    static JSONObject view(JSONObject charge, String owner, String status) throws Exception {
        if (charge == null) return new JSONObject().put("charge", JSONObject.NULL);
        JSONObject out = new JSONObject(charge.toString()); out.remove("known"); out.remove("id");
        boolean paid = charge.has("paid_txid");
        long confirmations = charge.optLong("confirmations", 0);
        out.put("paid", paid).put("confirmations", Math.min(confirmations, FINAL)).put("final", paid && (charge.optBoolean("finalized") || confirmations >= FINAL));
        if (!charge.optString("address").equals(owner)) out.put("other_account", true);
        if (paid && charge.has("second_txid")) out.put("second_payment", true);
        out.remove("second_txid"); out.remove("second_checked_ms");
        if (status != null) out.put("status", status);
        return new JSONObject().put("charge", out);
    }
}
