package org.parano1d.courier;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Wallet activity alerts, ported from iOS WalletActivityNotifications (iOS 221 wording): local alerts from state this
 * phone verified itself. Alerts show amounts, token and NFT names and numbers, the block, a short tx ID and a short
 * recipient (first 6 and last 4 characters). Never a full address, keys or message text. "Hide balances" removes the
 * amounts but keeps the NFT and token names.
 * - Verified NOID balance increases, verified token and NFT additions, NFT ownership changes to review, and
 *   finalized outgoing payments: each off by default, as on iOS.
 * - New private messages: on by default on Android (Android has always alerted for them; iOS asks first).
 * - "Show alerts while the app is open": on by default, as on iOS.
 */
final class WalletAlerts {
    private WalletAlerts() {}
    static final String PREFS = "wallet-alerts";
    static final String BALANCE = "balance", ASSETS = "assets", NFT_CHANGES = "nft_changes", SENDS = "sends", MESSAGES = "messages", FOREGROUND = "foreground";
    /** iOS 236: one switch per asset and direction. Received: NOID (BALANCE), tokens, NFTs. Sent: NOID (SENDS), tokens,
     *  NFTs (NFT_CHANGES). A new switch starts from the old combined one (ASSETS for received, SENDS for sent). */
    static final String TOKENS_IN = "tokens_in", NFTS_IN = "nfts_in", TOKENS_OUT = "tokens_out";
    static final String[] KEYS = {BALANCE, TOKENS_IN, NFTS_IN, SENDS, TOKENS_OUT, NFT_CHANGES, MESSAGES, FOREGROUND};
    /** iOS 236: no "left this wallet" alert within 30 minutes of a send or resend from this phone, or while one is pending. */
    static final long LOCAL_SEND_QUIET_MS = 30 * 60_000L;
    private static final String CHANNEL = "wallet-activity";

