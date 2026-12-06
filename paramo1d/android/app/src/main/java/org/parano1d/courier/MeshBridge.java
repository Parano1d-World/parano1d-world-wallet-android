package org.parano1d.courier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONObject;

/**
 * iOS 61 (`App/NearbyBridge.swift`): the last step of the mesh. Packets this phone carries for other people (signed
 * ciphertext it can't read or change) are handed to the chat relay once it has internet, so a message written with no
 * internet reaches its recipient as soon as any carrier gets online. Only with online message delivery on, never in
 * Offline mode. At most PER_RUN packets every EVERY_MS, MAX_ATTEMPTS tries each, REMEMBERED ids kept so a packet is
 * handed over once. The phone's own packets are sent as before.
 */
final class MeshBridge {
    private MeshBridge() {}
    static final int PER_RUN = 4, MAX_ATTEMPTS = 3, REMEMBERED = 400;
    static final long EVERY_MS = 30_000L;

    /** Which carried packets to hand over now: unexpired, not handed over before, not out of tries, in queue order. */
    static List<String> pending(List<JSONObject> carried, Set<String> done, Map<String, Integer> attempts, long nowMs) {
        List<String> out = new ArrayList<>();
        for (JSONObject envelope : carried) {
            if (out.size() >= PER_RUN) break;
            String id = envelope.optString("id");
            JSONObject data = envelope.optJSONObject("data");
            long expires = data == null ? 0 : data.optLong("expires_ms", 0);
            if (id.isEmpty() || expires <= nowMs || done.contains(id) || attempts.getOrDefault(id, 0) >= MAX_ATTEMPTS) continue;
            out.add(id);
        }
        return out;
    }
    static boolean due(long lastRunMs, long nowMs) { return nowMs - lastRunMs >= EVERY_MS || nowMs < lastRunMs; }
}
