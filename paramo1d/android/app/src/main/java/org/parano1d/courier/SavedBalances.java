package org.parano1d.courier;

import java.util.Iterator;
import org.json.JSONObject;

/**
 * Peer review 8 Dec 2026 (iOS AF-04, Android item 3): the last verified balance of each of your wallets, shown on the
 * Wallets page, lives in the Keystore-encrypted store ("saved_balances"), not in WebView storage. Only an address, a
 * balance and the block it was verified at; a newer block replaces an older one, never the other way round.
 */
final class SavedBalances {
    private SavedBalances() {}
    static final int MAX = 64;

    /** The updated map, or null when the request is invalid or changes nothing. Never edits {@code saved}. */
    static JSONObject save(JSONObject saved, JSONObject request) throws Exception {
        if (request == null) return null;
        String address = request.optString("address"), balance = request.optString("balance");
        long height = request.optLong("height", 0);
        if (!WalletKeys.validAddress(address) || !balance.matches("[0-9]{1,13}(\\.[0-9]{1,6})?") || height <= 0 || height > 10_000_000_000L) return null;
        JSONObject next = saved == null ? new JSONObject() : new JSONObject(saved.toString());
        JSONObject old = next.optJSONObject(address);
        if (old != null && (old.optLong("height") > height || old.optLong("height") == height && balance.equals(old.optString("balance")))) return null;
        next.put(address, new JSONObject().put("balance", balance).put("height", height));
        while (next.length() > MAX) { // keep the most recently verified wallets
            String lowest = null; long low = Long.MAX_VALUE;
            for (Iterator<String> keys = next.keys(); keys.hasNext(); ) { String k = keys.next(); long h = next.getJSONObject(k).optLong("height"); if (h < low && !k.equals(address)) { low = h; lowest = k; } }
            if (lowest == null) break;
            next.remove(lowest);
        }
        return next;
    }
}
