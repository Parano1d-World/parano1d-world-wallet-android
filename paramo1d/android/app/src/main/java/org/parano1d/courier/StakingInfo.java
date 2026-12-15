package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 15 Dec (website handoff, kit 0101): ONE staking rewards for this wallet, from the Parano1d World explorer
 * (`/api/explorer/staking` for the program, `?id=<address>` for one wallet). Rewards are paid in NOID by the O1 Network
 * Fund straight to the wallet; nothing is claimed. A stake unlocks by itself at its unlock block.
 *
 * Only checked numbers pass: whole numbers as digit strings, 64-hex transaction ids, and the answer must be about this
 * wallet. The estimate is the website's: fund average a day × your weight ÷ all staked weight (preview: the new weight
 * is added to both). Nothing is estimated when the average is unknown, the total weight is 0, or nothing is locked.
 */
final class StakingInfo {
    private StakingInfo() { }

    static final String FUND = "o1r3djxaz54k47kr54x76cwqkhl6xqucescv943m5m8uvc5w6x7euqct3h07";
    static final String PROGRAM_URL = "https://parano1dworld.com/api/explorer/staking";
    static final int RECENT = 10;
    /** The program's terms (days → weight bps) and the First Crew bonus, used only for a preview's weight. */
    static final long[][] TERMS = {{7, 10000}, {30, 15000}, {90, 20000}};
    static final long BLOCKS_PER_DAY = 2880;

    static String walletUrl(String address) { return PROGRAM_URL + "?id=" + address; }

    private static String whole(Object value) {
        if (value == null || value == JSONObject.NULL) return null;
        String s = String.valueOf(value);
        return s.matches("\\d{1,30}") ? s : null;
    }

    /** The checked, saved shape; throws when either answer is not a valid answer about this wallet. */
    static JSONObject combine(JSONObject program, JSONObject wallet, String address, long nowMs) throws Exception {
        if (program == null || wallet == null || !program.optBoolean("ok") || !wallet.optBoolean("ok")) throw new Exception("Staking details are unavailable right now.");
        if (address == null || !address.equals(wallet.optString("address"))) throw new Exception("Staking details are unavailable right now.");
        JSONObject fund = program.optJSONObject("fund");
        String avg = fund == null ? null : whole(fund.opt("avgDailyMicro"));
        String total = whole(program.opt("totalWeight")), weight = whole(wallet.opt("weight"));
        JSONObject out = new JSONObject().put("address", address).put("fetched_ms", nowMs)
            .put("height", Math.max(0, wallet.optLong("height"))).put("total_weight", total == null ? "0" : total).put("weight", weight == null ? "0" : weight)
            .put("boost_bps", Math.max(0, Math.min(10000, wallet.optLong("boostBps"))))
            .put("locked_units", whole(wallet.opt("lockedUnits")) == null ? "0" : whole(wallet.opt("lockedUnits")));
        if (avg != null) out.put("avg_daily_micro", avg);
        JSONObject p = wallet.optJSONObject("payouts"), payouts = new JSONObject().put("count", 0).put("total_micro", "0").put("recent", new JSONArray());
        if (p != null) {
            payouts.put("count", Math.max(0, p.optLong("count"))).put("total_micro", whole(p.opt("totalMicro")) == null ? "0" : whole(p.opt("totalMicro")));
            JSONArray recent = p.optJSONArray("recent"), kept = new JSONArray();
            for (int i = 0; recent != null && i < recent.length() && kept.length() < RECENT; i++) {
                JSONObject r = recent.optJSONObject(i); if (r == null) continue;
                String txid = r.optString("txid"), amount = whole(r.opt("amountMicro"));
                if (!txid.matches("[0-9a-f]{64}") || amount == null) continue;
                kept.put(new JSONObject().put("txid", txid).put("height", Math.max(0, r.optLong("height"))).put("ts", Math.max(0, r.optLong("ts"))).put("amount_micro", amount));
            }
            payouts.put("recent", kept);
        }
        return out.put("payouts", payouts);
    }

    /** NOID (micro) a day; null when there is nothing to estimate. Preview adds the new weight to the total. */
    static BigInteger estimateDailyMicro(String avgDailyMicro, String totalWeight, String weight, boolean preview) {
        if (avgDailyMicro == null || totalWeight == null || weight == null) return null;
        BigInteger avg = new BigInteger(avgDailyMicro), total = new BigInteger(totalWeight), w = new BigInteger(weight);
        if (preview) total = total.add(w);
        if (avg.signum() <= 0 || total.signum() <= 0 || w.signum() <= 0) return null;
        return avg.multiply(w).divide(total);
    }

