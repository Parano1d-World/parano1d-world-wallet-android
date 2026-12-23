package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Turns the Parano1d World node's address answer (parano1dworld.com/api/explorer/address) into NOID Scan's shape
 * (address, balance_micronoid, activity.total, activity.transactions), the same as iOS 218. Rows with anything
 * unexpected are dropped; a wrong address or a malformed answer gives null, so NOID Scan is asked instead.
 */
final class ExplorerMap {
    private ExplorerMap() { }

    static JSONObject fromOwnExplorer(JSONObject body, String address) throws Exception {
        if (body == null || !body.optBoolean("ok") || !address.equals(body.optString("address"))) return null;
        JSONArray history = body.optJSONArray("history");
        if (history == null) return null;
        JSONArray rows = new JSONArray();
        for (int i = 0; i < history.length(); i++) {
            JSONObject h = history.optJSONObject(i);
            if (h == null) continue;
            String id = h.optString("txid"), received = digits(h.opt("receivedMicro")), spent = digits(h.opt("spentMicro"));
            Object height = h.opt("height");
            if (!id.matches("[0-9a-f]{64}") || !(height instanceof Number) || ((Number) height).longValue() < 0 || received == null || spent == null) continue;
            JSONObject row = new JSONObject().put("txid", id).put("height", ((Number) height).longValue())
                .put("address_received_micronoid", received).put("address_spent_micronoid", spent).put("coinbase", h.optBoolean("coinbase"));
            // 23 Dec (handoff-all-1223-mining-rewards-history): our explorer sends the block time as `ts`; older ones as `timestamp`.
            Object t = h.has("timestamp") ? h.opt("timestamp") : h.opt("ts");
            if (t instanceof Number && ((Number) t).doubleValue() > 0) row.put("timestamp", ((Number) t).doubleValue());
            // 17 Dec (website kit 0108): the explorer's own row kind, what was paid, who it was with and a sold listing.
            // Hints only: the phone still checks the transaction body before it shows anything from them.
            String kind = h.optString("kind");
            if (kind.matches("[a-z_]{1,32}")) row.put("kind", kind);
            String with = h.optString("with");
            if (WalletKeys.validAddress(with)) row.put("with", with);
            String paid = digits(h.opt("paidMicro"));
            if (paid != null) row.put("paid_micro", paid);
            JSONObject sale = h.optJSONObject("nftSale");
            if (sale != null && sale.optString("listingRoot").matches("[0-9a-f]{64}") && sale.optString("collectionId").matches("[0-9a-f]{64}")
                && sale.optString("metadataHash").matches("[0-9a-f]{64}") && digits(sale.opt("serial")) != null && digits(sale.opt("askMicro")) != null
                && WalletKeys.validAddress(sale.optString("seller")))
                row.put("nft_sale", new JSONObject().put("listing_root", sale.getString("listingRoot")).put("collection_id", sale.getString("collectionId"))
                    .put("serial", digits(sale.opt("serial"))).put("metadata_hash", sale.getString("metadataHash")).put("ask_micro", digits(sale.opt("askMicro")))
                    .put("seller", sale.getString("seller")));
            // 19 Dec (kit 0115): the names service's hint for its own rows (order, refund, fee share, name received).
            JSONObject names = NoidNames.nameTx(h.optJSONObject("nameTx"));
            if (names != null) row.put("name_tx", names);
            rows.put(row);
        }
        Object total = body.opt("total");
        JSONObject out = new JSONObject().put("address", address).put("source", "Parano1d World node")
            .put("activity", new JSONObject().put("total", total instanceof Number ? ((Number) total).intValue() : rows.length()).put("transactions", rows));
        String balance = digits(body.opt("balanceMicro"));
        if (balance != null) out.put("balance_micronoid", balance);
        return out;
    }
    private static String digits(Object v) {
        if (v instanceof String) { String s = (String) v; return s.matches("[0-9]{1,20}") ? s : null; }
        if (v instanceof Integer || v instanceof Long) { long n = ((Number) v).longValue(); return n >= 0 ? Long.toString(n) : null; }
        if (v instanceof Double) { double d = (Double) v; return d >= 0 && d == Math.rint(d) && d < 9e15 ? Long.toString((long) d) : null; }
        return null;
    }
}
