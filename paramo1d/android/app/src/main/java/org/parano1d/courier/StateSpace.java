package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 16 Dec (iOS 107/108, owner: "a live map" for Combine coins): the network's coin table by section, from this phone's
 * own installed, verified State. Shown only when every count is a whole number and they add up to the verified
 * header's live-slot count; a read-only observation that never decides anything.
 */
final class StateSpace {
    private StateSpace() { }

    static JSONObject checked(JSONObject read) throws Exception {
        if (read == null || !read.optBoolean("verified")) throw new Exception("The section map is not verified.");
        JSONArray segments = read.optJSONArray("segments");
        long active = read.optLong("active_slot_count", -1), size = read.optLong("segment_size", 0);
        int logSlots = read.optInt("log_slots", -1);
        if (segments == null || segments.length() == 0 || active < 0 || size <= 0 || logSlots < 0 || logSlots > 32)
            throw new Exception("The section map is not verified.");
        if ((long) segments.length() * size != (1L << logSlots)) throw new Exception("The section map is not verified.");
        long total = 0;
        for (int i = 0; i < segments.length(); i++) {
            long count = segments.optLong(i, -1);
            if (count < 0 || count > size || !(segments.get(i) instanceof Number)) throw new Exception("The section map is not verified.");
            total += count;
        }
        if (total != active) throw new Exception("The section map is not verified.");
        String hash = read.optString("block_hash");
        if (!hash.matches("[0-9a-f]{64}")) throw new Exception("The section map is not verified.");
        return new JSONObject().put("installed", true).put("height", read.optLong("height")).put("block_hash", hash)
            .put("log_slots", logSlots).put("capacity", String.valueOf(1L << logSlots)).put("active_slot_count", active)
            .put("segment_size", size).put("segments", segments).put("verified", true);
    }
}
