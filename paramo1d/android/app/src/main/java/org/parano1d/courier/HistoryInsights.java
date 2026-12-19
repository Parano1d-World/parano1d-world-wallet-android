package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 17 Dec 2026 (the design notes, as iOS 113 HistoryInsights): what an
 * explorer-reported "Received" row (received > 0, spent 0) really was, read from the transaction body that
 * /api/explorer/tx returns. Display only: balances, sends and approvals never use it. Every check must hold exactly,
 * otherwise the row stays a plain "Received".
 *
 * Token buy: the first input is the market's (all-zero address), two inputs, one 0 NOID asset output, the market's
 * output larger than its input, and the wallet's own coin = change + paid + fee, exactly. Its net is −(paid + fee).
 *
 * NFT sale: the first input isn't this wallet's, exactly one input is 0.1 NOID (the listing record), one 0 NOID asset
 * output (the NFT, to the buyer), and exactly one output pays this wallet the received amount.
 */
final class HistoryInsights {
    static final String MARKET = "o1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqzd5kxq";
    static final long LISTING_RECORD_MICRO = 100_000L;

    private HistoryInsights() { }

    static boolean validAddress(String a) { return a != null && a.matches("o1[0-9a-z]{20,126}"); }

    /** The sender for the row line: the first input's owner when it's an address, not this wallet and not the market. */
    static String sender(JSONObject body, String me) {
        JSONObject tx = body == null ? null : body.optJSONObject("tx");
        String owner = tx == null ? "" : tx.optString("inputOwner");
        return validAddress(owner) && !owner.equals(me) && !owner.equals(MARKET) ? owner : null;
    }

    /** The insight for one row: {kind:"token_buy"|"nft_sale"|"plain", from?, …}. Null for an answer that doesn't fit. */
    static JSONObject classify(JSONObject body, String me, String txid, long receivedMicro, long spentMicro) throws Exception {
        return classify(body, me, txid, receivedMicro, spentMicro, false);
    }
    /**
     * 17 Dec (website kit 0108 counts this wallet's own coin as spent): a row is still a candidate when nothing was
     * spent, when the explorer marked its kind, or when at most 0.1 NOID was spent (a sale's own listing record).
     */
    static boolean candidate(long receivedMicro, long spentMicro, boolean marked) {
        return receivedMicro > 0 && (spentMicro == 0 || marked || spentMicro <= LISTING_RECORD_MICRO);
    }
    static JSONObject classify(JSONObject body, String me, String txid, long receivedMicro, long spentMicro, boolean marked) throws Exception {
        if (body == null || !body.optBoolean("ok") || !validAddress(me)) return null;
        JSONObject tx = body.optJSONObject("tx");
        if (tx == null || !txid.equals(tx.optString("txid")) || !txid.matches("[0-9a-f]{64}")) return null;
        JSONObject out = new JSONObject().put("kind", "plain");
        String from = sender(body, me);
        if (from != null) out.put("from", from);
        if (!candidate(receivedMicro, spentMicro, marked)) return out;
        long[][] inputs = amounts(body.optJSONArray("inputs"));
        JSONArray outputList = body.optJSONArray("outputs");
        long[][] outputs = amounts(outputList);
        if (inputs == null || outputs == null) return out;
        long fee = whole(tx.opt("feeMicro"));
        String inputOwner = tx.optString("inputOwner");
        int zeroOutputs = 0, mine = -1, mineCount = 0;
        for (int i = 0; i < outputs.length; i++) {
            if (outputs[i][0] == 0) zeroOutputs++;
            if (me.equals(outputList.getJSONObject(i).optString("owner"))) { mine = i; mineCount++; }
        }
        // Token buy.
        if (MARKET.equals(inputOwner) && inputs.length == 2 && zeroOutputs == 1 && mineCount == 1 && fee >= 0) {
            int market = -1, others = 0;
            for (int i = 0; i < outputs.length; i++) if (i != mine && outputs[i][0] != 0) { market = i; others++; }
            long marketIn = inputs[0][0], coin = inputs[1][0], change = outputs[mine][0];
            if (others == 1 && change == receivedMicro && outputs[market][0] > marketIn) {
                long paid = outputs[market][0] - marketIn;
                if (coin == Math.addExact(Math.addExact(change, paid), fee) && (spentMicro == 0 || spentMicro == coin))
                    return out.put("kind", "token_buy").put("paid_micro", Long.toString(paid)).put("fee_micro", Long.toString(fee))
                        .put("change_micro", Long.toString(change)).put("coin_micro", Long.toString(coin))
                        .put("net_micro", Long.toString(paid + fee));
            }
            return out;
        }
        // NFT sale.
        if (validAddress(inputOwner) && !inputOwner.equals(me) && !MARKET.equals(inputOwner) && zeroOutputs == 1 && mineCount == 1
            && outputs[mine][0] == receivedMicro) {
            int listing = -1, count = 0;
            for (int i = 0; i < inputs.length; i++) if (inputs[i][0] == LISTING_RECORD_MICRO) { listing = i; count++; }
            if (count == 1 && (spentMicro == 0 || spentMicro == LISTING_RECORD_MICRO)) {
                out.put("kind", "nft_sale").put("price_micro", Long.toString(receivedMicro)).put("buyer", inputOwner)
                    // The 0.1 NOID listing record was this wallet's own coin, so the balance moved by the price less that record.
                    .put("change_micro", Long.toString(Math.max(0, receivedMicro - LISTING_RECORD_MICRO)));
                if (inputs[listing][1] >= 0) out.put("listing_slot", inputs[listing][1]);
                Object height = tx.opt("height");
                if (height instanceof Number) out.put("height", ((Number) height).longValue());
            }
        }
        return out;
    }

