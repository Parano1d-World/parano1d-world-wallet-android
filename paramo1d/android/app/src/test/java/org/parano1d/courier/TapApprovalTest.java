package org.parano1d.courier;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

/** iOS 75 "Approve and tap": the held approval covers only the same amount, to the tapped phone, within 60 seconds. */
public class TapApprovalTest {
    private static final String TO = "o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759";
    private static final long NOW = 1_800_000_000_000L;
    private static JSONObject review(String to, String amount) throws Exception { return new JSONObject().put("to", to).put("amount", amount).put("fee", "0.0002").put("total", amount); }

    @Test public void coversOnlyTheApprovedAmountToTheTappedPhoneInTime() throws Exception {
        JSONObject approval = TapApproval.make("2500000", NOW), request = new JSONObject().put("address", TO);
        assertTrue(TapApproval.covers(approval, request, review(TO, "2.5"), NOW + 10_000));
        assertTrue(TapApproval.covers(approval, request, review(TO, "2.500000"), NOW + 59_999));
        assertFalse("after 60 seconds", TapApproval.covers(approval, request, review(TO, "2.5"), NOW + 60_000));
        assertFalse("another amount", TapApproval.covers(approval, request, review(TO, "2.6"), NOW + 1_000));
        assertFalse("another address", TapApproval.covers(approval, request, review("o1" + "q".repeat(58), "2.5"), NOW + 1_000));
        assertFalse("no tapped request", TapApproval.covers(approval, null, review(TO, "2.5"), NOW + 1_000));
        assertFalse("no approval", TapApproval.covers(null, request, review(TO, "2.5"), NOW + 1_000));
        assertFalse("Max", TapApproval.covers(approval, request, review(TO, "2.5").put("send_max", true), NOW + 1_000));
        assertFalse("adjusted to Max", TapApproval.covers(approval, request, review(TO, "2.5").put("adjusted_to_max", true), NOW + 1_000));
        assertFalse("gift card claim", TapApproval.covers(approval, request, review(TO, "2.5").put("gift_from", TO), NOW + 1_000));
    }
    @Test public void approvalNeedsAnAmountAboveZero() {
        for (String bad : new String[]{"0", "", "-5", "1.5", "abc"}) {
            try { TapApproval.make(bad, NOW); fail(bad); } catch (Exception expected) { }
        }
    }
    /** iOS 75: a locked fingerprint sensor gets a plain message that offers the app code. */
    @Test public void fingerprintLockoutMessageOffersTheAppCode() {
        assertEquals("Fingerprint is locked after too many tries. Unlock your phone with its PIN once, or use your app code.", AppLock.FINGERPRINT_LOCKED);
    }
}
