package org.parano1d.courier;

import org.json.JSONObject;

/**
 * iOS 75 (owner, 7 Dec: "send by typing in the amount… Face ID or PIN to confirm prior to tap"): on Tap to pay › Pay a
 * fresh approval can be given before the tap. It is held for 60 seconds, for that amount only, and only for the next
 * phone's request. It never signs by itself: after the tap both people match the code, the payer taps Send and sees the
 * normal review with the fee. Approving that review skips the second fingerprint only when the reviewed payment is
 * exactly the approved amount, to the tapped phone's address, within the 60 seconds. Anything else asks as usual.
 */
final class TapApproval {
    private TapApproval() { }
    static final long HOLD_MS = 60_000L;

    static JSONObject make(String amountMicro, long nowMs) throws Exception {
        if (!amountMicro.matches("[1-9][0-9]{0,18}")) throw new Exception("Enter an amount to approve.");
        return new JSONObject().put("amount_micronoid", amountMicro).put("at_ms", nowMs).put("expires_ms", nowMs + HOLD_MS);
    }
    static boolean live(JSONObject approval, long nowMs) {
        return approval != null && nowMs >= approval.optLong("at_ms") && nowMs < approval.optLong("expires_ms");
    }
    /** True when the held approval covers this review: same amount, to the address of the request read by tap, in time,
     *  and a plain payment (not Max, not adjusted to Max, not a gift card claim). */
    static boolean covers(JSONObject approval, JSONObject tapRequest, JSONObject review, long nowMs) {
        if (!live(approval, nowMs) || tapRequest == null || review == null) return false;
        if (review.optBoolean("send_max") || review.optBoolean("adjusted_to_max") || review.has("gift_from")) return false;
        String address = tapRequest.optString("address");
        if (address.isEmpty() || !address.equals(review.optString("to"))) return false;
        try {
            String reviewed = new java.math.BigDecimal(review.getString("amount").replace(",", "")).movePointRight(6).toBigIntegerExact().toString();
            return reviewed.equals(approval.getString("amount_micronoid"));
        } catch (Exception unreadable) { return false; }
    }
}
