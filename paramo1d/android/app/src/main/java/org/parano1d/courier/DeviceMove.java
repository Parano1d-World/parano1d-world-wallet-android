package org.parano1d.courier;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECPrivateKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Move to another device, protocol P1WMV1 (the design notes; reference the design notes;
 * vectors the design notes). Device to device only: the same Wi-Fi, QR codes on screen, or an encrypted file.
 * No server ever sees any of it. This class is the wire format; DeviceMoveBundle is what is carried.
 */
final class DeviceMove {
    private DeviceMove() {}

    static final String MAGIC = "P1WMV1";
    static final int MAX_RECORD = 65536;
    static final long MAX_STREAM = 256L * 1024 * 1024;
    static final int MAX_BUNDLE = 128 * 1024 * 1024;
    static final String QR_TAG = "P1M1";
    static final int QR_CHUNK = 420, QR_MAX_FRAMES = 900;
    static final long OFFER_LIFETIME_MS = 10 * 60_000L;
    static final List<String> PLATFORMS = Arrays.asList("ios", "android", "desktop", "web");

    // ---- base64url, exactly one spelling
    static String b64u(byte[] b) { return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b); }
    static byte[] unb64u(String s) {
        if (s == null || s.isEmpty() || !s.matches("[A-Za-z0-9_-]+")) return null;
        try { byte[] out = java.util.Base64.getUrlDecoder().decode(s); return b64u(out).equals(s) ? out : null; } catch (Exception bad) { return null; }
    }
    static String hex(byte[] b) { StringBuilder s = new StringBuilder(); for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 255)); return s.toString(); }
    static byte[] unhex(String text) {
        if (text == null || text.length() % 2 != 0 || !text.matches("[0-9a-f]*")) throw new IllegalArgumentException("hex");
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        return out;
    }
    static byte[] sha256(byte[]... parts) {
        try { MessageDigest d = MessageDigest.getInstance("SHA-256"); for (byte[] p : parts) d.update(p); return d.digest(); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }

    // ---- private network addresses only
    private static final int[][] PRIVATE_V4 = {{10, 0, 0, 0, 8}, {172, 16, 0, 0, 12}, {192, 168, 0, 0, 16}, {169, 254, 0, 0, 16}, {100, 64, 0, 0, 10}};
    static boolean privateV4(String ip) {
        if (ip == null) return false;
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) return false;
        long v = 0;
        for (String p : parts) {
            if (!p.matches("[0-9]{1,3}") || p.length() > 1 && p.charAt(0) == '0') return false;
            int n = Integer.parseInt(p); if (n > 255) return false;
            v = (v << 8) | n;
        }
        for (int[] net : PRIVATE_V4) {
            long n = ((long) net[0] << 24) | ((long) net[1] << 16) | ((long) net[2] << 8) | net[3];
            long mask = (0xffffffffL << (32 - net[4])) & 0xffffffffL;
            if ((v & mask) == n) return true;
        }
        return false;
    }
    static boolean validPort(String port) {
        return port != null && port.matches("[0-9]{1,5}") && !(port.length() > 1 && port.charAt(0) == '0') && Integer.parseInt(port) >= 1024 && Integer.parseInt(port) <= 65535;
    }

    // ---- offer (shown by the new device)
    static final class Offer {
        final byte[] sid, pub; final String caps, platform; final List<String> endpoints;
        Offer(byte[] sid, byte[] pub, String caps, String platform, List<String> endpoints) { this.sid = sid; this.pub = pub; this.caps = caps; this.platform = platform; this.endpoints = endpoints; }
    }
    static String offerText(byte[] sid, byte[] pubR, String caps, String platform, List<String> endpoints) {
        if (sid.length != 16 || pubR.length != 65 || pubR[0] != 4) throw new IllegalArgumentException("offer keys");
        if (!("q".equals(caps) || "t".equals(caps) || "qt".equals(caps))) throw new IllegalArgumentException("caps");
        if (caps.contains("t") != !endpoints.isEmpty() || endpoints.size() > 4) throw new IllegalArgumentException("endpoints");
        for (String e : endpoints) { int c = e.lastIndexOf(':'); if (c < 0 || !privateV4(e.substring(0, c)) || !validPort(e.substring(c + 1))) throw new IllegalArgumentException("endpoint"); }
        if (!PLATFORMS.contains(platform)) throw new IllegalArgumentException("platform");
        String t = MAGIC + ":O:" + b64u(sid) + ":" + b64u(pubR) + ":" + caps + ":" + platform + ":" + String.join(",", endpoints);
        if (t.length() > 300) throw new IllegalArgumentException("offer too long");
        return t;
    }
    /** The offer, or null when anything about it is wrong (an internet address, a bad port, platform or caps). */
    static Offer parseOffer(String text) { return parse(text, "O"); }
    /**
     * A computer's own offer (the design notes): it has no camera, so the device that
     * has the wallets shows `P1WMV1:S:<sid>:<sender key>:t:desktop:<endpoints>` and listens; the phone that should get
     * them scans it, connects to one of those private endpoints and sends `P1WMV1:H:<sid>:<receiver key>`. Everything
     * after that is unchanged (same keys, transcript, R and S, records). Caps must be `t`, the platform `desktop`, and
     * there must be endpoints; anything else is null.
     */
    static Offer parseSenderOffer(String text) {
        Offer o = parse(text, "S");
        return o != null && "t".equals(o.caps) && "desktop".equals(o.platform) && !o.endpoints.isEmpty() ? o : null;
    }
    static String senderOfferText(byte[] sid, byte[] pubS, List<String> endpoints) {
        return "P1WMV1:S" + offerText(sid, pubS, "t", "desktop", endpoints).substring("P1WMV1:O".length());
    }
    private static Offer parse(String text, String kind) {
        if (text == null || text.length() > 300) return null;
        String[] f = text.split(":", -1);
        if (f.length < 7 || !MAGIC.equals(f[0]) || !kind.equals(f[1]) || !PLATFORMS.contains(f[5])) return null;
        byte[] sid = unb64u(f[2]), pub = unb64u(f[3]);
        if (sid == null || pub == null || sid.length != 16 || pub.length != 65 || pub[0] != 4) return null;
        String caps = f[4];
        if (!("q".equals(caps) || "t".equals(caps) || "qt".equals(caps))) return null;
        String rest = String.join(":", Arrays.copyOfRange(f, 6, f.length));
        List<String> eps = new ArrayList<>();
        if (!rest.isEmpty()) eps.addAll(Arrays.asList(rest.split(",", -1)));
        if (caps.contains("t") != !eps.isEmpty() || eps.size() > 4) return null;
        for (String e : eps) {
            String[] parts = e.split(":", -1);
            if (parts.length != 2 || !validPort(parts[1]) || !privateV4(parts[0])) return null;
        }
        try { WalletLink.publicKey(pub); } catch (Exception notOnCurve) { return null; }
        return new Offer(sid, pub, caps, f[5], eps);
    }

    // ---- hello (old device -> new device)
    static String helloText(byte[] sid, byte[] pubS) { return MAGIC + ":H:" + b64u(sid) + ":" + b64u(pubS); }
    /** The sender's key, or null (a hello from another session is ignored). */
    static byte[] parseHello(String text, byte[] sid) {
        if (text == null || text.length() > 200) return null;
        String[] f = text.split(":", -1);
        if (f.length != 4 || !MAGIC.equals(f[0]) || !"H".equals(f[1])) return null;
        byte[] s = unb64u(f[2]), pub = unb64u(f[3]);
        if (s == null || pub == null || !MessageDigest.isEqual(s, sid) || pub.length != 65 || pub[0] != 4) return null;
        try { WalletLink.publicKey(pub); } catch (Exception notOnCurve) { return null; }
        return pub;
    }

    // ---- keys and the 6-digit code
    /**
     * The keys and the two typed codes (spec §4, 12 Dec 13:55). The receiver code is shown on the new device and typed
     * on the old one; the sender code is shown on the old device only after that, and typed on the new one.
     */
    static final class Session {
        final byte[] senderToReceiver, receiverToSender; final String code, senderCode;
        Session(byte[] sr, byte[] rs, String code, String senderCode) { this.senderToReceiver = sr; this.receiverToSender = rs; this.code = code; this.senderCode = senderCode; }
        String shown() { return DeviceMove.shown(code); }
    }
    static String shown(String code) { return code.substring(0, 3) + " " + code.substring(3); }
    /** A typed code against the expected one: spaces ignored, exactly 6 digits, compared without early exit. */
    static boolean codeMatches(String typed, String expected) {
        String t = typed == null ? "" : typed.replaceAll("[\\s-]", "");
        if (!t.matches("[0-9]{6}") || expected == null || !expected.matches("[0-9]{6}")) return false;
        return MessageDigest.isEqual(t.getBytes(StandardCharsets.US_ASCII), expected.getBytes(StandardCharsets.US_ASCII));
    }
    static byte[] ecdh(PrivateKey mine, byte[] theirs) throws Exception {
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(mine); ka.doPhase(WalletLink.publicKey(theirs), true);
        return ka.generateSecret();
    }
    static Session session(byte[] shared, byte[] sid, byte[] pubR, byte[] pubS) throws Exception {
        byte[] th = sha256(MAGIC.getBytes(StandardCharsets.US_ASCII), sid, pubR, pubS);
        byte[] okm = WalletLink.hkdf(shared, th, "p1w-move-v1".getBytes(StandardCharsets.US_ASCII), 80);
        Session s = new Session(Arrays.copyOfRange(okm, 0, 32), Arrays.copyOfRange(okm, 32, 64), sixDigits(okm, 64), sixDigits(okm, 72));
        Arrays.fill(okm, (byte) 0);
        return s;
    }
    private static String sixDigits(byte[] okm, int at) {
        long n = 0; for (int i = at; i < at + 8; i++) n = (n << 8) | (okm[i] & 0xffL);
        return String.format(Locale.ROOT, "%06d", Long.remainderUnsigned(n, 1_000_000L));
    }
    static PrivateKey privateKey(byte[] scalar) throws Exception {
        return KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new java.math.BigInteger(1, scalar), WalletLink.p256()));
    }
    static byte[] publicBytes(java.security.KeyPair pair) { return WalletLink.x963((ECPublicKey) pair.getPublic()); }

    // ---- records
    private static byte[] nonce(long counter) { byte[] n = new byte[12]; for (int i = 0; i < 8; i++) n[4 + i] = (byte) (counter >>> (56 - 8 * i)); return n; }
    private static byte[] aad(int flags, long counter) {
        byte[] a = new byte[7 + 1 + 8]; System.arraycopy("P1WMV1R".getBytes(StandardCharsets.US_ASCII), 0, a, 0, 7); a[7] = (byte) flags;
        for (int i = 0; i < 8; i++) a[8 + i] = (byte) (counter >>> (56 - 8 * i));
        return a;
    }
    static byte[] record(byte[] key, long counter, byte[] plain, boolean last) throws Exception {
        if (plain.length > MAX_RECORD) throw new IllegalArgumentException("record too large");
        int flags = last ? 1 : 0;
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce(counter)));
        c.updateAAD(aad(flags, counter));
        byte[] ct = c.doFinal(plain), out = new byte[5 + ct.length];
        out[0] = (byte) (ct.length >>> 24); out[1] = (byte) (ct.length >>> 16); out[2] = (byte) (ct.length >>> 8); out[3] = (byte) ct.length; out[4] = (byte) flags;
        System.arraycopy(ct, 0, out, 5, ct.length);
        return out;
    }
    static byte[] sealStream(byte[] key, byte[] payload, long start) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); long counter = start;
        int count = Math.max(1, (payload.length + MAX_RECORD - 1) / MAX_RECORD);
        for (int i = 0; i < count; i++) {
            int from = i * MAX_RECORD, to = Math.min(payload.length, from + MAX_RECORD);
            out.write(record(key, counter++, Arrays.copyOfRange(payload, from, Math.max(from, to)), i == count - 1));
        }
        return out.toByteArray();
    }
    /** Reads records one by one from a connection; a wrong counter, flag or size, or a cut-off stream, fails. */
    static final class Reader {
        private final InputStream in; private final byte[] key; private long counter; private boolean ended; private long total;
        Reader(InputStream in, byte[] key, long start) { this.in = in; this.key = key; this.counter = start; }
        boolean ended() { return ended; }
        /** The next record's plaintext; after the final record, null. */
        byte[] next() throws Exception {
            if (ended) return null;
            byte[] head = readFully(5);
            long n = ((head[0] & 0xffL) << 24) | ((head[1] & 0xffL) << 16) | ((head[2] & 0xffL) << 8) | (head[3] & 0xffL);
            int flags = head[4] & 255;
            if (n < 16 || n > MAX_RECORD + 16 || flags > 1) throw new IOException("The copied data is damaged. Nothing was imported.");
            byte[] ct = readFully((int) n);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce(counter)));
            c.updateAAD(aad(flags, counter));
            byte[] plain;
            try { plain = c.doFinal(ct); } catch (javax.crypto.AEADBadTagException bad) { throw new IOException("The copied data is damaged or was changed. Nothing was imported."); }
            counter++; total += plain.length;
            if (total > MAX_STREAM) throw new IOException("This is too large to copy at once. Nothing was imported.");
            if (flags == 1) ended = true;
            return plain;
        }
        private byte[] readFully(int n) throws IOException {
            byte[] b = new byte[n]; int got = 0;
            while (got < n) { int r = in.read(b, got, n - got); if (r < 0) throw new IOException("The copy was cut off. Nothing was imported."); got += r; }
            return b;
        }
    }
    /** Opens a whole record stream: refused on any change, a missing final record or bytes after it. */
    static byte[] openStream(byte[] key, byte[] data, long start) throws Exception {
        java.io.ByteArrayInputStream in = new java.io.ByteArrayInputStream(data);
        Reader reader = new Reader(in, key, start);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] part;
        while ((part = reader.next()) != null) { out.write(part); if (reader.ended()) break; }
        if (!reader.ended()) throw new IOException("The copy was cut off. Nothing was imported.");
        if (in.available() != 0) throw new IOException("The copied data is damaged. Nothing was imported.");
        return out.toByteArray();
    }

    // ---- raw DEFLATE (RFC 1951, no zlib header)
    static byte[] compress(byte[] data) {
        Deflater d = new Deflater(9, true);
        try {
            d.setInput(data); d.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buf = new byte[65536];
            while (!d.finished()) { int n = d.deflate(buf); out.write(buf, 0, n); }
            return out.toByteArray();
        } finally { d.end(); }
    }
    static byte[] decompress(byte[] data, int limit) throws IOException {
        Inflater inf = new Inflater(true);
        try {
            inf.setInput(data);
            ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buf = new byte[65536];
            while (!inf.finished()) {
                int n;
                try { n = inf.inflate(buf); } catch (DataFormatException bad) { throw new IOException("The copied data is damaged. Nothing was imported."); }
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) throw new IOException("The copied data is damaged. Nothing was imported.");
                out.write(buf, 0, n);
                if (out.size() > limit) throw new IOException("This is too large to copy at once. Nothing was imported.");
            }
            if (inf.getRemaining() != 0) throw new IOException("The copied data is damaged. Nothing was imported.");
            return out.toByteArray();
        } finally { inf.end(); }
    }

    // ---- QR frames (the cold-wallet layout; tag P1M1, session = first 4 bytes of sid)
    static List<String> qrFrames(byte[] stream, byte[] sid) {
        byte[] digest = sha256(stream), payload = new byte[32 + stream.length];
        System.arraycopy(digest, 0, payload, 0, 32); System.arraycopy(stream, 0, payload, 32, stream.length);
        int count = Math.max(1, (payload.length + QR_CHUNK - 1) / QR_CHUNK);
        if (count > QR_MAX_FRAMES) throw new IllegalArgumentException("That's too much to show as QR codes. Put both devices on the same Wi-Fi, turn off chat history, or use an encrypted backup file.");
        String session = hex(Arrays.copyOfRange(sid, 0, 4));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int from = i * QR_CHUNK, to = Math.min(payload.length, from + QR_CHUNK);
            out.add(QR_TAG + "/" + session + "/" + (i + 1) + "/" + count + "/" + java.util.Base64.getEncoder().encodeToString(Arrays.copyOfRange(payload, from, to)));
        }
        return out;
    }
    /** Collects the frames of this move's session, in any order; a frame from another session is refused. */
    static final class QrAssembler {
        static final int IGNORED = 0, PROGRESS = 1, DONE = 2, FAILED = 3;
        private final String session; private int total; private final Map<Integer, byte[]> parts = new HashMap<>();
        byte[] stream; String reason;
        QrAssembler(byte[] sid) { this.session = hex(Arrays.copyOfRange(sid, 0, 4)); }
        int have() { return parts.size(); }
        boolean has(int index) { return parts.containsKey(index); }
        int total() { return total; }
        int add(String text) {
            if (text == null || !text.startsWith(QR_TAG + "/")) return IGNORED;
            String[] f = text.split("/", 5);
            if (f.length != 5) { reason = "This QR code is damaged."; return FAILED; }
            if (!session.equals(f[1])) { reason = "That code is from a different session. Scan the codes your other device shows now."; return FAILED; }
            int index, count; byte[] data;
            try { index = Integer.parseInt(f[2]); count = Integer.parseInt(f[3]); data = java.util.Base64.getDecoder().decode(f[4]); }
            catch (Exception damaged) { reason = "This QR code is damaged."; return FAILED; }
            if (count < 1 || count > QR_MAX_FRAMES || index < 1 || index > count || data.length == 0 || data.length > QR_CHUNK || total != 0 && count != total) { reason = "This QR code is damaged."; return FAILED; }
            total = count; parts.put(index, data);
            if (parts.size() != total) return PROGRESS;
            ByteArrayOutputStream joined = new ByteArrayOutputStream();
            for (int i = 1; i <= total; i++) { byte[] p = parts.get(i); joined.write(p, 0, p.length); }
            byte[] payload = joined.toByteArray();
            if (payload.length <= 32) { reason = "This QR code is damaged."; return FAILED; }
            byte[] body = Arrays.copyOfRange(payload, 32, payload.length);
            if (!MessageDigest.isEqual(sha256(body), Arrays.copyOfRange(payload, 0, 32))) { parts.clear(); total = 0; reason = "The scan didn't match. Scan again."; return FAILED; }
            stream = body; return DONE;
        }
    }

    // ---- encrypted file (.p1wbackup)
    interface Argon2 { byte[] derive(String passphrase, byte[] salt, int memoryKib, int passes) throws Exception; }
    static final int FILE_HEADER = 58, FILE_MEMORY_KIB = 65536, FILE_PASSES = 3, FILE_MIN_PASSPHRASE = 12;
    static byte[] fileHeader(int memKib, int passes, byte[] salt, byte[] sid) {
        if (memKib < 8192 || memKib > 262144 || passes < 1 || passes > 10 || salt.length != 32 || sid.length != 16) throw new IllegalArgumentException("header");
        byte[] h = new byte[FILE_HEADER];
        h[0] = 'P'; h[1] = '1'; h[2] = 'W'; h[3] = 'B'; h[4] = 1;
        h[5] = (byte) (memKib >>> 24); h[6] = (byte) (memKib >>> 16); h[7] = (byte) (memKib >>> 8); h[8] = (byte) memKib; h[9] = (byte) passes;
        System.arraycopy(salt, 0, h, 10, 32); System.arraycopy(sid, 0, h, 42, 16);
        return h;
    }
    static byte[] fileKey(String passphrase, byte[] header, Argon2 argon) throws Exception {
        int mem = ((header[5] & 255) << 24) | ((header[6] & 255) << 16) | ((header[7] & 255) << 8) | (header[8] & 255), passes = header[9] & 255;
        byte[] a = argon.derive(passphrase, Arrays.copyOfRange(header, 10, 42), mem, passes);
        try { return WalletLink.hkdf(a, sha256(header), "p1w-backup-v1".getBytes(StandardCharsets.US_ASCII), 32); }
        finally { Arrays.fill(a, (byte) 0); }
    }
    static void checkPassphrase(String passphrase) throws Exception {
        if (passphrase == null || passphrase.codePointCount(0, passphrase.length()) < FILE_MIN_PASSPHRASE || passphrase.length() > 1024)
            throw new Exception("Use a passphrase of at least 12 characters.");
    }
    static byte[] sealFile(String passphrase, byte[] bundleJson, Argon2 argon) throws Exception {
        checkPassphrase(passphrase);
        java.security.SecureRandom random = new java.security.SecureRandom();
        byte[] salt = new byte[32], sid = new byte[16]; random.nextBytes(salt); random.nextBytes(sid);
        return sealFile(passphrase, bundleJson, FILE_MEMORY_KIB, FILE_PASSES, salt, sid, argon);
    }
    static byte[] sealFile(String passphrase, byte[] bundleJson, int memKib, int passes, byte[] salt, byte[] sid, Argon2 argon) throws Exception {
        byte[] header = fileHeader(memKib, passes, salt, sid), key = fileKey(passphrase, header, argon);
        try {
            byte[] body = sealStream(key, compress(bundleJson), 0), out = new byte[FILE_HEADER + body.length];
            System.arraycopy(header, 0, out, 0, FILE_HEADER); System.arraycopy(body, 0, out, FILE_HEADER, body.length);
            return out;
        } finally { Arrays.fill(key, (byte) 0); }
    }
    static boolean looksLikeFile(byte[] data) { return data != null && data.length >= 4 && data[0] == 'P' && data[1] == '1' && data[2] == 'W' && data[3] == 'B'; }
    static byte[] openFile(String passphrase, byte[] data, Argon2 argon) throws Exception {
        if (data == null || data.length < FILE_HEADER + 21 || !looksLikeFile(data) || data[4] != 1) throw new Exception("This isn't a Parano1d backup file.");
        byte[] header = Arrays.copyOfRange(data, 0, FILE_HEADER);
        int mem = ((header[5] & 255) << 24) | ((header[6] & 255) << 16) | ((header[7] & 255) << 8) | (header[8] & 255), passes = header[9] & 255;
        if (mem < 8192 || mem > 262144 || passes < 1 || passes > 10) throw new Exception("This backup file is damaged.");
        if (passphrase == null || passphrase.isEmpty()) throw new Exception("Enter the file's passphrase.");
        byte[] key = fileKey(passphrase, header, argon);
        try {
            byte[] stream;
            try { stream = openStream(key, Arrays.copyOfRange(data, FILE_HEADER, data.length), 0); }
            catch (IOException wrong) { throw new Exception("Wrong passphrase, or the file was changed. Nothing was imported."); }
            return decompress(stream, MAX_BUNDLE);
        } finally { Arrays.fill(key, (byte) 0); }
    }
}
