package org.parano1d.courier;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/** Settings › Voice & car: off by default, loosening needs approval, and the two mining control switches exclude each other. */
public class VoiceControlsTest {
    private static JSONObject fresh() throws Exception {
        return new JSONObject().put("mining_status", false).put("mining_stop", false).put("mining_start_stop", false).put("confirm_start_stop", true);
    }

    @Test public void defaultsAreSecure() {
        assertFalse(VoiceControls.defaultOf("mining_status"));
        assertFalse(VoiceControls.defaultOf("mining_stop"));
        assertFalse(VoiceControls.defaultOf("mining_start_stop"));
        assertTrue(VoiceControls.defaultOf("confirm_start_stop"));
    }

    @Test public void looseningNeedsApprovalTighteningDoesNot() throws Exception {
        JSONObject now = fresh();
        assertTrue(VoiceControls.loosens(now, new JSONObject().put("mining_status", true)));
        assertTrue(VoiceControls.loosens(now, new JSONObject().put("mining_stop", true)));
        assertTrue(VoiceControls.loosens(now, new JSONObject().put("confirm_start_stop", false)));
        assertFalse(VoiceControls.loosens(now, new JSONObject().put("confirm_start_stop", true)));
        JSONObject on = fresh().put("mining_status", true).put("mining_start_stop", true).put("confirm_start_stop", false);
        assertFalse(VoiceControls.loosens(on, new JSONObject().put("mining_status", false)));
        assertFalse(VoiceControls.loosens(on, new JSONObject().put("mining_start_stop", false)));
        assertFalse(VoiceControls.loosens(on, new JSONObject().put("confirm_start_stop", true)));
        assertFalse(VoiceControls.loosens(on, new JSONObject().put("unknown", true)));
    }

    @Test public void miningControlSwitchesExcludeEachOther() throws Exception {
        JSONObject next = VoiceControls.apply(fresh().put("mining_stop", true), new JSONObject().put("mining_start_stop", true));
        assertTrue(next.getBoolean("mining_start_stop")); assertFalse(next.getBoolean("mining_stop"));
        next = VoiceControls.apply(next, new JSONObject().put("mining_stop", true));
        assertTrue(next.getBoolean("mining_stop")); assertFalse(next.getBoolean("mining_start_stop"));
        next = VoiceControls.apply(next, new JSONObject().put("mining_stop", false));
        assertFalse(next.getBoolean("mining_stop")); assertFalse(next.getBoolean("mining_start_stop"));
        assertFalse(VoiceControls.apply(fresh(), new JSONObject().put("other", true)).has("other"));
    }
}
