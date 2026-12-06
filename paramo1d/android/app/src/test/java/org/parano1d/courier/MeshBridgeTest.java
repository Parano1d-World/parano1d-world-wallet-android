package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;
import org.junit.Test;

/** iOS 61 testNearbyBridgeHandsEachPacketOverOnce. */
public class MeshBridgeTest {
    private static JSONObject packet(String id, long expires) throws Exception { return new JSONObject().put("id", id).put("data", new JSONObject().put("expires_ms", expires)); }
    @Test public void handsEachCarriedPacketOverOnceAFewAtATime() throws Exception {
        long now = 1_000_000;
        List<JSONObject> carried = new ArrayList<>();
        for (int i = 0; i < 7; i++) carried.add(packet("p" + i, now + 60_000));
        carried.add(packet("old", now - 1));
        Map<String, Integer> attempts = new HashMap<>();
        assertEquals(Arrays.asList("p0", "p1", "p2", "p3"), MeshBridge.pending(carried, new HashSet<>(), attempts, now));
        assertEquals("handed over before: never again", Arrays.asList("p4", "p5", "p6"), MeshBridge.pending(carried, new HashSet<>(Arrays.asList("p0", "p1", "p2", "p3")), attempts, now));
        attempts.put("p0", 3);
        assertFalse("three tries at most", MeshBridge.pending(carried, new HashSet<>(), attempts, now).contains("p0"));
        assertFalse("expired packets stay", MeshBridge.pending(carried, new HashSet<>(Arrays.asList("p1", "p2", "p3", "p4", "p5", "p6")), attempts, now).contains("old"));
        assertFalse(MeshBridge.due(now, now + 29_000));
        assertTrue(MeshBridge.due(now, now + 30_000));
    }
}
