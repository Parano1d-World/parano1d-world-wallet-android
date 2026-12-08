package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import org.json.JSONObject;
import org.junit.Test;

/** iOS 69 testTapPaymentFollowThroughStatesAndRefusals, on Android. */
public class TapFollowTest {
    private static final long NOW = 1_796_000_000_000L;
    @Test public void oldEntriesLoadAsWaitingOrSentAndAStatusSurvivesSaving() throws Exception {
        assertEquals(TapFollow.WAITING, TapFollow.status(new JSONObject().put("txid", "a")));
        assertEquals(TapFollow.SENT, TapFollow.status(new JSONObject().put("submitted", true)));
        JSONObject entry = new JSONObject().put("txid", "a");
        TapFollow.mark(entry, TapFollow.SENT, NOW, null);
        assertEquals(TapFollow.SENT, TapFollow.status(new JSONObject(entry.toString())));
        assertEquals(NOW, entry.getLong("sent_ms"));
    }
    @Test public void onlineItGetsOneMinuteOfflineItKeepsTrying() throws Exception {
        // Owner 6 Dec 20:31 CT: 3 hours is far too long in a shop.
        JSONObject online = new JSONObject().put("received_ms", NOW).put("online_ms", NOW);
        assertEquals("broadcast", TapFollow.next(online, NOW + 59_000, false, 100));
        assertEquals("fail", TapFollow.next(online, NOW + TapFollow.ONLINE_SEND_MS, false, 100));
        // A send still running at 1 minute isn't failed (the payer would pay twice); 2 minutes is the most it waits.
        assertEquals("broadcast", TapFollow.next(online, NOW + 90_000, false, 100, true));
        assertEquals("fail", TapFollow.next(online, NOW + TapFollow.IN_FLIGHT_MAX_MS, false, 100, true));
        JSONObject offline = new JSONObject().put("received_ms", NOW);
        assertEquals("broadcast", TapFollow.next(offline, NOW + 2 * 3600_000L, false, 100));
        assertEquals("fail", TapFollow.next(offline, NOW + TapFollow.NEVER_SENT_MS, false, 100));
        // Back online after 2 hours: the minute counts from then.
        offline.put("online_ms", NOW + 2 * 3600_000L);
        assertEquals("broadcast", TapFollow.next(offline, NOW + 2 * 3600_000L + 30_000, false, 100));
        assertEquals("fail", TapFollow.next(offline, NOW + 2 * 3600_000L + 60_000, false, 100));
    }
    @Test public void aTimedOutPaymentThatLandsLaterIsReportedARefusedOneIsnt() throws Exception {
        JSONObject timedOut = new JSONObject().put("received_ms", NOW);
        TapFollow.mark(timedOut, TapFollow.FAILED, NOW, TapFollow.FAILED_NOTE); timedOut.put("timed_out", true);
        assertEquals("confirm_late", TapFollow.next(timedOut, NOW + 600_000, true, 100));
        JSONObject refused = new JSONObject().put("received_ms", NOW);
        TapFollow.mark(refused, TapFollow.FAILED, NOW, TapFollow.FAILED_NOTE);
        assertEquals("", TapFollow.next(refused, NOW + 600_000, true, 100));
    }
    @Test public void realRefusalsEndItTransientErrorsDont() {
        assertTrue(TapFollow.refusal("Input already spent"));
        assertTrue(TapFollow.refusal("rejected: conflict"));
        assertTrue(TapFollow.refusal("double spend"));
        assertFalse(TapFollow.refusal("connection lost (invalid response)"));
        assertFalse(TapFollow.refusal("Request timed out"));
        assertFalse(TapFollow.refusal("The phone is offline"));
        assertFalse(TapFollow.refusal(null));
    }
    @Test public void followsThroughAndNeverDropsSilently() throws Exception {
        JSONObject waiting = new JSONObject().put("received_ms", NOW);
        assertEquals("broadcast", TapFollow.next(waiting, NOW + 60_000, false, 100));
        assertEquals("fail", TapFollow.next(waiting, NOW + TapFollow.NEVER_SENT_MS, false, 100));
        JSONObject sent = new JSONObject().put("received_ms", NOW).put("valid_through_height", 200);
        TapFollow.mark(sent, TapFollow.SENT, NOW, null);
        assertEquals("", TapFollow.next(sent, NOW + 60_000, false, 150));
        assertEquals("resend", TapFollow.next(sent, NOW + TapFollow.RESEND_AFTER_MS, false, 150));
        sent.put("resent", true);
        assertEquals("", TapFollow.next(sent, NOW + TapFollow.RESEND_AFTER_MS + 1, false, 150));
        assertEquals("confirm", TapFollow.next(sent, NOW + 90_000, true, 150));
        assertEquals("fail", TapFollow.next(sent, NOW + 90_000, false, 203));
        TapFollow.mark(sent, TapFollow.FAILED, NOW, TapFollow.FAILED_NOTE);
        assertEquals("", TapFollow.next(sent, NOW + 3600_000, false, 300));
        assertEquals("remove", TapFollow.next(sent, NOW + TapFollow.KEEP_FINISHED_MS, false, 300));
    }
}
