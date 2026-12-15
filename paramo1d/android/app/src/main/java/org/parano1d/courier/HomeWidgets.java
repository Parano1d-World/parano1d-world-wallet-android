package org.parano1d.courier;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Home-screen widgets (iOS widgets, the design notes): the last verified NOID balance and the mining
 * computers. Written only by the app from what it has already verified or received; never an address, payout, pool,
 * key or message. Home screen only (not the lock screen), so a locked phone never shows them. Hide balances hides the
 * amount here too.
 */
final class HomeWidgets {
    private HomeWidgets() {}
    private static final String PREFS = "home-widgets";
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    // ------------------------------------------------------------------ writing (app only)

    /** From the wallet's own verified chain view. Refreshes the widgets only when something shown changes. */
    static void balance(Context context, JSONObject data) {
        try {
            if (data == null) return;
            JSONObject chain = data.optJSONObject("chain");
            boolean hasKey = data.has("seed_hex") || data.has("watch_address");
            String balance = chain == null || !hasKey ? "" : chain.optString("balance", "");
            long height = chain == null ? 0 : chain.optLong("balance_height", chain.optLong("height", 0));
            long checked = chain == null ? 0 : chain.optLong("checked_at_ms", 0);
            boolean watch = !data.has("seed_hex") && data.has("watch_address");
            String key = balance + "|" + height + "|" + (checked / 60000) + "|" + watch;
            if (key.equals(prefs(context).getString("balance_key", ""))) return;
            prefs(context).edit().putString("balance", balance).putLong("height", height).putLong("checked", checked).putBoolean("watch", watch).putString("balance_key", key).apply();
            refreshBalance(context);
        } catch (Exception ignored) { }
    }

    /** One computer's line from its signed status (or offline / phone control off). */
    static void rig(Context context, JSONObject rig, JSONObject status, String problem) {
        if (rig == null) return;
        try {
            String id = rig.optString("id"), line;
            if (problem != null) line = problem;
            else if (status == null) return;
            else if (status.optJSONObject("safetyEvent") != null && !status.optBoolean("running")) line = "Safety stop";
            else if (!status.optBoolean("running")) line = "Idle";
            else {
                StringBuilder text = new StringBuilder("Mining");
                String rate = hashrate(status.optJSONObject("telemetry")); if (rate != null) text.append(" · ").append(rate);
                Integer hot = hottest(status); if (hot != null) text.append(" · ").append(hot).append(" °C");
                line = text.toString();
            }
            JSONObject lines = new JSONObject(prefs(context).getString("rigs", "{}"));
            if (line.equals(lines.optString(id))) return;
            lines.put(id, line);
            prefs(context).edit().putString("rigs", lines.toString()).apply();
            refreshMining(context);
        } catch (Exception ignored) { }
    }
    static void forgetRigs(Context context) { prefs(context).edit().remove("rigs").apply(); refreshMining(context); }
    /** Wallet key erased: nothing of it stays on the home screen. */
    static void clear(Context context) { prefs(context).edit().clear().apply(); refreshAll(context); }
    static void refreshAll(Context context) { refreshBalance(context); refreshMining(context); }

    static String hashrate(JSONObject telemetry) {
        if (telemetry == null) return null;
        String text = telemetry.optString("hashrateText", "").trim();
        if (text.matches("[0-9.,]+ ?[kKMGTP]H/s")) return text;
        double hs = telemetry.optDouble("hashrateHs", Double.NaN);
        if (Double.isNaN(hs) || Double.isInfinite(hs) || hs < 0) return null;
        String[] units = { "H/s", "kH/s", "MH/s", "GH/s", "TH/s", "PH/s" }; int i = 0;
        while (hs >= 1000 && i < units.length - 1) { hs /= 1000; i++; }
        return i == 0 ? Math.round(hs) + " " + units[i] : String.format(java.util.Locale.US, "%.2f %s", hs, units[i]);
    }
    static Integer hottest(JSONObject status) {
        JSONObject stats = status.optJSONObject("stats"); JSONArray gpus = stats == null ? null : stats.optJSONArray("gpus");
        if (gpus == null) return null; Integer max = null;
        for (int i = 0; i < gpus.length() && i < 16; i++) { JSONObject g = gpus.optJSONObject(i); if (g == null) continue; double t = g.optDouble("tempC", Double.NaN); if (!Double.isNaN(t) && !Double.isInfinite(t) && (max == null || t > max)) max = (int) Math.round(t); }
        return max;
    }

    // ------------------------------------------------------------------ drawing

