package org.parano1d.courier;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** P1WMV1, the shared vectors (the design notes) and every refusal in spec §10. */
public class DeviceMoveTest {
    static final String RECV_PRIV = "7a57bdc648a4da16e90d247c7332080e9be536cd14888865ff25c36306b0a06f";
    static final String SEND_PRIV = "c82b7d808f143f584537df308bfcc02cab67dbe8c206e10b102d1716b074c29f";
    static final String SID = "3ab90d25ca561783d38fed1ff9ef0780";
    static final String RECV_PUB = "04d000a72dc145ae8cae3e21f920ca3eb6c3d3f6929a98cfe0eaf8d58dc79c0ffeffd0277dad4627f69895f0a97009a1016c31e7047121a7883a054cdadb31a6c0";
    static final String SEND_PUB = "04056cddc1a829035124adc15f18f73492230d1da9954e6761d52a6e76b82ff2e89bd48014dbf8bbb539b6e871a5ace7bdd535e9e5cc91fa854cb3b312272cebdd";
    static final String OFFER = "P1WMV1:O:OrkNJcpWF4PTj-0f-e8HgA:BNAApy3BRa6Mrj4h-SDKPrbD0_aSmpjP4Or41Y3HnA_-_9Anfa1GJ_aYlfCpcAmhAWwx5wRxIaeIOgVM2tsxpsA:qt:ios:192.168.1.20:50123";
    static final String HELLO = "P1WMV1:H:OrkNJcpWF4PTj-0f-e8HgA:BAVs3cGoKQNRJK3BXxj3NJIjDR2plU5nYdUqbna4L_Lom9SAFNv4u7U5tuhxpaznvdU16eXMkfqFTLOzEics690";
    static final String SHARED = "f9852ea07e18ae6877bb877c03b6ef4950e6624360ade525f464eedbd0b0799a";
    static final String K_SR = "d146008d209490bb3ad28258d829e1c0219d01b49510d47da1b44f125f8eb742";
    static final String K_RS = "5eae32099945a4c061f881c53e0cb2769202e5ee0f4ab9a54feb0534864eb1cb";
    static final String STREAM_SHA = "00b6b93d3ddb3ce139f8672a832995e18405f2e03d3edf557aa1d73b3102781b";
    static final String FIRST_RECORD_PREFIX = "000100100023da4970426b54520fe64dd763755c9ac61a50465e3c1a3b17892d1e106d05206b53f36c0c9f02fe1ff581c18d94b72e17fcff893c553149aecba0";
    static final String READY = "000000150145efc058c9697a3aa42e5440b733a59a584791d089";
    static final String BUNDLE = "{\"v\":1,\"kind\":\"p1w-bundle\",\"note\":\"vector\"}";
    static final String DEFLATE = "ab562a53b232d451cacecc4b51b2522a302cd74d2acd4bc94955d251cacb2f49058a95a52697e41729d50200";
    static final String FILE_PASS = "correct horse battery";
    static final String FILE = "503157420100002000015182c2445dcce0e745669e44a7d66dcc90ec596096d3a4c2840c884b005efa3156b3e5727903443455473ec78e8ce7940000003c017b8d11858419264db9965eac8277ad8344ec59ae5fc0d6ec31e3b1337b453fc5f0d6c4aefce06f2c1ecd3eba5de8d17b6932e5b9523a95f1ff589866";
    static final String QR_FRAME = "P1M1/3ab90d25/1/1/m9e1sXnGdadlhppxhnrBQxbonBqVwX45HbjZqursZvEAAAAdAVC2Kh8qTiI0foMovQuutVKsaDp1FwCa/B1U9qrV";

