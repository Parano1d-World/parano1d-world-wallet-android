package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * Parano1d Names (@name; called NOID Names until 20 Dec), as iOS 116/122 (NoidNames.swift): a username held as an NFT. Android only shows names and sends to
 * them; it never sells them. The website's resolver (GET /api/names/&lt;name&gt;) is only a pointer: a name is used only
 * after this phone's own verified State shows the holder holding that collection, serial and metadata hash.
 */
final class NoidNames {
    private NoidNames() {}

    /**
     * 20 Dec (the design notes): the one collection whose NFTs are names, pinned in code.
     * The resolver's /api/names/status may name another ID; that only means a future change, which needs an app update.
     */
    static final String OFFICIAL_COLLECTION = "abf6b83f460d38388ebb04499c82d081aba79f6d6aa97d089eb0ff569449ec23";
    /** Retired collections: never names, never pictures from the names service, never @ sends. Their NFTs are ordinary NFTs. */
    static final java.util.Set<String> RETIRED_COLLECTIONS = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList(
        "9226462e7c871481368f5679458d437514fe67b369ce7f76ab3a2cdec2a5d73c",   // old NOID Names (its names were released)
        "212640a5fa1d36102074c4410cbb70017d411ac8337a3fdb06cf84655091849b"))); // created by mistake, no names
    static boolean official(String collection) { return OFFICIAL_COLLECTION.equals(collection == null ? null : collection.toLowerCase(Locale.ROOT)); }
    /** A collection a site may ask this wallet to burn from (iOS 122): the names collection or a retired one. Nothing else. */
    static boolean burnable(String collection) {
        String c = collection == null ? "" : collection.toLowerCase(Locale.ROOT);
        return OFFICIAL_COLLECTION.equals(c) || RETIRED_COLLECTIONS.contains(c);
    }

    /** "@Neo", "neo" → "neo". a–z, 0–9 and _, 3–20 characters, no _ at either end or twice in a row; else null. */
    static String normalize(String input) {
        if (input == null) return null;
        String text = input.trim().toLowerCase(Locale.ROOT);
        if (text.startsWith("@")) text = text.substring(1);
        if (text.length() < 3 || text.length() > 20 || text.startsWith("_") || text.endsWith("_") || text.contains("__")) return null;
        for (int i = 0; i < text.length(); i++) { char c = text.charAt(i); if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_')) return null; }
        return text;
    }
    /** Text typed as a name rather than an address: it starts with @, or it is a plain valid name not starting "o1". */
    static String typedName(String input) {
        if (input == null) return null;
        String text = input.trim();
        if (WalletKeys.validAddress(text)) return null;
        if (!text.startsWith("@") && text.toLowerCase(Locale.ROOT).startsWith("o1")) return null;
        return normalize(text);
    }
    /** The website's look-alike folding (rn/m, vv/w, cl/d, 0/o, 1/i/l, 5/s, 8/b, _ removed). */
    static String fold(String name) {
        String text = name.toLowerCase(Locale.ROOT).replace("rn", "m").replace("vv", "w").replace("cl", "d");
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            switch (c) {
                case '0': out.append('o'); break;
                case '1': case 'i': out.append('l'); break;
                case '5': out.append('s'); break;
                case '8': out.append('b'); break;
                case '_': break;
                default: out.append(c);
            }
        }
        return out.toString();
    }
    static String tier(String name) {
        int n = name.length();
        return n == 3 ? "Legendary" : n == 4 ? "Epic" : n <= 6 ? "Rare" : "Common";
    }
    static boolean hex64(String s) { return s != null && s.matches("[0-9a-f]{64}"); }

    /**
     * The resolver's answer for the name asked, or null when anything is missing or malformed.
     * Throws "notfound" (as a message) when the name has no holder (unregistered, or moved to a holder not seen yet).
     */
    static JSONObject record(JSONObject body, String asked) throws Exception {
        if (body == null) return null;
        if (!(body.opt("holder") instanceof String)) throw new Exception("notfound");
        String name = body.optString("name"), holder = body.optString("holder");
        String hash = body.optString("metadata_hash").toLowerCase(Locale.ROOT), collection = body.optString("collection_id").toLowerCase(Locale.ROOT);
        if (!name.equals(asked) || !WalletKeys.validAddress(holder) || !hex64(hash) || !hex64(collection)) return null;
        // 20 Dec: a name is only ever read from the pinned collection; a retired or unknown one throws "collection".
        if (!official(collection)) throw new Exception("collection");
        Object s = body.opt("serial");
        String serial = s instanceof String && ((String) s).matches("[0-9]{1,20}") ? (String) s
            : s instanceof Integer || s instanceof Long ? String.valueOf(((Number) s).longValue()) : null;
        if (serial == null || serial.startsWith("-")) return null;
        Object since = body.opt("since_height");
        long sinceHeight = since instanceof Number && ((Number) since).longValue() > 0 ? ((Number) since).longValue() : 0;
        Object image = body.opt("image");
        String imageHash = image instanceof String ? (String) image : image instanceof JSONObject ? ((JSONObject) image).optString("hash") : "";
        imageHash = imageHash == null ? "" : imageHash.toLowerCase(Locale.ROOT);
        Object animation = body.opt("animation");
        String animationHash = animation instanceof String ? (String) animation : animation instanceof JSONObject ? ((JSONObject) animation).optString("hash") : "";
        animationHash = animationHash == null ? "" : animationHash.toLowerCase(Locale.ROOT);
        JSONObject out = new JSONObject().put("name", name).put("holder", holder).put("serial", serial).put("since_height", sinceHeight)
            .put("metadata_hash", hash).put("collection_id", collection).put("tier", tier(name));
        if (hex64(imageHash)) out.put("image_hash", imageHash);
        if (hex64(animationHash)) out.put("animation_hash", animationHash);
        return out;
    }

    /** True when this phone's verified holdings for the holder contain exactly that NFT (collection, serial, metadata hash). */
    static boolean held(JSONArray items, JSONObject record) {
        if (items == null || record == null) return false;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            String type = item.optString("type", "nft");
            if (!"nft".equals(type)) continue;
            String owner = item.optString("owner", "");
            if (!owner.isEmpty() && !owner.equals(record.optString("holder"))) continue;
            String collection = item.optString("collection_id", item.optString("collection", "")).toLowerCase(Locale.ROOT);
            String serial = String.valueOf(item.opt("serial"));
            String hash = item.optString("metadata_hash").toLowerCase(Locale.ROOT);
            if (collection.equals(record.optString("collection_id")) && serial.equals(record.optString("serial")) && hash.equals(record.optString("metadata_hash"))) return true;
        }
        return false;
    }

    /** The picture's bytes are used only if their SHA-256 equals the hash the record names (as iOS). */
    static boolean pictureMatches(byte[] bytes, String hash) {
        if (bytes == null || !hex64(hash)) return false;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b));
            return hex.toString().equals(hash);
        } catch (Exception e) { return false; }
    }
    static String utf8(byte[] b) { return new String(b, StandardCharsets.UTF_8); }
    /**
     * 19 Dec (website outage note, iOS 118): a 404 means "no one holds this name" only when the resolver itself answers
     * in JSON. An HTML error page (a host or quota outage) is "can't be looked up right now", never "not registered".
     */
    static boolean resolverSaysNotFound(int code, byte[] body) {
        if (code != 404 || body == null || body.length == 0) return false;
        try { new JSONObject(utf8(body).trim()); return true; } catch (Exception notJson) { return false; }
    }

    /**
     * 19 Dec (handoff-all-1219-names-common-walletpay-history §4, as iOS 119): the explorer row's names hint
     * {name, serial, party}, cleaned. Only well-formed fields are kept; null when there is no valid name.
     */
    static JSONObject nameTx(JSONObject raw) throws Exception {
        if (raw == null) return null;
        String name = normalize(raw.optString("name", ""));
        if (name == null) return null;
        JSONObject out = new JSONObject().put("name", name);
        Object s = raw.opt("serial");
        String serial = s instanceof String && ((String) s).matches("[1-9][0-9]{0,15}") ? (String) s
            : (s instanceof Integer || s instanceof Long) && ((Number) s).longValue() > 0 ? String.valueOf(((Number) s).longValue()) : null;
        if (serial != null) out.put("serial", serial);
        String party = raw.optString("party", "");
        if (party.equals("koajent") || party.equals("team") || party.equals("miners")) out.put("party", party);
        return out;
    }
    static final java.util.Set<String> HISTORY_KINDS = new java.util.HashSet<>(java.util.Arrays.asList("name_order", "name_refund", "name_fee", "name_received"));
    /**
     * The names card for one explorer row, or null. A row is a names card only when the money moved the way its kind says
     * (iOS 119): an order is money out, a refund or a fee share is money in, a received name needs a name and a serial.
     * Amounts come only from the row itself.
     */
    static JSONObject historyCard(String kind, JSONObject nameTx, long received, long spent, String paidMicro) throws Exception {
        if (!HISTORY_KINDS.contains(kind) || nameTx == null) return null;
        JSONObject out = new JSONObject().put("kind", kind).put("name", nameTx.getString("name"));
        if (nameTx.has("serial")) out.put("serial", nameTx.getString("serial"));
        switch (kind) {
            case "name_order": {
                if (spent <= received) return null;
                long total = spent - received;
                out.put("total_micro", Long.toString(total));
                long paid = paidMicro != null && paidMicro.matches("[0-9]{1,18}") ? Long.parseLong(paidMicro) : -1;
                if (paid > 0 && paid <= total) out.put("paid_micro", Long.toString(paid)).put("fee_micro", Long.toString(total - paid));
                return out;
            }
            case "name_refund":
                if (received <= spent) return null;
                return out.put("amount_micro", Long.toString(received - spent));
            case "name_fee":
                if (received <= spent || !nameTx.has("party")) return null;
                return out.put("amount_micro", Long.toString(received - spent)).put("party", nameTx.getString("party"));
            default: // name_received: the NFT arrived; no NOID left this wallet for it
                if (!nameTx.has("serial") || spent > received) return null;
                return out;
        }
    }
}