    /**
     * 18 Dec (website kit 0112, handoff-all-1218-nft-purchase-history-and-category-icon): an NFT this wallet bought from a
     * listing. The explorer marks the row kind "nft_buy" with nftSale; the phone then checks the transaction body:
     * this wallet's net is negative, the seller is a valid address that isn't this wallet, exactly one 0 NOID asset
     * output goes to this wallet, and exactly one input is the 0.1 NOID listing record (its slot is checked against the
     * listing's own output by the caller, with listingMatches). Display only. Null when anything doesn't fit.
     * `sale` is the explorer row's nft_sale (ExplorerMap keys) or, failing that, the body's own nftSale.
     */
    static JSONObject classifyBuy(JSONObject body, String me, String txid, long receivedMicro, long spentMicro, JSONObject sale) throws Exception {
        if (body == null || !body.optBoolean("ok") || !validAddress(me) || spentMicro <= receivedMicro) return null;
        JSONObject tx = body.optJSONObject("tx");
        if (tx == null || !txid.equals(tx.optString("txid")) || !txid.matches("[0-9a-f]{64}")) return null;
        JSONObject s = sale != null ? sale : null;
        String root, collection, hash, serial, ask, seller;
        if (s != null) {
            root = s.optString("listing_root"); collection = s.optString("collection_id"); hash = s.optString("metadata_hash");
            serial = s.optString("serial"); ask = s.optString("ask_micro"); seller = s.optString("seller");
        } else {
            JSONObject b = body.optJSONObject("nftSale") != null ? body.optJSONObject("nftSale") : tx.optJSONObject("nftSale");
            if (b == null) return null;
            root = b.optString("listingRoot"); collection = b.optString("collectionId"); hash = b.optString("metadataHash");
            serial = String.valueOf(b.opt("serial")); ask = String.valueOf(b.opt("askMicro")); seller = b.optString("seller");
        }
        if (!root.matches("[0-9a-f]{64}") || !collection.matches("[0-9a-f]{64}") || !hash.matches("[0-9a-f]{64}") || !serial.matches("[0-9]{1,20}")
            || !ask.matches("[0-9]{1,18}") || !validAddress(seller) || seller.equals(me)) return null;
        long[][] inputs = amounts(body.optJSONArray("inputs"));
        JSONArray outputList = body.optJSONArray("outputs");
        long[][] outputs = amounts(outputList);
        if (inputs == null || outputs == null) return null;
        int assetToMe = 0;
        for (int i = 0; i < outputs.length; i++) if (outputs[i][0] == 0 && me.equals(outputList.getJSONObject(i).optString("owner"))) assetToMe++;
        int listing = -1, count = 0;
        for (int i = 0; i < inputs.length; i++) if (inputs[i][0] == LISTING_RECORD_MICRO) { listing = i; count++; }
        if (assetToMe != 1 || count != 1 || inputs[listing][1] < 0) return null;
        long fee = whole(tx.opt("feeMicro")), total = spentMicro - receivedMicro;
        Object height = tx.opt("height");
        JSONObject out = new JSONObject().put("kind", "nft_buy").put("price_micro", ask).put("total_micro", Long.toString(total))
            .put("seller", seller).put("collection_id", collection).put("serial", serial).put("metadata_hash", hash)
            .put("listing_root", root).put("listing_slot", inputs[listing][1]);
        if (fee >= 0) out.put("fee_micro", Long.toString(fee));
        if (height instanceof Number) out.put("height", ((Number) height).longValue());
        return out;
    }

    /**
     * A sale is tied to one of this wallet's saved listings only when /api/explorer/output/&lt;root&gt; places the
     * listing's output in the sale's listing-record input slot, created at an earlier block.
     */
    static boolean listingMatches(JSONObject outputAnswer, String root, long saleSlot, long saleHeight) {
        if (outputAnswer == null || !outputAnswer.optBoolean("ok") || root == null || !root.equals(outputAnswer.optString("root")) || saleSlot < 0 || saleHeight <= 0) return false;
        JSONArray matches = outputAnswer.optJSONArray("matches");
        if (matches == null) return false;
        for (int i = 0; i < matches.length(); i++) {
            JSONObject m = matches.optJSONObject(i);
            if (m == null) continue;
            Object slot = m.opt("slot"), height = m.opt("height");
            if (slot instanceof Number && height instanceof Number && ((Number) slot).longValue() == saleSlot
                && ((Number) height).longValue() < saleHeight) return true;
        }
        return false;
    }

    /** [amountMicro, slot] per entry; null when any amount is missing or negative. */
    private static long[][] amounts(JSONArray list) {
        if (list == null || list.length() == 0 || list.length() > 64) return null;
        long[][] out = new long[list.length()][2];
        for (int i = 0; i < list.length(); i++) {
            JSONObject e = list.optJSONObject(i);
            if (e == null) return null;
            long amount = whole(e.opt("amountMicro"));
            if (amount < 0) return null;
            Object slot = e.opt("slot");
            out[i][0] = amount; out[i][1] = slot instanceof Number ? ((Number) slot).longValue() : -1;
        }
        return out;
    }

    private static long whole(Object v) {
        if (v instanceof Integer || v instanceof Long) return ((Number) v).longValue();
        if (v instanceof Double) { double d = (Double) v; return d >= 0 && d == Math.rint(d) && d < 9e15 ? (long) d : -1; }
        if (v instanceof String && ((String) v).matches("[0-9]{1,18}")) return Long.parseLong((String) v);
        return -1;
    }
}