    static byte[] h(String s) { return DeviceMove.unhex(s); }
    /** Argon2id for tests (the app uses the Rust core with the same parameters). */
    static final DeviceMove.Argon2 ARGON = (pass, salt, mem, passes) -> {
        org.bouncycastle.crypto.params.Argon2Parameters p = new org.bouncycastle.crypto.params.Argon2Parameters.Builder(org.bouncycastle.crypto.params.Argon2Parameters.ARGON2_id)
            .withVersion(org.bouncycastle.crypto.params.Argon2Parameters.ARGON2_VERSION_13).withMemoryAsKB(mem).withIterations(passes).withParallelism(1).withSalt(salt).build();
        org.bouncycastle.crypto.generators.Argon2BytesGenerator g = new org.bouncycastle.crypto.generators.Argon2BytesGenerator(); g.init(p);
        byte[] out = new byte[32]; g.generateBytes(pass.getBytes(StandardCharsets.UTF_8), out); return out;
    };
    static byte[] vectorPayload() { byte[] p = new byte[76800]; for (int i = 0; i < p.length; i++) p[i] = (byte) (i % 256); return p; }

    @Test public void offerAndHelloMatchTheVectors() throws Exception {
        assertEquals(OFFER, DeviceMove.offerText(h(SID), h(RECV_PUB), "qt", "ios", Collections.singletonList("192.168.1.20:50123")));
        DeviceMove.Offer o = DeviceMove.parseOffer(OFFER);
        assertNotNull(o);
        assertArrayEquals(h(SID), o.sid); assertArrayEquals(h(RECV_PUB), o.pub);
        assertEquals("qt", o.caps); assertEquals("ios", o.platform); assertEquals(Collections.singletonList("192.168.1.20:50123"), o.endpoints);
        assertEquals(HELLO, DeviceMove.helloText(h(SID), h(SEND_PUB)));
        assertArrayEquals(h(SEND_PUB), DeviceMove.parseHello(HELLO, h(SID)));
    }

    @Test public void keysAndCodeMatchTheVectors() throws Exception {
        PrivateKey r = DeviceMove.privateKey(h(RECV_PRIV)), s = DeviceMove.privateKey(h(SEND_PRIV));
        assertEquals(SHARED, DeviceMove.hex(DeviceMove.ecdh(r, h(SEND_PUB))));
        assertEquals(SHARED, DeviceMove.hex(DeviceMove.ecdh(s, h(RECV_PUB))));
        DeviceMove.Session k = DeviceMove.session(h(SHARED), h(SID), h(RECV_PUB), h(SEND_PUB));
        assertEquals(K_SR, DeviceMove.hex(k.senderToReceiver));
        assertEquals(K_RS, DeviceMove.hex(k.receiverToSender));
        assertEquals("062699", k.code); assertEquals("062 699", k.shown());
        assertEquals("the sender code (spec §4, 80-byte HKDF)", "831829", k.senderCode); assertEquals("831 829", DeviceMove.shown(k.senderCode));
    }

    @Test public void typedCodesMustMatchExactly() {
        assertTrue(DeviceMove.codeMatches("062699", "062699"));
        assertTrue("spaces as shown", DeviceMove.codeMatches(" 062 699 ", "062699"));
        for (String wrong : new String[]{"062698", "62699", "0626990", "", null, "06269a", "831829"}) assertFalse(String.valueOf(wrong), DeviceMove.codeMatches(wrong, "062699"));
        assertFalse(DeviceMove.codeMatches("062699", null));
    }

