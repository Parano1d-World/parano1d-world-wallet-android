package org.parano1d.courier;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONObject;

/**
 * Reads the shared payment formats (the design notes) for Send's scanner and Paste. Only the address, the
 * amount and a short label are taken; nothing in a link is trusted for signing, and the normal review always follows.
 *   paramo1d://pay?to=<o1…>&amount=<NOID decimal>                                    (iOS 181 pay link, the charge QR)
 *   https://parano1dworld.com/#Checkout?to=<o1…>&amount=<micro-NOID>&label=<≤60>      (website checkout link)
 */
final class PaymentLinks {
    private PaymentLinks() {}
    private static final BigInteger MAX_MICRO = new BigInteger("100000000000000000"); // far above any real payment

    /** Null when the text isn't one of the two formats or has bad values. Plain Java so it is unit-tested on the JVM. */
    static JSONObject parse(String text) {
        try {
            if (text == null) return null;
            text = text.trim();
            if (text.length() > 600 || text.matches(".*[\\s\\\\].*")) return null;
            String to, amount = "", label = "";
            if (text.startsWith("paramo1d://pay?")) {
                Map<String, String> q = query(text.substring("paramo1d://pay?".length()));
                if (q == null) return null;
                to = q.get("to");
                String decimal = q.get("amount");
                if (decimal != null && !decimal.isEmpty()) {
                    if (!decimal.matches("\\d{1,12}(\\.\\d{1,6})?") || new BigDecimal(decimal).signum() <= 0) return null;
                    amount = decimal;
                }
            } else {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("^https://(?:www\\.)?parano1dworld\\.com/?#Checkout\\?(.*)$").matcher(text);
                if (!m.matches()) return null;
                Map<String, String> q = query(m.group(1));
                if (q == null) return null;
                to = q.get("to");
                String micro = q.get("amount");
                if (micro == null || !micro.matches("[0-9]{1,17}")) return null;
                BigInteger value = new BigInteger(micro);
                if (value.signum() <= 0 || value.compareTo(MAX_MICRO) > 0) return null;
                amount = decimal(value);
                String raw = q.get("label");
                if (raw != null) label = raw.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
                if (label.length() > 60) label = label.substring(0, 60);
            }
            if (to == null || !WalletKeys.validAddress(to)) return null;
            return new JSONObject().put("to", to).put("amount", amount).put("label", label);
        } catch (Exception bad) { return null; }
    }

    /** a=1&b=2 with percent-decoding; a repeated key makes the link invalid (null), so nothing can be smuggled twice. */
    private static Map<String, String> query(String raw) throws Exception {
        Map<String, String> out = new HashMap<>();
        for (String part : raw.split("&")) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            String key = URLDecoder.decode(eq < 0 ? part : part.substring(0, eq), "UTF-8");
            String value = eq < 0 ? "" : URLDecoder.decode(part.substring(eq + 1).replace("+", "%2B"), "UTF-8");
            if (out.put(key, value) != null) return null;
        }
        return out;
    }

    static String decimal(BigInteger micro) {
        BigInteger[] parts = micro.divideAndRemainder(BigInteger.valueOf(1_000_000));
        String fraction = String.format(java.util.Locale.ROOT, "%06d", parts[1].intValue()).replaceAll("0+$", "");
        return fraction.isEmpty() ? parts[0].toString() : parts[0] + "." + fraction;
    }
}
