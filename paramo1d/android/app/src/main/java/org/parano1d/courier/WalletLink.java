package org.parano1d.courier;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/**
 * Wallet Link, protocol p1wc1 (internal edition only; the design notes and
 * the design notes). Byte for byte the same as iOS WalletLink.swift and the website's
 * js/core/wallet-link.js: P-256 ECDH (x coordinate), HKDF-SHA256 with salt = sid, info "p1wc1|s2w|origin" /
 * "p1wc1|w2s|origin" / "p1wc1|code|origin", AES-256-GCM with nonce = 4 zero bytes + 8-byte big-endian counter and
 * AAD "p1wc1|sid|dir|n", box = "n.base64url(ct+tag)", and any counter not higher than the last one refused.
 * The wallet's key never leaves the phone; a site can only ask for the address and ask for approvals.
 */
final class WalletLink {
    private WalletLink() {}
    static final String VERSION = "p1wc1";
    static final String LINK_BASE = "https://parano1dworld.com/walletlink#";
    /** One-tap host (iOS 82/279, 9 Dec): a link to another host leaves the browser, so the same phone opens the app. */
    static final String GO_LINK_BASE = "https://go.parano1dworld.com/walletlink#";
    static final String[] LINK_HOSTS = {"parano1dworld.com", "go.parano1dworld.com"};
    static boolean linkHost(String host) { for (String h : LINK_HOSTS) if (h.equals(host)) return true; return false; }
    static final String RELAY = "https://parano1dworld.com/api/wallet-link/";
    static final String CLIENT = "parano1d-wallet-android";
    static final int MAX_PLAIN = 32 * 1024, MAX_BOX = 48 * 1024;
    static final long IDLE_MS = 24L * 3600 * 1000;
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern ORIGIN = Pattern.compile("^(?:https://[a-z0-9.-]{1,200}(?::\\d{1,5})?|http://(?:127\\.0\\.0\\.1|localhost):\\d{2,5}|app:[a-z0-9-]{3,32})$");
    /** 17 Dec (handoff-all-1217-walletlink-native-apps-and-noid-send §1/§3): a native desktop app's id, "app:<name>". Its name
     *  comes from the app itself and no browser vouches for it, so it is shown as "<name> (desktop app)" and never as checked. */
    static boolean isApp(String origin) { return origin != null && origin.matches("app:[a-z0-9-]{3,32}"); }
    static final String APP_NOTE = "This is a desktop app. Its name comes from the app itself and isn't checked by a browser. Only link if you opened this app yourself.";
    static final String APP_NAME_NOTE = "This app's name uses Parano1d World's name. Parano1d World doesn't make desktop apps that link this way, so be extra careful.";
    /** An app whose name contains parano1d, paranoid or noid gets an extra warning (no browser checks its name). */
    static boolean appNameImitates(String origin) { return isApp(origin) && origin.substring(4).matches(".*(parano1d|paranoid|noid).*"); }

    static final class Link {
        final String sid, sitePub;
        Link(String sid, String sitePub) { this.sid = sid; this.sitePub = sitePub; }
    }
    static final class Keys {
        final byte[] s2w, w2s; final String code;
        Keys(byte[] s2w, byte[] w2s, String code) { this.s2w = s2w; this.w2s = w2s; this.code = code; }
    }

    static String b64u(byte[] data) { return Base64.getUrlEncoder().withoutPadding().encodeToString(data); }
    static byte[] unb64u(String text) {
        if (text == null || !TOKEN.matcher(text).matches()) return null;
        try {
            byte[] data = Base64.getUrlDecoder().decode(text);
            // One spelling only: Java's decoder ignores spare bits in the last character, so "…A" and "…B" could
            // name the same bytes. Anything that doesn't encode back to itself is refused (11 Dec fuzz finding).
            return b64u(data).equals(text) ? data : null;
        } catch (IllegalArgumentException bad) { return null; }
    }

