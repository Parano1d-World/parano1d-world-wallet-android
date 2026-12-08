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
        assertNull("two phones close: wait", TapPay.closest(seen));
        seen.put("B", r(-70, -72));
        assertEquals("A", TapPay.closest(seen));
        // iOS 75: -60 dBm or stronger on both readings (was -55).
        seen.put("A", r(-59, -60));
        assertEquals("A", TapPay.closest(seen));
        seen.put("A", r(-58, -61));
        assertNull("one reading not close enough", TapPay.closest(seen));
        seen.put("A", r(-62, -60));
        assertNull("not held together", TapPay.closest(seen));
    }
    /** iOS 75: calm wording. "Closer…" between -75 and -60; back to the main line only after 1.5 s; tries keep "Connecting…". */
    @Test public void hintsDoNotFlicker() {
        assertEquals("Closer…", TapPay.scanHint(-70, 0, 0));
        assertNull("a far reading right after a close one keeps the text", TapPay.scanHint(-90, 1_000, 0));
        assertEquals("Hold the phones close together.", TapPay.scanHint(-90, 1_600, 0));
        assertEquals("Connecting…", TapPay.scanHint(-70, 0, 1));
        assertEquals("Still connecting. Check their phone shows Get paid with the screen on.", TapPay.scanHint(-90, 9_000, 3));
        assertEquals(6_000L, TapPay.CONNECT_TIMEOUT_MS); assertEquals(1_200L, TapPay.RETRY_DELAY_MS);
    }
    @Test public void bothScreensShowTheSameFourDigitCode() {
        String request = "{\"v\":1,\"type\":\"tap_request\"}";
        assertEquals(TapPay.matchCode(request), TapPay.matchCode(request));
        assertEquals(4, TapPay.matchCode(request).length());
    }
    @Test public void requestsAreCheckedBeforeAnyReview() throws Exception {
        long now = 1_800_000_000_000L;
        String good = "{\"v\":1,\"type\":\"tap_request\",\"request_id\":\"" + "a".repeat(32) + "\",\"address\":\"o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759\",\"amount\":\"2.5\",\"name\":\"Sam\",\"created_ms\":" + now + "}";
        org.junit.Assert.assertEquals("2.5", TapPay.parseRequest(good.getBytes(StandardCharsets.UTF_8), now).getString("amount"));
        // iOS 75: "0" is an "any amount" request; negative or malformed amounts are refused.
        org.junit.Assert.assertEquals("0", TapPay.parseRequest(good.replace("\"2.5\"", "\"0\"").getBytes(StandardCharsets.UTF_8), now).getString("amount"));
        for (String bad : new String[]{good.replace("\"2.5\"", "\"-1\""), good.replace("\"2.5\"", "\"1e3\""), good.replace("tap_request", "other"), good.replace(String.valueOf(now), String.valueOf(now - 11 * 60_000L))}) {
            try { TapPay.parseRequest(bad.getBytes(StandardCharsets.UTF_8), now); fail(bad); } catch (Exception expected) { }
        }
    }

    /** iOS 67 test vector: SHA-256("abc") starts 0xba7816bf (big-endian), mod 10000 = 2319. */
    @Test public void matchCodeMatchesTheIphone() {
        assertEquals("2319", TapPay.matchCode("abc"));
        assertEquals(0x11, TapPay.ATT_BUSY); assertEquals(0x0E, TapPay.ATT_UNLIKELY);
    }
}
