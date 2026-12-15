package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** On-device translation (owner, 10 Dec): only pinned, well-formed model files; the route goes through English. */
public class TranslateModelsTest {
    private static final String A = "a".repeat(64), B = "b".repeat(64), C = "c".repeat(64);
    private static final long CHUNK = 1024 * 1024;

    private static JSONObject file(String name, String sha, long size) throws Exception { return new JSONObject().put("name", name).put("sha256", sha).put("size", size); }
    private static JSONObject files(String pair) throws Exception {
        return new JSONObject().put("version", "2.0")
            .put("model", file("model." + pair + ".intgemm.alphas.bin", A, 100))
            .put("lex", file("lex.50.50." + pair + ".s2t.bin", B, 50))
            .put("vocab", file("vocab." + pair + ".spm", C, 25));
    }
    private static String list(JSONObject pairs) throws Exception { return new JSONObject().put("chunk", CHUNK).put("pairs", pairs).toString(); }

    @Test public void manifestKeepsOnlyPinnedWellFormedPairs() throws Exception {
        JSONObject raw = new JSONObject()
            .put("es_en", files("esen"))
            .put("en_fr", files("enfr").put("qualityModel", file("qualityModel.enfr.bin", A, 9)))
            .put("en_zh-Hans", files("enzh"))
            .put("en_ja", files("enja").put("srcvocab", file("srcvocab.enja.spm", C, 5)).put("trgvocab", file("trgvocab.enja.spm", C, 5)))
            .put("en_ko", new JSONObject().put("model", file("model.enko.bin", A, 1)).put("lex", file("lex.enko.bin", B, 1)).put("srcvocab", file("srcvocab.enko.spm", C, 5)).put("trgvocab", file("trgvocab.enko.spm", C, 5)))
            .put("../x", files("esen"))
            .put("esen", files("esen"))
            .put("de_en", new JSONObject().put("model", file("model.deen.intgemm.alphas.bin", A, 1)))
            .put("ru_en", files("ruen").put("vocab", file("vocab.ruen.spm", "nothex", 1)))
            .put("it_en", files("iten").put("model", file("model.iten.intgemm.alphas.bin", A, 999L * 1024 * 1024)))
            .put("pt_en", files("pten").put("model", file("../model.pten.bin", A, 10)))
            .put("pl_en", files("plen").put("lex", file("model.plen.bin", B, 10)));
        JSONObject m = TranslateModels.manifest(list(raw));
        assertTrue(m.has("es_en"));
        assertTrue("an extra optional file is ignored, the pair kept", m.has("en_fr"));
        assertFalse(m.getJSONObject("en_fr").has("qualityModel"));
        assertTrue("script codes", m.has("en_zh-Hans"));
        assertTrue("separate vocabularies", m.has("en_ko"));
        assertFalse("one shared vocabulary or two separate, never both", m.has("en_ja"));
        assertFalse("not a language pair", m.has("../x"));
        assertFalse("old spelling", m.has("esen"));
        assertFalse("incomplete", m.has("de_en"));
        assertFalse("bad fingerprint", m.has("ru_en"));
        assertFalse("too large", m.has("it_en"));
        assertFalse("a file name can't leave the folder", m.has("pt_en"));
        assertFalse("a file name must match its role", m.has("pl_en"));
        try { TranslateModels.manifest(new JSONObject().put("pairs", raw).toString()); fail("no piece size"); } catch (Exception expected) { }
    }

    @Test public void routeIsDirectOrThroughEnglish() throws Exception {
        JSONObject m = TranslateModels.manifest(list(new JSONObject().put("es_en", files("esen")).put("en_fr", files("enfr")).put("en_es", files("enes")).put("en_zh-Hant", files("enzh")).put("nb_en", files("nben"))));
        assertEquals(new JSONArray().put("es_en").toString(), TranslateModels.route(m, "es", "en").toString());
        assertEquals(new JSONArray().put("es_en").put("en_fr").toString(), TranslateModels.route(m, "es", "fr").toString());
        assertEquals(new JSONArray().put("es_en").put("en_fr").toString(), TranslateModels.route(m, "es-MX", "fr_CA").toString());
        assertEquals(new JSONArray().put("en_zh-Hant").toString(), TranslateModels.route(m, "en", "zh-TW").toString());
        assertEquals(0, TranslateModels.route(m, "en", "zh-CN").length());
        assertEquals(new JSONArray().put("nb_en").toString(), TranslateModels.route(m, "no", "en-US").toString());
        assertEquals(0, TranslateModels.route(m, "de", "fr").length());
        assertEquals(0, TranslateModels.route(m, "es", "es").length());
        assertEquals(0, TranslateModels.route(m, "#chunk", "en").length());
        assertEquals(0, TranslateModels.route(m, "", "en").length());
        assertEquals(350, TranslateModels.downloadSize(m, new JSONArray().put("es_en").put("en_fr")));
    }

