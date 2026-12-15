package org.parano1d.courier;

import static org.junit.Assert.*;

import org.junit.Test;

/** The owner's trading-rules key is pinned, is a valid Ed25519 key, and is not the test key. */
public class FeatureRulesTest {
    @Test public void theOwnersKeyIsPinned() {
        assertEquals("08ecdfba93da254899c2e45e5b873b71139fe9a764f12a9bd3320cc5eeb1dec2", FeatureRules.KEY_HEX);
        byte[] key = WalletKeys.unhex(FeatureRules.KEY_HEX);
        assertEquals(32, key.length);
        assertTrue("a valid Ed25519 point", org.bouncycastle.math.ec.rfc8032.Ed25519.validatePublicKeyFull(key, 0));
    }
    @Test public void theTestKeyIsNotPinned() {
        byte[] testPrivate = new byte[32]; java.util.Arrays.fill(testPrivate, (byte) 7);
        byte[] testPublic = new org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters(testPrivate, 0).generatePublicKey().getEncoded();
        assertNotEquals(WalletKeys.hex(testPublic), FeatureRules.KEY_HEX);
    }
}
