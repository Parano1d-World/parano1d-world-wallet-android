package org.parano1d.courier;

import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Gift card keys made from the giver's master key, so unclaimed cards can be taken back (the same as iOS 214):
 * key = HMAC-SHA-256(master, "parano1d-gift-card-key-v1" || uint32_be(n)). One-way: a card key never reveals the
 * master key or another card's key. The card's address is the normal account-0 address of that key.
 *
 * A card number is used for one card only, ever. The next number is remembered per wallet; a phone that hasn't made
 * cards for a wallet scans the explorer first and starts JUMP numbers after the last used one (a card sent but never
 * funded is then not given out again). "Find unclaimed cards" scans until GAP unused numbers in a row (GAP > JUMP).
 */
final class GiftCardKeys {
    static final long JUMP = 20, GAP = 25, MAX = 1_000_000;
    private static final byte[] LABEL = "parano1d-gift-card-key-v1".getBytes(StandardCharsets.US_ASCII);
    private GiftCardKeys() { }

    static byte[] key(byte[] master, long n) throws Exception {
        if (master == null || master.length != 32) throw new Exception("Gift cards are made from a wallet with its master key.");
        if (n < 0 || n > MAX) throw new Exception("Unsupported gift card number.");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(master, "HmacSHA256"));
        mac.update(LABEL);
        mac.update(new byte[] { (byte) (n >>> 24), (byte) (n >>> 16), (byte) (n >>> 8), (byte) n });
        return mac.doFinal();
    }
    static String keyHex(String masterHex, long n) throws Exception {
        byte[] master = fromHex(masterHex), key = null;
        try { key = key(master, n); return toHex(key); }
        finally { java.util.Arrays.fill(master, (byte) 0); if (key != null) java.util.Arrays.fill(key, (byte) 0); }
    }
    /** Where new cards start after a scan whose last used number is lastUsed (-1 = none). */
    static long start(long lastUsed) { return lastUsed + 1 + JUMP; }
    /** A scan is finished once GAP numbers in a row after the last used one were unused. */
    static boolean scanDone(long lastChecked, long lastUsed) { return lastChecked - lastUsed >= GAP; }
    /** What the explorer says about an address: ever used (balance or any activity). */
    static boolean used(org.json.JSONObject explorer) {
        long balance = 0; try { balance = Long.parseLong(explorer.optString("balance_micronoid", "0")); } catch (NumberFormatException ignored) { }
        org.json.JSONObject activity = explorer.optJSONObject("activity"), archive = explorer.optJSONObject("archive");
        return balance > 0 || (activity != null && activity.optInt("total") > 0) || (archive != null && archive.optInt("tx_count") > 0);
    }

    static byte[] fromHex(String hex) throws Exception {
        if (hex == null || !hex.matches("[0-9a-fA-F]{64}")) throw new Exception("Gift cards are made from a wallet with its master key.");
        byte[] out = new byte[32];
        for (int i = 0; i < 32; i++) out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return out;
    }
    static String toHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) hex.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        return hex.toString();
    }
}