    private static SharedPreferences prefs(Context context) { return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static boolean on(Context context, String key) {
        SharedPreferences p = prefs(context);
        if (!p.contains(key)) {
            String from = startsFrom(key);
            if (from != null) return p.getBoolean(from, false);
        }
        boolean fallback = key.equals(MESSAGES) || key.equals(FOREGROUND);
        return p.getBoolean(key, fallback);
    }
    /** The old combined switch a new per-asset switch starts from (null for switches that always existed). */
    static String startsFrom(String key) {
        switch (key) {
            case TOKENS_IN: case NFTS_IN: return ASSETS;
            case TOKENS_OUT: case NFT_CHANGES: return SENDS;
            default: return null;
        }
    }
    /** A payment or transfer from this phone was approved, resent or is still pending. */
    static void noteLocalSend(Context context) { prefs(context).edit().putLong("last-local-send-ms", System.currentTimeMillis()).apply(); }
    static boolean quietAfterLocalSend(long lastLocalSendMs, long nowMs) { return nowMs - lastLocalSendMs < LOCAL_SEND_QUIET_MS && nowMs >= lastLocalSendMs; }
    private static boolean quiet(Context context) { return quietAfterLocalSend(prefs(context).getLong("last-local-send-ms", 0), System.currentTimeMillis()); }
    static JSONObject state(Context context) throws Exception {
        JSONObject result = new JSONObject();
        for (String key : KEYS) result.put(key, on(context, key));
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return result.put("allowed", manager != null && manager.areNotificationsEnabled());
    }
    static void set(Context context, JSONObject request) {
        SharedPreferences.Editor editor = prefs(context).edit();
        // Pin the per-asset switches to their current value first, so turning an old combined switch off later can't move them.
        for (String key : KEYS) if (!prefs(context).contains(key) && startsFrom(key) != null) editor.putBoolean(key, on(context, key));
        for (String key : KEYS) if (request.has(key)) editor.putBoolean(key, request.optBoolean(key));
        editor.apply();
    }

    private static void post(Context context, String id, String title, String body, boolean appVisible) {
        if (appVisible && !on(context, FOREGROUND)) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, I18n.t("Wallet activity"), NotificationManager.IMPORTANCE_DEFAULT));
        Intent intent = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(context, 7, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        manager.notify(Math.floorMod(id.hashCode(), 1_000_000) + 2_000_000, new Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_message).setContentTitle(I18n.t(title)).setContentText(I18n.t(body))
            .setStyle(new Notification.BigTextStyle().bigText(I18n.t(body))).setContentIntent(open).setAutoCancel(true)
            .setLocalOnly(true).build());
    }

    /** iOS 69: a tap payment the network refused, or that never reached it, is always reported (no switch hides it). */
    static void tapFailed(Context context, String micronoid, String txid) {
        String amount; try { amount = noid(new BigInteger(micronoid)) + " NOID"; } catch (Exception unknown) { amount = "A tap payment"; }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, I18n.t("Wallet activity"), NotificationManager.IMPORTANCE_DEFAULT));
        Intent intent = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(context, 7, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String body = TapFollow.FAILED_NOTE + " (" + amount + " · " + shortTx(txid) + ")";
        manager.notify(Math.floorMod(("tap-failed-" + txid).hashCode(), 1_000_000) + 2_000_000, new Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_message).setContentTitle(I18n.t("Tap payment not accepted")).setContentText(I18n.t(body))
            .setStyle(new Notification.BigTextStyle().bigText(I18n.t(body))).setContentIntent(open).setAutoCancel(true).setLocalOnly(true).build());
    }
    /** A tap payment reported as not accepted (time limit) that confirmed later: always told, so a second payment can be refunded. */
    static void tapConfirmedLate(Context context, String micronoid, String txid) {
        String amount; try { amount = noid(new BigInteger(micronoid)) + " NOID"; } catch (Exception unknown) { amount = "A tap payment"; }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, I18n.t("Wallet activity"), NotificationManager.IMPORTANCE_DEFAULT));
        Intent intent = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(context, 7, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String body = amount + " (" + shortTx(txid) + "): " + TapFollow.LATE_NOTE;
        manager.notify(Math.floorMod(("tap-late-" + txid).hashCode(), 1_000_000) + 2_000_000, new Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_message).setContentTitle(I18n.t("Tap payment confirmed late")).setContentText(I18n.t(body))
            .setStyle(new Notification.BigTextStyle().bigText(I18n.t(body))).setContentIntent(open).setAutoCancel(true).setLocalOnly(true).build());
    }
    /** iOS 69: a tap payment confirmed on the network; only with the "NOID received" alert on. */
    static void tapConfirmed(Context context, String micronoid, String txid, boolean appVisible) {
        if (!on(context, BALANCE)) return;
        String amount; try { amount = noid(new BigInteger(micronoid)) + " NOID"; } catch (Exception unknown) { amount = "A tap payment"; }
        post(context, "tap-confirmed-" + txid, "Tap payment confirmed", amount + " received by tap is confirmed on the network.", appVisible);
    }

    // ---- formatting (shared by every alert) ----
    static String shortAddress(String a) { return a == null || a.length() <= 12 ? String.valueOf(a) : a.substring(0, 6) + "…" + a.substring(a.length() - 4); }
    static String shortTx(String t) { return t == null || t.length() <= 12 ? String.valueOf(t) : t.substring(0, 6) + "…" + t.substring(t.length() - 4); }
    /** micro-NOID → "2", "0.0001", "1,250.5" (trailing zeros trimmed). */
    static String noid(BigInteger micro) {
        BigInteger[] parts = micro.abs().divideAndRemainder(BigInteger.valueOf(1_000_000));
        String whole = String.format(java.util.Locale.US, "%,d", parts[0]), fraction = String.format(java.util.Locale.ROOT, "%06d", parts[1].intValue()).replaceAll("0+$", "");
        return (micro.signum() < 0 ? "-" : "") + whole + (fraction.isEmpty() ? "" : "." + fraction);
    }
    static String noidText(String decimalNoid) { try { return noid(new BigInteger(WalletKeys.micronoid(decimalNoid))); } catch (Exception bad) { return decimalNoid; } }
    static String block(long height) { return String.format(java.util.Locale.US, "%,d", height); }
    /** A token's or NFT's name from metadata this phone already cached and checked (no network request for an alert). */
    static String cachedName(Context context, String hash) {
        if (hash == null || !hash.matches("[0-9a-f]{64}")) return null;
        try {
            java.io.File file = new java.io.File(new java.io.File(new java.io.File(context.getCacheDir(), "asset-media"), "metadata"), hash + ".json");
            if (!file.isFile() || file.length() > 256 * 1024) return null;
            JSONObject manifest = new JSONObject(new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8));
            if (!Blake3.domainHex("Parano1d/native-metadata/v1", AssetIndex.canonical(manifest)).equals(hash)) return null;
            String symbol = manifest.optString("symbol"), name = manifest.optString("name");
            String pick = "token".equals(manifest.optString("kind")) && !symbol.isEmpty() ? symbol : name;
            return pick.isEmpty() ? null : pick.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
        } catch (Exception unreadable) { return null; }
    }
    static String nftLabel(Context context, JSONObject item) {
        String serial = item.optString("serial"), name = cachedName(context, item.optString("metadata_hash"));
        if (name == null) return "NFT #" + serial;
        return name.endsWith("#" + serial) ? name : name + " #" + serial;
    }

    /** After an on-device verification: "NOID received" with the amount, new balance and block (iOS 221). */
    static void observeBalance(Context context, String owner, String balanceNoid, long height, boolean appVisible) { observeBalance(context, owner, "", balanceNoid, height, appVisible); }
    static void observeBalance(Context context, String owner, String walletName, String balanceNoid, long height, boolean appVisible) {
        if (owner == null || !WalletKeys.validAddress(owner) || height <= 0 || balanceNoid == null || balanceNoid.isEmpty()) return;
        String current;
        try { current = WalletKeys.micronoid(balanceNoid); } catch (Exception bad) { return; }
        String key = "verified-balance-" + owner;
        // iOS 237: a result from an older block than the last one seen for this wallet is ignored.
        String heightKey = "verified-balance-height-" + owner;
        if (height < prefs(context).getLong(heightKey, 0)) return;
        prefs(context).edit().putLong(heightKey, height).apply();
        String previous = prefs(context).getString(key, null);
        if (current.equals(previous)) return;
        prefs(context).edit().putString(key, current).apply();
        if (previous == null) return;
        BigInteger now = new BigInteger(current), before = new BigInteger(previous);
        String wallet = walletName == null || walletName.trim().isEmpty() ? "" : walletName.trim() + " · ";
        if (now.compareTo(before) < 0 && on(context, SENDS) && !quiet(context)) {
            // iOS 236: NOID left this wallet and no send from this phone explains it.
            String out = WatchPolicy.hideBalances(context)
                ? wallet + "NOID left this wallet (verified at block " + block(height) + "). If you didn't send it, check Activity."
                : wallet + "−" + noid(before.subtract(now)) + " NOID · new balance " + noid(now) + " NOID · verified at block " + block(height) + ". If you didn't send it, check Activity.";
            post(context, "balance-out-" + owner + "-" + height, "NOID sent", out, appVisible);
            return;
        }
        if (now.compareTo(before) <= 0 || !on(context, BALANCE)) return;
        String body = WatchPolicy.hideBalances(context)
            ? wallet + "verified on this phone at block " + block(height) + "."
            : wallet + "+" + noid(now.subtract(before)) + " NOID · new balance " + noid(now) + " NOID · verified on this phone at block " + block(height) + ".";
        post(context, "balance-" + owner + "-" + height, "NOID received", body, appVisible);
    }

    /** After the phone's verified holdings load: token increases, NFTs added, and NFTs that are no longer held. */
    static void observeAssets(Context context, String owner, JSONObject holdings, boolean appVisible) {
        if (owner == null || !WalletKeys.validAddress(owner) || holdings == null) return;
        long height = holdings.optLong("height");
        JSONArray items = holdings.optJSONArray("items");
        if (height <= 0 || items == null) return;
        stakeUnlocks(context, owner, items, height, appVisible);
        Map<String, BigInteger> tokens = new HashMap<>();
        Set<String> nfts = new HashSet<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i); if (item == null || !owner.equals(item.optString("owner"))) continue;
            if ("token".equals(item.optString("type")) && item.optString("asset_id").matches("[0-9a-f]{64}")) {
                try { tokens.merge(item.getString("asset_id"), new BigInteger(item.optString("units", "0")), BigInteger::add); } catch (Exception bad) { return; }
            } else if ("nft".equals(item.optString("type")) && item.optString("collection_id").matches("[0-9a-f]{64}") && !item.optString("serial").isEmpty()) {
                nfts.add(item.optString("collection_id") + "#" + item.optString("serial"));
            }
        }
        String key = "verified-assets-" + owner;
        String saved = prefs(context).getString(key, null);
        JSONObject snapshot = new JSONObject();
        try {
            JSONObject t = new JSONObject(); for (Map.Entry<String, BigInteger> e : tokens.entrySet()) t.put(e.getKey(), e.getValue().toString());
            snapshot.put("tokens", t).put("nfts", new JSONArray(new java.util.TreeSet<>(nfts)));
        } catch (Exception ignored) { return; }
        prefs(context).edit().putString(key, snapshot.toString()).apply();
        if (saved == null) return;
        Map<String, BigInteger> formerTokens = new HashMap<>(); Set<String> formerNfts = new HashSet<>();
        try {
            JSONObject old = new JSONObject(saved), t = old.optJSONObject("tokens");
            if (t != null) for (java.util.Iterator<String> k = t.keys(); k.hasNext(); ) { String id = k.next(); formerTokens.put(id, new BigInteger(t.getString(id))); }
            JSONArray n = old.optJSONArray("nfts"); if (n != null) for (int i = 0; i < n.length(); i++) formerNfts.add(n.getString(i));
        } catch (Exception damaged) { return; }
        boolean hide = WatchPolicy.hideBalances(context);
        java.util.Map<String, JSONObject> byKey = new java.util.HashMap<>();
        for (int i = 0; i < items.length(); i++) { JSONObject item = items.optJSONObject(i); if (item != null && "nft".equals(item.optString("type"))) byKey.put(item.optString("collection_id") + "#" + item.optString("serial"), item); }
        boolean quiet = quiet(context);
        if (on(context, TOKENS_OUT) && !quiet) {
            java.util.List<String> lost = new java.util.ArrayList<>();
            for (Map.Entry<String, BigInteger> e : formerTokens.entrySet()) {
                BigInteger less = e.getValue().subtract(tokens.getOrDefault(e.getKey(), BigInteger.ZERO));
                if (less.signum() <= 0) continue;
                String name = cachedTokenName(context, items, e.getKey());
                lost.add(hide ? name : "−" + String.format(java.util.Locale.US, "%,d", less) + " " + name);
            }
            java.util.Collections.sort(lost);
            if (!lost.isEmpty()) post(context, "token-decrease-" + owner + "-" + height, lost.size() == 1 ? "Tokens sent" : lost.size() + " tokens sent",
                String.join(", ", lost.subList(0, Math.min(3, lost.size()))) + (lost.size() > 3 ? " and more" : "") + " · verified at block " + block(height) + ". If you didn't send them, check Activity.", appVisible);
        }
        if (on(context, TOKENS_IN)) {
            int shown = 0;
            for (Map.Entry<String, BigInteger> e : tokens.entrySet()) {
                BigInteger more = e.getValue().subtract(formerTokens.getOrDefault(e.getKey(), BigInteger.ZERO));
                if (more.signum() <= 0 || shown++ >= 3) continue;
                String name = null;
                for (int i = 0; i < items.length() && name == null; i++) { JSONObject item = items.optJSONObject(i); if (item != null && e.getKey().equals(item.optString("asset_id"))) name = cachedName(context, item.optString("metadata_hash")); }
                if (name == null) name = "tokens";
                post(context, "token-increase-" + e.getKey() + "-" + height, "Tokens received",
                    (hide ? name : "+" + String.format(java.util.Locale.US, "%,d", more) + " " + name) + " · verified at block " + block(height) + ".", appVisible);
            }
        }
        if (on(context, NFTS_IN)) {
            int shown = 0;
            Set<String> added = new java.util.TreeSet<>(nfts); added.removeAll(formerNfts);
            for (String id : added) {
                if (shown++ >= 3) break;
                JSONObject item = byKey.get(id); String label = item == null ? "An NFT" : nftLabel(context, item);
                post(context, "nft-added-" + id + "-" + height, "NFT received", label + " · verified at block " + block(height) + ". Open the gallery to see it.", appVisible);
            }
            if (added.size() > 3) post(context, "nft-added-more-" + owner + "-" + height, "NFT received", (added.size() - 3) + " more NFTs · verified at block " + block(height) + ". Open the gallery to see them.", appVisible);
        }
        Set<String> gone = new java.util.TreeSet<>(formerNfts); gone.removeAll(nfts);
        if (!gone.isEmpty() && on(context, NFT_CHANGES) && !quiet) {
            int shown = 0;
            for (String id : gone) {
                if (shown++ >= 3) break;
                String serial = id.substring(id.indexOf('#') + 1), label = labels(context, owner).optString(id, "NFT #" + serial);
                post(context, "nft-changed-" + id + "-" + height, "NFT left your wallet", label + " is no longer in your verified holdings at block " + block(height) + ". If you didn't send or sell it, check Activity.", appVisible);
            }
        }
        // Remember names of what's held now, so an NFT that leaves can still be named.
        try { JSONObject names = new JSONObject(); for (String id : nfts) { JSONObject item = byKey.get(id); if (item != null) names.put(id, nftLabel(context, item)); } prefs(context).edit().putString("nft-labels-" + owner, names.toString()).apply(); } catch (Exception ignored) { }
    }
    static final String ONE_ASSET = "d39e112bd3b6fb5bc3d26e9a32676a888850d11de25c8390cd8b5a18e7de4eb8";
    /**
     * 15 Dec (website handoff): a stake unlocks by itself at its unlock block; nothing is claimed. Once the phone's
     * verified holdings reach that block, "Staked No One unlocked" fires once. A result from an older block is ignored.
     */
    static void stakeUnlocks(Context context, String owner, JSONArray items, long height, boolean appVisible) {
        try {
            String heightKey = "stake-locks-height-" + owner, key = "stake-locks-" + owner;
            if (height < prefs(context).getLong(heightKey, 0)) return;
            String saved = prefs(context).getString(key, null);
            JSONObject now = StakingInfo.lockedOutputs(items, owner, height);
            prefs(context).edit().putLong(heightKey, height).putString(key, now.toString()).apply();
            if (saved == null || !on(context, TOKENS_IN)) return;
            boolean hide = WatchPolicy.hideBalances(context);
            for (JSONObject o : StakingInfo.opened(new JSONObject(saved), height)) {
                String asset = o.getString("asset_id"), name = ONE_ASSET.equals(asset) ? "No One" : cachedTokenName(context, items, asset);
                long at = o.getLong("unlock_height");
                BigInteger units = new BigInteger(o.getString("units"));
                String what = hide ? name : (ONE_ASSET.equals(asset) ? noid(units) : String.format(java.util.Locale.US, "%,d", units)) + " " + name; // ONE has 6 decimals
                post(context, "stake-unlocked-" + asset + "-" + at, "Staked " + name + " unlocked",
                    what + " can be sent again · unlocked at block " + block(at) + ". Nothing to claim.", appVisible);
            }
        } catch (Exception ignored) { }
    }
    /** 15 Dec: "Staking reward received" for each new payout from the O1 Network Fund (not on the first look). */
    static void stakingRewards(Context context, String owner, JSONObject info, boolean appVisible) {
        try {
            String key = "staking-payouts-" + owner, saved = prefs(context).getString(key, null);
            java.util.Set<String> seen = null;
            if (saved != null) { seen = new java.util.HashSet<>(); JSONArray a = new JSONArray(saved); for (int i = 0; i < a.length(); i++) seen.add(a.getString(i)); }
            java.util.Set<String> keep = new java.util.TreeSet<>(StakingInfo.txids(info)); if (seen != null) keep.addAll(seen);
            java.util.List<String> trimmed = new java.util.ArrayList<>(keep); while (trimmed.size() > 200) trimmed.remove(0);
            prefs(context).edit().putString(key, new JSONArray(trimmed).toString()).putString("staking-info-" + owner, info.toString()).apply();
            if (!on(context, BALANCE)) return;
            boolean hide = WatchPolicy.hideBalances(context); int shown = 0;
            for (JSONObject r : StakingInfo.newPayouts(seen, info)) {
                if (shown++ >= 3) break;
                post(context, "staking-reward-" + r.getString("txid"), "Staking reward received",
                    (hide ? "From the O1 Network Fund" : "+" + noid(new BigInteger(r.getString("amount_micro"))) + " NOID from the O1 Network Fund") + " · block " + block(r.optLong("height")) + ".", appVisible);
            }
        } catch (Exception ignored) { }
    }
    /**
     * 17 Dec (iOS 115): "Your NFT sold" after a history refresh, for sales the phone's own checks confirmed
     * (HistoryInsights.classify). It follows the NFTs-sent switch. The first run only remembers the sales already there;
     * a sale more than 3 days (8,640 blocks) older than the verified tip never alerts. At most 3 at a time.
     */
    static void nftSold(Context context, String owner, JSONArray rows, long tip, boolean appVisible) {
        try {
            String key = "nft-sales-" + owner, saved = prefs(context).getString(key, null);
            java.util.Set<String> seen = new java.util.TreeSet<>();
            if (saved != null) { JSONArray a = new JSONArray(saved); for (int i = 0; i < a.length(); i++) seen.add(a.getString(i)); }
            java.util.List<JSONObject> fresh = soldToAlert(saved == null ? null : seen, rows, tip);
            for (int i = 0; i < rows.length(); i++) { JSONObject r = rows.optJSONObject(i), ins = r == null ? null : r.optJSONObject("insight"); if (ins != null && "nft_sale".equals(ins.optString("kind"))) seen.add(r.optString("txid")); }
            java.util.List<String> trimmed = new java.util.ArrayList<>(seen); while (trimmed.size() > 300) trimmed.remove(0);
            prefs(context).edit().putString(key, new JSONArray(trimmed).toString()).apply();
            if (!on(context, NFT_CHANGES)) return;
            boolean hide = WatchPolicy.hideBalances(context); int shown = 0;
            for (JSONObject r : fresh) {
                if (shown++ >= 3) break;
                JSONObject ins = r.getJSONObject("insight");
                String what = ins.has("serial") ? "#" + ins.getString("serial") : "Your NFT";
                post(context, "nft-sold-" + r.getString("txid"), "Your NFT sold",
                    hide ? what + " sold." : what + " sold for " + noid(new BigInteger(ins.getString("price_micro"))) + " NOID.", appVisible);
            }
        } catch (Exception ignored) { }
    }
    /** The sales to alert: none on the first run (seen == null); otherwise new ones no more than 3 days behind the tip. */
    static java.util.List<JSONObject> soldToAlert(java.util.Set<String> seen, JSONArray rows, long tip) {
        java.util.List<JSONObject> out = new java.util.ArrayList<>();
        if (seen == null || rows == null) return out;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i), ins = r == null ? null : r.optJSONObject("insight");
            if (ins == null || !"nft_sale".equals(ins.optString("kind")) || seen.contains(r.optString("txid"))) continue;
            long h = r.optLong("height");
            if (tip <= 0 || h <= 0 || tip - h > 3 * 2880) continue;
            if (!ins.optString("price_micro").matches("[0-9]{1,18}")) continue;
            out.add(r);
        }
        return out;
    }
    /** The last saved staking details for this wallet, or null. */
    static JSONObject savedStakingInfo(Context context, String owner) {
        try { String s = prefs(context).getString("staking-info-" + owner, null); return s == null ? null : new JSONObject(s); } catch (Exception e) { return null; }
    }
    static JSONArray rewardTxids(Context context, String owner) {
        try { return new JSONArray(prefs(context).getString("staking-payouts-" + owner, "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    private static String cachedTokenName(Context context, JSONArray items, String assetId) {
        for (int i = 0; i < items.length(); i++) { JSONObject item = items.optJSONObject(i); if (item != null && assetId.equals(item.optString("asset_id"))) { String name = cachedName(context, item.optString("metadata_hash")); if (name != null) return name; } }
        return "Token";
    }
    private static JSONObject labels(Context context, String owner) { try { return new JSONObject(prefs(context).getString("nft-labels-" + owner, "{}")); } catch (Exception e) { return new JSONObject(); } }

    /** On approval (iOS 221): "Payment sent / NFT sent / Tokens sent" with what, fee, short recipient and short tx ID. */
    /** The switch a send from this phone belongs to. */
    static String sendSwitch(String kind) { return "nft".equals(kind) ? NFT_CHANGES : "token".equals(kind) || "stake".equals(kind) ? TOKENS_OUT : SENDS; }
    static void sent(Context context, String kind, String what, String feeNoid, String to, String txid, boolean appVisible) {
        noteLocalSend(context);
        if (!on(context, sendSwitch(kind)) || txid == null) return;
        post(context, "send-" + txid, "nft".equals(kind) ? "NFT sent" : "stake".equals(kind) ? "Tokens staked" : "token".equals(kind) ? "Tokens sent" : "Payment sent",
            details(context, kind, what, feeNoid, to, txid, "confirming on the network"), appVisible);
    }
    static String details(Context context, String kind, String what, String feeNoid, String to, String txid, String stage) {
        boolean hide = WatchPolicy.hideBalances(context), amounts = !hide && what != null && !what.isEmpty();
        StringBuilder b = new StringBuilder();
        if ("noid".equals(kind)) { if (amounts) b.append(noidText(what)).append(" NOID"); }
        else if (what != null && !what.isEmpty() && (!hide || "nft".equals(kind))) b.append(what);
        if (!hide && feeNoid != null && !feeNoid.isEmpty()) b.append(b.length() > 0 ? " + " : "").append(noidText(feeNoid)).append(" NOID fee");
        if (to != null && !to.isEmpty()) b.append(b.length() > 0 ? " · " : "").append("to ").append(shortAddress(to));
        b.append(b.length() > 0 ? " · " : "").append(stage).append(" · tx ").append(shortTx(txid)).append(".");
        return b.toString();
    }

    /** A payment this phone sent was verified as included (iOS 221 details). */
    static void finalizedSend(Context context, String txid, boolean appVisible) { finalizedSend(context, "noid", null, null, null, txid, appVisible); }
    static void finalizedSend(Context context, String kind, String what, String feeNoid, String to, String txid, boolean appVisible) {
        noteLocalSend(context);
        if (!on(context, sendSwitch(kind)) || txid == null) return;
        post(context, "send-final-" + txid, "nft".equals(kind) ? "NFT transfer confirmed" : "stake".equals(kind) ? "Stake confirmed" : "token".equals(kind) ? "Token transfer confirmed" : "Payment confirmed",
            details(context, kind, what, feeNoid, to, txid, "final on the chain, verified on this phone"), appVisible);
    }
}
