package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Iterator;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Languages (Dec 2026, to match iOS): the shipped tables and the lookup rules the notifications and dialogs use. */
public class I18nTableTest {
    private static final String[] LANGS = {"es", "zh-Hans", "zh-Hant"};

    private static Path assets() {
        for (String candidate : new String[]{"src/main/assets/i18n", "app/src/main/assets/i18n"}) {
            Path path = Paths.get(candidate);
            if (Files.isDirectory(path)) return path;
        }
        throw new AssertionError("i18n tables not found");
    }

    private static String read(String name) throws Exception { return new String(Files.readAllBytes(assets().resolve(name)), StandardCharsets.UTF_8); }

    private static I18nTable table(String lang) throws Exception { return new I18nTable(lang, read(lang + ".json")); }

    private static TreeSet<String> slots(String s) {
        TreeSet<String> out = new TreeSet<>();
        Matcher m = Pattern.compile("%\\d+\\$s").matcher(s);
        while (m.find()) out.add(m.group());
        return out;
    }

    @Test public void everyStringHasAllThreeLanguages() throws Exception {
        JSONObject es = new JSONObject(read("es.json"));
        for (String lang : LANGS) {
            JSONObject other = new JSONObject(read(lang + ".json"));
            assertEquals(lang + " has a different set of strings", es.length(), other.length());
            for (Iterator<String> keys = es.keys(); keys.hasNext(); ) {
                String key = keys.next();
                assertTrue(lang + " is missing: " + key, other.has(key) && !other.getString(key).trim().isEmpty());
            }
        }
    }

    @Test public void placeholdersMatchInEveryLanguage() throws Exception {
        for (String lang : LANGS) {
            JSONObject table = new JSONObject(read(lang + ".json"));
            for (Iterator<String> keys = table.keys(); keys.hasNext(); ) {
                String key = keys.next(), value = table.getString(key);
                assertEquals(lang + " placeholders differ for: " + key, slots(key), slots(value));
            }
        }
    }

    @Test public void protectedNamesStayInEnglish() throws Exception {
        for (String lang : LANGS) {
            JSONObject table = new JSONObject(read(lang + ".json"));
            for (Iterator<String> keys = table.keys(); keys.hasNext(); ) {
                String key = keys.next(), value = table.getString(key);
                for (String name : new String[]{"Parano1d World", "Wallet Link", "NOID", "Parano1d"})
                    if (key.contains(name)) assertTrue(lang + " dropped " + name + " in: " + key, value.contains(name));
            }
        }
    }

    @Test public void lookups() throws Exception {
        I18nTable es = table("es");
        assertEquals("Ajustes", es.t("Settings"));
        assertEquals("AJUSTES", es.t("SETTINGS"));
        assertEquals("  Ajustes ", es.t("  Settings "));
        assertEquals("Copiar dirección ↗", es.t("Copy address ↗"));
        assertEquals("Verificado en el bloque 322,100.", es.t("Verified at block 322,100."));
        assertEquals("PIN de 6 dígitos incorrecto. Quedan 3 intentos.", es.t("Incorrect 6-digit pin. 3 attempts left."));
        assertEquals("Mover o sincronizar dispositivos", es.t("Move or sync devices"));
        assertEquals("Obtener billeteras de mi otro dispositivo", es.t("Get wallets from my other device"));
        assertEquals("Paso 2 de 3", es.t("Step 2 of 3"));
        assertEquals("1 billetera", es.t("1 wallet"));
        assertEquals("3 billeteras", es.t("3 wallets"));
        assertEquals("Activado · 2 teléfonos conectados", es.t("On · 2 phones connected"));
        assertEquals("3 个钱包", table("zh-Hans").t("3 wallets"));
        assertEquals("第 2 步，共 3 步", table("zh-Hant").t("Step 2 of 3"));
    }

    @Test public void peoplesWordsAndValuesStayAsTheyAre() throws Exception {
        I18nTable es = table("es");
        for (String own : new String[]{"Good morning, everyone.", "My wallets are here. Done.", "o1abcdefghijklmnopqrstuvwxyz0123456789", "12.500000 NOID", "Alice", "062 699", ""})
            assertEquals(own, es.t(own));
        // A short template can't swallow a sentence around it ("%1$s wallet%2$s" inside a paragraph).
        assertEquals("Lunch is on me, bring your wallet. See you at noon.", es.t("Lunch is on me, bring your wallet. See you at noon."));
    }

    @Test public void phoneLanguages() {
        assertEquals("es", I18nTable.pick(Locale.forLanguageTag("es-MX")));
        assertEquals("zh-Hans", I18nTable.pick(Locale.forLanguageTag("zh-CN")));
        assertEquals("zh-Hans", I18nTable.pick(Locale.forLanguageTag("zh")));
        assertEquals("zh-Hant", I18nTable.pick(Locale.forLanguageTag("zh-TW")));
        assertEquals("zh-Hant", I18nTable.pick(Locale.forLanguageTag("zh-Hant-HK")));
        assertEquals("zh-Hant", I18nTable.pick(Locale.forLanguageTag("zh-HK")));
        assertEquals("en", I18nTable.pick(Locale.forLanguageTag("fr-FR")));
        assertEquals("en", I18nTable.pick(null));
    }

    @Test public void englishIsUnchanged() {
        I18nTable en = new I18nTable("en", null);
        assertEquals("Settings", en.t("Settings"));
    }

    @Test public void untranslatedListDoesNotOverlapTheTables() throws Exception {
        JSONArray kept = new JSONArray(read("untranslated.json"));
        JSONObject es = new JSONObject(read("es.json"));
        for (int i = 0; i < kept.length(); i++) assertTrue("listed twice: " + kept.getString(i), !es.has(kept.getString(i)));
    }
}
