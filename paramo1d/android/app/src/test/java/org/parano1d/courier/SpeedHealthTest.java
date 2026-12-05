package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.junit.Test;

/** iOS 230/236 Speed and health: median per step, failure count, and a reason that hides identities. */
public class SpeedHealthTest {
    @Test public void failureReasonIsShortAndHidesIdentities() {
        String txid = "ab".repeat(32), address = "o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759";
        String shown = SpeedHealth.reason("Receipt " + txid + " for " + address + " failed");
        assertEquals("Receipt … for … failed", shown);
        assertFalse(shown.contains("ab".repeat(8)));
        assertTrue(SpeedHealth.reason("x".repeat(500)).length() <= 140);
        assertEquals("No reason given", SpeedHealth.reason(null));
    }
    @Test public void summaryShowsTypicalTimeAndFailuresSlowestFirst() throws Exception {
        JSONArray list = new JSONArray();
        list = SpeedHealth.append(list, "sync", 9000, true, null, 1);
        list = SpeedHealth.append(list, "sync", 3000, true, null, 2);
        list = SpeedHealth.append(list, "sync", 5000, true, null, 3);
        list = SpeedHealth.append(list, "payment_preview", 800, true, null, 4);
        list = SpeedHealth.append(list, "payment_preview", 0, false, "deadline has elapsed", 5);
        JSONArray rows = SpeedHealth.summary(list);
        assertEquals("sync", rows.getJSONObject(0).getString("op"));
        assertEquals(5000, rows.getJSONObject(0).getLong("median_ms"));
        assertEquals(1, rows.getJSONObject(1).getInt("failed"));
        assertEquals("Review", rows.getJSONObject(1).getString("name"));
    }
    @Test public void keepsOnlyTheNewestForty() throws Exception {
        JSONArray list = new JSONArray();
        for (int i = 0; i < 45; i++) list = SpeedHealth.append(list, "sync", i, true, null, i);
        assertEquals(SpeedHealth.KEEP, list.length());
        assertEquals(5, list.getJSONObject(0).getLong("work_ms"));
    }
}