    @Test public void fingerprints() throws Exception {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", TranslateModels.hex(TranslateModels.sha256("abc".getBytes())));
    }

    private static byte[] bytes(int n, int seed) { byte[] b = new byte[n]; new java.util.Random(seed).nextBytes(b); return b; }
    private static JSONObject real(byte[] model, byte[] lex, byte[] vocab) throws Exception {
        return new JSONObject().put("es_en", new JSONObject()
            .put("model", file("model.esen.intgemm.alphas.bin", TranslateModels.hex(TranslateModels.sha256(model)), model.length))
            .put("lex", file("lex.50.50.esen.s2t.bin", TranslateModels.hex(TranslateModels.sha256(lex)), lex.length))
            .put("vocab", file("vocab.esen.spm", TranslateModels.hex(TranslateModels.sha256(vocab)), vocab.length)));
    }

    @Test public void downloadsInPiecesAndKeepsOnlyExactFiles() throws Exception {
        File root = Files.createTempDirectory("tmodels").toFile();
        byte[] model = bytes((int) (2 * CHUNK + 777), 1), lex = bytes((int) CHUNK, 2), vocab = bytes(900, 3);
        JSONObject m = TranslateModels.manifest(list(real(model, lex, vocab)));
        String ms = m.getJSONObject("es_en").getJSONObject("model").getString("sha256"), ls = m.getJSONObject("es_en").getJSONObject("lex").getString("sha256"), vs = m.getJSONObject("es_en").getJSONObject("vocab").getString("sha256");
        List<String> asked = new ArrayList<>();
        TranslateModels.Source good = url -> {
            asked.add(url);
            assertTrue(url.startsWith(TranslateModels.BASE));
            String[] p = url.substring(TranslateModels.BASE.length()).split("\\.");
            byte[] whole = p[0].equals(ms) ? model : p[0].equals(ls) ? lex : vocab; int i = Integer.parseInt(p[1]);
            return new ByteArrayInputStream(Arrays.copyOfRange(whole, (int) (i * CHUNK), (int) Math.min(whole.length, (i + 1) * CHUNK)));
        };
        long[] done = {0}; long[] last = {0};
        TranslateModels.download(root, m, "es_en", (d, t) -> last[0] = d, done, model.length + lex.length + vocab.length, good);
        assertEquals(Arrays.asList(TranslateModels.BASE + ms + ".0", TranslateModels.BASE + ms + ".1", TranslateModels.BASE + ms + ".2", TranslateModels.BASE + ls + ".0", TranslateModels.BASE + vs + ".0"), asked);
        assertEquals(model.length + lex.length + vocab.length, last[0]);
        JSONObject installed = TranslateModels.installed(root, m);
        assertTrue(installed.has("es_en"));
        assertArrayEquals(model, Files.readAllBytes(new File(root, "es_en/model.esen.intgemm.alphas.bin").toPath()));
        assertFalse(new File(root, "es_en.part").exists());

        // After an app update with different pins, the older set no longer counts and downloads again.
        JSONObject newer = TranslateModels.manifest(list(real(bytes((int) (2 * CHUNK + 777), 9), lex, vocab)));
        assertEquals(0, TranslateModels.installed(root, newer).length());
        // A file changed on disk no longer counts either.
        Files.write(new File(root, "es_en/vocab.esen.spm").toPath(), new byte[5]);
        assertEquals(0, TranslateModels.installed(root, m).length());
        TranslateModels.remove(root, "es_en");

        // Tampered, short, long and failing downloads keep nothing.
        TranslateModels.Source flipped = url -> { byte[] b = good.open(url).readAllBytes(); if (url.endsWith(ms + ".1")) b[10] ^= 1; return new ByteArrayInputStream(b); };
        TranslateModels.Source cut = url -> { byte[] b = good.open(url).readAllBytes(); return new ByteArrayInputStream(url.endsWith(ms + ".2") ? Arrays.copyOf(b, b.length - 1) : b); };
        TranslateModels.Source padded = url -> { byte[] b = good.open(url).readAllBytes(); return new ByteArrayInputStream(url.endsWith(vs + ".0") ? Arrays.copyOf(b, b.length + 1) : b); };
        TranslateModels.Source endless = url -> new java.io.InputStream() { @Override public int read() { return 7; } };
        TranslateModels.Source broken = url -> { if (url.endsWith(ls + ".0")) throw new Exception("offline"); return good.open(url); };
        for (TranslateModels.Source bad : Arrays.asList(flipped, cut, padded, endless, broken)) {
            try { TranslateModels.download(root, m, "es_en", null, new long[1], 0, bad); fail("kept a wrong download"); } catch (Exception expected) { }
            assertEquals(0, TranslateModels.installed(root, m).length());
            assertFalse(new File(root, "es_en").exists());
            assertFalse(new File(root, "es_en.part").exists());
        }
        TranslateModels.deleteTree(root);
    }

