package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Private chat requests (iOS 58/254 and 60/256: request, accept, withdraw).
 *
 * A request is an ordinary end-to-end encrypted direct message whose text is the requester's signed contact
 * invitation under a fixed title, so every Parano1d wallet can carry it. Nothing is trusted from the text alone:
 * - Approving checks that the invitation is valid and belongs to the exact identity and key that signed the message.
 * - The requester's phone saves the other person only when an "accepted" message answers a request this phone sent
 *   to that same identity and key. A message can never add itself as a contact.
 */
final class ChatRequests {
    private ChatRequests() {}

    static final String REQUEST = "Private chat request";
    static final String ACCEPTED = "Private chat accepted";
    static final String WITHDRAWN = "Private chat request withdrawn";
    static final long EXPIRES_MS = 30L * 24 * 60 * 60 * 1000;
    static final int NOTE_MAX = 200, PENDING_MAX = 200;

    static String title(String kind) { return kind.equals("request") ? REQUEST : kind.equals("accepted") ? ACCEPTED : WITHDRAWN; }

    static String compose(String kind, String note, String invitation) {
        String cleaned = note == null ? "" : note.trim();
        if (cleaned.length() > NOTE_MAX) cleaned = cleaned.substring(0, cleaned.offsetByCodePoints(0, Math.min(NOTE_MAX, cleaned.codePointCount(0, cleaned.length()))));
        return cleaned.isEmpty() ? title(kind) + "\n\n" + invitation : title(kind) + "\n\n" + cleaned + "\n\n" + invitation;
    }

    /** {kind, note, invitation} for a request, acceptance or withdrawal; null for any other text. */
    static JSONObject parse(String text) {
        try {
            if (text == null) return null;
            String[] lines = text.trim().split("\n", -1);
            if (lines.length < 3) return null;
            String first = lines[0].trim(), last = lines[lines.length - 1].trim();
            String kind = first.equals(REQUEST) ? "request" : first.equals(ACCEPTED) ? "accepted" : first.equals(WITHDRAWN) ? "withdrawn" : null;
            if (kind == null || last.contains(" ") || last.length() > 4096 || !last.startsWith("paramo1d://contact/")) return null;
            StringBuilder note = new StringBuilder();
            for (int i = 1; i < lines.length - 1; i++) { if (note.length() > 0) note.append('\n'); note.append(lines[i]); }
            return new JSONObject().put("kind", kind).put("note", note.toString().trim()).put("invitation", last);
        } catch (Exception unreadable) { return null; }
    }

    /** The signed public card fields only (what sealing takes), or null when something is missing. */
    static JSONObject card(JSONObject raw) {
        try {
            if (raw == null) return null;
            String id = raw.optString("id"), box = raw.optString("box_key"), address = raw.optString("address");
            if (!id.matches("[0-9a-f]{64}") || box.isEmpty() || address.isEmpty()) return null;
            return new JSONObject().put("id", id).put("name", raw.optString("name")).put("address", address).put("box_key", box);
        } catch (Exception bad) { return null; }
    }

    // ---- Requests this phone sent (data.chat_requests_sent: [{card, sent_ms}]) -------------------

    static JSONArray pending(JSONObject data, long now) throws Exception {
        JSONArray list = data.optJSONArray("chat_requests_sent"), live = new JSONArray();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && card(item.optJSONObject("card")) != null && now - item.optLong("sent_ms") < EXPIRES_MS && item.optLong("sent_ms") <= now + 60_000) live.put(item);
        }
        data.put("chat_requests_sent", live);
        return live;
    }
    static JSONObject pendingCard(JSONObject data, String id, long now) throws Exception {
        JSONArray list = pending(data, now);
        for (int i = 0; i < list.length(); i++) if (list.getJSONObject(i).getJSONObject("card").getString("id").equals(id)) return list.getJSONObject(i).getJSONObject("card");
        return null;
    }
    static void addPending(JSONObject data, JSONObject card, long now) throws Exception {
        remove(data, card.getString("id"));
        JSONArray list = pending(data, now);
        list.put(new JSONObject().put("card", card).put("sent_ms", now));
        while (list.length() > PENDING_MAX) list.remove(0);
    }
    static boolean remove(JSONObject data, String id) throws Exception {
        JSONArray list = data.optJSONArray("chat_requests_sent"), kept = new JSONArray(); boolean removed = false;
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && item.optJSONObject("card") != null && item.getJSONObject("card").optString("id").equals(id)) removed = true; else if (item != null) kept.put(item);
        }
        data.put("chat_requests_sent", kept);
        return removed;
    }

    /** The two matching rules: the invitation's identity and key must equal the signing card's. */
    static boolean matches(JSONObject contact, JSONObject signer) {
        return contact != null && signer != null && contact.optString("id").equals(signer.optString("id"))
            && !contact.optString("box_key").isEmpty() && contact.optString("box_key").equals(signer.optString("box_key"));
    }

    /** The newest request-type message from that sender decides what Requests shows: a withdrawal hides Accept. */
    static String latestKind(JSONArray messages) {
        String kind = null; long newest = Long.MIN_VALUE;
        for (int i = 0; messages != null && i < messages.length(); i++) {
            JSONObject m = messages.optJSONObject(i); if (m == null) continue;
            JSONObject message = m.optJSONObject("message");
            JSONObject parsed = message == null || !message.optString("type").equals("text") ? null : parse(message.optString("text"));
            if (parsed != null && m.optLong("created_ms") >= newest) { newest = m.optLong("created_ms"); kind = parsed.optString("kind"); }
        }
        return kind;
    }
}
