package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * On-device chat translation (owner, 10 Dec: Mozilla's open models, nothing sent to a translation service).
 * Message text never leaves the phone: the translation engine runs in the app's own page on files kept here.
 * Only the model files are downloaded, once, after the person agrees, from parano1dworld.com. They are the files
 * Firefox itself uses (Mozilla's published list), and each one must match the SHA-256 and size pinned in
 * assets/translate/models.json before it is kept. Large files come in fixed-size pieces (BASE + sha256 + "." + n)
 * and are checked as a whole.
 */
final class TranslateModels {
    private TranslateModels() {}

    static final String BASE = "https://parano1dworld.com/translate-models/v2/";
    static final long MAX_FILE = 80L * 1024 * 1024;
    static final String[] ROLES = {"model", "lex", "vocab", "srcvocab", "trgvocab"};
    private static final Pattern LANG = Pattern.compile("^[a-z]{2,3}(-[A-Z][a-z]{3})?$");
    private static final Pattern NAME = Pattern.compile("^(model|lex|vocab|srcvocab|trgvocab)\\.[A-Za-z0-9.]{1,60}\\.(bin|spm)$");
    private static final Pattern HEX = Pattern.compile("^[0-9a-f]{64}$");

    private static final okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(10, TimeUnit.MINUTES).build();

    static boolean pair(String key) {
        if (key == null) return false;
        String[] p = key.split("_", -1);
        return p.length == 2 && LANG.matcher(p[0]).matches() && LANG.matcher(p[1]).matches();
    }

    /** The codes Android and the page use, as Mozilla's list names them. */
    static String language(String tag) {
        if (tag == null) return "";
        String t = tag.trim().replace('_', '-');
        String lower = t.toLowerCase(Locale.ROOT);
        String base = lower.split("-", 2)[0];
        if (base.equals("zh")) return lower.contains("hant") || lower.endsWith("-tw") || lower.endsWith("-hk") || lower.endsWith("-mo") ? "zh-Hant" : "zh-Hans";
        switch (base) { case "iw": return "he"; case "in": return "id"; case "no": return "nb"; case "fil": return "tl"; default: return base; }
    }

    /** The pinned list: "from_to" -> {model, lex, vocab | srcvocab + trgvocab}, each {name, sha256, size}. Anything not well-formed is left out. */
    static JSONObject manifest(String json) throws Exception {
        JSONObject in = new JSONObject(json), out = new JSONObject();
        long chunk = in.optLong("chunk", 0);
        if (chunk < 1024 * 1024 || chunk > 24L * 1024 * 1024) throw new Exception("Bad translation list.");
        JSONObject pairs = in.getJSONObject("pairs");
        for (java.util.Iterator<String> it = pairs.keys(); it.hasNext(); ) {
            String key = it.next();
            if (!pair(key)) continue;
            JSONObject files = pairs.optJSONObject(key), kept = new JSONObject();
            if (files == null) continue;
            boolean bad = false;
            for (String role : ROLES) {
                JSONObject f = files.optJSONObject(role);
                if (f == null) continue;
                String name = f.optString("name"); long size = f.optLong("size", -1);
                if (!NAME.matcher(name).matches() || !name.startsWith(role + ".") || !HEX.matcher(f.optString("sha256")).matches() || size <= 0 || size > MAX_FILE) { bad = true; break; }
                kept.put(role, new JSONObject().put("name", name).put("sha256", f.getString("sha256")).put("size", size));
            }
            boolean one = kept.has("vocab"), two = kept.has("srcvocab") && kept.has("trgvocab"), anyTwo = kept.has("srcvocab") || kept.has("trgvocab");
            boolean whole = kept.has("model") && kept.has("lex") && ((one && !anyTwo) || (two && !one));
            if (!bad && whole) out.put(key, kept);
        }
        out.put("#chunk", chunk);
        return out;
    }
    static long chunk(JSONObject manifest) { return manifest.optLong("#chunk"); }

    /** The model directions needed for from -> to: direct, or through English. Empty if none is published. */
    static JSONArray route(JSONObject manifest, String from, String to) {
        JSONArray steps = new JSONArray();
        from = language(from); to = language(to);
        if (from.isEmpty() || to.isEmpty() || from.equals(to)) return steps;
        if (manifest.has(from + "_" + to)) return steps.put(from + "_" + to);
        if (!from.equals("en") && !to.equals("en") && manifest.has(from + "_en") && manifest.has("en_" + to)) return steps.put(from + "_en").put("en_" + to);
        return steps;
    }

    static long downloadSize(JSONObject manifest, JSONArray pairs) throws Exception {
        long total = 0;
        for (int i = 0; i < pairs.length(); i++) {
            JSONObject files = manifest.getJSONObject(pairs.getString(i));
            for (String role : ROLES) if (files.has(role)) total += files.getJSONObject(role).getLong("size");
        }
        return total;
    }

    /**
     * Installed directions, each with its files' names and SHA-256 (the page checks them again when it loads them).
     * Only sets that are still exactly the pinned ones count: after an app update with newer pins, an older set is
     * simply downloaded again.
     */
    static JSONObject installed(File root, JSONObject manifest) throws Exception {
        JSONObject out = new JSONObject();
        File[] dirs = root.listFiles();
        if (dirs == null) return out;
        for (File dir : dirs) {
            File ready = new File(dir, "ready.json");
            if (!pair(dir.getName()) || !ready.isFile() || !manifest.has(dir.getName())) continue;
            try {
                JSONObject have = new JSONObject(read(ready)), want = manifest.getJSONObject(dir.getName());
                boolean same = have.length() == want.length();
                for (String role : ROLES) if (want.has(role)) {
                    JSONObject h = have.optJSONObject(role), w = want.getJSONObject(role);
                    File file = new File(dir, w.getString("name"));
                    if (h == null || !w.getString("sha256").equals(h.optString("sha256")) || !w.getString("name").equals(h.optString("name")) || !file.isFile() || file.length() != w.getLong("size")) same = false;
                }
                if (same) out.put(dir.getName(), have);
            } catch (Exception damaged) { /* left out; it downloads again */ }
        }
        return out;
    }

    interface Progress { void at(long done, long total); }
    interface Source { InputStream open(String url) throws Exception; }

    private static final Source NETWORK = url -> {
        okhttp3.Response response = client.newCall(new okhttp3.Request.Builder().url(url).header("Accept", "application/octet-stream").build()).execute();
        if (!response.isSuccessful() || response.body() == null) { int code = response.code(); response.close(); throw new Exception("The language download isn't available right now (" + code + "). Try again later."); }
        return response.body().byteStream();
    };

    static void download(File root, JSONObject manifest, String pair, Progress progress, long[] done, long total) throws Exception { download(root, manifest, pair, progress, done, total, NETWORK); }

    /** Downloads one direction: every file must match its pinned size and SHA-256, or nothing is kept. */
    static void download(File root, JSONObject manifest, String pair, Progress progress, long[] done, long total, Source source) throws Exception {
        if (!pair(pair) || !manifest.has(pair)) throw new Exception("That language isn't available.");
        JSONObject files = manifest.getJSONObject(pair);
        long chunk = chunk(manifest);
        File dir = new File(root, pair), part = new File(root, pair + ".part");
        deleteTree(part);
        if (!part.mkdirs()) throw new Exception("Couldn't save the language on this phone.");
        long need = 0; for (String role : ROLES) if (files.has(role)) need += files.getJSONObject(role).getLong("size");
        if (root.getUsableSpace() < need + 64L * 1024 * 1024) { deleteTree(part); throw new Exception("Not enough free space on this phone for this language."); }
        JSONObject ready = new JSONObject();
        try {
            for (String role : ROLES) {
                if (!files.has(role)) continue;
                JSONObject meta = files.getJSONObject(role);
                String name = meta.getString("name"), sha = meta.getString("sha256"); long size = meta.getLong("size");
                File out = new File(part, name);
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                long got = 0; int pieces = (int) ((size + chunk - 1) / chunk);
                try (OutputStream file = new FileOutputStream(out)) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int i = 0; i < pieces; i++) {
                        long expect = Math.min(chunk, size - (long) i * chunk), piece = 0;
                        try (InputStream input = source.open(BASE + sha + "." + i)) {
                            int count;
                            while ((count = input.read(buffer)) >= 0) {
                                if (piece + count > expect) throw new Exception("A language file was larger than published. Nothing was kept.");
                                file.write(buffer, 0, count); digest.update(buffer, 0, count); piece += count; got += count; done[0] += count;
                                if (progress != null) progress.at(done[0], total);
                            }
                        }
                        if (piece != expect) throw new Exception("A language file was incomplete. Try again.");
                    }
                }
                if (got != size || !hex(digest.digest()).equals(sha)) throw new Exception("A language file didn't match its published fingerprint. Nothing was kept.");
                ready.put(role, new JSONObject().put("name", name).put("sha256", sha).put("size", size));
            }
            write(new File(part, "ready.json"), ready.toString().getBytes(StandardCharsets.UTF_8));
            deleteTree(dir);
            if (!part.renameTo(dir)) throw new Exception("Couldn't save the language on this phone.");
        } catch (Exception failed) { deleteTree(part); throw failed; }
    }

    static void remove(File root, String pair) throws Exception {
        if (!pair(pair)) throw new Exception("Unknown language.");
        deleteTree(new File(root, pair));
    }

    static byte[] sha256(byte[] data) throws Exception { return MessageDigest.getInstance("SHA-256").digest(data); }
    static String hex(byte[] data) { StringBuilder s = new StringBuilder(); for (byte b : data) s.append(String.format(Locale.ROOT, "%02x", b)); return s.toString(); }
    private static void write(File file, byte[] data) throws Exception { try (OutputStream out = new FileOutputStream(file)) { out.write(data); } }
    private static String read(File file) throws Exception { return new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8); }
    static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
