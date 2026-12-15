package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class StakingInfoTest {
    static final String ME = "o1me00000000000000000000000000000000000000000000000000000000000000";
    static final String ONE = "d39e112bd3b6fb5bc3d26e9a32676a888850d11de25c8390cd8b5a18e7de4eb8";
    static final String TX = "c240db00727fa250d6e0bd8bdf7a897d13f0c256d04769a375f4c80a9163c8de";

    static JSONObject program(Object avg, Object total) throws Exception {
        JSONObject fund = new JSONObject(); if (avg != null) fund.put("avgDailyMicro", avg);
        return new JSONObject().put("ok", true).put("totalWeight", total).put("fund", fund);
    }
    static JSONObject wallet(String address, Object weight) throws Exception {
        JSONArray recent = new JSONArray()
            .put(new JSONObject().put("txid", TX).put("height", 389293).put("ts", 1797063442).put("amountMicro", "2170977897"))
            .put(new JSONObject().put("txid", "not-a-txid").put("height", 1).put("amountMicro", "5"))
            .put(new JSONObject().put("txid", TX.replace('c', 'd')).put("height", 389294).put("amountMicro", "-5"));
        return new JSONObject().put("ok", true).put("address", address).put("height", 399222).put("weight", weight).put("boostBps", 2000)
            .put("lockedUnits", "230000000").put("payouts", new JSONObject().put("count", 3).put("totalMicro", "2170977902").put("recent", recent));
    }

    @Test public void onlyCheckedNumbersAboutThisWalletPass() throws Exception {
        JSONObject info = StakingInfo.combine(program("14477090074", "3245360463208"), wallet(ME, "11687000000"), ME, 5);
        assertEquals("14477090074", info.getString("avg_daily_micro"));
        assertEquals("3245360463208", info.getString("total_weight"));
        assertEquals("11687000000", info.getString("weight"));
        assertEquals(2000, info.getLong("boost_bps"));
        JSONArray recent = info.getJSONObject("payouts").getJSONArray("recent");
        assertEquals("a bad txid and a negative amount are left out", 1, recent.length());
        assertEquals("2170977897", recent.getJSONObject(0).getString("amount_micro"));
        assertEquals(3, info.getJSONObject("payouts").getLong("count"));
    }

    @Test public void anAnswerAboutAnotherWalletOrNotOkIsRefused() throws Exception {
        try { StakingInfo.combine(program("1", "1"), wallet("o1someoneelse", "1"), ME, 5); fail(); } catch (Exception expected) { }
        try { StakingInfo.combine(program("1", "1").put("ok", false), wallet(ME, "1"), ME, 5); fail(); } catch (Exception expected) { }
        try { StakingInfo.combine(null, wallet(ME, "1"), ME, 5); fail(); } catch (Exception expected) { }
    }

    @Test public void anUnknownAverageGivesNoEstimate() throws Exception {
        JSONObject info = StakingInfo.combine(program(null, "100"), wallet(ME, "10"), ME, 5);
        assertFalse(info.has("avg_daily_micro"));
        JSONObject shown = StakingInfo.withEstimate(info, null, 0);
        assertFalse("nothing, not 0", shown.has("est_daily_micro"));
        JSONObject bad = StakingInfo.combine(program("1.5", "100"), wallet(ME, "10"), ME, 5);
        assertFalse("not a whole number", bad.has("avg_daily_micro"));
    }

    @Test public void estimateIsTheFundAverageTimesYourShareOfWeight() {
        // 230.4 NOID a day, 0.36% of the weight → 0.82944 NOID a day
        assertEquals(new BigInteger("829440"), StakingInfo.estimateDailyMicro("230400000", "10000", "36", false));
        assertEquals("0.36", StakingInfo.sharePercent("10000", "36", false));
        assertEquals("<0.01", StakingInfo.sharePercent("10000000", "1", false));
        assertNull("nothing locked", StakingInfo.estimateDailyMicro("230400000", "10000", "0", false));
        assertNull("no weight at all", StakingInfo.estimateDailyMicro("230400000", "0", "0", false));
        assertNull(StakingInfo.sharePercent("0", "0", false));
    }

    @Test public void aPreviewAddsTheNewWeightToTheTotal() {
        assertEquals(new BigInteger("100"), StakingInfo.estimateDailyMicro("200", "100", "100", true));
        assertEquals("50.00", StakingInfo.sharePercent("100", "100", true));
        assertEquals("the first stake of all takes the whole average", new BigInteger("200"), StakingInfo.estimateDailyMicro("200", "0", "100", true));
    }

    @Test public void previewWeightUsesTheProgramTermAndTheCrewBonus() {
        // 230 ONE for 7 days, no First Crew: 230e6 × 10000 × 10000 / 1e8
        assertEquals("230000000", StakingInfo.previewWeight("230000000", 7 * 2880 + 33, 0));
        // 30 days (1.5×) with First Crew (+20%)
        assertEquals("414000000", StakingInfo.previewWeight("230000000", 30 * 2880 + 33, 2000));
        assertEquals("90 days, 2×", "460000000", StakingInfo.previewWeight("230000000", 90 * 2880, 0));
        assertNull("not a program term", StakingInfo.previewWeight("230000000", 15 * 2880, 0));
        assertNull(StakingInfo.previewWeight("-1", 20160, 0));
    }

    @Test public void payoutsAreNewOnlyAfterAFirstLook() throws Exception {
        JSONObject info = StakingInfo.combine(program("1", "1"), wallet(ME, "1"), ME, 5);
        assertTrue("first look: nothing is new", StakingInfo.newPayouts(null, info).isEmpty());
        assertEquals(1, StakingInfo.newPayouts(new HashSet<>(), info).size());
        Set<String> seen = StakingInfo.txids(info);
        assertTrue(StakingInfo.newPayouts(seen, info).isEmpty());
    }

    @Test public void aStakeOpensByItselfAtItsUnlockBlockAndIsReportedOnce() throws Exception {
        JSONArray items = new JSONArray()
            .put(new JSONObject().put("type", "token").put("owner", ME).put("asset_id", ONE).put("units", "230000000").put("unlock_height", 416943))
            .put(new JSONObject().put("type", "token").put("owner", ME).put("asset_id", ONE).put("units", "20000000").put("unlock_height", 416943))
            .put(new JSONObject().put("type", "token").put("owner", ME).put("asset_id", ONE).put("units", "5").put("unlock_height", 0))
            .put(new JSONObject().put("type", "token").put("owner", "o1other").put("asset_id", ONE).put("units", "7").put("unlock_height", 500000));
        JSONObject before = StakingInfo.lockedOutputs(items, ME, 399000);
        assertEquals("two outputs at one block add up; unlocked and other owners' left out", 1, before.length());
        assertEquals("250000000", before.getString(ONE + "@416943"));
        assertTrue("still locked one block before", StakingInfo.opened(before, 416942).isEmpty());
        List<JSONObject> opened = StakingInfo.opened(before, 416943);
        assertEquals(1, opened.size());
        assertEquals("250000000", opened.get(0).getString("units"));
        assertEquals("after unlock nothing is locked, so it is never reported again", 0, StakingInfo.lockedOutputs(items, ME, 416943).length());
    }
}
