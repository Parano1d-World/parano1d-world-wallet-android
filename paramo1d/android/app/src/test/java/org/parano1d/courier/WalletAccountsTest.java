package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** 19 Dec (iOS 117 wallet switching fixes): the wallet open at launch is the last one opened, not the default. */
public class WalletAccountsTest {
    private static JSONObject key(String root, boolean hidden) throws Exception {
        return new JSONObject().put("root", root).put("name", root).put("hidden", hidden)
            .put("accounts", new JSONArray().put(new JSONObject().put("index", 0).put("name", "Account 1").put("address", root))).put("selected", 0);
    }
    private static JSONObject data(String selected, String def, JSONObject... keys) throws Exception {
        JSONArray list = new JSONArray(); for (JSONObject k : keys) list.put(k);
        JSONObject d = new JSONObject().put("wallets", list).put("selected_root", selected);
        if (def != null) d.put("default_root", def);
        return d;
    }

    @Test public void theLastOpenedKeyStaysOpen() throws Exception {
        JSONObject d = data("b", "a", key("a", false), key("b", false));
        assertFalse(WalletAccounts.openAtLaunch(d));
        assertEquals("b", d.getString("selected_root"));
    }
    @Test public void aRemovedLastKeyFallsBackToTheDefault() throws Exception {
        JSONObject d = data("gone", "b", key("a", false), key("b", false));
        assertTrue(WalletAccounts.openAtLaunch(d));
        assertEquals("b", d.getString("selected_root"));
    }
    @Test public void aHiddenLastKeyFallsBackToTheDefaultOrFirstVisible() throws Exception {
        JSONObject d = data("b", "c", key("a", false), key("b", true), key("c", false));
        assertTrue(WalletAccounts.openAtLaunch(d));
        assertEquals("c", d.getString("selected_root"));
        JSONObject e = data("b", null, key("a", true), key("b", true), key("c", false));
        assertTrue(WalletAccounts.openAtLaunch(e));
        assertEquals("c", e.getString("selected_root"));
    }
    @Test public void aMissingDefaultIsDroppedAndTheFirstVisibleOpens() throws Exception {
        JSONObject d = data("gone", "also-gone", key("a", false), key("b", false));
        assertTrue(WalletAccounts.openAtLaunch(d));
        assertEquals("a", d.getString("selected_root"));
        assertFalse(d.has("default_root"));
    }
}
