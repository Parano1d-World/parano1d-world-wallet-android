package org.parano1d.courier;

import static org.junit.Assert.*;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.spec.ECPrivateKeySpec;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Wallet Link p1wc1 on Android, checked against fixed vectors made by an independent WebCrypto implementation of the
 * site's side (the same primitives as the website's js/core/wallet-link.js): code, opening the site's sealed request,
 * sealing the wallet's hello byte for byte, replay refusal, strict link parsing and the same-origin "Back to site".
 */
public class WalletLinkTest {
    static final String SID = "AAECAwQFBgcICQoLDA0ODw", ORIGIN = "https://parano1dworld.com";
    static final String SITE_PUB = "BGv4XV_oRZixDKYZnsCczX013NcZX90dx3N6DGcAbvJRuVLyXuwd7tH8oZGDiZBGY1fTFK37fpdguNmvyPOala0";
    static final String WALLET_PUB = "BAObhS22IkCKvlihjA8FZjGmykss_uwZiq4lAXytCdTo4gi2FuDcV3Wl2EB3XTja_UZ22jQQAhXovoV77SukrDA";
    static final String LINK = "https://parano1dworld.com/walletlink#p1wc1." + SID + "." + SITE_PUB;
    static final String S2W_1 = "1.rKsFGPZUfn5c79PIpqkss3J4D8DOvLjMtKKOW5f_ankndEQw4xIGh88UeV6FQjNh3gBVn9Bz6-dGjEcO1kg";
    static final String HELLO_1 = "1.UiDlI0gP33uXA6s7_vPRj5iP0y16L4QfQG92yQ3LS4-zk0gSoZUFC912Sva8uxUF2QhvOSPeI4bGpgbZnwNy7A";

