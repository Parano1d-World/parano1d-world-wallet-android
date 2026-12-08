package org.parano1d.courier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

/** Mesh chain refresh (iOS 68 protocol): the request as the iPhone encodes and checks it, framing and the helper limit. */
public class MeshRefreshTest {
    private static final String OWNER = "o1" + "q".repeat(60), HASH = "ab".repeat(32), ID = "0123456789abcdef0123456789abcdef";
    private static final long NOW = 1_796_000_000_000L;

    @Test public void requestIsSortedKeyJsonLikeTheIphone() throws Exception {
        byte[] bytes = MeshRefresh.encodeRequest(ID, OWNER, 371000, HASH, "cd".repeat(32), NOW);
        String json = new String(bytes, StandardCharsets.UTF_8);
        assertEquals("{\"created_ms\":" + NOW + ",\"have_hash\":\"" + HASH + "\",\"have_height\":371000,\"origin_key\":\"" + "cd".repeat(32)
            + "\",\"owner\":\"" + OWNER + "\",\"request_id\":\"" + ID + "\",\"type\":\"mesh_request\",\"v\":1}", json);
        assertTrue(bytes.length <= 512);
        JSONObject parsed = MeshRefresh.parseRequest(bytes, NOW + 1000);
        assertEquals(371000, parsed.getLong("have_height"));
        assertNull("over 512 bytes is refused", MeshRefresh.encodeRequest(ID, "o1" + "q".repeat(500), 1, HASH, "", NOW));
    }
    @Test public void requestIdsAreThirtyTwoLowercaseHex() {
        for (int i = 0; i < 20; i++) assertTrue(MeshRefresh.newRequestId().matches("[0-9a-f]{32}"));
    }
    private static byte[] req(String mutate) throws Exception {
        JSONObject r = new JSONObject(new String(MeshRefresh.encodeRequest(ID, OWNER, 371000, HASH, "", NOW), StandardCharsets.UTF_8));
        switch (mutate) {
            case "version": r.put("v", 2); break;
            case "type": r.put("type", "tap_request"); break;
            case "id": r.put("request_id", "xyz"); break;
            case "owner": r.put("owner", "bc1notours"); break;
            case "hash": r.put("have_hash", "12"); break;
            case "height": r.put("have_height", 0); break;
            case "origin": r.put("origin_key", "zz"); break;
            case "height-text": r.put("have_height", "371000"); break;
            default: break;
        }
        return r.toString().getBytes(StandardCharsets.UTF_8);
    }
    @Test public void refusesAnyRequestTheIphoneWouldRefuse() throws Exception {
        MeshRefresh.parseRequest(req(""), NOW);
        for (String bad : new String[]{"version", "type", "id", "owner", "hash", "height", "origin", "height-text"}) {
            try { MeshRefresh.parseRequest(req(bad), NOW); fail(bad); } catch (Exception expected) { }
        }
        try { MeshRefresh.parseRequest("not json".getBytes(StandardCharsets.UTF_8), NOW); fail("junk"); } catch (Exception expected) { }
        try { MeshRefresh.parseRequest(new byte[513], NOW); fail("too long"); } catch (Exception expected) { }
    }
    @Test public void requestIsValidTenMinutes() throws Exception {
        MeshRefresh.parseRequest(req(""), NOW + 599_999);
        try { MeshRefresh.parseRequest(req(""), NOW + 600_000); fail("expired"); } catch (Exception expected) { assertTrue(expected.getMessage().contains("expired")); }
        MeshRefresh.parseRequest(req(""), NOW - 59_000); // a minute of clock difference is fine
        try { MeshRefresh.parseRequest(req(""), NOW - 61_000); fail("from the future"); } catch (Exception expected) { }
    }
    @Test public void framingIsAFourByteBigEndianLength() {
        byte[] body = new byte[300]; Arrays.fill(body, (byte) 7);
        byte[] framed = MeshRefresh.frame(body);
        assertArrayEquals(new byte[]{0, 0, 1, 44}, Arrays.copyOf(framed, 4));
        assertEquals(304, framed.length);
        assertEquals(300, MeshRefresh.expectedLength(framed, framed.length));
        assertEquals(0, MeshRefresh.expectedLength(framed, 3));
        assertEquals(-1, MeshRefresh.expectedLength(new byte[]{0, 0, 0, 12}, 4)); // no room for the header
        assertEquals(-1, MeshRefresh.expectedLength(MeshRefresh.frame(new byte[0]), 4));
        assertEquals(-1, MeshRefresh.expectedLength(new byte[]{0, 0x60, 0, 1}, 4)); // over 6 MiB
        assertEquals(MeshRefresh.MAX_BYTES, MeshRefresh.expectedLength(new byte[]{0, 0x60, 0, 0}, 4));
    }
    @Test public void helperServesAtMostThreeInTenMinutes() {
        List<Long> served = new ArrayList<>();
        assertTrue(MeshRefresh.allowed(served, NOW));
        served.add(NOW - 1000); served.add(NOW - 2000);
        assertTrue(MeshRefresh.allowed(served, NOW));
        served.add(NOW - 3000);
        assertFalse(MeshRefresh.allowed(served, NOW));
        assertTrue("older ones stop counting", MeshRefresh.allowed(served, NOW + 600_000 - 3000 + 1));
    }
    @Test public void serviceIdsMatchTheIphone() {
        assertEquals("65d68a2d-f65a-4a18-ac79-d9dc654ae130", MeshRefresh.SERVICE.toString());
        assertEquals("65d68a2d-f65a-4a18-ac79-d9dc654ae131", MeshRefresh.REQUEST.toString());
        assertEquals("65d68a2d-f65a-4a18-ac79-d9dc654ae132", MeshRefresh.DATA.toString());
    }
}
