package org.parano1d.courier;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Speed and health (iOS 230 PaymentTimingView, iOS 236 failure reasons): the last 40 wallet steps on this phone, with
 * the typical (median) time and failure count per step. Kept only on this phone; nothing is sent anywhere. A failure
 * reason has long hex runs (payment and block identities) and wallet addresses replaced by "…".
 */
final class SpeedHealth {
    private SpeedHealth() { }
    static final int KEEP = 40;
    private static final String PREFS = "speed-health", KEY = "entries";

    /** Short, safe reason text for a failed step. */
    static String reason(String message) {
        String text = message == null || message.trim().isEmpty() ? "No reason given" : message.trim();
        text = text.replaceAll("[0-9a-fA-F]{16,}", "…").replaceAll("o1[02-9ac-hj-np-z]{20,}", "…");
        return text.length() > 140 ? text.substring(0, 140) : text;
    }
    static String name(String op) {
        switch (op == null ? "" : op) {
            case "sync": return "Chain check";
            case "payment_preview": return "Review";
            case "payment_send": return "Approve and sign";
            case "broadcast_send": return "Send";
            case "receipt_verify": return "Receipt check";
            case "transaction_status": return "Confirmation check";
            case "payment_outcome": return "Coin check (closed payment)";
            case "assets": return "Tokens and NFTs read";
            case "asset_sync": return "Tokens and NFTs update";
            case "asset_send_prepare": return "NFT / token review";
            case "asset_send_approve": case "asset_send_retry": return "NFT / token send";
            default: return op;
        }
    }
    /** Appends one entry, keeping the newest KEEP. */
    static JSONArray append(JSONArray list, String op, long workMs, boolean ok, String detail, long atMs) throws Exception {
        JSONArray next = new JSONArray();
        int from = Math.max(0, list.length() + 1 - KEEP);
        for (int i = from; i < list.length(); i++) next.put(list.get(i));
        JSONObject entry = new JSONObject().put("op", op).put("work_ms", Math.max(0, workMs)).put("ok", ok).put("at_ms", atMs);
        if (detail != null && !detail.isEmpty()) entry.put("detail", ok ? detail : reason(detail));
        return next.put(entry);
    }
    /** Typical (median of successful runs) time and failure count per step, slowest first. */
    static JSONArray summary(JSONArray entries) throws Exception {
        Map<String, List<Long>> times = new HashMap<>(); Map<String, Integer> failed = new HashMap<>(); List<String> order = new ArrayList<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject e = entries.optJSONObject(i); if (e == null) continue;
            String op = e.optString("op"); if (!times.containsKey(op)) { times.put(op, new ArrayList<>()); failed.put(op, 0); order.add(op); }
            if (e.optBoolean("ok")) times.get(op).add(e.optLong("work_ms")); else failed.put(op, failed.get(op) + 1);
        }
        List<JSONObject> rows = new ArrayList<>();
        for (String op : order) {
            List<Long> t = times.get(op); java.util.Collections.sort(t);
            long median = t.isEmpty() ? 0 : t.get(t.size() / 2);
            rows.add(new JSONObject().put("op", op).put("name", name(op)).put("median_ms", median).put("failed", failed.get(op)));
        }
        rows.sort((a, b) -> Long.compare(b.optLong("median_ms"), a.optLong("median_ms")));
        JSONArray out = new JSONArray(); for (JSONObject r : rows) out.put(r); return out;
    }

    static synchronized void record(Context context, String op, long workMs, boolean ok, String detail) {
        try {
            JSONArray list = all(context);
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, append(list, op, workMs, ok, detail, System.currentTimeMillis()).toString()).apply();
        } catch (Exception ignored) { }
    }
    static synchronized JSONArray all(Context context) {
        try { return new JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]")); } catch (Exception damaged) { return new JSONArray(); }
    }
    static JSONObject view(Context context) throws Exception {
        JSONArray list = all(context), shown = new JSONArray();
        for (int i = list.length() - 1; i >= 0; i--) { JSONObject e = list.optJSONObject(i); if (e != null) shown.put(new JSONObject(e.toString()).put("name", name(e.optString("op")))); }
        return new JSONObject().put("summary", summary(list)).put("entries", shown);
    }
}