    static KeyPair wallet() throws Exception {
        PrivateKey d = KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new BigInteger("2e".repeat(32), 16), WalletLink.p256()));
        return new KeyPair(WalletLink.publicKey(WalletLink.unb64u(WALLET_PUB)), d);
    }

    @Test public void matchesTheSitesKeysCodeAndBoxes() throws Exception {
        WalletLink.Link link = WalletLink.parse(LINK);
        assertNotNull(link);
        assertEquals(SID, link.sid);
        WalletLink.Keys keys = WalletLink.derive(wallet(), link.sitePub, link.sid, ORIGIN);
        assertEquals("482 266", keys.code);
        JSONObject session = WalletLink.session(link, ORIGIN, keys, 1000, null);
        JSONObject request = WalletLink.openFor(session, S2W_1);
        assertEquals("p1w_chainId", request.getString("method"));
        assertEquals("a1", request.getString("id"));
        byte[] hello = "{\"type\":\"hello\",\"app\":\"android\",\"name\":\"\",\"v\":1}".getBytes(StandardCharsets.UTF_8);
        assertEquals("the hello is sealed byte for byte like the site expects", HELLO_1, WalletLink.seal(keys.w2s, SID, "w2s", 1, hello));
        assertEquals(WALLET_PUB, WalletLink.b64u(WalletLink.x963(WalletLink.publicKey(WalletLink.unb64u(WALLET_PUB)))));
    }

    @Test public void refusesReplaysTamperingAndTheWrongDirection() throws Exception {
        WalletLink.Link link = WalletLink.parse(LINK);
        WalletLink.Keys keys = WalletLink.derive(wallet(), link.sitePub, link.sid, ORIGIN);
        JSONObject session = WalletLink.session(link, ORIGIN, keys, 1000, null);
        WalletLink.openFor(session, S2W_1);
        try { WalletLink.openFor(session, S2W_1); fail("replay"); } catch (Exception expected) { }
        JSONObject fresh = WalletLink.session(link, ORIGIN, keys, 1000, null);
        String tampered = S2W_1.substring(0, S2W_1.length() - 2) + (S2W_1.endsWith("A") ? "BA" : "AA");
        try { WalletLink.openFor(fresh, tampered); fail("tampered"); } catch (Exception expected) { }
        try { WalletLink.openFor(fresh, "2" + S2W_1.substring(1)); fail("counter is part of the nonce"); } catch (Exception expected) { }
        try { WalletLink.openFor(fresh, HELLO_1); fail("our own direction"); } catch (Exception expected) { }
        try { WalletLink.derive(wallet(), link.sitePub, link.sid, "https://parano1dworld.com.evil.example"); } catch (Exception ignored) { }
        assertEquals(0, fresh.getLong("seen"));
    }

    @Test public void parsesOnlyRealLinks() {
        assertNotNull(WalletLink.parse("p1wc1." + SID + "." + SITE_PUB));
        assertNotNull(WalletLink.parse("  " + LINK + "\n"));
        assertNull(WalletLink.parse(null));
        // One-tap host (9 Dec): go.parano1dworld.com is the same link; look-alike hosts are not.
        assertNotNull(WalletLink.parse("https://go.parano1dworld.com/walletlink#p1wc1." + SID + "." + SITE_PUB));
        assertNull(WalletLink.parse("https://go.parano1dworld.com.example/walletlink#p1wc1." + SID + "." + SITE_PUB));
        assertNull(WalletLink.parse("https://xgo.parano1dworld.com/walletlink#p1wc1." + SID + "." + SITE_PUB));
        assertNull(WalletLink.parse("http://go.parano1dworld.com/walletlink#p1wc1." + SID + "." + SITE_PUB));
        assertTrue(WalletLink.linkHost("go.parano1dworld.com"));
        assertTrue(WalletLink.linkHost("parano1dworld.com"));
        assertFalse(WalletLink.linkHost("go.parano1dworld.com.example"));
        assertFalse(WalletLink.linkHost("www.parano1dworld.com"));
        assertFalse(WalletLink.linkHost(null));
        assertNull(WalletLink.parse("https://evil.example/walletlink#p1wc1." + SID + "." + SITE_PUB));
        assertNull(WalletLink.parse("p1wc2." + SID + "." + SITE_PUB));
        assertNull(WalletLink.parse("p1wc1." + SID + "x." + SITE_PUB));
        assertNull("a changed key is not on the curve", WalletLink.parse("p1wc1." + SID + "." + SITE_PUB.substring(0, 40) + (SITE_PUB.charAt(40) == 'A' ? "B" : "A") + SITE_PUB.substring(41)));
        assertNull(WalletLink.parse("p1wc1." + SID + "." + SITE_PUB + ".extra"));
        assertNull("not a point on the curve", WalletLink.parse("p1wc1." + SID + ".BA" + "A".repeat(85)));
        assertNull(WalletLink.parse(LINK + "&return=https://parano1dworld.com"));
    }

    @Test public void originsWarningsAndBackToSite() {
        assertTrue(WalletLink.originOk("https://parano1dworld.com"));
        assertTrue(WalletLink.originOk("http://127.0.0.1:8080"));
        assertFalse(WalletLink.originOk("http://parano1dworld.com"));
        assertFalse(WalletLink.originOk("https://Parano1dWorld.com"));
        assertTrue(WalletLink.warnings("https://parano1dworld.com").isEmpty());
        assertFalse(WalletLink.warnings("https://parano1dworld-dex.com").isEmpty());
        assertFalse(WalletLink.warnings("https://xn--parano1d-9za.com").isEmpty());
        assertEquals("https://parano1dworld.com/markets.html", WalletLink.sameOriginReturn("https://parano1dworld.com/markets.html", ORIGIN));
        assertNull(WalletLink.sameOriginReturn("https://user:pw@parano1dworld.com/", ORIGIN));
        assertNull(WalletLink.sameOriginReturn("http://parano1dworld.com/", ORIGIN));
        assertNull(WalletLink.sameOriginReturn("https://parano1dworld.com:8443/", ORIGIN));
        assertNull(WalletLink.sameOriginReturn("javascript:alert(1)", ORIGIN));
    }

    @Test public void forgetsAfterADayIdle() throws Exception {
        JSONObject s = new JSONObject().put("linked_ms", 0).put("active_ms", 1000);
        assertFalse(WalletLink.idle(s, 1000 + WalletLink.IDLE_MS));
        assertTrue(WalletLink.idle(s, 1001 + WalletLink.IDLE_MS));
    }

    /** 17 Dec (§1/§3): a native desktop app's id links like a site but is never shown as checked. */
    @Test public void aDesktopAppIdLinksButIsNeverChecked() throws Exception {
        assertTrue(WalletLink.originOk("app:no1dswap")); assertTrue(WalletLink.originOk("app:test-app"));
        for (String bad : new String[]{"app:ab", "app:No1dSwap", "app:no1d_swap", "app:" + "a".repeat(33), "app://no1dswap", "app:no1dswap.com"}) assertFalse(bad, WalletLink.originOk(bad));
        assertEquals("no1dswap (desktop app)", WalletLink.host("app:no1dswap"));
        assertNull("an app may link", WalletLink.neverReason("app:no1dswap"));
        assertFalse("never a checked site", WalletLink.verifiedSite("app:no1dswap"));
        assertTrue("the Link screen says the name isn't checked", WalletLink.warnings("app:no1dswap").contains(WalletLink.APP_NOTE));
        assertTrue(WalletLink.warnings("https://example.org").isEmpty());
        assertFalse(WalletLink.warnings("app:no1dswap").contains(WalletLink.APP_NAME_NOTE));
        for (String look : new String[]{"app:parano1d-wallet", "app:my-paranoid", "app:noidswap"}) assertTrue(look, WalletLink.warnings(look).contains(WalletLink.APP_NAME_NOTE));
        // The app id is mixed into the keys exactly as an origin is.
        java.security.KeyPair site = WalletLink.newKeyPair(), me = WalletLink.newKeyPair();
        String pub = WalletLink.b64u(WalletLink.x963((java.security.interfaces.ECPublicKey) site.getPublic())), sid = WalletLink.b64u(new byte[16]);
        WalletLink.Keys app = WalletLink.derive(me, pub, sid, "app:no1dswap"), web = WalletLink.derive(me, pub, sid, "https://no1dswap.com");
        assertNotEquals(app.code, web.code);
    }
}