    /** The full link, or the bare "p1wc1.<sid>.<sitePub>" from a QR code. Anything else is refused (null). */
    static Link parse(String text) {
        if (text == null) return null;
        String t = text.trim();
        if (t.length() > 300) return null;
        String payload = t.startsWith(LINK_BASE) ? t.substring(LINK_BASE.length()) : t.startsWith(GO_LINK_BASE) ? t.substring(GO_LINK_BASE.length()) : t;
        String[] parts = payload.split("\\.", -1);
        if (parts.length != 3 || !parts[0].equals(VERSION) || parts[1].length() != 22 || parts[2].length() != 87) return null;
        byte[] sid = unb64u(parts[1]), pub = unb64u(parts[2]);
        if (sid == null || sid.length != 16 || pub == null || pub.length != 65 || pub[0] != 4) return null;
        try { publicKey(pub); } catch (Exception notOnCurve) { return null; }
        return new Link(parts[1], parts[2]);
    }

    /** Only secure sites (and a local test server) may link. */
    static boolean originOk(String origin) { return origin != null && ORIGIN.matcher(origin).matches(); }

    static String host(String origin) {
        if (isApp(origin)) return origin.substring(4) + " (desktop app)";
        try { String h = new java.net.URI(origin).getHost(); return h == null ? origin : h.toLowerCase(Locale.ROOT); } catch (Exception e) { return origin; }
    }
    /** The checked sites (website js/core/site-check.js CHECKED_SITES; vectors siteCases). */
    static final String[] CHECKED_SITES = {"parano1dworld.com"};
    /** Reads a name the way a person would (website token-safety.js readsAs, for the ASCII a site address can hold). */
    static String readsAs(String name) {
        StringBuilder b = new StringBuilder();
        for (char c : name.toLowerCase(Locale.ROOT).toCharArray()) {
            char m = c == '@' || c == '4' ? 'a' : c == '3' ? 'e' : c == '1' || c == 'l' || c == '|' || c == '!' ? 'i' : c == '0' ? 'o' : c == '5' || c == '$' ? 's' : c;
            if (m >= 'a' && m <= 'z') b.append(m);
        }
        return b.toString();
    }
    private static int dist(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++) for (int j = 1; j <= b.length(); j++)
            d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
        return d[a.length()][b.length()];
    }
    /**
     * "checked", "unchecked" or "never" (with a reason), exactly the website's siteStatus: only https, never a bare IP
     * address or punycode, the checked sites and their subdomains are "checked", and a name that imitates them is
     * "never". Returns {kind, reason}.
     */
    static String[] siteStatus(String origin) {
        if (isApp(origin)) return new String[]{"app", ""};
        java.net.URI u;
        try { u = new java.net.URI(origin); } catch (Exception e) { return new String[]{"never", "it is not a website address"}; }
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty()) return new String[]{"never", "it is not a website address"};
        if (!"https".equalsIgnoreCase(u.getScheme())) return new String[]{"never", "it is not a secure (https) site"};
        if (host.matches("\\d{1,3}(\\.\\d{1,3}){3}") || host.startsWith("[") || host.contains(":")) return new String[]{"never", "it is a bare IP address, not a named site"};
        if (host.matches("(^|.*\\.)xn--.*")) return new String[]{"never", "it uses look-alike characters"};
        for (String c : CHECKED_SITES) if (host.equals(c) || host.endsWith("." + c)) return new String[]{"checked", ""};
        String[] parts = host.split("\\.");
        java.util.List<String> labels = new java.util.ArrayList<>();
        for (int i = 0; i < parts.length - 1; i++) labels.add(readsAs(parts[i]));
        labels.add(readsAs(String.join("", parts)));
        for (String c : CHECKED_SITES) {
            String n = readsAs(c.split("\\.")[0]);
            for (String l : labels)
                if (l.equals(n) || l.length() >= 5 && dist(l, n) <= 2 || l.length() >= 6 && (l.contains(n) || n.contains(l)) && Math.abs(l.length() - n.length()) <= 3)
                    return new String[]{"never", "its name imitates Parano1d World"};
        }
        return new String[]{"unchecked", ""};
    }
    /** Why this site may not link at all, or null. */
    static String neverReason(String origin) { String[] s = siteStatus(origin); return "never".equals(s[0]) ? s[1] : null; }
    /** Warnings shown on the Link screen (a site that may never link is refused before this). */
    static java.util.List<String> warnings(String origin) {
        java.util.List<String> w = new java.util.ArrayList<>();
        String reason = neverReason(origin);
        if (reason != null) w.add("This site can't link: " + reason + ".");
        if (isApp(origin)) w.add(APP_NOTE);
        if (appNameImitates(origin)) w.add(APP_NAME_NOTE);
        if (host(origin).split("\\.").length > 4) w.add("Unusually long site address.");
        return w;
    }
    /** Checked sites get the green "checked site" line (one-tap design, rule 5). */
    static boolean verifiedSite(String origin) { return "checked".equals(siteStatus(origin)[0]); }

    /** "Back to <site>" only for a page on exactly the linked origin (design rule 6). */
    static String sameOriginReturn(String ret, String origin) {
        if (ret == null || ret.isEmpty() || ret.length() > 512 || origin == null) return null;
        try {
            java.net.URI u = new java.net.URI(ret);
            if (u.getUserInfo() != null || u.getHost() == null) return null;
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            String o = scheme + "://" + u.getHost().toLowerCase(Locale.ROOT) + (u.getPort() == -1 ? "" : ":" + u.getPort());
            return o.equals(origin) && originOk(o) ? ret : null;
        } catch (Exception bad) { return null; }
    }

    // ---- keys
    static ECParameterSpec p256() throws Exception {
        AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        return params.getParameterSpec(ECParameterSpec.class);
    }
    static ECPublicKey publicKey(byte[] x963) throws Exception {
        if (x963.length != 65 || x963[0] != 4) throw new Exception("bad key");
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(x963, 1, 33)), y = new BigInteger(1, Arrays.copyOfRange(x963, 33, 65));
        ECParameterSpec spec = p256();
        // Refuse points that aren't on P-256 (not every provider checks): y² = x³ + ax + b (mod p).
        BigInteger p = ((java.security.spec.ECFieldFp) spec.getCurve().getField()).getP();
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0
            || !y.multiply(y).mod(p).equals(x.pow(3).add(spec.getCurve().getA().multiply(x)).add(spec.getCurve().getB()).mod(p)))
            throw new Exception("not a P-256 point");
        return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), spec));
    }
    static KeyPair newKeyPair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }
    static byte[] x963(ECPublicKey key) {
        byte[] out = new byte[65]; out[0] = 4;
        copy32(key.getW().getAffineX(), out, 1); copy32(key.getW().getAffineY(), out, 33);
        return out;
    }
    private static void copy32(BigInteger v, byte[] out, int at) {
        byte[] b = v.toByteArray(); int n = Math.min(b.length, 32);
        System.arraycopy(b, b.length - n, out, at + 32 - n, n);
    }
    static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int length) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        byte[] out = new byte[length], t = new byte[0]; int done = 0;
        for (int i = 1; done < length; i++) {
            mac.update(t); mac.update(info); mac.update((byte) i);
            t = mac.doFinal();
            int n = Math.min(t.length, length - done); System.arraycopy(t, 0, out, done, n); done += n;
        }
        return out;
    }
    static Keys derive(KeyPair me, String sitePub, String sid, String origin) throws Exception {
        byte[] salt = unb64u(sid), pub = unb64u(sitePub);
        if (!originOk(origin) || salt == null || salt.length != 16 || pub == null) throw new Exception("This link isn't valid.");
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(me.getPrivate()); ka.doPhase(publicKey(pub), true);
        byte[] shared = ka.generateSecret();
        byte[] c = hkdf(shared, salt, (VERSION + "|code|" + origin).getBytes(StandardCharsets.UTF_8), 4);
        long n = ((c[0] & 0xffL) << 24) | ((c[1] & 0xffL) << 16) | ((c[2] & 0xffL) << 8) | (c[3] & 0xffL);
        String code = String.format(Locale.ROOT, "%06d", n % 1_000_000L);
        return new Keys(hkdf(shared, salt, (VERSION + "|s2w|" + origin).getBytes(StandardCharsets.UTF_8), 32),
            hkdf(shared, salt, (VERSION + "|w2s|" + origin).getBytes(StandardCharsets.UTF_8), 32), code.substring(0, 3) + " " + code.substring(3));
    }
    static byte[] nonce(long n) { byte[] b = new byte[12]; for (int i = 0; i < 8; i++) b[4 + i] = (byte) (n >>> (56 - 8 * i)); return b; }
    static byte[] aad(String sid, String dir, long n) { return (VERSION + "|" + sid + "|" + dir + "|" + n).getBytes(StandardCharsets.UTF_8); }

    static String seal(byte[] key, String sid, String dir, long n, byte[] plain) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce(n)));
        c.updateAAD(aad(sid, dir, n));
        return n + "." + b64u(c.doFinal(plain));
    }
    /** Opens a box; refuses a counter not higher than {@code seen}. Returns {n, plain} via the holder. */
    static byte[] open(byte[] key, String sid, String dir, String box, long seen, long[] counter) throws Exception {
        if (box == null || box.length() > MAX_BOX) throw new Exception("bad message");
        int dot = box.indexOf('.');
        // The counter is plain digits with no sign or leading zero ("+1" must not read as 1).
        if (dot < 1 || dot > 16 || !box.substring(0, dot).matches("[1-9][0-9]{0,15}")) throw new Exception("bad message");
        long n; try { n = Long.parseLong(box.substring(0, dot)); } catch (NumberFormatException e) { throw new Exception("bad message"); }
        byte[] raw = unb64u(box.substring(dot + 1));
        if (n <= seen || raw == null || raw.length <= 16) throw new Exception("replayed or bad message");
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce(n)));
        c.updateAAD(aad(sid, dir, n));
        byte[] plain = c.doFinal(raw);
        counter[0] = n;
        return plain;
    }

    /**
     * The phone's side of one link (it seals with w2s and opens s2w), as JSON so it can be kept in the encrypted
     * store between app runs (remembered links): {sid, origin, code, s2w, w2s, sent, seen, after, linked_ms, active_ms, return?}.
     */
    static JSONObject session(Link link, String origin, Keys keys, long now, String ret) throws Exception {
        JSONObject s = new JSONObject().put("sid", link.sid).put("origin", origin).put("code", keys.code)
            .put("s2w", b64u(keys.s2w)).put("w2s", b64u(keys.w2s)).put("sent", 0).put("seen", 0).put("after", 0)
            .put("linked_ms", now).put("active_ms", now);
        String back = sameOriginReturn(ret, origin);
        if (back != null) s.put("return", back);
        return s;
    }
    static String sealFor(JSONObject session, JSONObject message) throws Exception {
        byte[] plain = message.toString().getBytes(StandardCharsets.UTF_8);
        if (plain.length > MAX_PLAIN) throw new Exception("Too large");
        long n = session.optLong("sent") + 1;
        String box = seal(unb64u(session.getString("w2s")), session.getString("sid"), "w2s", n, plain);
        session.put("sent", n);
        return box;
    }
    static JSONObject openFor(JSONObject session, String box) throws Exception {
        long[] counter = new long[1];
        byte[] plain = open(unb64u(session.getString("s2w")), session.getString("sid"), "s2w", box, session.optLong("seen"), counter);
        JSONObject object = new JSONObject(new String(plain, StandardCharsets.UTF_8));
        session.put("seen", counter[0]);
        return object;
    }
    static boolean idle(JSONObject session, long now) { return now - session.optLong("active_ms", session.optLong("linked_ms")) > IDLE_MS; }
}
