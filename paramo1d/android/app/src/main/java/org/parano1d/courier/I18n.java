package org.parano1d.courier;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Languages (Dec 2026, to match iOS): the phone's language picks the table (Android's per-app language setting
 * included); unsupported languages stay in English. Used for text Android draws itself: notifications, toasts,
 * dialogs, the scan screens, the lock screens and the home-screen widgets. The page translates its own text with
 * assets/i18n.js from the same tables. Never used on chat messages, names, addresses or amounts.
 */
public final class I18n {
    private static volatile Context application;
    private static volatile I18nTable current = new I18nTable("en", null);

    private I18n() { }

    /** Call from any component's onCreate (or a receiver's onReceive). Safe to call more than once. */
    public static void init(Context context) {
        if (context != null && application == null) application = context.getApplicationContext();
    }

    public static String lang(Context context) {
        init(context);
        Context source = context != null ? context : application;
        if (source == null) return "en";
        return I18nTable.pick(source.getResources().getConfiguration().getLocales().get(0));
    }

    private static I18nTable table() {
        Context context = application;
        if (context == null) return current;
        String lang = lang(context);
        I18nTable now = current;
        if (now.lang.equals(lang)) return now;
        synchronized (I18n.class) {
            if (current.lang.equals(lang)) return current;
            I18nTable loaded = new I18nTable(lang, "en".equals(lang) ? null : asset(context, "i18n/" + lang + ".json"));
            current = loaded.active() || "en".equals(lang) ? loaded : new I18nTable("en", null);
            return current;
        }
    }

    /** The table for the page (same file the page would load itself); empty in English. */
    public static String tableJson(Context context) {
        String lang = lang(context);
        if ("en".equals(lang)) return "";
        String json = asset(context, "i18n/" + lang + ".json");
        return json == null ? "" : json;
    }

    public static String t(String text) { return table().t(text); }

    public static CharSequence t(CharSequence text) { return text instanceof String ? table().t((String) text) : text; }

    public static String t(Context context, String text) { init(context); return table().t(text); }

    private static String asset(Context context, String name) {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (Exception missing) {
            return null;
        }
    }
}
