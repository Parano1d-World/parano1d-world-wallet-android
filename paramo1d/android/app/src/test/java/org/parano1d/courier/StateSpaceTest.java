package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class StateSpaceTest {
    static JSONObject read(long active, long... counts) throws Exception {
        JSONArray segments = new JSONArray(); for (long c : counts) segments.put(c);
        return new JSONObject().put("verified", true).put("height", 400000).put("block_hash", "ab".repeat(32))
            .put("log_slots", 4).put("capacity", "16").put("active_slot_count", active).put("segment_size", 16 / counts.length).put("segments", segments);
    }

    @Test public void countsThatAddUpToTheHeaderAreShown() throws Exception {
        JSONObject space = StateSpace.checked(read(5, 2, 0, 3, 0));
        assertTrue(space.getBoolean("verified"));
        assertEquals(4, space.getJSONArray("segments").length());
        assertEquals("16", space.getString("capacity"));
    }

    @Test public void anythingElseIsRefused() throws Exception {
        try { StateSpace.checked(read(6, 2, 0, 3, 0)); fail("sum differs from the header"); } catch (Exception expected) { }
        try { StateSpace.checked(read(5, 2, 0, 3, 0).put("verified", false)); fail("not verified"); } catch (Exception expected) { }
        try { StateSpace.checked(read(3, 2, -1, 2, 0)); fail("negative count"); } catch (Exception expected) { }
        try { StateSpace.checked(read(9, 9, 0, 0, 0)); fail("more than a section holds"); } catch (Exception expected) { }
        try { StateSpace.checked(read(5, 2, 3).put("segment_size", 4)); fail("sections don't cover the table"); } catch (Exception expected) { }
        try { StateSpace.checked(read(5, 2, 0, 3, 0).put("block_hash", "x")); fail("bad hash"); } catch (Exception expected) { }
        try { StateSpace.checked(null); fail(); } catch (Exception expected) { }
    }
}
