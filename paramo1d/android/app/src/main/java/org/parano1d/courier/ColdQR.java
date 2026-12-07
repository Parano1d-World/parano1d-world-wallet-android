package org.parano1d.courier;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * iOS 61 `ColdQR`: the air-gapped cold wallet's QR transport, byte-compatible with the iPhone.
 * Frames: "P1C1/<8 hex session>/<index from 1>/<count>/<base64 of up to 420 bytes>", at most 900 frames.
 * The joined payload is the 32-byte SHA-256 of the body, then the body (JSON with sorted keys, "v": 1).
 */
final class ColdQR {
    private ColdQR() {}
    static final String TAG = "P1C1";
    static final int CHUNK = 420, MAX_FRAMES = 900;

    static String newSession() { byte[] b = new byte[4]; new java.security.SecureRandom().nextBytes(b); return hex(b); }
    static String hex(byte[] bytes) { StringBuilder s = new StringBuilder(); for (byte b : bytes) s.append(String.format(java.util.Locale.ROOT, "%02x", b & 255)); return s.toString(); }
    static byte[] unhex(String text) {
        if (text == null || text.length() % 2 != 0 || !text.matches("[0-9a-fA-F]*")) throw new IllegalArgumentException("Invalid hex");
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        return out;
    }
    private static byte[] sha256(byte[] data) { try { return MessageDigest.getInstance("SHA-256").digest(data); } catch (Exception e) { throw new IllegalStateException(e); } }

    /** Frames for `body`; empty when it is too large or the session is malformed. */
    static List<String> frames(byte[] body, String session) {
        List<String> out = new ArrayList<>();
        if (session == null || !session.matches("[0-9a-fA-F]{8}")) return out;
        byte[] digest = sha256(body), payload = new byte[32 + body.length];
        System.arraycopy(digest, 0, payload, 0, 32); System.arraycopy(body, 0, payload, 32, body.length);
        int count = Math.max(1, (payload.length + CHUNK - 1) / CHUNK);
        if (count > MAX_FRAMES) return out;
        for (int i = 0; i < count; i++) {
            int start = i * CHUNK, end = Math.min(payload.length, start + CHUNK);
            out.add(TAG + "/" + session + "/" + (i + 1) + "/" + count + "/" + java.util.Base64.getEncoder().encodeToString(Arrays.copyOfRange(payload, start, end)));
        }
        return out;
    }
    static List<String> frames(JSONObject json, String session) { return frames(canonical(json).getBytes(StandardCharsets.UTF_8), session); }

    /** JSON with sorted keys and no spaces, like iOS JSONSerialization .sortedKeys. */
    static String canonical(Object value) {
        if (value instanceof JSONObject) {
            JSONObject object = (JSONObject) value; TreeSet<String> keys = new TreeSet<>();
            for (Iterator<String> it = object.keys(); it.hasNext(); ) keys.add(it.next());
            StringBuilder s = new StringBuilder("{"); boolean first = true;
            for (String key : keys) { if (!first) s.append(','); first = false; s.append(JSONObject.quote(key)).append(':').append(canonical(object.opt(key))); }
            return s.append('}').toString();
        }
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value; StringBuilder s = new StringBuilder("[");
            for (int i = 0; i < array.length(); i++) { if (i > 0) s.append(','); s.append(canonical(array.opt(i))); }
            return s.append(']').toString();
        }
        if (value instanceof String) return JSONObject.quote((String) value);
        if (value == null || value == JSONObject.NULL) return "null";
        return String.valueOf(value);
    }

    /** FROZEN (decision 6 Dec, the design notes): format 1 is the frame layout plus messages
     *  with "v": 1. It never changes; anything new is a higher number added beside it. ColdQRTest pins the bytes with
     *  iOS's own test values, and its expected values must never be edited. */
    static final int FORMAT = 1;
    /** Every format this build reads and writes. A signer announces this list in its address code. */
    static final int[] SPEAKS = {1};
    static final String NEWER_NOTE = "This code is from a newer wallet version than this phone reads. Nothing was signed or sent. Update this phone's app to continue.";
    /** The format to use with a cold phone that announced `theirs`. Signers from before 6 Dec announce nothing: format 1. */
    static int agreed(JSONArray theirs) {
        int best = -1;
        if (theirs == null) return FORMAT;
        for (int i = 0; i < theirs.length(); i++) { int v = theirs.optInt(i, -1); for (int mine : SPEAKS) if (v == mine && v > best) best = v; }
        return best < 0 ? FORMAT : best;
    }
    static JSONArray speaks() { JSONArray list = new JSONArray(); for (int v : SPEAKS) list.put(v); return list; }
    /** True when a complete message is from a newer format than this build reads. */
    static boolean newer(byte[] body) {
        if (body == null || body.length > 1_200_000) return false;
        try { Object v = new JSONObject(new String(body, StandardCharsets.UTF_8)).opt("v"); return v instanceof Number && ((Number) v).intValue() > FORMAT; }
        catch (Exception bad) { return false; }
    }
    /** A completed message of the expected kind, or null. Fields added later are ignored. */
    static JSONObject message(byte[] body, String kind) {
        if (body == null || body.length > 1_200_000) return null;
        try {
            JSONObject object = new JSONObject(new String(body, StandardCharsets.UTF_8));
            Object v = object.opt("v");
            return v instanceof Number && ((Number) v).intValue() == FORMAT && ((Number) v).doubleValue() == FORMAT && kind.equals(object.optString("kind")) ? object : null;
        } catch (Exception bad) { return null; }
    }

    /** Collects the frames of one session; a frame from a different session starts over with that session. */
    static final class Assembler {
        static final int IGNORED = 0, PROGRESS = 1, DONE = 2, FAILED = 3;
        String session = ""; int total; final Map<Integer, byte[]> parts = new HashMap<>();
        byte[] body; String reason;
        int have() { return parts.size(); }
        void reset() { session = ""; total = 0; parts.clear(); body = null; reason = null; }
        int add(String text) {
            if (text == null) return IGNORED;
            String[] fields = text.split("/", 5);
            if (fields.length != 5 || !TAG.equals(fields[0])) return IGNORED;
            String id = fields[1]; int index, count; byte[] data;
            try { index = Integer.parseInt(fields[2]); count = Integer.parseInt(fields[3]); data = java.util.Base64.getDecoder().decode(fields[4]); }
            catch (Exception damaged) { reason = "This QR code is damaged."; return FAILED; }
            if (!id.matches("[0-9a-fA-F]{8}") || count < 1 || count > MAX_FRAMES || index < 1 || index > count || data.length == 0 || data.length > CHUNK) { reason = "This QR code is damaged."; return FAILED; }
            if (!id.equals(session) || count != total) { session = id; total = count; parts.clear(); }
            parts.put(index, data);
            if (parts.size() != total) return PROGRESS;
            java.io.ByteArrayOutputStream joined = new java.io.ByteArrayOutputStream();
            for (int i = 1; i <= total; i++) { byte[] piece = parts.get(i); if (piece == null) return PROGRESS; joined.write(piece, 0, piece.length); }
            byte[] payload = joined.toByteArray();
            if (payload.length <= 32) { reset(); reason = "This QR code is damaged."; return FAILED; }
            byte[] content = Arrays.copyOfRange(payload, 32, payload.length);
            if (!MessageDigest.isEqual(sha256(content), Arrays.copyOfRange(payload, 0, 32))) { reset(); reason = "The scan didn't match. Scan again."; return FAILED; }
            body = content; return DONE;
        }
    }
}
