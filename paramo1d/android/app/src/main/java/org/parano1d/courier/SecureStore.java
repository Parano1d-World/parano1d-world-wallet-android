package org.parano1d.courier;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SecureStore {
    private static final String ALIAS = "paramo1d-local-store-v1";
    private static final byte[] AAD = "Paramo1d/local-store/1".getBytes(StandardCharsets.UTF_8);
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private final int maxBytes;
    private final byte[] aad;
    static final int ADMISSION_BYTES = 24 * 1024 * 1024;
    private final AtomicFile file;
    private final boolean sealable;
    private int savedBytes;
    private long reservedBytes;
    /** The file exists but can't be decrypted or decoded (as opposed to a read error). */
    static final class Damaged extends Exception { Damaged(String message) { super(message); } }
    static final class Full extends Exception { Full() { super("App storage is full. Open Settings to clear local chat history."); } }
    void reserveRoom(int bytes) throws Full {
        if (bytes <= 0) return;
        if ((long)savedBytes + reservedBytes + bytes > ADMISSION_BYTES) throw new Full();
        reservedBytes += bytes;
    }
    SecureStore(Context context) { file = new AtomicFile(new File(context.getFilesDir(), "identity.pmc")); maxBytes = MAX_BYTES; aad = AAD; sealable = true; }
    /** A side store (audit fixes: "older.pmc", "requests.pmc"), encrypted the same way with its own context. */
    SecureStore(Context context, String name, int limit) {
        file = new AtomicFile(new File(context.getFilesDir(), name)); maxBytes = limit;
        aad = ("Paramo1d/local-store/1/" + name).getBytes(StandardCharsets.UTF_8); sealable = false;
    }
    /** Moves a damaged side file aside (name.damaged-<time>.json) so the app continues with an empty one. */
    void setAside() {
        File base = file.getBaseFile();
        if (base.exists()) base.renameTo(new File(base.getParentFile(), base.getName() + ".damaged-" + System.currentTimeMillis() + ".json"));
    }
    int savedBytes() { return savedBytes; }
    boolean isFull() { return (long)savedBytes + reservedBytes >= ADMISSION_BYTES; }
    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        if (!store.containsAlias(ALIAS)) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            generator.generateKey();
        }
        return (SecretKey) store.getKey(ALIAS, null);
    }
    JSONObject read() throws Exception {
        if (!file.getBaseFile().exists()) return new JSONObject();
        if (file.getBaseFile().length() > maxBytes) throw new Damaged("Local file exceeds size limit");
        byte[] bytes = file.readFully();
        if (bytes.length < 29 || bytes.length > maxBytes) throw new Damaged("Local file is invalid");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Arrays.copyOfRange(bytes, 0, 12)));
        cipher.updateAAD(aad);
        byte[] plain;
        try { plain = cipher.doFinal(bytes, 12, bytes.length - 12); }
        catch (javax.crypto.AEADBadTagException bad) { throw new Damaged("Local file could not be decrypted"); }
        savedBytes = plain.length; reservedBytes = 0;
        if (sealable && sealedRecord(plain)) { byte[] outer = plain; try { plain = openSealed(outer); } finally { Arrays.fill(outer, (byte) 0); } }
        try { return new JSONObject(new String(plain, StandardCharsets.UTF_8)); }
        catch (org.json.JSONException bad) { throw new Damaged("Local file could not be decoded"); }
        finally { Arrays.fill(plain, (byte) 0); }
    }
    // ---- Key passphrase (iOS 68 KeySeal parity; required to sign on a cold phone) ----
    // The whole wallet record is sealed a second time, inside the Android Keystore layer, with a key made from the
    // passphrase by Argon2id (64 MiB, 3 passes, in the native core). Inner record: "P1KP" | version 1 | memory KiB
    // (u32, big-endian) | passes | salt (32) | IV (12) | AES-256-GCM ciphertext, with the 42-byte header as associated data.
    // Without the passphrase the record can't be read, so the master key never loads.
    static final class NeedsPassphrase extends Exception { NeedsPassphrase() { super("Enter your key passphrase to open this wallet."); } }
    static final int SEAL_MEMORY_KIB = 65536, SEAL_PASSES = 3, SEAL_MIN_LENGTH = 8;
    private static final int SEAL_HEADER = 42;
    private byte[] sealHeader, sealKey, lockedHeader;
    synchronized boolean sealed() { return sealHeader != null; }
    private static boolean sealedRecord(byte[] b) { return b.length > SEAL_HEADER + 28 && b[0] == 'P' && b[1] == '1' && b[2] == 'K' && b[3] == 'P'; }
    private byte[] openSealed(byte[] record) throws Exception {
        byte[] header = Arrays.copyOfRange(record, 0, SEAL_HEADER);
        if (sealKey == null || !java.security.MessageDigest.isEqual(header, sealHeader)) { lockedHeader = header; throw new NeedsPassphrase(); }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new javax.crypto.spec.SecretKeySpec(sealKey, "AES"), new GCMParameterSpec(128, Arrays.copyOfRange(record, SEAL_HEADER, SEAL_HEADER + 12)));
        cipher.updateAAD(header);
        try { return cipher.doFinal(record, SEAL_HEADER + 12, record.length - SEAL_HEADER - 12); }
        catch (javax.crypto.AEADBadTagException wrong) { throw new Exception("Wrong key passphrase."); }
    }
    private byte[] seal(byte[] json) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(sealKey, "AES"));
        cipher.updateAAD(sealHeader);
        byte[] sealedBytes = cipher.doFinal(json), iv = cipher.getIV();
        if (iv == null || iv.length != 12) throw new Exception("The key passphrase couldn't seal the wallet.");
        byte[] out = new byte[SEAL_HEADER + 12 + sealedBytes.length];
        System.arraycopy(sealHeader, 0, out, 0, SEAL_HEADER); System.arraycopy(iv, 0, out, SEAL_HEADER, 12); System.arraycopy(sealedBytes, 0, out, SEAL_HEADER + 12, sealedBytes.length);
        return out;
    }
    private static byte[] derive(String passphrase, byte[] header) throws Exception {
        if (passphrase == null || passphrase.codePointCount(0, passphrase.length()) < SEAL_MIN_LENGTH || passphrase.length() > 1024) throw new Exception("A key passphrase has at least 8 characters.");
        int memory = ((header[5] & 255) << 24) | ((header[6] & 255) << 16) | ((header[7] & 255) << 8) | (header[8] & 255), passes = header[9] & 255;
        JSONObject result = new JSONObject(NativeCore.call(new JSONObject().put("op", "key_passphrase_derive").put("passphrase", passphrase)
            .put("salt", WalletKeys.hex(Arrays.copyOfRange(header, 10, SEAL_HEADER))).put("memory_kib", memory).put("passes", passes).toString()));
        if (!result.optBoolean("ok")) throw new Exception("The key passphrase couldn't be checked.");
        byte[] key = WalletKeys.unhex(result.getJSONObject("result").getString("key"));
        if (key.length != 32) throw new Exception("The key passphrase couldn't be checked.");
        return key;
    }
    /** True when the record is sealed and not yet opened with the passphrase. */
    boolean locked() { try { read(); return false; } catch (NeedsPassphrase sealedRecord) { return true; } catch (Exception other) { return false; } }
    /** Opens a sealed record with the passphrase and returns it. */
    synchronized JSONObject openSeal(String passphrase) throws Exception {
        if (lockedHeader == null) { try { return read(); } catch (NeedsPassphrase sealedRecord) { /* lockedHeader is now set */ } }
        byte[] header = lockedHeader, key = derive(passphrase, header), oldHeader = sealHeader, oldKey = sealKey;
        sealHeader = header; sealKey = key;
        try { JSONObject opened = read(); lockedHeader = null; return opened; }
        catch (Exception wrong) { sealHeader = oldHeader; sealKey = oldKey; Arrays.fill(key, (byte) 0); throw wrong instanceof NeedsPassphrase ? new Exception("Wrong key passphrase.") : wrong; }
    }
    /** Seals the record; reads it back and undoes everything if the key doesn't come back exactly. */
    synchronized void enableSeal(String passphrase, JSONObject state) throws Exception {
        if (sealHeader != null) throw new Exception("A key passphrase is already set.");
        byte[] header = new byte[SEAL_HEADER], salt = new byte[32]; new java.security.SecureRandom().nextBytes(salt);
        header[0] = 'P'; header[1] = '1'; header[2] = 'K'; header[3] = 'P'; header[4] = 1;
        header[5] = (byte) (SEAL_MEMORY_KIB >>> 24); header[6] = (byte) (SEAL_MEMORY_KIB >>> 16); header[7] = (byte) (SEAL_MEMORY_KIB >>> 8); header[8] = (byte) SEAL_MEMORY_KIB;
        header[9] = (byte) SEAL_PASSES; System.arraycopy(salt, 0, header, 10, 32);
        byte[] key = derive(passphrase, header);
        sealHeader = header; sealKey = key;
        try {
            save(state);
            JSONObject back = read();
            if (!back.has("seed_hex") || !back.optString("seed_hex").equals(state.optString("seed_hex"))) throw new Exception("The key passphrase couldn't be set. Nothing changed.");
        } catch (Exception failed) { sealHeader = null; sealKey = null; Arrays.fill(key, (byte) 0); save(state); throw failed; }
    }
    /** Checks the passphrase again (before every cold signature). */
    synchronized void verifyPassphrase(String passphrase) throws Exception {
        if (sealHeader == null) throw new Exception("Set a key passphrase first. A cold phone needs one to sign.");
        byte[] key = derive(passphrase, sealHeader);
        try { if (!java.security.MessageDigest.isEqual(key, sealKey)) throw new Exception("Wrong key passphrase."); } finally { Arrays.fill(key, (byte) 0); }
    }
    /** Removes the second seal (not on a cold phone; checked by the caller). */
    synchronized void removeSeal(String passphrase, JSONObject state) throws Exception {
        verifyPassphrase(passphrase);
        byte[] oldHeader = sealHeader, oldKey = sealKey; sealHeader = null; sealKey = null;
        try { save(state); Arrays.fill(oldKey, (byte) 0); } catch (Exception failed) { sealHeader = oldHeader; sealKey = oldKey; throw failed; }
    }
    /** After 10 wrong app codes on a sealed phone: the record can't be opened, so it is removed whole. */
    synchronized void eraseSealed() { file.delete(); sealHeader = null; sealKey = null; lockedHeader = null; savedBytes = 0; reservedBytes = 0; }
    void save(JSONObject state) throws Exception {
        byte[] plain = state.toString().getBytes(StandardCharsets.UTF_8);
        int encodedBytes = plain.length;
        if (plain.length > maxBytes - 64) throw new Exception("Local storage is full; export a backup");
        // A sealed record that hasn't been opened is never overwritten with an unsealed one.
        if (sealable && sealHeader == null && lockedHeader != null) { Arrays.fill(plain, (byte) 0); throw new NeedsPassphrase(); }
        if (sealable && sealHeader != null) { byte[] open = plain; try { plain = seal(open); } finally { Arrays.fill(open, (byte) 0); } }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key()); cipher.updateAAD(aad);
        byte[] encrypted;
        try { encrypted = cipher.doFinal(plain); } finally { Arrays.fill(plain, (byte) 0); }
        FileOutputStream stream = null;
        try { stream = file.startWrite(); stream.write(cipher.getIV()); stream.write(encrypted); file.finishWrite(stream); savedBytes = encodedBytes; reservedBytes = 0; }
        catch (Exception error) { if (stream != null) file.failWrite(stream); throw error; }
    }
}
