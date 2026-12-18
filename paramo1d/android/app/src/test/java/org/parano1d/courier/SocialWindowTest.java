package org.parano1d.courier;

import static org.junit.Assert.*;

import org.junit.Test;

public class SocialWindowTest {
    @Test public void thePickerRangesAreAccepted() {
        for (String w : new String[]{"1d", "7d", "30d", "90d", "all", "6w"}) assertTrue(w, SocialWindow.valid(w));
        for (String w : new String[]{"", "90", "5d", "14d", "all&x=1", "90d ", null}) assertFalse(String.valueOf(w), SocialWindow.valid(w));
    }

    @Test public void ninetyDaysFallsBackToAllOnly() {
        assertArrayEquals(new String[]{"90d", "all"}, SocialWindow.attempts("90d"));
        assertArrayEquals(new String[]{"7d"}, SocialWindow.attempts("7d"));
        assertArrayEquals(new String[]{"1d"}, SocialWindow.attempts("1d"));
        try { SocialWindow.attempts("x"); fail(); } catch (IllegalArgumentException expected) { }
    }
}