    @Test public void streamReadyDeflateQrAndFileMatchTheVectors() throws Exception {
        byte[] stream = DeviceMove.sealStream(h(K_SR), vectorPayload(), 0);
        assertEquals(76842, stream.length);
        assertEquals(STREAM_SHA, DeviceMove.hex(DeviceMove.sha256(stream)));
        assertTrue(DeviceMove.hex(stream).startsWith(FIRST_RECORD_PREFIX));
        assertArrayEquals(vectorPayload(), DeviceMove.openStream(h(K_SR), stream, 0));
        assertEquals(READY, DeviceMove.hex(DeviceMove.record(h(K_RS), 0, "ready".getBytes(StandardCharsets.US_ASCII), true)));
        assertEquals(DEFLATE, DeviceMove.hex(DeviceMove.compress(BUNDLE.getBytes(StandardCharsets.UTF_8))));
        assertEquals(BUNDLE, new String(DeviceMove.decompress(h(DEFLATE), DeviceMove.MAX_BUNDLE), StandardCharsets.UTF_8));
        byte[] small = DeviceMove.sealStream(h(K_SR), "small payload".getBytes(StandardCharsets.UTF_8), 0);
        assertEquals(Collections.singletonList(QR_FRAME), DeviceMove.qrFrames(small, h(SID)));
        DeviceMove.QrAssembler a = new DeviceMove.QrAssembler(h(SID));
        assertEquals(DeviceMove.QrAssembler.DONE, a.add(QR_FRAME));
        assertEquals("small payload", new String(DeviceMove.openStream(h(K_SR), a.stream, 0), StandardCharsets.UTF_8));
        // The file: the vector opens with its passphrase, and our own file of the same inputs is byte-identical.
        assertEquals(BUNDLE, new String(DeviceMove.openFile(FILE_PASS, h(FILE), ARGON), StandardCharsets.UTF_8));
        byte[] header = Arrays.copyOfRange(h(FILE), 0, 58);
        byte[] again = DeviceMove.sealFile(FILE_PASS, BUNDLE.getBytes(StandardCharsets.UTF_8), 8192, 1, Arrays.copyOfRange(header, 10, 42), Arrays.copyOfRange(header, 42, 58), ARGON);
        assertEquals(FILE, DeviceMove.hex(again));
    }

    @Test public void badOffersAreRefused() {
        String key = "BNAApy3BRa6Mrj4h-SDKPrbD0_aSmpjP4Or41Y3HnA_-_9Anfa1GJ_aYlfCpcAmhAWwx5wRxIaeIOgVM2tsxpsA", sid = "OrkNJcpWF4PTj-0f-e8HgA";
        String base = "P1WMV1:O:" + sid + ":" + key + ":";
        assertNotNull(DeviceMove.parseOffer(base + "q:web:"));
        assertNotNull(DeviceMove.parseOffer(base + "t:android:10.0.0.5:1024,172.31.255.1:65535,169.254.1.1:4000,100.127.0.1:5000"));
        for (String bad : new String[]{
            base + "qt:ios:8.8.8.8:50123",           // internet address
            base + "qt:ios:127.0.0.1:50123",         // loopback
            base + "qt:ios:172.32.0.1:50123",        // just outside 172.16/12
            base + "qt:ios:100.128.0.1:50123",       // just outside 100.64/10
            base + "qt:ios:192.168.1.20:1023",       // port too low
            base + "qt:ios:192.168.1.20:65536",      // port too high
            base + "qt:ios:192.168.1.20:050123",     // leading zero port
            base + "qt:ios:192.168.01.20:50123",     // leading zero address
            base + "qt:ios:[fe80::1]:50123",         // not IPv4
            base + "qt:ios:192.168.1.20",            // no port
            base + "qt:ios:",                        // t without endpoints
            base + "q:ios:192.168.1.20:50123",       // endpoints without t
            base + "x:ios:",                         // bad caps
            base + "q:mac:",                         // bad platform
            base + "t:ios:10.0.0.1:2000,10.0.0.2:2000,10.0.0.3:2000,10.0.0.4:2000,10.0.0.5:2000", // five endpoints
            "P1WMV1:O:" + sid + "A:" + key + ":q:ios:",  // bad sid
            "P1WMV1:O:" + sid + ":" + key.substring(0, key.length() - 1) + "B:q:ios:", // not on the curve
            "P1WMV2:O:" + sid + ":" + key + ":q:ios:",
            "P1WMV1:H:" + sid + ":" + key + ":q:ios:",
            base + "q:ios:" + "x".repeat(300),
        }) assertNull(bad, DeviceMove.parseOffer(bad));
    }

