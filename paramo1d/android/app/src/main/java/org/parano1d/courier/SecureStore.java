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
    /** Public facts kept outside the sealed record (iOS 68 "Forgot the key passphrase"): the wallet's address, and until when
     *  a payment from it may still be unsettled. Never a key. */
    private final android.content.SharedPreferences meta;
    static final String META = "key-seal";
    private static final long UNSETTLED_MS = 2 * 60 * 60_000L; // a payment's 144-block window is about 72 minutes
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
    SecureStore(Context context) { file = new AtomicFile(new File(context.getFilesDir(), "identity.pmc")); maxBytes = MAX_BYTES; aad = AAD; sealable = true; meta = context.getSharedPreferences(META, Context.MODE_PRIVATE);
        deviceWrap = new AtomicFile(new File(context.getFilesDir(), "vault-device.bin")); codeWrap = new AtomicFile(new File(context.getFilesDir(), "vault-code.bin")); }
    /** A side store (audit fixes: "older.pmc", "requests.pmc"), encrypted the same way with its own context. */
    SecureStore(Context context, String name, int limit) {
        file = new AtomicFile(new File(context.getFilesDir(), name)); maxBytes = limit;
        aad = ("Paramo1d/local-store/1/" + name).getBytes(StandardCharsets.UTF_8); sealable = false; meta = null; deviceWrap = null; codeWrap = null;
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
    synchronized JSONObject read() throws Exception {
        if (!file.getBaseFile().exists()) return new JSONObject();
        if (file.getBaseFile().length() > maxBytes) throw new Damaged("Local file exceeds size limit");
        byte[] bytes = file.readFully();
        if (bytes.length < 29 || bytes.length > maxBytes) throw new Damaged("Local file is invalid");
        byte[] plain;
        if (vaultRecord(bytes)) plain = openVaultRecord(bytes);
        else {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Arrays.copyOfRange(bytes, 0, 12)));
            cipher.updateAAD(aad);
            try { plain = cipher.doFinal(bytes, 12, bytes.length - 12); }
            catch (javax.crypto.AEADBadTagException bad) { throw new Damaged("Local file could not be decrypted"); }
        }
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
    /** iOS 68: the derived key leaves memory when the wallet locks; the passphrase is asked again to open it. */
    synchronized void forgetKey() {
        if (sealHeader == null) return;
        lockedHeader = sealHeader; sealHeader = null;
        if (sealKey != null) Arrays.fill(sealKey, (byte) 0);
        sealKey = null;
    }
    /** Changes the passphrase: a new salt and key; read back and opened to the same wallet, or the old seal is put back. */
    synchronized void changeSeal(String oldPassphrase, String newPassphrase, JSONObject state) throws Exception {
        verifyPassphrase(oldPassphrase);
        byte[] header = Arrays.copyOf(sealHeader, SEAL_HEADER), salt = new byte[32]; new java.security.SecureRandom().nextBytes(salt);
        System.arraycopy(salt, 0, header, 10, 32);
        byte[] key = derive(newPassphrase, header), oldHeader = sealHeader, oldKey = sealKey;
        sealHeader = header; sealKey = key;
        try {
            save(state);
            JSONObject back = read();
            if (!back.optString("seed_hex").equals(state.optString("seed_hex"))) throw new Exception("The key passphrase couldn't be changed. Nothing changed.");
            Arrays.fill(oldKey, (byte) 0);
        } catch (Exception failed) { sealHeader = oldHeader; sealKey = oldKey; Arrays.fill(key, (byte) 0); save(state); throw failed; }
    }
    /** The address recorded for this sealed wallet (public). */
    String sealedAddress() { return meta == null ? "" : meta.getString("address", ""); }
    /** True while a payment from this wallet may still be unsettled (from the last save before it locked). */
    boolean unsettledPayment(long nowMs) { return meta != null && nowMs < meta.getLong("unsettled_until_ms", 0); }
    /** Forgot the key passphrase: only this phone's sealed record is removed; the same wallet must then be restored. */
    synchronized void forgetSealed() {
        String address = sealedAddress();
        eraseSealed();
        if (meta != null) meta.edit().putString("restore_address", address).apply();
    }
    /** After "Forgot the key passphrase": only this address may be restored on this phone (empty when none is required). */
    static String restoreAddress(Context context) { return context.getSharedPreferences(META, Context.MODE_PRIVATE).getString("restore_address", ""); }
    static void restored(Context context) { context.getSharedPreferences(META, Context.MODE_PRIVATE).edit().remove("restore_address").apply(); }
    private void recordMeta(JSONObject state) {
        if (meta == null) return;
        try {
            JSONObject profile = state.optJSONObject("profile");
            long until = 0;
            org.json.JSONArray packets = state.optJSONArray("prepared_payments"), receipts = state.optJSONArray("receipts");
            for (int i = 0; packets != null && i < packets.length(); i++) {
                JSONObject packet = packets.optJSONObject(i); if (packet == null || packet.has("replaced_by") || packet.optBoolean("gift_claim")) continue;
                boolean done = false;
                for (int j = 0; receipts != null && j < receipts.length(); j++) { JSONObject r = receipts.optJSONObject(j); if (r != null && r.optBoolean("verified") && r.optString("txid").equals(packet.optString("txid"))) done = true; }
                if (!done) until = Math.max(until, Math.max(packet.optLong("created_ms"), 1) + UNSETTLED_MS);
            }
            String address = profile == null ? "" : profile.optString("address");
            if (!address.equals(meta.getString("address", "")) || until != meta.getLong("unsettled_until_ms", 0)) meta.edit().putString("address", address).putLong("unsettled_until_ms", until).apply();
        } catch (Exception ignored) { }
    }
    /** After 10 wrong app codes on a sealed phone: the record can't be opened, so it is removed whole. */
    synchronized void eraseSealed() { file.delete(); sealHeader = null; sealKey = null; lockedHeader = null; savedBytes = 0; reservedBytes = 0; eraseVault(); }
    synchronized void save(JSONObject state) throws Exception {
        byte[] plain = state.toString().getBytes(StandardCharsets.UTF_8);
        int encodedBytes = plain.length;
        if (plain.length > maxBytes - 64) throw new Exception("Local storage is full; export a backup");
        // A sealed record that hasn't been opened is never overwritten with an unsealed one.
        if (sealable && sealHeader == null && lockedHeader != null) { Arrays.fill(plain, (byte) 0); throw new NeedsPassphrase(); }
        if (sealable) recordMeta(state);
        if (sealable && sealHeader != null) { byte[] open = plain; try { plain = seal(open); } finally { Arrays.fill(open, (byte) 0); } }
        byte[] out;
        try { out = outerBytes(plain); } finally { Arrays.fill(plain, (byte) 0); }
        FileOutputStream stream = null;
        try { stream = file.startWrite(); stream.write(out); file.finishWrite(stream); savedBytes = encodedBytes; reservedBytes = 0; }
        catch (Exception error) { if (stream != null) file.failWrite(stream); throw error; }
    }
    /** The file layer: the vault record when the vault is in use, otherwise the 169 format. */
    private byte[] outerBytes(byte[] plain) throws Exception {
        if (sealable && dek != null) return vaultBytes(plain, dek);
        // A vault record is never overwritten by the older format while the vault is closed.
        if (sealable && vaultInUse()) throw new NeedsUnlock();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key()); cipher.updateAAD(aad);
        byte[] encrypted = cipher.doFinal(plain), iv = cipher.getIV(), out = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, out, 0, iv.length); System.arraycopy(encrypted, 0, out, iv.length, encrypted.length);
        return out;
    }

    // ---- Build 170 vault (iOS-style key storage, owner decision A, 6 Dec) ----
    // identity.pmc = "P1R2" | IV (12) | AES-256-GCM(record key, record), associated data "Paramo1d/local-store/2".
    // The 32-byte record key is never stored in the clear. It is wrapped twice:
    //  vault-device.bin = "P1VD" | IV | GCM(Keystore key "paramo1d-vault-v1", record key): the key needs a fingerprint or the
    //    screen lock in the last 30 s (userPresence-like: kept when fingerprints change), StrongBox where available;
    //  vault-code.bin = "P1VC" | v1 | memory KiB | passes | salt (32) | IV | GCM(Argon2id(app code), record key), then sealed
    //    again with this phone's Keystore key, so the app code can't be tried away from this phone.
    // The record key is in memory only while the wallet is unlocked.
    static final class NeedsUnlock extends Exception { NeedsUnlock() { super("Unlock the wallet to open it."); } }
    private static final String VAULT_ALIAS = "paramo1d-vault-v1";
    private static final byte[] VAULT_AAD = "Paramo1d/local-store/2".getBytes(StandardCharsets.UTF_8);
    private static final int CODE_MEMORY_KIB = 65536, CODE_PASSES = 3, CODE_HEADER = 42;
    private final AtomicFile deviceWrap, codeWrap;
    private byte[] dek;
    private static boolean magic(byte[] b, String m) { return b != null && b.length >= 4 && b[0] == m.charAt(0) && b[1] == m.charAt(1) && b[2] == m.charAt(2) && b[3] == m.charAt(3); }
    /** True once this phone's record has moved into the vault (a wrap exists). */
    boolean vaultInUse() { return deviceWrap != null && (deviceWrap.getBaseFile().exists() || codeWrap.getBaseFile().exists()); }
    synchronized boolean vaultOpen() { return dek != null; }
    /** The vault is in use and closed: an unlock is needed before the record can be read. */
    synchronized boolean vaultLocked() { return vaultInUse() && dek == null; }
    /** A saved 169 record that can move into the vault. */
    boolean vaultEligible() { return deviceWrap != null && file.getBaseFile().exists() && !vaultInUse(); }
    /** The current app-code key file (to put back if changing the code fails). */
    synchronized byte[] codeWrapBytes() { try { return codeWrapped() ? codeWrap.readFully() : null; } catch (Exception unreadable) { return null; } }
    synchronized void restoreCodeWrap(byte[] previous) { try { if (previous != null) writeAtomic(codeWrap, previous); } catch (Exception ignored) { } }
    boolean deviceWrapped() { return deviceWrap != null && deviceWrap.getBaseFile().exists(); }
    boolean codeWrapped() { return codeWrap != null && codeWrap.getBaseFile().exists(); }
    private boolean vaultRecord(byte[] bytes) { return sealable && magic(bytes, "P1R2") && vaultInUse(); }
    private byte[] openVaultRecord(byte[] bytes) throws Exception {
        byte[] key; synchronized (this) { key = dek; }
        if (key == null) throw new NeedsUnlock();
        return vaultOpenBytes(bytes, key);
    }
    static byte[] vaultBytes(byte[] plain, byte[] key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(key, "AES"));
        cipher.updateAAD(VAULT_AAD);
        byte[] encrypted = cipher.doFinal(plain), iv = cipher.getIV();
        if (iv == null || iv.length != 12) throw new Exception("The wallet couldn't be saved.");
        byte[] out = new byte[4 + 12 + encrypted.length];
        out[0] = 'P'; out[1] = '1'; out[2] = 'R'; out[3] = '2';
        System.arraycopy(iv, 0, out, 4, 12); System.arraycopy(encrypted, 0, out, 16, encrypted.length);
        return out;
    }
    static byte[] vaultOpenBytes(byte[] bytes, byte[] key) throws Exception {
        if (!magic(bytes, "P1R2") || bytes.length < 16 + 16) throw new Damaged("Local file is invalid");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new javax.crypto.spec.SecretKeySpec(key, "AES"), new GCMParameterSpec(128, Arrays.copyOfRange(bytes, 4, 16)));
        cipher.updateAAD(VAULT_AAD);
        try { return cipher.doFinal(bytes, 16, bytes.length - 16); }
        catch (javax.crypto.AEADBadTagException bad) { throw new Damaged("Local file could not be decrypted"); }
    }
    /** The Keystore key behind the fingerprint or screen lock. Null when the phone has no screen lock. */
    private static SecretKey vaultKey(Context context, boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        if (store.containsAlias(VAULT_ALIAS)) return (SecretKey) store.getKey(VAULT_ALIAS, null);
        if (!create || !context.getSystemService(android.app.KeyguardManager.class).isDeviceSecure()) return null;
        for (boolean strongBox : new boolean[]{true, false}) {
            if (strongBox && android.os.Build.VERSION.SDK_INT < 28) continue;
            try {
                KeyGenParameterSpec.Builder spec = new KeyGenParameterSpec.Builder(VAULT_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(false);
                if (android.os.Build.VERSION.SDK_INT >= 30) spec.setUserAuthenticationParameters(30, KeyProperties.AUTH_BIOMETRIC_STRONG | KeyProperties.AUTH_DEVICE_CREDENTIAL);
                else spec.setUserAuthenticationValidityDurationSeconds(30);
                if (strongBox && android.os.Build.VERSION.SDK_INT >= 28) spec.setIsStrongBoxBacked(true);
                KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                generator.init(spec.build());
                return generator.generateKey();
            } catch (Exception unavailable) { if (!strongBox) throw unavailable; } // StrongBox missing: hardware-backed TEE key instead
        }
        return null;
    }
    /** Wraps the record key with the fingerprint / screen-lock key. Only works within 30 s of that authentication. */
    private byte[] wrapForDevice(Context context, byte[] key) throws Exception {
        SecretKey wrapping = vaultKey(context, true);
        if (wrapping == null) return null;
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, wrapping); cipher.updateAAD("P1VD".getBytes(StandardCharsets.US_ASCII));
        byte[] sealed = cipher.doFinal(key), iv = cipher.getIV(), out = new byte[4 + 12 + sealed.length];
        out[0] = 'P'; out[1] = '1'; out[2] = 'V'; out[3] = 'D'; System.arraycopy(iv, 0, out, 4, 12); System.arraycopy(sealed, 0, out, 16, sealed.length);
        return out;
    }
    private byte[] unwrapForDevice(Context context, byte[] wrapped) throws Exception {
        SecretKey wrapping = vaultKey(context, false);
        if (wrapping == null || !magic(wrapped, "P1VD") || wrapped.length < 16 + 48) throw new NeedsUnlock();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, wrapping, new GCMParameterSpec(128, Arrays.copyOfRange(wrapped, 4, 16)));
        cipher.updateAAD("P1VD".getBytes(StandardCharsets.US_ASCII));
        return cipher.doFinal(wrapped, 16, wrapped.length - 16);
    }
    /** App codes are short, so the input to Argon2id is labelled (and long enough for it); the result never leaves memory. */
    private static byte[] codeKey(String code, byte[] header) throws Exception {
        int memory = ((header[5] & 255) << 24) | ((header[6] & 255) << 16) | ((header[7] & 255) << 8) | (header[8] & 255), passes = header[9] & 255;
        JSONObject result = new JSONObject(NativeCore.call(new JSONObject().put("op", "key_passphrase_derive").put("passphrase", "parano1d-app-code:" + code)
            .put("salt", WalletKeys.hex(Arrays.copyOfRange(header, 10, CODE_HEADER))).put("memory_kib", memory).put("passes", passes).toString()));
        if (!result.optBoolean("ok")) throw new Exception("The app code couldn't be checked.");
        byte[] key = WalletKeys.unhex(result.getJSONObject("result").getString("key"));
        if (key.length != 32) throw new Exception("The app code couldn't be checked.");
        return key;
    }
    private byte[] wrapForCode(String code, byte[] key) throws Exception {
        byte[] header = new byte[CODE_HEADER], salt = new byte[32]; new java.security.SecureRandom().nextBytes(salt);
        header[0] = 'P'; header[1] = '1'; header[2] = 'V'; header[3] = 'C'; header[4] = 1;
        header[5] = (byte) (CODE_MEMORY_KIB >>> 24); header[6] = (byte) (CODE_MEMORY_KIB >>> 16); header[7] = (byte) (CODE_MEMORY_KIB >>> 8); header[8] = (byte) CODE_MEMORY_KIB;
        header[9] = (byte) CODE_PASSES; System.arraycopy(salt, 0, header, 10, 32);
        byte[] derived = codeKey(code, header);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(derived, "AES")); cipher.updateAAD(header);
            byte[] sealed = cipher.doFinal(key), iv = cipher.getIV(), inner = new byte[CODE_HEADER + 12 + sealed.length];
            System.arraycopy(header, 0, inner, 0, CODE_HEADER); System.arraycopy(iv, 0, inner, CODE_HEADER, 12); System.arraycopy(sealed, 0, inner, CODE_HEADER + 12, sealed.length);
            // Outer layer: this phone's Keystore key, so the file alone can't be attacked away from the phone.
            Cipher outer = Cipher.getInstance("AES/GCM/NoPadding"); outer.init(Cipher.ENCRYPT_MODE, key()); outer.updateAAD("P1VC".getBytes(StandardCharsets.US_ASCII));
            byte[] wrapped = outer.doFinal(inner), oiv = outer.getIV(), out = new byte[4 + 12 + wrapped.length];
            out[0] = 'P'; out[1] = '1'; out[2] = 'V'; out[3] = 'C'; System.arraycopy(oiv, 0, out, 4, 12); System.arraycopy(wrapped, 0, out, 16, wrapped.length);
            return out;
        } finally { Arrays.fill(derived, (byte) 0); }
    }
    private byte[] unwrapForCode(String code, byte[] file) throws Exception {
        if (!magic(file, "P1VC") || file.length < 16 + CODE_HEADER + 12 + 48) throw new Damaged("The app code key is damaged");
        Cipher outer = Cipher.getInstance("AES/GCM/NoPadding"); outer.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Arrays.copyOfRange(file, 4, 16)));
        outer.updateAAD("P1VC".getBytes(StandardCharsets.US_ASCII));
        byte[] inner = outer.doFinal(file, 16, file.length - 16);
        byte[] header = Arrays.copyOfRange(inner, 0, CODE_HEADER);
        if (!magic(header, "P1VC") || header[4] != 1) throw new Damaged("The app code key is damaged");
        byte[] derived = codeKey(code, header);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new javax.crypto.spec.SecretKeySpec(derived, "AES"), new GCMParameterSpec(128, Arrays.copyOfRange(inner, CODE_HEADER, CODE_HEADER + 12)));
            cipher.updateAAD(header);
            try { return cipher.doFinal(inner, CODE_HEADER + 12, inner.length - CODE_HEADER - 12); }
            catch (javax.crypto.AEADBadTagException wrong) { throw new Exception("Wrong app code."); }
        } finally { Arrays.fill(derived, (byte) 0); Arrays.fill(inner, (byte) 0); }
    }
    private static void writeAtomic(AtomicFile target, byte[] bytes) throws Exception {
        FileOutputStream stream = null;
        try { stream = target.startWrite(); stream.write(bytes); target.finishWrite(stream); }
        catch (Exception error) { if (stream != null) target.failWrite(stream); throw error; }
    }
    /** After a fingerprint or the screen lock (within 30 s): opens the vault, or moves a 169 record into it. */
    synchronized void openWithDevice(Context context) throws Exception {
        if (dek != null) return;
        if (!vaultInUse()) { migrate(context, null); return; }
        if (!deviceWrapped()) throw new Exception("Enter your app code to unlock the wallet.");
        dek = unwrapForDevice(context, deviceWrap.readFully());
    }
    /** After the app code was checked: opens the vault, or moves a 169 record into it; adds the code key if missing. */
    synchronized void openWithCode(Context context, String code) throws Exception {
        if (dek == null) {
            if (!vaultInUse()) { migrate(context, code); return; }
            if (!codeWrapped()) throw new Exception("Use your fingerprint or screen lock once to finish setting up the app code.");
            dek = unwrapForCode(code, codeWrap.readFully());
            return;
        }
        if (!codeWrapped()) writeAtomic(codeWrap, wrapForCode(code, dek));
    }
    /** While the vault is open: adds the fingerprint / screen-lock key if it is missing (right after that authentication). */
    synchronized void addDeviceWrap(Context context) {
        if (dek == null || deviceWrapped()) return;
        try { byte[] wrapped = wrapForDevice(context, dek); if (wrapped != null && Arrays.equals(unwrapForDevice(context, wrapped), dek)) writeAtomic(deviceWrap, wrapped); }
        catch (Exception notNow) { /* no screen lock, or the 30 s window has passed: next time */ }
    }
    /** The app code changed: a new code key replaces the old one (the vault must be open). */
    synchronized void rewrapCode(String code) throws Exception {
        if (dek == null) { if (vaultInUse()) throw new NeedsUnlock(); return; } // not moved yet: the next unlock with the code moves it
        byte[] wrapped = wrapForCode(code, dek);
        if (!Arrays.equals(unwrapForCode(code, wrapped), dek)) throw new Exception("The app code couldn't be saved. Nothing changed.");
        writeAtomic(codeWrap, wrapped);
    }
    /** The app code was removed: its key goes too, but never the last way in. */
    synchronized void dropCodeWrap() throws Exception {
        if (!codeWrapped()) return;
        if (!deviceWrapped()) throw new Exception("Set a phone screen lock first: the app code is the only way to open this wallet.");
        codeWrap.delete();
    }
    /** The wallet locked: the record key leaves memory. */
    synchronized void lockVault() { if (dek != null) Arrays.fill(dek, (byte) 0); dek = null; }
    /**
     * Moves a 169 record into the vault: a new record key, the wrap for the way the person just unlocked, the record written
     * in the new format and read back through that wrap, and compared byte for byte, before the old file is replaced.
     * On any failure the old file stays as it was.
     */
    private void migrate(Context context, String code) throws Exception {
        if (!file.getBaseFile().exists()) return; // nothing saved yet: the first save after an unlock moves in
        byte[] old = file.readFully();
        if (magic(old, "P1R2")) throw new Damaged("The wallet's keys are missing"); // never treat a vault record as the old format
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Arrays.copyOfRange(old, 0, 12))); cipher.updateAAD(aad);
        byte[] plain = cipher.doFinal(old, 12, old.length - 12);
        byte[] key = new byte[32]; new java.security.SecureRandom().nextBytes(key);
        AtomicFile wrapFile = code == null ? deviceWrap : codeWrap;
        boolean wrote = false;
        try {
            byte[] wrapped = code == null ? wrapForDevice(context, key) : wrapForCode(code, key);
            if (wrapped == null) return; // no screen lock: wait for the app code
            byte[] back = code == null ? unwrapForDevice(context, wrapped) : unwrapForCode(code, wrapped);
            if (!Arrays.equals(back, key)) throw new Exception("The wallet couldn't be moved. Nothing changed.");
            byte[] record = vaultBytes(plain, key);
            if (!Arrays.equals(vaultOpenBytes(record, back), plain)) throw new Exception("The wallet couldn't be moved. Nothing changed.");
            writeAtomic(wrapFile, wrapped); wrote = true;
            if (!Arrays.equals(code == null ? unwrapForDevice(context, wrapFile.readFully()) : unwrapForCode(code, wrapFile.readFully()), key)) throw new Exception("The wallet couldn't be moved. Nothing changed.");
            writeAtomic(file, record);
            if (!Arrays.equals(vaultOpenBytes(file.readFully(), key), plain)) { writeAtomic(file, old); throw new Exception("The wallet couldn't be moved. Nothing changed."); }
            dek = key; key = null;
        } catch (Exception failed) {
            if (wrote && dek == null) { // put everything back as it was
                try { if (!Arrays.equals(file.readFully(), old)) writeAtomic(file, old); } catch (Exception ignored) { }
                wrapFile.delete();
            }
            throw failed;
        } finally { Arrays.fill(plain, (byte) 0); if (key != null) Arrays.fill(key, (byte) 0); }
    }
    /** Erase after 10 wrong app codes, or Forgot: the vault's keys go with the record. */
    synchronized void eraseVault() { lockVault(); if (deviceWrap != null) deviceWrap.delete(); if (codeWrap != null) codeWrap.delete(); }
}
