package org.parano1d.courier;

import java.util.Iterator;
import org.json.JSONObject;

/**
 * The request shapes a linked website may ask this wallet to approve (Wallet Link, internal edition), the same rules as
 * iOS SiteTrades.clean: every field is checked and unknown fields are refused. Android approves token and NFT
 * transfers only, each through the wallet's own transfer review and a fresh approval. Swaps ("trade") are recognised
 * so the site gets a clear refusal, but Android has no swap review yet.
 */
final class SiteRequests {
    private SiteRequests() {}

    static boolean h64(Object v) { return v instanceof String && ((String) v).matches("[0-9a-f]{64}"); }
    /** Whole numbers sent as text or as a JSON number (never true/false or a fraction). */
    static String digits(Object v) {
        if (v instanceof String) return (String) v;
        if (v instanceof Integer || v instanceof Long) return v.toString();
        if (v instanceof Double) { double d = (Double) v; if (d >= 0 && d == Math.rint(d) && d < 9.007199254740991E15) return Long.toString((long) d); }
        return null;
    }
    static boolean uint(Object v) { String s = digits(v); return s != null && s.matches("[1-9][0-9]{0,19}"); }
    static boolean serial(Object v) { String s = digits(v); return s != null && s.matches("[0-9]{1,12}"); }
    static boolean address(Object v) { return v instanceof String && WalletKeys.validAddress((String) v); }

    static String action(Object raw) { return raw instanceof JSONObject ? ((JSONObject) raw).optString("action", "") : ""; }

    /**
     * ONE staking (13 Dec): a site's lock request, exactly {action:"lock_token", asset_id, units, unlock_height} and nothing
     * else (the website's connect-rules lock_token shape). The lock stays at this wallet's own address; there is no recipient.
     */
    static JSONObject cleanLock(Object raw) throws Exception {
        if (!(raw instanceof JSONObject)) return null;
        JSONObject r = (JSONObject) raw;
        if (!"lock_token".equals(r.optString("action", "")) || r.length() != 4) return null;
        for (Iterator<String> keys = r.keys(); keys.hasNext(); ) if (!java.util.Arrays.asList("action", "asset_id", "units", "unlock_height").contains(keys.next())) return null;
        Object asset = r.opt("asset_id"), units = r.opt("units"), height = r.opt("unlock_height");
        if (!h64(asset) || !(units instanceof String) || !uint(units)) return null;
        String h = height instanceof String ? null : digits(height);
        if (h == null || !h.matches("[1-9][0-9]{0,15}") || Long.parseLong(h) > 9007199254740991L) return null;
        return new JSONObject().put("action", "lock_token").put("asset_id", asset).put("units", units).put("unlock_height", Long.parseLong(h));
    }

    /**
     * 17 Dec (handoff-all-1217-walletlink-native-apps-and-noid-send §2): a plain NOID send, exactly
     * {action:"transfer_noid", recipient, amount_micronoid} with the amount as a digits string above 0 (no leading zero, at most 20 digits) and nothing else.
     * The wallet picks the fee and the coins.
     */
    static JSONObject cleanNoid(Object raw) throws Exception {
        if (!(raw instanceof JSONObject)) return null;
        JSONObject r = (JSONObject) raw;
        if (!"transfer_noid".equals(r.optString("action", "")) || r.length() != 3) return null;
        for (Iterator<String> keys = r.keys(); keys.hasNext(); ) if (!java.util.Arrays.asList("action", "recipient", "amount_micronoid").contains(keys.next())) return null;
        Object to = r.opt("recipient"), amount = r.opt("amount_micronoid");
        if (!address(to) || !(amount instanceof String) || !((String) amount).matches("[1-9][0-9]{0,19}")) return null;
        return new JSONObject().put("action", "transfer_noid").put("recipient", to).put("amount_micronoid", amount);
    }

    /**
     * 20 Dec (handoff-all-1220-parano1d-names-live §5, as iOS 122): a site asks to burn a name NFT, exactly
     * {action:"burn_nft", collection_id, serial} and nothing else. Only the Parano1d Names collection or a retired names
     * collection; any other collection gives null (the wallet has no burn button and never burns other NFTs for a site).
     */
    static JSONObject cleanBurn(Object raw) throws Exception {
        if (!(raw instanceof JSONObject)) return null;
        JSONObject r = (JSONObject) raw;
        if (!"burn_nft".equals(r.optString("action", "")) || r.length() != 3) return null;
        for (Iterator<String> keys = r.keys(); keys.hasNext(); ) if (!java.util.Arrays.asList("action", "collection_id", "serial").contains(keys.next())) return null;
        Object collection = r.opt("collection_id"), serial = r.opt("serial");
        if (!h64(collection) || !serial(serial) || !NoidNames.burnable((String) collection)) return null;
        return new JSONObject().put("action", "burn_nft").put("collection_id", collection).put("serial", digits(serial));
    }

    /** A clean copy of a transfer request, or null if it isn't exactly one of the allowed shapes. */
    static JSONObject clean(Object raw) throws Exception {
        if (!(raw instanceof JSONObject)) return null;
        JSONObject r = (JSONObject) raw;
        String action = r.optString("action", "");
        String[] fields;
        if (action.equals("transfer_token")) fields = new String[]{"asset_id", "units", "recipient"};
        else if (action.equals("transfer_nft")) fields = new String[]{"collection_id", "serial", "recipient"};
        else return null;
        for (Iterator<String> keys = r.keys(); keys.hasNext(); ) {
            String k = keys.next();
            if (!k.equals("action") && !java.util.Arrays.asList(fields).contains(k)) return null;
        }
        JSONObject out = new JSONObject().put("action", action);
        for (String f : fields) {
            Object v = r.opt(f);
            if (v == null || v == JSONObject.NULL) return null;
            boolean ok = f.equals("asset_id") || f.equals("collection_id") ? h64(v) : f.equals("units") ? uint(v) : f.equals("serial") ? serial(v) : address(v);
            if (!ok) return null;
            out.put(f, f.equals("units") || f.equals("serial") ? digits(v) : v);
        }
        return out;
    }
}
