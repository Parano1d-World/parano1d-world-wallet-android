package org.parano1d.courier;

import java.text.Normalizer;
import java.util.Locale;

/**
 * The chat rules' text screening (chat-safety.js contentReason / outgoingReason, iOS ChatSafety), for messages read or
 * sent outside the page: Android Auto. Same phrases and the same normalisation as the page.
 */
final class ChatPolicyText {
    private ChatPolicyText() {}
    private static final String[] PHRASES = { "kill yourself", "i will kill you", "i am going to kill you", "you should kill yourself", "i will rape you", "send nudes", "suck my dick" };

    static String normalized(String text) {
        if (text == null) return "";
        String plain = Normalizer.normalize(text, Normalizer.Form.NFKD).replaceAll("[\\u0300-\\u036f]", "").toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        for (String word : plain.split("[^\\p{L}\\p{N}]+")) { if (word.isEmpty()) continue; if (out.length() > 0) out.append(' '); out.append(word); }
        return out.toString();
    }
    static boolean breaksRules(String text) {
        String padded = " " + normalized(text) + " ";
        for (String phrase : PHRASES) if (padded.contains(" " + phrase + " ")) return true;
        return false;
    }
}
