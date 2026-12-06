package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Regression tests for the 30 Nov wallet freeze (iOS 221): chain checks can't be held back forever, every step has a deadline. */
public class ChainPolicyTest {
    @Test public void anOldVerifiedBlockAlwaysLetsChainChecksRun() {
        long now = 1_800_000_000_000L;
        assertFalse(ChainPolicy.verifiedBlockOld(now - 30_000, now));
        assertFalse(ChainPolicy.verifiedBlockOld(now - 120_000, now));
        assertTrue(ChainPolicy.verifiedBlockOld(now - 120_001, now));
        assertTrue("never checked", ChainPolicy.verifiedBlockOld(0, now));
        assertTrue("clock looks wrong", ChainPolicy.verifiedBlockOld(now + 60_000, now));
    }
    @Test public void everyChainStepHasADeadline() {
        for (String op : new String[] { "sync", "asset_sync", "payment_send", "payment_preview", "asset_send_prepare", "asset_send_approve", "receipt_check", "receipt_verify", "broadcast_send", "", null }) {
            long limit = ChainPolicy.deadlineMs(op);
            assertTrue(op + " has a deadline", limit > 0 && limit <= 15 * 60_000L);
        }
        assertEquals(15 * 60_000L, ChainPolicy.deadlineMs("sync"));
        assertEquals(2 * 60_000L, ChainPolicy.deadlineMs("payment_send"));
    }
    @Test public void receiptChecksBackOffAfterTwentyFiveMinutes() {
        assertEquals(30_000L, ChainPolicy.receiptCheckWaitMs(0, 0));
        assertEquals(30_000L, ChainPolicy.receiptCheckWaitMs(25 * 60_000L - 1, 9));
        assertEquals(60_000L, ChainPolicy.receiptCheckWaitMs(25 * 60_000L, 0));
        assertEquals(3 * 60_000L, ChainPolicy.receiptCheckWaitMs(40 * 60_000L, 1));
        assertEquals(10 * 60_000L, ChainPolicy.receiptCheckWaitMs(40 * 60_000L, 2));
        assertEquals(30 * 60_000L, ChainPolicy.receiptCheckWaitMs(5 * 3600_000L, 3));
        assertEquals(30 * 60_000L, ChainPolicy.receiptCheckWaitMs(5 * 3600_000L, 40));
    }
    @Test public void anOutcomeIsNeverGuessedWhenCoinsAreShared() throws Exception {
        org.json.JSONObject a = new org.json.JSONObject("{\"txid\":\"a\",\"reservation\":{\"inputs\":[{\"slot_index\":7,\"creation_id\":11},{\"slot_index\":9,\"creation_id\":12}]}}");
        org.json.JSONObject b = new org.json.JSONObject("{\"txid\":\"b\",\"reservation\":{\"inputs\":[{\"slot_index\":9,\"creation_id\":12}]}}");
        org.json.JSONObject c = new org.json.JSONObject("{\"txid\":\"c\",\"reservation\":{\"inputs\":[{\"slot_index\":9,\"creation_id\":13}]}}");
        assertTrue(ChainPolicy.sharesCoins(a, new org.json.JSONArray().put(a).put(b)));
        assertFalse("same slot, different coin", ChainPolicy.sharesCoins(a, new org.json.JSONArray().put(a).put(c)));
        assertFalse(ChainPolicy.sharesCoins(a, new org.json.JSONArray().put(a)));
    }
    @Test public void resendsIdenticalBytesOnTheIosSchedule() {
        long t = 10_000_000L;
        assertFalse(ChainPolicy.resendDue(false, t, t + 44_000, false, 100, 200)); // iOS 55/251: 45 s (was 60)
        assertTrue(ChainPolicy.resendDue(false, t, t + 45_000, false, 100, 200));
        assertTrue(ChainPolicy.resendDue(false, t, t + 1_000, true, 100, 200));
        assertFalse(ChainPolicy.resendDue(true, t, t + 4 * 60_000, true, 100, 200));
        assertTrue(ChainPolicy.resendDue(true, t, t + 5 * 60_000, false, 100, 200));
        assertFalse(ChainPolicy.resendDue(false, t, t + 600_000, true, 201, 200));
        assertTrue(ChainPolicy.resendDue(false, t, t - 1, false, 100, 0));
    }
    @Test public void receiptCheckIsDueOnANewBlock() {
        long t = 10_000_000L;
        assertFalse(ChainPolicy.receiptDue(t, 60_000, t + 10_000, true));
        assertTrue(ChainPolicy.receiptDue(t, 60_000, t + 20_000, true));
        assertFalse(ChainPolicy.receiptDue(t, 60_000, t + 30_000, false));
        assertTrue(ChainPolicy.receiptDue(t, 60_000, t + 60_000, false));
    }
    @Test public void paymentPauseNeverLastsOverFiveMinutes() {
        long t = 10_000_000L;
        assertTrue(ChainPolicy.paymentPause(true, t, t + 4 * 60_000));
        assertFalse(ChainPolicy.paymentPause(true, t, t + 5 * 60_000));
        assertFalse(ChainPolicy.paymentPause(false, t, t + 1_000));
        assertFalse(ChainPolicy.paymentPause(true, t, t - 1));
    }
    @Test public void largePaymentPauseIsOffByDefaultAndNeverPausesOnABadThreshold() {
        assertFalse(ChainPolicy.largePaymentApplies(false, "1000", "5000"));
        assertTrue(ChainPolicy.largePaymentApplies(true, "1000", "1000"));
        assertTrue(ChainPolicy.largePaymentApplies(true, "1000", "1000.000001"));
        assertFalse(ChainPolicy.largePaymentApplies(true, "1000", "999.999999"));
        for (String bad : new String[]{"0", "", "-5", "abc", "1.1234567", "0.000000"}) assertFalse(bad, ChainPolicy.largePaymentApplies(true, bad, "5000"));
        assertFalse(ChainPolicy.largePaymentApplies(true, "1000", "not a number"));
    }
    @Test public void crossCheckRunsAtMostEveryTenMinutes() {
        long t = 10_000_000L;
        assertTrue(ChainPolicy.crossCheckDue(0, true, t));
        assertFalse(ChainPolicy.crossCheckDue(t, true, t + 9 * 60_000));
        assertTrue(ChainPolicy.crossCheckDue(t, true, t + 11 * 60_000));
        assertFalse(ChainPolicy.crossCheckDue(t, false, t + 60_000));
        assertTrue(ChainPolicy.crossCheckDue(t, false, t + 3 * 60_000));
    }
    @Test public void anOfflinePaymentNeedsTenMinutesLeftInItsPeriod() {
        long now = 1_800_000_000_000L;
        // Verified at block 1000 just now, valid through 1100: 100 blocks = 50 minutes left.
        assertEquals(50 * 60_000L, ChainPolicy.paymentTimeLeftMs(1000, now, 1100, now));
        // Same block, seen 45 minutes ago (block time in seconds): 5 minutes left, refused.
        long left = ChainPolicy.paymentTimeLeftMs(1000, (now - 45 * 60_000L) / 1000, 1100, now);
        assertEquals(5 * 60_000L, left);
        assertFalse(ChainPolicy.offlineSignAllowed(left));
        assertTrue(ChainPolicy.offlineSignAllowed(10 * 60_000L));
        assertEquals(0, ChainPolicy.paymentTimeLeftMs(1000, now - 3 * 3600_000L, 1100, now));
        assertEquals("about 50 minutes", ChainPolicy.timeLeftText(50 * 60_000L));
    }
    @Test public void anUnsentPaymentIsSentAgainAfterFortyFiveSeconds() {
        assertFalse(ChainPolicy.resendDue(false, 1_000, 1_000 + 44_000, false, 10, 20));
        assertTrue(ChainPolicy.resendDue(false, 1_000, 1_000 + 45_000, false, 10, 20));
        assertTrue(ChainPolicy.resendDue(false, 1_000, 1_001, true, 10, 20));
        assertFalse(ChainPolicy.resendDue(false, 1_000, 1_001, true, 21, 20));
    }

    @Test public void lowMemoryPhonesSkipBackgroundWorkOnlyDuringFirstSync() {
        long threeGb = 2_900_000_000L, sixGb = 5_700_000_000L;
        assertTrue(ChainPolicy.lowMemoryFirstSync(threeGb, 0));
        assertFalse(ChainPolicy.lowMemoryFirstSync(threeGb, 371_036)); // first check done: normal again
        assertFalse(ChainPolicy.lowMemoryFirstSync(sixGb, 0));
        assertFalse(ChainPolicy.lowMemoryFirstSync(-1, 0)); // unknown memory: never skips
    }
}