    /** Your share of all staked weight in percent, 2 decimals ("0.36"), "<0.01" for a tiny share; null as above. */
    static String sharePercent(String totalWeight, String weight, boolean preview) {
        if (totalWeight == null || weight == null) return null;
        BigInteger total = new BigInteger(totalWeight), w = new BigInteger(weight);
        if (preview) total = total.add(w);
        if (total.signum() <= 0 || w.signum() <= 0) return null;
        BigDecimal pct = new BigDecimal(w).multiply(BigDecimal.valueOf(100)).divide(new BigDecimal(total), 2, RoundingMode.HALF_UP);
        return pct.signum() == 0 ? "<0.01" : pct.toPlainString();
    }

    /** The weight a new stake would add: units × term bps × (10000 + First Crew bonus) / 1e8. The term is the
     *  program's closest to the lock's length in blocks; null when it matches none (more than a day off). */
    static String previewWeight(String units, long lockBlocks, long boostBps) {
        if (units == null || !units.matches("\\d{1,30}") || lockBlocks <= 0) return null;
        long bps = 0;
        for (long[] t : TERMS) if (Math.abs(lockBlocks - t[0] * BLOCKS_PER_DAY) <= BLOCKS_PER_DAY) bps = t[1];
        if (bps == 0) return null;
        return new BigInteger(units).multiply(BigInteger.valueOf(bps)).multiply(BigInteger.valueOf(10000 + Math.max(0, boostBps)))
            .divide(BigInteger.valueOf(100_000_000L)).toString();
    }

    /** Payouts in `info` not in `seen` (txids). `seen` null means a first look: nothing is new. */
    static List<JSONObject> newPayouts(Set<String> seen, JSONObject info) {
        List<JSONObject> out = new ArrayList<>();
        if (seen == null || info == null) return out;
        JSONObject p = info.optJSONObject("payouts"); JSONArray recent = p == null ? null : p.optJSONArray("recent");
        for (int i = 0; recent != null && i < recent.length(); i++) { JSONObject r = recent.optJSONObject(i); if (r != null && !seen.contains(r.optString("txid"))) out.add(r); }
        return out;
    }

    static Set<String> txids(JSONObject info) {
        Set<String> out = new HashSet<>();
        JSONObject p = info == null ? null : info.optJSONObject("payouts"); JSONArray recent = p == null ? null : p.optJSONArray("recent");
        for (int i = 0; recent != null && i < recent.length(); i++) { JSONObject r = recent.optJSONObject(i); if (r != null) out.add(r.optString("txid")); }
        return out;
    }

    /** For the view: the saved answer plus the estimate fields (and a preview when asked). */
    static JSONObject withEstimate(JSONObject info, String previewUnits, long previewBlocks) throws Exception {
        JSONObject out = new JSONObject(info.toString());
        String avg = info.has("avg_daily_micro") ? info.getString("avg_daily_micro") : null, total = info.optString("total_weight", "0"), w = info.optString("weight", "0");
        BigInteger est = estimateDailyMicro(avg, total, w, false);
        if (est != null) out.put("est_daily_micro", est.toString()).put("share_pct", sharePercent(total, w, false));
        String pw = previewUnits == null ? null : previewWeight(previewUnits, previewBlocks, info.optLong("boost_bps"));
        BigInteger pe = pw == null ? null : estimateDailyMicro(avg, total, pw, true);
        if (pe != null) out.put("preview_est_daily_micro", pe.toString()).put("preview_share_pct", sharePercent(total, pw, true));
        return out;
    }

    /** Locked token outputs of `owner` at `height`, as "assetId@unlockHeight" → units (several at one block add up). */
    static JSONObject lockedOutputs(JSONArray items, String owner, long height) throws Exception {
        JSONObject out = new JSONObject();
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null || !"token".equals(item.optString("type")) || !owner.equals(item.optString("owner"))) continue;
            long unlock = item.optLong("unlock_height"); String units = item.optString("units");
            if (unlock <= height || !item.optString("asset_id").matches("[0-9a-f]{64}") || !units.matches("\\d{1,30}")) continue;
            String key = item.getString("asset_id") + "@" + unlock;
            out.put(key, new BigInteger(out.optString(key, "0")).add(new BigInteger(units)).toString());
        }
        return out;
    }

    /** Locks saved earlier whose unlock block has now been reached: each {asset_id, units, unlock_height}. An unlock
     *  block above `height` is still locked; a lock is reported once (the caller saves the new locked set). */
    static List<JSONObject> opened(JSONObject before, long height) throws Exception {
        List<JSONObject> out = new ArrayList<>();
        if (before == null) return out;
        for (java.util.Iterator<String> k = before.keys(); k.hasNext(); ) {
            String key = k.next(); int at = key.indexOf('@'); if (at != 64) continue;
            long unlock; try { unlock = Long.parseLong(key.substring(at + 1)); } catch (NumberFormatException bad) { continue; }
            if (unlock > height) continue;
            out.add(new JSONObject().put("asset_id", key.substring(0, at)).put("units", before.getString(key)).put("unlock_height", unlock));
        }
        out.sort((a, b) -> Long.compare(a.optLong("unlock_height"), b.optLong("unlock_height")));
        return out;
    }
}
