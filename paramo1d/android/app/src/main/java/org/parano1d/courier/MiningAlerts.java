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
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Mining alerts, ported from iOS MiningAlerts.swift: local alerts about the person's own paired mining computers
 * (offline and back online, a safety stop or cooldown, a GPU running hot, mining stopping by itself, and high
 * rejected shares). Every alert is off until the person turns it on. They come only from the signed status the
 * rig sends this phone; nothing is sent to a notification service, and an alert never shows an address, payout,
 * pool, hashrate or amount. State is recorded even when an alert is off, so turning it on later doesn't fire on
 * old events.
 */
final class MiningAlerts {
    private MiningAlerts() {}
    static final String PREFS = "mining-alerts", STATE = "mining-alert-state";
    static final String OFFLINE = "offline", SAFETY = "safety", HOT = "hot", STOPPED = "stopped", REJECTS = "rejects", MARGIN = "margin";
    private static final String[] KEYS = { OFFLINE, SAFETY, HOT, STOPPED, REJECTS };
    static final String CHANNEL = "mining-alerts";
    /** While the app is open, each computer is checked about once a minute. */
    static final long FOREGROUND_MS = 60_000L;

    private static SharedPreferences prefs(Context context) { return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    private static SharedPreferences states(Context context) { return context.getSharedPreferences(STATE, Context.MODE_PRIVATE); }
    static boolean on(Context context, String key) { return prefs(context).getBoolean(key, false); }
    static boolean anyOn(Context context) { for (String key : KEYS) if (on(context, key)) return true; return false; }
    static int margin(Context context) { int value = prefs(context).getInt(MARGIN, 5); return value >= 1 && value <= 20 ? value : 5; }

    static boolean notificationsAllowed(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return manager != null && manager.areNotificationsEnabled();
    }
    static JSONObject state(Context context) throws Exception {
        JSONObject result = new JSONObject();
        for (String key : KEYS) result.put(key, on(context, key));
        // The rig keys only need the phone unlocked (no per-use authentication), so background checks can sign.
        return result.put(MARGIN, margin(context)).put("any", anyOn(context)).put("allowed", notificationsAllowed(context)).put("background", true);
    }
    /** Saves the switches the request carries. Turning one on with notifications blocked is refused by the caller. */
    static void set(Context context, JSONObject request) {
        SharedPreferences.Editor editor = prefs(context).edit();
        for (String key : KEYS) if (request.has(key)) editor.putBoolean(key, request.optBoolean(key));
        if (request.has(MARGIN)) editor.putInt(MARGIN, Math.max(1, Math.min(20, request.optInt(MARGIN, 5))));
        editor.apply();
    }
    static boolean turnsSomethingOn(JSONObject request) { for (String key : KEYS) if (request.optBoolean(key, false)) return true; return false; }

    // ---- per-computer state ----
    private static JSONObject load(Context context, String id) {
        try { String text = states(context).getString(id, null); if (text != null) return new JSONObject(text); } catch (Exception ignored) { }
        return new JSONObject();
    }
    private static void save(Context context, String id, JSONObject state) { states(context).edit().putString(id, state.toString()).apply(); }
    static void forget(Context context, String id) { states(context).edit().remove(id).apply(); }
    /** The phone itself asked this computer to stop, so the next "stopped" is expected. */
    static synchronized void noteStopRequested(Context context, String id) {
        JSONObject state = load(context, id);
        try { state.put("stopRequestedAt", System.currentTimeMillis()); } catch (Exception ignored) { }
        save(context, id, state);
    }
    /** True when this computer hasn't been checked in the last minute (foreground checks). */
    static synchronized boolean due(Context context, String id) {
        return System.currentTimeMillis() - load(context, id).optLong("checkedAt", 0) >= FOREGROUND_MS - 2_000;
    }

    private static String name(JSONObject rig) {
        String label = rig.optString("label", "Mining computer").trim();
        if (label.isEmpty()) label = "Mining computer";
        return label.length() > 40 ? label.substring(0, 40) : label;
    }
    private static Double number(Object value) {
        if (!(value instanceof Number)) return null;
        double d = ((Number) value).doubleValue();
        return Double.isFinite(d) ? d : null;
    }

    /** A status answer arrived from this computer (the rig's signed `status` reply). */
    static synchronized void observe(Context context, JSONObject rig, JSONObject status) {
        if (rig == null || status == null) return;
        String id = rig.optString("id"), name = name(rig);
        JSONObject state = load(context, id);
        try {
            long now = System.currentTimeMillis();
            state.put("checkedAt", now);
            if (state.optBoolean("offlineNotified") && on(context, OFFLINE))
                post(context, "mining-online-" + id + "-" + now, name + " is back online", "The computer is answering again.");
            state.put("failures", 0).put("offlineNotified", false);

            boolean running = status.optBoolean("running", false);
            Boolean wasRunning = state.has("running") ? state.optBoolean("running") : null;

            JSONObject event = status.optJSONObject("safetyEvent");
            String reason = event == null ? null : clip(event.optString("reason", null), 120);
            String at = event == null ? null : clip(event.optString("at", null), 40);
            String seenAt = state.has("safetyAt") ? state.optString("safetyAt") : null;
            boolean newSafety = false;
            if (reason != null && at != null && !at.equals(seenAt)) {
                newSafety = true;
                if ((seenAt != null || Boolean.TRUE.equals(wasRunning)) && on(context, SAFETY))
                    post(context, "mining-safety-" + id + "-" + at, "Safety stop on " + name, reason);
                state.put("safetyAt", at);
            }

            JSONObject tuning = status.optJSONObject("tuning");
            int limit = tuning != null && tuning.opt("gpuMaxC") instanceof Number ? tuning.optInt("gpuMaxC", 85) : 85;
            double threshold = limit - margin(context);
            Set<Integer> wasHot = new HashSet<>(), nowHot = new HashSet<>();
            JSONArray hot = state.optJSONArray("hot");
            if (hot != null) for (int i = 0; i < hot.length(); i++) wasHot.add(hot.optInt(i));
            JSONObject stats = status.optJSONObject("stats");
            JSONArray gpus = stats == null ? null : stats.optJSONArray("gpus");
            if (gpus != null) for (int i = 0; i < Math.min(gpus.length(), 16); i++) {
                JSONObject gpu = gpus.optJSONObject(i); if (gpu == null || !(gpu.opt("index") instanceof Number)) continue;
                Double temp = number(gpu.opt("tempC")); if (temp == null) continue;
                int index = gpu.optInt("index");
                if (temp >= threshold) nowHot.add(index);
                else if (wasHot.contains(index) && temp >= threshold - 3) nowHot.add(index); // until it cools 3 °C below
            }
            if (running && on(context, HOT) && gpus != null) for (int index : nowHot) {
                if (wasHot.contains(index)) continue;
                long temp = limit;
                for (int i = 0; i < gpus.length(); i++) { JSONObject gpu = gpus.optJSONObject(i); if (gpu != null && gpu.optInt("index", -1) == index && number(gpu.opt("tempC")) != null) temp = Math.round(number(gpu.opt("tempC"))); }
                post(context, "mining-hot-" + id + "-" + index + "-" + now, "GPU running hot on " + name,
                    "GPU " + index + " is at " + temp + " °C. The safety stop is set to " + limit + " °C.");
            }
            state.put("hot", new JSONArray(nowHot));

            if (Boolean.TRUE.equals(wasRunning) && !running) {
                long asked = state.optLong("stopRequestedAt", 0);
                boolean expected = asked > 0 && now - asked < 15 * 60_000L;
                // A new safety stop in this same answer already explains it (that alert fired, or was recorded).
                if (!expected && !newSafety && on(context, STOPPED))
                    post(context, "mining-stopped-" + id + "-" + now, "Mining stopped on " + name, "The computer reports it's no longer mining. Open Mining to check it.");
                state.remove("stopRequestedAt");
            }
            state.put("running", running);

            JSONObject telemetry = status.optJSONObject("telemetry");
            if (telemetry != null) {
                Double accepted = number(telemetry.opt("accepted")), rejected = number(telemetry.opt("rejected"));
                Double pct = number(telemetry.opt("rejectPct"));
                if (pct == null && accepted != null && rejected != null && accepted + rejected > 0) pct = rejected * 100 / (accepted + rejected);
                double shares = (accepted == null ? 0 : accepted) + (rejected == null ? 0 : rejected);
                if (pct != null && running && shares >= 20) {
                    if (pct >= 5 && !state.optBoolean("rejectsNotified")) {
                        if (on(context, REJECTS)) post(context, "mining-rejects-" + id + "-" + now, "High rejected shares on " + name,
                            String.format(Locale.US, "%.1f", pct) + "% of shares were rejected. Open Mining for common causes.");
                        state.put("rejectsNotified", true);
                    } else if (pct < 3) state.put("rejectsNotified", false);
                }
            }
        } catch (Exception ignored) { }
        save(context, id, state);
        HomeWidgets.rig(context, rig, status, null);
    }

    /** This computer didn't answer (rig, companion or tunnel offline). Two misses in a row count as offline. */
    static synchronized void observeOffline(Context context, JSONObject rig) {
        if (rig == null) return;
        String id = rig.optString("id");
        JSONObject state = load(context, id);
        try {
            long now = System.currentTimeMillis();
            int failures = state.optInt("failures") + 1;
            state.put("failures", failures).put("checkedAt", now);
            if (failures >= 2 && !state.optBoolean("offlineNotified")) {
                if (on(context, OFFLINE)) post(context, "mining-offline-" + id + "-" + now, name(rig) + " is offline",
                    "The computer, its mining app or its connection isn't answering. Mining, if running, carries on by itself.");
                state.put("offlineNotified", true);
            }
            if (failures >= 2) HomeWidgets.rig(context, rig, null, "Offline");
        } catch (Exception ignored) { }
        save(context, id, state);
    }

    private static String clip(String text, int max) {
        if (text == null || text.isEmpty() || text.equals("null")) return null;
        return text.length() > max ? text.substring(0, max) : text;
    }

    private static void post(Context context, String id, String title, String body) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, I18n.t("Mining alerts"), NotificationManager.IMPORTANCE_DEFAULT));
        Intent intent = new Intent(context, MainActivity.class).putExtra("open_mining", true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(context, 8, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        manager.notify(Math.floorMod(id.hashCode(), 1_000_000) + 3_000_000, new Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_message).setContentTitle(I18n.t(title)).setContentText(I18n.t(body))
            .setStyle(new Notification.BigTextStyle().bigText(I18n.t(body))).setContentIntent(open).setAutoCancel(true)
            .setLocalOnly(true).build());
    }

    /** Start or Stop sent from the car: always noted on the phone (not an alert, so no alert switch is needed). */
    static void postControl(Context context, String id, String title) { post(context, id + ":control", title, "Sent from this phone through Android Auto."); }

    // ---- background checks ----
    private static final String BLOCKED = "background_blocked";
    /** Offline mode or App VPN on: no background checks (they would go outside the tunnel, or online at all). */
    static void setBackgroundBlocked(Context context, boolean blocked) { prefs(context).edit().putBoolean(BLOCKED, blocked).apply(); }
    static boolean backgroundBlocked(Context context) { return prefs(context).getBoolean(BLOCKED, false); }
    /** Schedules the periodic check only when an alert is on, a computer is paired and nothing blocks it; cancels it otherwise. */
    static void reschedule(Context context) {
        MiningAlertJob.schedule(context, anyOn(context) && Mining.list(context).length() > 0 && !backgroundBlocked(context));
    }
}