    @Test public void aHelloFromAnotherSessionIsIgnored() {
        byte[] other = h(SID).clone(); other[0] ^= 1;
        assertNull(DeviceMove.parseHello(HELLO, other));
        assertNull(DeviceMove.parseHello(HELLO + "x", h(SID)));
        assertNull(DeviceMove.parseHello(HELLO.replace(":H:", ":O:"), h(SID)));
    }

    private static void refused(byte[] key, byte[] data) {
        try { DeviceMove.openStream(key, data, 0); fail("accepted a changed stream"); } catch (Exception expected) { }
    }
    @Test public void anyChangeToTheStreamIsRefused() throws Exception {
        byte[] key = h(K_SR), stream = DeviceMove.sealStream(key, vectorPayload(), 0);
        int first = 5 + 65552;
        byte[] flipped = stream.clone(); flipped[100] ^= 1; refused(key, flipped);
        refused(key, Arrays.copyOf(stream, stream.length - 1));                         // cut off
        refused(key, Arrays.copyOfRange(stream, first, stream.length));                // first record dropped
        byte[] extra = Arrays.copyOf(stream, stream.length + 1); refused(key, extra);  // bytes after the final record
        byte[] notFinal = stream.clone(); notFinal[first + 4] = 0; refused(key, notFinal); // final flag changed
        byte[] earlyFinal = stream.clone(); earlyFinal[4] = 1; refused(key, earlyFinal);  // first record marked final
        refused(key, Arrays.copyOf(stream, first));                                    // missing final record
        try { DeviceMove.openStream(key, stream, 1); fail("accepted a wrong counter"); } catch (Exception expected) { }
        byte[] wrongKey = key.clone(); wrongKey[0] ^= 1; refused(wrongKey, stream);
        byte[] big = stream.clone(); big[0] = 0; big[1] = 2; big[2] = 0; big[3] = 0x11; refused(key, big); // over the size limit
        assertArrayEquals(new byte[0], DeviceMove.openStream(key, DeviceMove.sealStream(key, new byte[0], 0), 0)); // empty is one final record
    }

    @Test public void theReaderReadsFromAConnectionAndStopsAtTheFinalRecord() throws Exception {
        byte[] key = h(K_SR), stream = DeviceMove.sealStream(key, vectorPayload(), 0);
        DeviceMove.Reader r = new DeviceMove.Reader(new ByteArrayInputStream(stream), key, 0);
        assertEquals(65536, r.next().length); assertFalse(r.ended());
        assertEquals(11264, r.next().length); assertTrue(r.ended());
        assertNull(r.next());
    }

    @Test public void wrongPassphraseOrChangedHeaderIsRefused() throws Exception {
        try { DeviceMove.openFile("wrong horse battery", h(FILE), ARGON); fail(); } catch (Exception expected) { assertTrue(expected.getMessage().contains("Wrong passphrase")); }
        for (int at : new int[]{9, 20, 50}) {
            byte[] changed = h(FILE).clone(); changed[at] ^= 1;
            try { DeviceMove.openFile(FILE_PASS, changed, ARGON); fail("changed header byte " + at); } catch (Exception expected) { }
        }
        byte[] tooCostly = h(FILE).clone(); tooCostly[5] = 0x7f;
        try { DeviceMove.openFile(FILE_PASS, tooCostly, ARGON); fail(); } catch (Exception expected) { assertTrue(expected.getMessage().contains("damaged")); }
        try { DeviceMove.sealFile("short", new byte[1], ARGON); fail(); } catch (Exception expected) { assertTrue(expected.getMessage().contains("12 characters")); }
        try { DeviceMove.openFile(FILE_PASS, "not a file".getBytes(StandardCharsets.UTF_8), ARGON); fail(); } catch (Exception expected) { }
    }

