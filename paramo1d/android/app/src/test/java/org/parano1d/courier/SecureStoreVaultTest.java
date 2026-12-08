package org.parano1d.courier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

/** Build 170 vault record format: "P1R2" | IV | AES-256-GCM(record key, record); any change or wrong key is refused. */
public class SecureStoreVaultTest {
    private static byte[] key(int fill) { byte[] k = new byte[32]; java.util.Arrays.fill(k, (byte) fill); return k; }
    private static final byte[] RECORD = "{\"seed_hex\":\"ab\",\"contacts\":[]}".getBytes(StandardCharsets.UTF_8);

    @Test public void roundTripsWithTheRecordKey() throws Exception {
        byte[] sealed = SecureStore.vaultBytes(RECORD, key(7));
        assertEquals("P1R2", new String(sealed, 0, 4, StandardCharsets.US_ASCII));
        assertEquals(4 + 12 + RECORD.length + 16, sealed.length);
        assertArrayEquals(RECORD, SecureStore.vaultOpenBytes(sealed, key(7)));
    }
    @Test public void freshIvEachTime() throws Exception {
        byte[] a = SecureStore.vaultBytes(RECORD, key(7)), b = SecureStore.vaultBytes(RECORD, key(7));
        assertEquals(false, java.util.Arrays.equals(a, b));
    }
    @Test public void refusesAWrongKeyOrAnyChange() throws Exception {
        byte[] sealed = SecureStore.vaultBytes(RECORD, key(7));
        try { SecureStore.vaultOpenBytes(sealed, key(8)); fail("wrong key"); } catch (SecureStore.Damaged expected) { }
        for (int i : new int[]{5, 20, sealed.length - 1}) {
            byte[] changed = sealed.clone(); changed[i] ^= 1;
            try { SecureStore.vaultOpenBytes(changed, key(7)); fail("changed byte " + i); } catch (SecureStore.Damaged expected) { }
        }
        byte[] wrongMagic = sealed.clone(); wrongMagic[3] = '1';
        try { SecureStore.vaultOpenBytes(wrongMagic, key(7)); fail("not a vault record"); } catch (SecureStore.Damaged expected) { }
        try { SecureStore.vaultOpenBytes(new byte[10], key(7)); fail("too short"); } catch (SecureStore.Damaged expected) { }
    }
}
