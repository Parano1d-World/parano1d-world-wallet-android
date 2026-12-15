package org.parano1d.wear;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Languages (Dec 2026, to match iOS). One table per language, English text to translation, shared with the page
 * (the phone app ships the full tables; the watch ships the part it uses). This class has no Android dependencies so the same rules are
 * unit-tested on the JVM; I18n.java picks the phone's language and loads the table.
 *
 * Lookup, in order: the exact text; the text without a trailing arrow (↗ ↓ ↻ ↑); a template with %1$s… values;
 * capital-letter headings; then lists joined with " · " or ", " piece by piece. Anything else stays as it was,
 * so addresses, amounts and people's own words never change.
 */
final class I18nTable {
    final String lang;
    private final Map<String, String> table = new HashMap<>();
    private final Map<String, String> upper = new HashMap<>();
    private final List<Template> templates = new ArrayList<>();
    private final Map<String, String> cache = new java.util.concurrent.ConcurrentHashMap<>();

    private static final Pattern SLOT = Pattern.compile("%(\\d+)\\$s");
    private static final Pattern ARROW = Pattern.compile("\\s*([↗↓↻↑])$");

    private static final class Template {
        final String key; final Pattern pattern; final int[] order; final boolean[] plural; final String literal;
        Template(String key, Pattern pattern, int[] order, boolean[] plural, String literal) { this.key = key; this.pattern = pattern; this.order = order; this.plural = plural; this.literal = literal; }
    }

