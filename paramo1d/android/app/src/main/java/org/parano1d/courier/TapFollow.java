package org.parano1d.courier;

import org.json.JSONObject;

/**
 * iOS 69 tap to pay follow-through on the receiving phone (the design notes).
 * Each received tap payment is waiting → sent → confirmed, or failed. It is never dropped silently: a real refusal or
 * not reaching the network marks it failed and always tells the person. Finished entries stay 3 days.
 * Owner, 6 Dec 20:31 CT: 3 hours is far too long in a shop. While the phone is online it gets 1 minute to reach the
 * network, so the shop knows while the payer is still there; offline it shows "Offline: not sent yet" and keeps
 * trying for up to 3 hours.
 */
final class TapFollow {
    private TapFollow() {}
    static final String WAITING = "waiting", SENT = "sent", CONFIRMED = "confirmed", FAILED = "failed";
    static final long ONLINE_SEND_MS = 60_000L, IN_FLIGHT_MAX_MS = 120_000L, NEVER_SENT_MS = 3 * 3600_000L, RESEND_AFTER_MS = 20 * 60_000L, KEEP_FINISHED_MS = 3 * 24 * 3600_000L;
    static final String FAILED_NOTE = "Tap payment not accepted. Ask the payer to pay again.";

    /** Old entries (before 170) carry only `submitted`: they load as waiting or sent. */
    static String status(JSONObject entry) {
        String s = entry.optString("status", "");
        if (WAITING.equals(s) || SENT.equals(s) || CONFIRMED.equals(s) || FAILED.equals(s)) return s;
        return entry.optBoolean("submitted") ? SENT : WAITING;
    }
    static boolean finished(JSONObject entry) { String s = status(entry); return CONFIRMED.equals(s) || FAILED.equals(s); }

    /** A real refusal from the network ends the payment; a timeout, offline or connection problem never does. */
    static boolean refusal(String error) {
        if (error == null) return false;
        String e = error.toLowerCase(java.util.Locale.ROOT);
        for (String transient_ : new String[]{"timeout", "timed out", "offline", "connection", "connect", "network", "unreachable", "eof", "reset", "temporar", "busy", "try again"})
            if (e.contains(transient_)) return false;
        for (String refused : new String[]{"spent", "conflict", "double", "rejected", "invalid", "refused"}) if (e.contains(refused)) return true;
        return false;
    }

    /** What to do with one entry now: "confirm", "fail", "broadcast", "resend", "remove" or "" (nothing). */
    static String next(JSONObject entry, long nowMs, boolean included, long verifiedHeight) { return next(entry, nowMs, included, verifiedHeight, false); }
    /** inFlight: a send to the network is still running. A slow send (busy peers, Parano1d mode) isn't failed at the
     *  1-minute mark, which would have the payer pay twice; it gets up to 2 minutes for its answer. */
    static String next(JSONObject entry, long nowMs, boolean included, long verifiedHeight, boolean inFlight) {
        String s = status(entry);
        if (finished(entry)) {
            // A payment failed only for time (not a refusal) may still reach the network from bytes already sent:
            // never hide that; it's reported as confirmed late so a second payment can be refunded.
            if (FAILED.equals(s) && entry.optBoolean("timed_out") && included) return "confirm_late";
            return nowMs - entry.optLong("finished_ms", nowMs) >= KEEP_FINISHED_MS ? "remove" : "";
        }
        if (included) return "confirm";
        if (WAITING.equals(s)) {
            if (nowMs - entry.optLong("received_ms", nowMs) >= NEVER_SENT_MS) return "fail";
            // online_ms: when this phone was first online while the payment was still waiting (set by the caller).
            if (entry.has("online_ms")) {
                long online = nowMs - entry.optLong("online_ms");
                if (online >= IN_FLIGHT_MAX_MS || online >= ONLINE_SEND_MS && !inFlight) return "fail";
            }
            return "broadcast";
        }
        // Sent: the payment's window closed without it being included (the network will never take it now).
        long valid = entry.optLong("valid_through_height");
        if (valid > 0 && verifiedHeight > valid + 2) return "fail";
        if (!entry.optBoolean("resent") && nowMs - entry.optLong("sent_ms", nowMs) >= RESEND_AFTER_MS) return "resend";
        return "";
    }
    static final String LATE_NOTE = "Confirmed after it was reported as not accepted. If the payer paid again, refund one payment.";
    static void mark(JSONObject entry, String status, long nowMs, String note) throws Exception {
        entry.put("status", status);
        if (SENT.equals(status)) { entry.put("submitted", true); if (!entry.has("sent_ms")) entry.put("sent_ms", nowMs); }
        if (CONFIRMED.equals(status) || FAILED.equals(status)) entry.put("finished_ms", nowMs);
        if (note != null) entry.put("note", note);
    }
}
