package org.parano1d.courier;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

/** Peer review 8 Dec: saved wallet balances go to the encrypted store; newer blocks win; bad input is refused. */
public class SavedBalancesTest {
    private static final String A = "o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759";
    private static JSONObject req(String address, String balance, long height) throws Exception { return new JSONObject().put("address", address).put("balance", balance).put("height", height); }

    @Test public void savesAndKeepsOnlyNewerBlocks() throws Exception {
        JSONObject one = SavedBalances.save(null, req(A, "12.500000", 100));
        assertNotNull(one);
        assertEquals("12.500000", one.getJSONObject(A).getString("balance"));
        assertEquals(100, one.getJSONObject(A).getLong("height"));
        assertNull("same block, same balance: nothing to save", SavedBalances.save(one, req(A, "12.500000", 100)));
        assertNull("an older block never replaces a newer one", SavedBalances.save(one, req(A, "99.000000", 99)));
        JSONObject two = SavedBalances.save(one, req(A, "10.000000", 101));
        assertEquals("10.000000", two.getJSONObject(A).getString("balance"));
        assertEquals("the input map is not edited", "12.500000", one.getJSONObject(A).getString("balance"));
    }

    @Test public void refusesAnythingButAnAddressABalanceAndABlock() throws Exception {
        assertNull(SavedBalances.save(null, null));
        assertNull("not an address", SavedBalances.save(null, req("Alice", "1.000000", 5)));
        assertNull("more than six decimals", SavedBalances.save(null, req(A, "1.5000001", 5)));
        assertNotNull("plain numbers are balances", SavedBalances.save(null, req(A, "1.5", 5)));
        assertNull("text in the balance", SavedBalances.save(null, req(A, "Coffee", 5)));
        assertNull("no block", SavedBalances.save(null, req(A, "1.000000", 0)));
        JSONObject extra = SavedBalances.save(null, req(A, "1.000000", 5).put("note", "for Bob"));
        assertEquals("only balance and height are kept", 2, extra.getJSONObject(A).length());
    }
}