    @Test public void qrFramesInAnyOrderAndOnlyThisSession() throws Exception {
        byte[] key = h(K_SR), stream = DeviceMove.sealStream(key, vectorPayload(), 0);
        List<String> frames = DeviceMove.qrFrames(stream, h(SID));
        assertTrue(frames.size() > 100);
        DeviceMove.QrAssembler a = new DeviceMove.QrAssembler(h(SID));
        List<String> shuffled = new java.util.ArrayList<>(frames); Collections.shuffle(shuffled, new java.util.Random(7));
        int last = -1;
        for (String f : shuffled) last = a.add(f);
        assertEquals(DeviceMove.QrAssembler.DONE, last);
        assertArrayEquals(vectorPayload(), DeviceMove.openStream(key, a.stream, 0));
        DeviceMove.QrAssembler b = new DeviceMove.QrAssembler(h(SID));
        assertEquals(DeviceMove.QrAssembler.FAILED, b.add(frames.get(0).replace("P1M1/3ab90d25/", "P1M1/deadbeef/")));
        assertEquals(DeviceMove.QrAssembler.IGNORED, b.add("P1C1/3ab90d25/1/1/AAAA"));
        try { DeviceMove.qrFrames(new byte[QR_LIMIT_BYTES], h(SID)); fail("more than 900 frames"); } catch (IllegalArgumentException expected) { }
    }
    static final int QR_LIMIT_BYTES = 900 * 420;

    @Test public void deflateLimits() throws Exception {
        try { DeviceMove.decompress(h(DEFLATE), 10); fail(); } catch (java.io.IOException expected) { }
        try { DeviceMove.decompress(Arrays.copyOf(h(DEFLATE), 10), DeviceMove.MAX_BUNDLE); fail(); } catch (java.io.IOException expected) { }
        byte[] trailing = Arrays.copyOf(h(DEFLATE), h(DEFLATE).length + 1);
        try { DeviceMove.decompress(trailing, DeviceMove.MAX_BUNDLE); fail(); } catch (java.io.IOException expected) { }
    }

    @Test public void aFullRunBetweenTwoDevices() throws Exception {
        java.security.KeyPair r = WalletLink.newKeyPair(), s = WalletLink.newKeyPair();
        byte[] sid = new byte[16]; new java.security.SecureRandom().nextBytes(sid);
        String offer = DeviceMove.offerText(sid, DeviceMove.publicBytes(r), "qt", "android", Collections.singletonList("192.168.0.12:40001"));
        DeviceMove.Offer o = DeviceMove.parseOffer(offer);
        byte[] pubS = DeviceMove.parseHello(DeviceMove.helloText(o.sid, DeviceMove.publicBytes(s)), sid);
        DeviceMove.Session atSender = DeviceMove.session(DeviceMove.ecdh(s.getPrivate(), o.pub), o.sid, o.pub, DeviceMove.publicBytes(s));
        DeviceMove.Session atReceiver = DeviceMove.session(DeviceMove.ecdh(r.getPrivate(), pubS), sid, DeviceMove.publicBytes(r), pubS);
        assertEquals(atSender.code, atReceiver.code); assertEquals(atSender.senderCode, atReceiver.senderCode);
        assertArrayEquals(atSender.senderToReceiver, atReceiver.senderToReceiver);
        byte[] bundle = DeviceMove.compress(BUNDLE.getBytes(StandardCharsets.UTF_8));
        assertEquals(BUNDLE, new String(DeviceMove.decompress(DeviceMove.openStream(atReceiver.senderToReceiver, DeviceMove.sealStream(atSender.senderToReceiver, bundle, 0), 0), DeviceMove.MAX_BUNDLE), StandardCharsets.UTF_8));
        // A photographed or swapped offer gives a different code.
        java.security.KeyPair m = WalletLink.newKeyPair();
        DeviceMove.Session mitm = DeviceMove.session(DeviceMove.ecdh(s.getPrivate(), DeviceMove.publicBytes(m)), sid, DeviceMove.publicBytes(m), DeviceMove.publicBytes(s));
        assertNotEquals(atReceiver.code, mitm.code); assertNotEquals(atReceiver.senderCode, mitm.senderCode);
    }