    @Test public void installedListsOnlyFinishedPairs() throws Exception {
        File root = Files.createTempDirectory("tmodels").toFile();
        JSONObject m = TranslateModels.manifest(list(new JSONObject().put("es_en", files("esen"))));
        File done = new File(root, "es_en"); assertTrue(done.mkdirs());
        Files.write(new File(done, "ready.json").toPath(), "{not json".getBytes());
        assertTrue(new File(root, "en_fr.part").mkdirs());
        assertTrue(new File(root, "bad!").mkdirs());
        assertEquals("a damaged record is not installed, and not a crash", 0, TranslateModels.installed(root, m).length());
        try { TranslateModels.remove(root, "../.."); fail("path outside the folder"); } catch (Exception expected) { }
        try { TranslateModels.remove(root, null); fail(); } catch (Exception expected) { }
        TranslateModels.deleteTree(root);
    }

    @Test public void shippedListIsCompleteAndPinned() throws Exception {
        File shipped = new File("src/main/assets/translate/models.json");
        JSONObject m = TranslateModels.manifest(new String(Files.readAllBytes(shipped.toPath()), java.nio.charset.StandardCharsets.UTF_8));
        JSONObject raw = new JSONObject(new String(Files.readAllBytes(shipped.toPath()), java.nio.charset.StandardCharsets.UTF_8)).getJSONObject("pairs");
        assertEquals("every shipped direction passes the checks", raw.length(), m.length() - 1);
        assertTrue("Mozilla's current list", raw.length() >= 100);
        assertEquals(new JSONArray().put("es_en").put("en_fr").toString(), TranslateModels.route(m, "es", "fr").toString());
        assertEquals(new JSONArray().put("en_zh-Hans").toString(), TranslateModels.route(m, "en", "zh").toString());
        assertTrue(TranslateModels.downloadSize(m, new JSONArray().put("es_en")) > 20_000_000);
        assertTrue(TranslateModels.BASE.startsWith("https://parano1dworld.com/"));
    }

    @Test public void downloadRefusesUnknownPairsBeforeAnyNetwork() throws Exception {
        File root = Files.createTempDirectory("tmodels").toFile();
        JSONObject m = TranslateModels.manifest(list(new JSONObject().put("es_en", files("esen"))));
        TranslateModels.Source none = url -> { throw new AssertionError("asked the network for " + url); };
        try { TranslateModels.download(root, m, "xx_en", null, new long[1], 0, none); fail(); } catch (Exception expected) { assertTrue(expected.getMessage().contains("isn't available")); }
        try { TranslateModels.download(root, m, "../e", null, new long[1], 0, none); fail(); } catch (Exception expected) { }
        try { TranslateModels.download(root, m, "#chunk", null, new long[1], 0, none); fail(); } catch (Exception expected) { }
        TranslateModels.deleteTree(root);
    }
}
