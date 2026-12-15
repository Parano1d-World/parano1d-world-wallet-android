package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/** Two devices in one process: Wi-Fi, QR and file moves, and every way one is refused. */
public class DeviceMoveFlowTest {
    static final List<String> LAN = Arrays.asList("192.168.50.7");
    /** Every endpoint in an offer is dialled on this machine instead. */
    static final DeviceMoveFlow.Dialer LOCAL = (host, port, timeout) -> { assertTrue(DeviceMove.privateV4(host)); Socket s = new Socket(); s.connect(new java.net.InetSocketAddress("127.0.0.1", port), timeout); return s; };
    static final DeviceMoveFlow.Listener LOOPBACK = () -> new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
    static final DeviceMove.Argon2 ARGON = DeviceMoveTest.ARGON;

    static byte[] bundle(String text) throws Exception {
        return new JSONObject().put("v", 1).put("kind", "p1w-bundle").put("created_ms", 1).put("source", new JSONObject().put("platform", "android"))
            .put("contacts", new JSONArray()).put("note", text).toString().getBytes(StandardCharsets.UTF_8);
    }
    static void until(DeviceMoveFlow f, String stage) throws Exception {
        long end = System.currentTimeMillis() + 15000;
        while (!f.state().getString("stage").equals(stage)) {
            if (System.currentTimeMillis() > end) fail("waited for " + stage + ", at " + f.state());
            Thread.sleep(10);
        }
    }
    static String code(DeviceMoveFlow f) throws Exception { return f.state().optString("code"); }
    /** The person reads R on the new device and types it on the old one, which approves and seals; then reads S back. */
    static String typeR(DeviceMoveFlow phoneNew, DeviceMoveFlow phoneOld, byte[] json) throws Exception {
        assertEquals("the old device shows no code before R is typed", "", code(phoneOld));
        phoneOld.checkReceiverCode(code(phoneNew)); phoneOld.confirmSend(json);
        String s = code(phoneOld); assertTrue(s, s.matches("[0-9]{3} [0-9]{3}")); return s;
    }
    DeviceMoveFlow device() { DeviceMoveFlow f = new DeviceMoveFlow(null); f.allowLoopbackForTests = true; return f; }

    @Test public void aWifiMoveNeedsTheCodeConfirmedOnBothDevices() throws Exception {
        DeviceMoveFlow phoneNew = device(), phoneOld = device();
        JSONObject offer = phoneNew.startReceive("android", LAN, LOOPBACK);
        assertTrue(offer.getString("offer"), offer.getString("offer").matches("P1WMV1:O:[^:]+:[^:]+:qt:android:192\\.168\\.50\\.7:[0-9]+"));
        phoneOld.startSend(offer.getString("offer"), LOCAL);
        until(phoneOld, "code"); until(phoneNew, "code");
        assertTrue(code(phoneNew).matches("[0-9]{3} [0-9]{3}"));
        try { phoneOld.confirmSend(bundle("too early")); fail("sealed before R was typed"); } catch (Exception expected) { assertTrue(expected.getMessage().contains("Type the code")); }
        String s = typeR(phoneNew, phoneOld, bundle("hello"));
        assertNotEquals("R and S differ", code(phoneNew), s);
        Thread.sleep(200);
        assertEquals("nothing goes until S is typed on the new device", "sending", phoneOld.state().getString("stage"));
        assertFalse(phoneOld.state().getBoolean("ready"));
        assertEquals("code", phoneNew.state().getString("stage"));
        phoneNew.confirmReceive(s);
        until(phoneNew, "preview");
        assertEquals("hello", phoneNew.bundle().getString("note"));
        assertEquals("sending", phoneOld.state().getString("stage"));
        phoneNew.imported(new JSONObject().put("wallets", 0));
        until(phoneOld, "sent"); assertEquals("done", phoneNew.state().getString("stage"));
    }