    private static int[] palette(Context context) {
        SharedPreferences ui = context.getSharedPreferences("interface", Context.MODE_PRIVATE);
        boolean orange = ui.getBoolean("orange", false), terminal = "terminal".equals(ui.getString("theme", "system"));
        int bg = terminal ? (orange ? R.drawable.widget_bg_terminal_orange : R.drawable.widget_bg_terminal) : R.drawable.widget_bg;
        int ink = terminal ? TerminalLook.ink(orange) : 0xFFF4F7F5, muted = terminal ? TerminalLook.muted(orange) : 0xFFA1B6AC;
        int accent = terminal ? TerminalLook.accent(orange) : orange ? 0xFFFF9B36 : 0xFF30E374;
        return new int[] { bg, ink, muted, accent };
    }
    private static PendingIntent open(Context context, boolean mining) {
        Intent intent = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (mining) intent.putExtra("open_mining", true);
        return PendingIntent.getActivity(context, mining ? 9102 : 9101, intent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static String ago(long ms) {
        if (ms <= 0) return null;
        long minutes = Math.max(0, (System.currentTimeMillis() - ms) / 60000);
        if (minutes < 1) return "just now"; if (minutes < 60) return minutes + " min ago";
        long hours = minutes / 60; if (hours < 48) return hours + " h ago"; return (hours / 24) + " days ago";
    }

    static void refreshBalance(Context context) {
        I18n.init(context);
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, Balance.class));
        if (ids.length == 0) return;
        SharedPreferences p = prefs(context); int[] c = palette(context);
        String balance = p.getString("balance", ""); long height = p.getLong("height", 0), checked = p.getLong("checked", 0);
        boolean hidden = WatchPolicy.hideBalances(context);
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_balance);
        views.setInt(R.id.widget_root, "setBackgroundResource", c[0]);
        views.setTextViewText(R.id.widget_label, I18n.t(p.getBoolean("watch", false) ? "WATCH-ONLY NOID" : "VERIFIED NOID"));
        views.setTextColor(R.id.widget_label, c[2]);
        views.setTextViewText(R.id.widget_amount, I18n.t(balance.isEmpty() ? "—" : hidden ? "••••••" : balance));
        views.setTextColor(R.id.widget_amount, c[1]);
        String when = ago(checked);
        String line = balance.isEmpty() ? "Open Parano1d to verify" : height > 0 ? (when == null ? "Saved · block " + String.format(java.util.Locale.US, "%,d", height) : "Verified " + when + " · block " + String.format(java.util.Locale.US, "%,d", height)) : "Saved";
        views.setTextViewText(R.id.widget_line, I18n.t(line));
        views.setTextColor(R.id.widget_line, c[3]);
        views.setOnClickPendingIntent(R.id.widget_root, open(context, false));
        manager.updateAppWidget(ids, views);
    }

    static void refreshMining(Context context) {
        I18n.init(context);
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, MiningComputers.class));
        if (ids.length == 0) return;
        int[] c = palette(context);
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_mining);
        views.setInt(R.id.widget_root, "setBackgroundResource", c[0]);
        views.setTextColor(R.id.widget_label, c[2]);
        int[] names = { R.id.rig_name_1, R.id.rig_name_2, R.id.rig_name_3 }, states = { R.id.rig_state_1, R.id.rig_state_2, R.id.rig_state_3 };
        JSONArray rigs = Mining.list(context); JSONObject lines;
        try { lines = new JSONObject(prefs(context).getString("rigs", "{}")); } catch (Exception broken) { lines = new JSONObject(); }
        for (int i = 0; i < 3; i++) {
            JSONObject rig = rigs.optJSONObject(i);
            if (rig == null) { views.setViewVisibility(names[i], android.view.View.GONE); views.setViewVisibility(states[i], android.view.View.GONE); continue; }
            String line = lines.optString(rig.optString("id"), "Open Parano1d to check");
            views.setViewVisibility(names[i], android.view.View.VISIBLE); views.setViewVisibility(states[i], android.view.View.VISIBLE);
            views.setTextViewText(names[i], rig.optString("label", I18n.t("Mining computer"))); views.setTextColor(names[i], c[1]);
            views.setTextViewText(states[i], I18n.t(line)); views.setTextColor(states[i], line.startsWith("Mining") ? c[3] : c[2]);
        }
        views.setTextViewText(R.id.widget_line, I18n.t(rigs.length() == 0 ? "No computers paired" : rigs.length() > 3 ? "+" + (rigs.length() - 3) + " more in Parano1d" : ""));
        views.setTextColor(R.id.widget_line, c[2]);
        views.setOnClickPendingIntent(R.id.widget_root, open(context, true));
        manager.updateAppWidget(ids, views);
    }

    public static final class Balance extends AppWidgetProvider {
        @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) { refreshBalance(context); }
    }
    public static final class MiningComputers extends AppWidgetProvider {
        @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) { refreshMining(context); }
    }
}
