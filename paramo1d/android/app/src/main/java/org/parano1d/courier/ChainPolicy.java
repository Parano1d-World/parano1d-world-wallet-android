package org.parano1d.courier;

/**
 * Wallet safety gate (owner, 30 Nov 2026; iOS 221): no rule may stop chain checks indefinitely, and no network wait
 * may go without a deadline.
 */
final class ChainPolicy {
    private ChainPolicy() { }
    /** Routine chain checks run even while a payment screen is open once the last verified check is over 2 minutes
     *  old, or when the clock looks wrong (in the future, or never checked). */
    static final long OLD_BLOCK_MS = 120_000L;
    static boolean verifiedBlockOld(long checkedAtMs, long nowMs) { return checkedAtMs <= 0 || nowMs < checkedAtMs || nowMs - checkedAtMs > OLD_BLOCK_MS; }
    /** How long a chain step may run before it is stopped and the node worker replaced. iOS uses 45 s (send) to 15 min
     *  (full sync); Android allows a little more for the send and plan steps on slower phones. */
    static long deadlineMs(String op) {
        switch (op == null ? "" : op) {
            case "sync": case "asset_sync": case "mesh_install": case "mesh_export": return 15 * 60_000L;
            case "payment_send": case "asset_send_approve": case "asset_send_retry": case "broadcast_send":
            case "payment_preview": case "asset_send_prepare": case "broadcast_preview": return 2 * 60_000L;
            default: return 3 * 60_000L;
        }
    }
    /** iOS 229 receipt checks: every 30 s while a payment is under 25 minutes old, then 1, 3, 10 and 30 minutes. */
    static final long RECENT_RECEIPT_MS = 25 * 60_000L;
    private static final long[] LATE_WAITS = { 60_000L, 3 * 60_000L, 10 * 60_000L, 30 * 60_000L };
    static long receiptCheckWaitMs(long ageMs, int lateChecks) {
        if (ageMs < RECENT_RECEIPT_MS) return 30_000L;
        return LATE_WAITS[Math.max(0, Math.min(lateChecks, LATE_WAITS.length - 1))];
    }
    /** iOS 234: an approved payment with no receipt is sent again with its identical signed bytes: after 60 s if it never
     *  reached the network, every 5 minutes if it did, until a receipt is found or its window has closed. Never new bytes. */
    /** iOS 55/251: an approved payment that never reached the network is sent again after 45 s (sent ones every 5 min). */
    static final long RESEND_UNSENT_MS = 45_000L, RESEND_SENT_MS = 5 * 60_000L;
    /** iOS 55/251: a payment is valid only inside the chain's current 144-block period (about 72 minutes at 30 s blocks).
     *  Before a payment is signed from a saved (offline) chain check, the time left is estimated from the age of the last
     *  verified block; with under 10 minutes left nothing is signed. The period is a consensus rule; the app can't extend it. */
    static final long BLOCK_MS = 30_000L, OFFLINE_SIGN_MIN_LEFT_MS = 10 * 60_000L;
    /** Milliseconds left before validThroughHeight passes, estimated from the verified block's time (seconds or ms). */
    static long paymentTimeLeftMs(long verifiedHeight, long blockTime, long validThroughHeight, long nowMs) {
        if (validThroughHeight <= 0 || verifiedHeight <= 0) return Long.MAX_VALUE; // unknown: the node decides
        if (blockTime <= 0) return Long.MAX_VALUE; // no verified time: like iOS, not refused on an estimate
        long blockMs = blockTime > 1_000_000_000_000L ? blockTime : blockTime * 1000L;
        long age = Math.max(0, nowMs - blockMs);
        long left = (validThroughHeight - verifiedHeight) * BLOCK_MS - age;
        return Math.max(0, left);
    }
    /** iOS 61: phones with at most 3.5 GB of memory skip background refreshes (and trim artwork) only while the
     *  first chain check runs (no verified block yet). Never stops or delays the chain check itself. */
    static final long LOW_MEMORY_BYTES = 3_500_000_000L;
    static boolean lowMemoryFirstSync(long totalMemoryBytes, long verifiedHeight) { return totalMemoryBytes > 0 && totalMemoryBytes <= LOW_MEMORY_BYTES && verifiedHeight <= 0; }
    static boolean offlineSignAllowed(long timeLeftMs) { return timeLeftMs >= OFFLINE_SIGN_MIN_LEFT_MS; }
    /** "about 40 minutes" for the saved-payment message. */
    static String timeLeftText(long ms) {
        long minutes = Math.max(1, ms / 60_000L);
        return minutes == 1 ? "about 1 minute" : "about " + minutes + " minutes";
    }
    static boolean resendDue(boolean submitted, long lastDeliveryMs, long nowMs, boolean reconnected, long verifiedHeight, long validThroughHeight) {
        if (validThroughHeight > 0 && verifiedHeight > validThroughHeight) return false; // the window closed: it can't be accepted any more
        if (reconnected && !submitted) return true;
        long since = nowMs - lastDeliveryMs;
        return since < 0 || since >= (submitted ? RESEND_SENT_MS : RESEND_UNSENT_MS);
    }
    /** iOS 233: a receipt check is due as soon as a newer verified block arrives (at most every 20 s per payment), and
     *  otherwise on the usual timer. */
    static final long NEW_BLOCK_RECHECK_MS = 20_000L;
    static boolean receiptDue(long lastMs, long waitMs, long nowMs, boolean newBlock) {
        long since = nowMs - lastMs;
        return since < 0 || since >= waitMs || newBlock && since >= NEW_BLOCK_RECHECK_MS;
    }
    /** iOS 235: background receipt work pauses while a payment is being written or reviewed, for 5 minutes at most. */
    static final long PAYMENT_PAUSE_MAX_MS = 5 * 60_000L;
    static boolean paymentPause(boolean paymentScreenOpen, long openedMs, long nowMs) {
        return paymentScreenOpen && nowMs >= openedMs && nowMs - openedMs < PAYMENT_PAUSE_MAX_MS;
    }
    /** iOS 230 large-payment pause (off by default): amount plus fee at or above the threshold pauses 10 s after the
     *  approval, with Cancel, before anything is signed. A zero, empty or invalid threshold never pauses. */
    static final int LARGE_PAYMENT_PAUSE_SECONDS = 10;
    static final String LARGE_PAYMENT_DEFAULT = "1000";
    static boolean validNoidAmount(String text) { return text != null && text.matches("\\d{1,12}(\\.\\d{1,6})?") && new java.math.BigDecimal(text).signum() > 0; }
    static boolean largePaymentApplies(boolean enabled, String thresholdNoid, String totalNoid) {
        if (!enabled || !validNoidAmount(thresholdNoid) || totalNoid == null) return false;
        try { return new java.math.BigDecimal(totalNoid.trim()).compareTo(new java.math.BigDecimal(thresholdNoid)) >= 0; } catch (NumberFormatException bad) { return false; }
    }
    /** iOS 230: the source cross-check runs at most every 10 minutes; after a mismatch, again after 2 minutes. */
    static boolean crossCheckDue(long lastMs, boolean lastAgreed, long nowMs) {
        long since = nowMs - lastMs;
        return lastMs <= 0 || since < 0 || since > 600_000L || !lastAgreed && since > 120_000L;
    }
    /** A payment's window is settled from its coins only once the chain is this many blocks past its last eligible block. */
    static final long SETTLE_DEPTH = 6;
    /** iOS 228: if any other payment of this wallet reserved one of the same coins, its outcome is never guessed. */
    static boolean sharesCoins(org.json.JSONObject payment, org.json.JSONArray all) {
        java.util.Set<String> mine = new java.util.HashSet<>();
        org.json.JSONArray inputs = payment.optJSONObject("reservation") == null ? null : payment.optJSONObject("reservation").optJSONArray("inputs");
        if (inputs == null) return false;
        for (int i = 0; i < inputs.length(); i++) { org.json.JSONObject x = inputs.optJSONObject(i); if (x != null) mine.add(x.optLong("slot_index") + ":" + x.optLong("creation_id")); }
        for (int i = 0; i < all.length(); i++) {
            org.json.JSONObject other = all.optJSONObject(i);
            if (other == null || other.optString("txid").equals(payment.optString("txid")) || other.optJSONObject("reservation") == null) continue;
            org.json.JSONArray theirs = other.optJSONObject("reservation").optJSONArray("inputs");
            if (theirs != null) for (int j = 0; j < theirs.length(); j++) { org.json.JSONObject x = theirs.optJSONObject(j); if (x != null && mine.contains(x.optLong("slot_index") + ":" + x.optLong("creation_id"))) return true; }
        }
        return false;
    }
}