    @Test public void aComputersOwnCodeIsReadOnlyWhenItIsExactlyRight() throws Exception {
        byte[] sid = h(SID), pubS = h(SEND_PUB);
        String s = DeviceMove.senderOfferText(sid, pubS, Collections.singletonList("192.168.1.20:50123"));
        assertEquals("P1WMV1:S:OrkNJcpWF4PTj-0f-e8HgA:BAVs3cGoKQNRJK3BXxj3NJIjDR2plU5nYdUqbna4L_Lom9SAFNv4u7U5tuhxpaznvdU16eXMkfqFTLOzEics690:t:desktop:192.168.1.20:50123", s);
        DeviceMove.Offer o = DeviceMove.parseSenderOffer(s);
        assertNotNull(o); assertArrayEquals(sid, o.sid); assertArrayEquals(pubS, o.pub); assertEquals("desktop", o.platform);
        assertNull("an S code is never a receiver's offer", DeviceMove.parseOffer(s));
        assertNull("a receiver's offer is never an S code", DeviceMove.parseSenderOffer(OFFER));
        for (String bad : new String[]{s.replace(":t:desktop:", ":q:desktop:"), s.replace(":t:desktop:", ":qt:desktop:"),
                s.replace(":t:desktop:192.168.1.20:50123", ":q:desktop:"), s.replace(":desktop:", ":ios:"), s.replace(":desktop:", ":android:"),
                s.replace("192.168.1.20", "8.8.8.8"), s.replace("192.168.1.20", "127.0.0.1"), s.replace("50123", "80"),
                s + ",10.0.0.1:2000,10.0.0.2:2000,10.0.0.3:2000,10.0.0.4:2000"})
            assertNull(bad, DeviceMove.parseSenderOffer(bad));
    }

    @Test public void theComputersCodeMatchesTheSharedVectors() throws Exception {
        String offer = "P1WMV1:S:OrkNJcpWF4PTj-0f-e8HgA:BAVs3cGoKQNRJK3BXxj3NJIjDR2plU5nYdUqbna4L_Lom9SAFNv4u7U5tuhxpaznvdU16eXMkfqFTLOzEics690:t:desktop:192.168.1.30:50200";
        assertEquals(offer, DeviceMove.senderOfferText(h(SID), h(SEND_PUB), Collections.singletonList("192.168.1.30:50200")));
        DeviceMove.Offer o = DeviceMove.parseSenderOffer(offer);
        assertArrayEquals(h(SID), o.sid); assertArrayEquals(h(SEND_PUB), o.pub);
        assertEquals(Collections.singletonList("192.168.1.30:50200"), o.endpoints);
        assertEquals("the phone's answer, with its receiver key",
            "P1WMV1:H:OrkNJcpWF4PTj-0f-e8HgA:BNAApy3BRa6Mrj4h-SDKPrbD0_aSmpjP4Or41Y3HnA_-_9Anfa1GJ_aYlfCpcAmhAWwx5wRxIaeIOgVM2tsxpsA", DeviceMove.helloText(o.sid, h(RECV_PUB)));
        String head = "P1WMV1:S:OrkNJcpWF4PTj-0f-e8HgA:BAVs3cGoKQNRJK3BXxj3NJIjDR2plU5nYdUqbna4L_Lom9SAFNv4u7U5tuhxpaznvdU16eXMkfqFTLOzEics690:";
        for (String refused : new String[]{head + "q:desktop:192.168.1.30:50200", head + "qt:desktop:192.168.1.30:50200", head + "t:desktop:",
                head + "t:ios:192.168.1.30:50200", head + "t:desktop:8.8.8.8:50200"})
            assertNull(refused, DeviceMove.parseSenderOffer(refused));
    }
}
