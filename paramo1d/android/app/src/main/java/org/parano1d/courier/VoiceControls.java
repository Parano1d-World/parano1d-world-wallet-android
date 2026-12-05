package org.parano1d.courier;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONObject;

/**
 * Settings → Voice & car (the design notes, Android part). Secure by default: every car option
 * is off until the person turns it on, and turning one on (or turning the Start/Stop approval off) needs a fresh
 * fingerprint or screen lock. Turning things back off needs nothing.
 *
 *   mining_status       Mining status on the Android Auto screen (name, Mining / Idle / Offline, hashrate, hottest GPU)
 *   mining_stop         Stop mining from the car            } only one of these two can be on
 *   mining_start_stop   Start and stop mining from the car  }
 *   confirm_start_stop  Fingerprint or screen lock for Start and Stop in the app (on by default)
 *   chat_read           New private messages read in Android Auto (sender and text), only while connected and unlocked
 *   chat_send           Reply by voice in Android Auto, to existing contacts; both chat options are off in Parano1d mode
 *
 * Voice commands: Android has no settled route for app commands while Google moves from Assistant to Gemini, so
 * there are none yet. Pairing, the Controls card, payout, pool and miner programs are never available in the car.
 */
final class VoiceControls {
    static final String PREFS = "voice-controls";
    static final String MINING_STATUS = "mining_status", MINING_STOP = "mining_stop", MINING_START_STOP = "mining_start_stop", CONFIRM = "confirm_start_stop";
    static final String CHAT_READ = "chat_read", CHAT_SEND = "chat_send";
    private static final String[] KEYS = { MINING_STATUS, MINING_STOP, MINING_START_STOP, CONFIRM, CHAT_READ, CHAT_SEND };
    /** True while the phone is projecting to Android Auto (set by CarLinkProvider in builds with the car screen). */
    static volatile boolean carProjected;

    private VoiceControls() {}

    static boolean defaultOf(String key) { return CONFIRM.equals(key); }
    private static SharedPreferences prefs(Context context) { return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static boolean on(Context context, String key) { return prefs(context).getBoolean(key, defaultOf(key)); }
    /** The car screen is in this build only when it was made with PARANO1D_ANDROID_AUTO=1. */
    static boolean carAvailable() { return BuildConfig.CAR_SCREEN; }
    static boolean carStatus(Context context) { return carAvailable() && on(context, MINING_STATUS); }
    static boolean carCanStop(Context context) { return carAvailable() && (on(context, MINING_STOP) || on(context, MINING_START_STOP)); }
    static boolean carCanStart(Context context) { return carAvailable() && on(context, MINING_START_STOP); }
    static boolean confirmStartStop(Context context) { return on(context, CONFIRM); }
    /** Message text in Android Auto: only with the switch on, while Android Auto is connected (checked again by the caller). */
    static boolean carReadMessages(Context context) { return carAvailable() && carProjected && on(context, CHAT_READ); }
    static boolean carReplies(Context context) { return carAvailable() && on(context, CHAT_SEND); }
    static boolean turnsChatOn(JSONObject request) { return request.optBoolean(CHAT_READ, false) || request.optBoolean(CHAT_SEND, false); }

    static JSONObject current(Context context) throws Exception {
        JSONObject out = new JSONObject();
        for (String key : KEYS) out.put(key, on(context, key));
        return out;
    }
    static JSONObject state(Context context) throws Exception { return current(context).put("car_available", carAvailable()); }

    /** True when the request loosens anything: a car option going on, or the Start/Stop approval going off. */
    static boolean loosens(JSONObject current, JSONObject request) {
        for (String key : KEYS) {
            if (!request.has(key)) continue;
            boolean now = current.optBoolean(key, defaultOf(key)), next = request.optBoolean(key, now);
            if (CONFIRM.equals(key) ? now && !next : !now && next) return true;
        }
        return false;
    }
    /** The settings after the request: only known switches, and the two mining control switches stay exclusive. */
    static JSONObject apply(JSONObject current, JSONObject request) throws Exception {
        JSONObject next = new JSONObject();
        for (String key : KEYS) next.put(key, current.optBoolean(key, defaultOf(key)));
        for (String key : KEYS) if (request.has(key)) next.put(key, request.optBoolean(key, next.getBoolean(key)));
        if (request.optBoolean(MINING_START_STOP, false)) next.put(MINING_STOP, false);
        else if (request.optBoolean(MINING_STOP, false)) next.put(MINING_START_STOP, false);
        return next;
    }
    static void save(Context context, JSONObject next) {
        SharedPreferences.Editor editor = prefs(context).edit();
        for (String key : KEYS) editor.putBoolean(key, next.optBoolean(key, defaultOf(key)));
        editor.apply();
    }
}