    @Test public void wrongCodesAreRefusedAndFiveEndTheMove() throws Exception {
        DeviceMoveFlow phoneNew = device(), phoneOld = device();
        phoneOld.startSend(phoneNew.startReceive("ios", LAN, LOOPBACK).getString("offer"), LOCAL);
        until(phoneNew, "code"); until(phoneOld, "code");
        String r = code(phoneNew).replace(" ", ""), wrongR = String.format("%06d", (Integer.parseInt(r) + 1) % 1_000_000);
        try { phoneOld.checkReceiverCode(wrongR); fail(); } catch (Exception e) { assertTrue(e.getMessage(), e.getMessage().contains("4 tries left")); }
        assertEquals("still nothing shown", "", code(phoneOld));
        String s = typeR(phoneNew, phoneOld, bundle("after one wrong try"));
        // On the new device, R itself is not S, and a wrong S never sends "ready".
        try { phoneNew.confirmReceive(r); fail("R accepted as S"); } catch (Exception e) { assertTrue(e.getMessage().contains("doesn't match")); }
        Thread.sleep(150); assertFalse(phoneOld.state().getBoolean("ready"));
        phoneNew.confirmReceive(s);
        until(phoneNew, "preview");
        assertEquals("after one wrong try", phoneNew.bundle().getString("note"));
        // Five wrong codes stop the move.
        DeviceMoveFlow a = device(), b = device();
        b.startSend(a.startReceive("android", LAN, LOOPBACK).getString("offer"), LOCAL);
        until(a, "code"); until(b, "code");
        String bad = String.format("%06d", (Integer.parseInt(code(a).replace(" ", "")) + 7) % 1_000_000);
        for (int i = 0; i < DeviceMoveFlow.CODE_TRIES; i++) try { b.checkReceiverCode(bad); fail(); } catch (Exception expected) { }
        assertEquals("error", b.state().getString("stage"));
        assertTrue(b.state().getString("error").contains("Too many wrong codes"));
        until(a, "error");
    }

    @Test public void cancellingAtThePreviewStopsTheOldDeviceWithNothingChanged() throws Exception {
        DeviceMoveFlow phoneNew = device(), phoneOld = device();
        phoneOld.startSend(phoneNew.startReceive("android", LAN, LOOPBACK).getString("offer"), LOCAL);
        until(phoneNew, "code"); until(phoneOld, "code");
        phoneNew.confirmReceive(typeR(phoneNew, phoneOld, bundle("x")));
        until(phoneNew, "preview");
        phoneNew.cancel();
        until(phoneOld, "error");
        assertTrue(phoneOld.state().getString("error").contains("closed the connection before saving"));
        assertEquals("idle", phoneNew.state().getString("stage"));
    }

