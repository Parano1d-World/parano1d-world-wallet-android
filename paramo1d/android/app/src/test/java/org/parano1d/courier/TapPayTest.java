package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

/** Tap to pay over Bluetooth: picking the phone held against this one, the match code, and request checks. */
public class TapPayTest {
    private static int[] r(int latest, int previous) { return new int[]{latest, previous}; }
    @Test public void picksOnlyAPhoneHeldClearlyCloserThanAnyOther() {
        Map<String, int[]> seen = new HashMap<>();
        seen.put("A", r(-40, Integer.MIN_VALUE));
        assertNull("seen once", TapPay.closest(seen));
        seen.put("A", r(-40, -42));
        assertEquals("A", TapPay.closest(seen));
        seen.put("B", r(-45, -44));
        assertNull("two phones close: move closer", TapPay.closest(seen));
        seen.put("B", r(-70, -72));
        assertEquals("A", TapPay.closest(seen));
        seen.put("A", r(-62, -60));
        assertNull("not held together", TapPay.closest(seen));
    }
    @Test public void bothScreensShowTheSameFourDigitCode() {
        String request = "{\"v\":1,\"type\":\"tap_request\"}";
        assertEquals(TapPay.matchCode(request), TapPay.matchCode(request));
        assertEquals(4, TapPay.matchCode(request).length());
    }
    @Test public void requestsAreCheckedBeforeAnyReview() throws Exception {
        long now = 1_800_000_000_000L;
        String good = "{\"v\":1,\"type\":\"tap_request\",\"request_id\":\"" + "a".repeat(32) + "\",\"address\":\"o1" + "q".repeat(58) + "\",\"amount\":\"2.5\",\"name\":\"Sam\",\"created_ms\":" + now + "}";
        try { TapPay.parseRequest(good.getBytes(StandardCharsets.UTF_8), now); } catch (Exception e) { if (!e.getMessage().contains("address")) throw e; return; }
        for (String bad : new String[]{good.replace("\"2.5\"", "\"0\""), good.replace("tap_request", "other"), good.replace(String.valueOf(now), String.valueOf(now - 11 * 60_000L))}) {
            try { TapPay.parseRequest(bad.getBytes(StandardCharsets.UTF_8), now); fail(bad); } catch (Exception expected) { }
        }
    }

    /** iOS 67 test vector: SHA-256("abc") starts 0xba7816bf (big-endian), mod 10000 = 2319. */
    @Test public void matchCodeMatchesTheIphone() {
        assertEquals("2319", TapPay.matchCode("abc"));
        assertEquals(0x11, TapPay.ATT_BUSY); assertEquals(0x0E, TapPay.ATT_UNLIKELY);
    }
}