    I18nTable(String lang, String json) {
        this.lang = lang;
        if (json == null || json.isEmpty()) return;
        try {
            JSONObject object = new JSONObject(json);
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                table.put(key, object.getString(key));
            }
        } catch (Exception unreadable) {
            table.clear(); // a damaged table shows English rather than a half-translated screen
            return;
        }
        for (String key : table.keySet()) {
            String capitals = key.toUpperCase(Locale.ROOT);
            if (!upper.containsKey(capitals) || key.compareTo(upper.get(capitals)) < 0) upper.put(capitals, key);
            if (!SLOT.matcher(key).find()) continue;
            List<String> parts = new ArrayList<>();
            Matcher split = SLOT.matcher(key);
            int at = 0;
            while (split.find()) { if (split.start() > at) parts.add(key.substring(at, split.start())); parts.add(split.group()); at = split.end(); }
            if (at < key.length()) parts.add(key.substring(at));
            StringBuilder source = new StringBuilder("^");
            List<Integer> order = new ArrayList<>();
            List<Boolean> plural = new ArrayList<>();
            String literal = "", previous = "";
            for (String part : parts) {
                Matcher slot = SLOT.matcher(part);
                if (slot.matches()) {
                    boolean glued = previous.matches("(?s).*[A-Za-z]$");
                    order.add(Integer.parseInt(slot.group(1))); plural.add(glued);
                    // Same rules as i18n.js: a value glued to a word is a plural ending or starts with a space or a
                    // mark; others are short and never a whole sentence.
                    source.append(glued ? "([a-z]{0,3}|(?!\\. )[^A-Za-z\\n](?:(?!\\. )[^\\n]){0,79}?)" : "((?:(?!\\. )[^\\n]){0," + (order.size() == 1 && previous.isEmpty() ? 40 : 80) + "}?)");
                } else {
                    source.append(Pattern.quote(part));
                    if (part.length() > literal.length()) literal = part;
                }
                previous = part;
            }
            if (literal.replaceAll("[^A-Za-z]", "").length() < 2) continue;
            int[] slots = new int[order.size()];
            boolean[] glued = new boolean[order.size()];
            for (int i = 0; i < slots.length; i++) { slots[i] = order.get(i); glued[i] = plural.get(i); }
            templates.add(new Template(key, Pattern.compile(source.append('$').toString(), Pattern.DOTALL), slots, glued, literal));
        }
        templates.sort((a, b) -> b.literal.length() - a.literal.length());
    }

    boolean active() { return !table.isEmpty(); }
    int size() { return table.size(); }

    static String norm(String s) {
        return s.replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"').replace("…", "...").replaceAll("\\s+", " ").trim();
    }

    String t(String text) {
        if (text == null || table.isEmpty()) return text;
        String cached = cache.get(text);
        if (cached != null) return cached;
        int start = 0, end = text.length();
        while (start < end && Character.isWhitespace(text.charAt(start))) start++;
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) end--;
        String result = start == end ? text : text.substring(0, start) + core(text.substring(start, end), 0) + text.substring(end);
        if (cache.size() > 5000) cache.clear();
        cache.put(text, result);
        return result;
    }

    private String core(String text, int depth) {
        String key = norm(text);
        if (key.isEmpty() || !key.matches("(?s).*[A-Za-z].*")) return text;
        String hit = table.get(key);
        if (hit != null) return hit;
        Matcher arrow = ARROW.matcher(key);
        if (arrow.find()) {
            String before = key.substring(0, arrow.start());
            String inner = core(before, depth);
            return inner.equals(before) ? text : inner + " " + arrow.group(1);
        }
        if (depth > 2) return text;
        for (Template template : templates) {
            if (!key.contains(template.literal)) continue;
            Matcher m = template.pattern.matcher(key);
            if (!m.matches()) continue;
            Map<Integer, String> values = new HashMap<>();
            for (int i = 0; i < template.order.length; i++) {
                String value = m.group(i + 1);
                // "wallet%2$s" with "s": the English plural ending. Each translation already says it its own way.
                if (template.plural[i] && value.matches("[a-z]{0,3}")) { values.put(template.order[i], ""); continue; }
                // A value that is itself app text ("app code", "3 attempts left.") is translated too; others stay as they are.
                String inner = value.trim();
                if (inner.isEmpty()) { values.put(template.order[i], value); continue; }
                int lead = value.indexOf(inner);
                String exact = table.get(norm(inner));
                String shown = exact != null ? exact : inner.matches("(?s).*[A-Za-z]{3}.*") ? core(inner, depth + 1) : inner;
                values.put(template.order[i], value.substring(0, lead) + shown + value.substring(lead + inner.length()));
            }
            return fill(plurals(table.get(template.key), template, m), values);
        }
        if (key.matches(".*[A-Z]{3}.*") && key.equals(key.toUpperCase(Locale.ROOT))) {
            String source = upper.get(key);
            if (source != null) return "es".equals(lang) ? table.get(source).toUpperCase(new Locale("es")) : table.get(source);
        }
        for (String glue : new String[]{" · ", ", "}) {
            if (!key.contains(glue)) continue;
            String[] pieces = key.split(Pattern.quote(glue), -1);
            String[] out = new String[pieces.length];
            boolean changed = false;
            for (int i = 0; i < pieces.length; i++) {
                out[i] = core(pieces[i], depth + 1);
                if (!out[i].equals(pieces[i]) && (glue.equals(" · ") || table.containsKey(norm(pieces[i])))) changed = true;
            }
            if (changed) return String.join("es".equals(lang) || glue.equals(" · ") ? glue : "，", out);
        }
        return text;
    }

    private static final Pattern MARK = Pattern.compile("\\((s|es|as|os)\\)|%(\\d+)\\$s");

    /** Spanish marks plurals as "billetera(s)": keep the ending when the English value was plural, drop it when singular. */
    private static String plurals(String translation, Template template, Matcher m) {
        Map<String, Boolean> many = new HashMap<>();
        for (int i = 0; i < template.order.length; i++)
            if (template.plural[i] && m.group(i + 1).matches("[a-z]{0,3}")) many.put(String.valueOf(template.order[i]), !m.group(i + 1).isEmpty());
        if (many.isEmpty() || !translation.matches("(?s).*\\((s|es|as|os)\\).*")) return translation;
        List<int[]> spans = new ArrayList<>(); List<String> marks = new ArrayList<>(), slots = new ArrayList<>();
        Matcher t = MARK.matcher(translation);
        while (t.find()) { spans.add(new int[]{t.start(), t.end()}); marks.add(t.group(1)); slots.add(t.group(2)); }
        StringBuilder out = new StringBuilder(); int at = 0;
        for (int i = 0; i < spans.size(); i++) {
            if (marks.get(i) == null) continue;
            String slot = null;
            for (int j = i + 1; j < spans.size() && slot == null; j++) if (slots.get(j) != null && many.containsKey(slots.get(j))) slot = slots.get(j);
            for (int j = i - 1; j >= 0 && slot == null; j--) if (slots.get(j) != null && many.containsKey(slots.get(j))) slot = slots.get(j);
            out.append(translation, at, spans.get(i)[0]).append(slot != null && many.get(slot) ? marks.get(i) : "");
            at = spans.get(i)[1];
        }
        return out.append(translation.substring(at)).toString();
    }

    static String fill(String template, Map<Integer, String> values) {
        Matcher m = SLOT.matcher(template);
        StringBuffer out = new StringBuffer(); // the StringBuilder overloads of appendReplacement need Android 14
        while (m.find()) {
            String value = values.get(Integer.parseInt(m.group(1)));
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : value));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Language code for a phone locale: es, zh-Hans, zh-Hant, or en for everything else. */
    static String pick(Locale locale) {
        if (locale == null) return "en";
        String language = locale.getLanguage();
        if ("es".equals(language)) return "es";
        if ("zh".equals(language)) {
            String script = locale.getScript(), country = locale.getCountry();
            if ("Hant".equals(script) || (script.isEmpty() && ("TW".equals(country) || "HK".equals(country) || "MO".equals(country)))) return "zh-Hant";
            return "zh-Hans";
        }
        return "en";
    }
}