    @Test public void aConnectionWithAnotherMovesHelloIsRefused() throws Exception {
        DeviceMoveFlow phoneNew = device();
        String offer = phoneNew.startReceive("android", LAN, LOOPBACK).getString("offer");
        int port = Integer.parseInt(offer.substring(offer.lastIndexOf(':') + 1));
        byte[] otherSid = new byte[16]; otherSid[0] = 9;
        byte[] pub = DeviceMove.publicBytes(java.security.KeyPairGenerator.getInstance("EC").generateKeyPair());
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.getOutputStream().write((DeviceMove.helloText(otherSid, pub) + "\n").getBytes(StandardCharsets.US_ASCII));
            until(phoneNew, "error");
        }
        assertTrue(phoneNew.state().getString("error").contains("different session"));
    }

    @Test public void onlyPrivateAddressesAreAcceptedAndOnlyOneConnection() throws Exception {
        DeviceMoveFlow phoneNew = new DeviceMoveFlow(null); // loopback not allowed: as in the app
        String offer = phoneNew.startReceive("android", LAN, LOOPBACK).getString("offer");
        int port = Integer.parseInt(offer.substring(offer.lastIndexOf(':') + 1));
        try (Socket s = new Socket("127.0.0.1", port)) { until(phoneNew, "error"); }
        assertTrue(phoneNew.state().getString("error").contains("your own network"));
        // The listener is closed after the first connection.
        try (Socket again = new Socket()) { again.connect(new java.net.InetSocketAddress("127.0.0.1", port), 500); fail("a second connection was accepted"); }
        catch (java.io.IOException expected) { }
    }

    @Test public void aGarbledLineIsRefusedWithoutWaitingForever() throws Exception {
        DeviceMoveFlow phoneNew = device();
        String offer = phoneNew.startReceive("android", LAN, LOOPBACK).getString("offer");
        int port = Integer.parseInt(offer.substring(offer.lastIndexOf(':') + 1));
        try (Socket s = new Socket("127.0.0.1", port)) {
            OutputStream out = s.getOutputStream(); byte[] junk = new byte[300]; Arrays.fill(junk, (byte) 'A'); out.write(junk); out.flush();
            until(phoneNew, "error");
        }
        assertTrue(phoneNew.state().getString("error").contains("isn't a Parano1d wallet code"));
    }

    @Test public void qrMoveBothWays() throws Exception {
        DeviceMoveFlow phoneNew = device(), phoneOld = device();
        String offer = phoneNew.startReceive("web", List.of(), null).getString("offer");
        assertTrue(offer, offer.endsWith(":q:web:"));
        phoneOld.startSend(offer, (h, p, t) -> { throw new AssertionError("no endpoints, no connection"); });
        JSONObject old = phoneOld.state();
        assertEquals("qr", old.getString("transport")); assertEquals("code", old.getString("stage"));
        assertTrue(old.getString("hello").startsWith("P1WMV1:H:"));
        try { phoneNew.helloScanned(old.getString("hello").replace("P1WMV1:H:", "P1WMV1:H:A")); fail("a changed hello was accepted"); } catch (Exception expected) { }
        phoneNew.helloScanned(old.getString("hello"));
        String s = typeR(phoneNew, phoneOld, bundle("by camera"));
        assertEquals("the old device shows S with its moving codes", "frames", phoneOld.state().getString("stage"));
        assertEquals("code", phoneNew.state().getString("stage"));
        phoneNew.confirmReceive(s); assertEquals("scan", phoneNew.state().getString("stage"));
        JSONArray frames = phoneOld.state().getJSONArray("frames");
        DeviceMove.QrAssembler a = new DeviceMove.QrAssembler(DeviceMove.unhex(phoneNew.state().getString("session")));
        int step = 0; for (int i = frames.length() - 1; i >= 0; i--) step = a.add(frames.getString(i));
        assertEquals(DeviceMove.QrAssembler.DONE, step);
        phoneNew.framesScanned(a.stream);
        assertEquals("preview", phoneNew.state().getString("stage"));
        assertEquals("by camera", phoneNew.bundle().getString("note"));
        phoneOld.framesShown(); assertEquals("sent", phoneOld.state().getString("stage"));
    }

    @Test public void aChangedQrStreamIsRefused() throws Exception {
        DeviceMoveFlow phoneNew = device(), phoneOld = device();
        phoneOld.startSend(phoneNew.startReceive("android", List.of(), null).getString("offer"), LOCAL);
        phoneNew.helloScanned(phoneOld.state().getString("hello"));
        phoneNew.confirmReceive(typeR(phoneNew, phoneOld, bundle("x")));
        DeviceMove.QrAssembler a = new DeviceMove.QrAssembler(DeviceMove.unhex(phoneNew.state().getString("session")));
        JSONArray frames = phoneOld.state().getJSONArray("frames"); for (int i = 0; i < frames.length(); i++) a.add(frames.getString(i));
        a.stream[a.stream.length - 1] ^= 1;
        phoneNew.framesScanned(a.stream);
        assertEquals("error", phoneNew.state().getString("stage"));
        try { phoneNew.bundle(); fail(); } catch (Exception nothingToImport) { }
    }

    @Test public void wifiFallsBackToQrWhenTheNewDeviceCantBeReached() throws Exception {
        DeviceMoveFlow phoneNew = device(), phoneOld = device();
        String offer = phoneNew.startReceive("android", LAN, LOOPBACK).getString("offer");
        phoneOld.startSend(offer, (h, p, t) -> { throw new java.net.ConnectException("unreachable"); });
        until(phoneOld, "code");
        assertEquals("qr", phoneOld.state().getString("transport"));
        phoneNew.helloScanned(phoneOld.state().getString("hello"));
        assertEquals("code", phoneNew.state().getString("stage"));
        phoneOld.checkReceiverCode(code(phoneNew)); // the same keys over the QR path: R matches
    }

    @Test public void badOffersNeverConnect() throws Exception {
        DeviceMoveFlow phoneOld = device();
        String good = device().startReceive("android", LAN, LOOPBACK).getString("offer");
        for (String bad : new String[]{"", "hello", good.replace("192.168.50.7", "8.8.8.8"), good.replace("192.168.50.7", "127.0.0.1"), good.replace(":android:", ":windows:")}) {
            try { phoneOld.startSend(bad, (h, p, t) -> { throw new AssertionError("dialled " + h); }); fail("accepted " + bad); }
            catch (Exception expected) { assertTrue(expected.getMessage(), expected.getMessage().contains("isn't a Parano1d wallet code")); }
        }
    }

    @Test public void aMoveFileOpensOnlyWithItsPassphrase() throws Exception {
        byte[] file = DeviceMoveFlow.sealFile("correct horse battery", bundle("in a file"), (p, salt, m, n) -> ARGON.derive(p, salt, 8192, 1));
        // The file header records 64 MiB / 3 passes; the test double ignores it, the real one uses it.
        DeviceMoveFlow phoneNew = device();
        phoneNew.fileChosen(file);
        assertTrue(phoneNew.state().getBoolean("file_chosen"));
        DeviceMove.Argon2 fast = (p, salt, m, n) -> ARGON.derive(p, salt, 8192, 1);
        try { phoneNew.fileUnlock("wrong passphrase!!", fast); fail(); } catch (Exception wrong) { assertTrue(wrong.getMessage().contains("Wrong passphrase")); }
        assertEquals("still waiting for the right one", "file", phoneNew.state().getString("stage"));
        phoneNew.fileUnlock("correct horse battery", fast);
        assertEquals("in a file", phoneNew.bundle().getString("note"));
        DeviceMoveFlow other = device(); other.fileChosen("not a move file".getBytes(StandardCharsets.UTF_8));
        assertEquals("error", other.state().getString("stage"));
    }

    @Test public void anExpiredOfferIsRefused() throws Exception {
        DeviceMoveFlow phoneNew = device();
        phoneNew.startReceive("android", List.of(), null);
        java.lang.reflect.Field f = DeviceMoveFlow.class.getDeclaredField("expires"); f.setAccessible(true); f.setLong(phoneNew, System.currentTimeMillis() - 1);
        assertEquals("error", phoneNew.state().getString("stage"));
        assertTrue(phoneNew.state().getString("error").contains("expired"));
    }

    @Test public void dataBeforeTheCodesAreCheckedIsRefused() throws Exception {
        DeviceMoveFlow phoneNew = device();
        String offer = phoneNew.startReceive("android", LAN, LOOPBACK).getString("offer");
        DeviceMove.Offer o = DeviceMove.parseOffer(offer);
        int port = Integer.parseInt(offer.substring(offer.lastIndexOf(':') + 1));
        java.security.KeyPair pushy = WalletLink.newKeyPair();
        DeviceMove.Session k = DeviceMove.session(DeviceMove.ecdh(pushy.getPrivate(), o.pub), o.sid, o.pub, DeviceMove.publicBytes(pushy));
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.getOutputStream().write((DeviceMove.helloText(o.sid, DeviceMove.publicBytes(pushy)) + "\n").getBytes(StandardCharsets.US_ASCII));
            until(phoneNew, "code");
            s.getOutputStream().write(DeviceMove.sealStream(k.senderToReceiver, DeviceMove.compress(bundle("pushed")), 0)); // without waiting for "ready"
            until(phoneNew, "error");
        }
        assertTrue(phoneNew.state().getString("error").contains("before the codes were checked"));
        try { phoneNew.bundle(); fail(); } catch (Exception nothingToImport) { }
    }

    /** A computer (no camera) shows its own code and listens; the phone scans it, connects and gets the wallets. */
    @Test public void aComputerShowsItsCodeAndThePhoneConnects() throws Exception {
        java.security.KeyPair desk = WalletLink.newKeyPair();
        byte[] sid = new byte[16]; new java.security.SecureRandom().nextBytes(sid);
        byte[] pubS = DeviceMove.publicBytes(desk);
        java.net.ServerSocket server = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
        String offer = DeviceMove.senderOfferText(sid, pubS, Arrays.asList("192.168.50.7:" + server.getLocalPort()));
        java.util.concurrent.atomic.AtomicReference<DeviceMove.Session> desktopKeys = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> desktopResult = new java.util.concurrent.atomic.AtomicReference<>("running");
        Thread desktop = new Thread(() -> {
            try (Socket c = server.accept()) {
                server.close();
                byte[] pubR = DeviceMove.parseHello(DeviceMoveFlow.readLine(c.getInputStream(), 200), sid);
                DeviceMove.Session k = DeviceMove.session(DeviceMove.ecdh(desk.getPrivate(), pubR), sid, pubR, pubS);
                desktopKeys.set(k);
                DeviceMove.Reader in = new DeviceMove.Reader(c.getInputStream(), k.receiverToSender, 0);
                if (!"ready".equals(new String(in.next(), StandardCharsets.UTF_8))) throw new AssertionError("no ready");
                c.getOutputStream().write(DeviceMove.sealStream(k.senderToReceiver, DeviceMove.compress(bundle("from a computer")), 0));
                DeviceMove.Reader after = new DeviceMove.Reader(c.getInputStream(), k.receiverToSender, 1);
                desktopResult.set(new String(after.next(), StandardCharsets.UTF_8));
            } catch (Exception e) { desktopResult.set("error " + e); }
        });
        desktop.start();
        DeviceMoveFlow phone = device();
        phone.startReceiveFromSender(offer, LOCAL);
        until(phone, "code");
        long end = System.currentTimeMillis() + 5000; while (desktopKeys.get() == null && System.currentTimeMillis() < end) Thread.sleep(10);
        DeviceMove.Session k = desktopKeys.get();
        assertEquals("the computer checks R typed there", DeviceMove.shown(k.code), code(phone));
        try { phone.confirmReceive(DeviceMove.shown(k.code)); fail("R accepted as S"); } catch (Exception expected) { }
        phone.confirmReceive(DeviceMove.shown(k.senderCode));
        until(phone, "preview");
        assertEquals("from a computer", phone.bundle().getString("note"));
        phone.imported(new JSONObject());
        desktop.join(5000);
        assertEquals("done", desktopResult.get());
    }

    @Test public void computerCodesAreUsedOnlyOnTheDeviceThatGetsTheWallets() throws Exception {
        String s = DeviceMove.senderOfferText(new byte[16], DeviceMove.publicBytes(WalletLink.newKeyPair()), Arrays.asList("192.168.50.7:40000"));
        try { device().startSend(s, (h, p, t) -> { throw new AssertionError("dialled"); }); fail(); }
        catch (Exception e) { assertTrue(e.getMessage(), e.getMessage().contains("from a computer that's sending its wallets")); }
        for (String bad : new String[]{s.replace(":t:", ":qt:"), s.replace(":desktop:", ":ios:"), s.replace("P1WMV1:S:", "P1WMV1:O:")})
            try { device().startReceiveFromSender(bad, (h, p, t) -> { throw new AssertionError("dialled " + h); }); fail(bad); }
            catch (Exception expected) { assertTrue(expected.getMessage(), expected.getMessage().contains("isn't a Parano1d wallet code from a computer")); }
        // A computer that can't be reached ends the attempt; nothing is shown as a code.
        DeviceMoveFlow phone = device();
        phone.startReceiveFromSender(s, (h, p, t) -> { throw new java.net.ConnectException("unreachable"); });
        until(phone, "error");
        assertTrue(phone.state().getString("error").contains("Couldn't reach the computer"));
    }
}
