package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * One device move at a time (spec §6), on either side. No Android code here, so the whole exchange runs in tests.
 *
 * Two typed codes (spec §1.3, 12 Dec 13:55): the new device shows code R, typed on the old device; only then does the
 * old device show code S, typed on the new device. Each side has five tries, then the move stops.
 * New device ("receive"): shows an offer QR, listens for exactly one connection on a private address (or scans the
 * old device's hello QR), shows R, and sends "ready" (or starts scanning the moving codes) only once S was typed
 * correctly. Then it reads the move and shows what it holds. Nothing is saved until the person taps Import (the caller
 * applies it, then calls imported()).
 * Old device ("send"): scans the offer, connects only to the offer's own private endpoints (or shows its hello as a
 * QR), asks for R, and only after R matched (and the person approved on this device) shows S and sends.
 *
 * No server is involved in any step, and nothing about a move is logged.
 */
final class DeviceMoveFlow {
    interface Dialer { Socket connect(String host, int port, int timeoutMs) throws IOException; }
    interface Listener { ServerSocket open() throws IOException; }
    interface Changed { void changed(); }

    static final Dialer DIAL = (host, port, timeout) -> { Socket s = new Socket(); s.connect(new InetSocketAddress(InetAddress.getByName(host), port), timeout); return s; };
    static final Listener LISTEN = () -> new ServerSocket(0, 1);
    static final int CONNECT_MS = 4000, READ_MS = 10 * 60_000;

    private final Changed changed;
    private final SecureRandom random = new SecureRandom();
    DeviceMoveFlow(Changed changed) { this.changed = changed == null ? () -> { } : changed; }

    // ---- state (guarded by this)
    private String role = "", stage = "idle", transport = "", error = "", offerText = "", helloText = "", peerPlatform = "";
    private String code = "", senderCode = "", note = ""; private long expires; private int generation; private int wrong; private boolean receiverChecked;
    static final int CODE_TRIES = 5;
    private byte[] sid, pubR, pubS, kSR, kRS; private KeyPair mine;
    private ServerSocket server; private Socket socket;
    private boolean readyArrived, sendConfirmed, readySent;
    private List<String> frames = new ArrayList<>();
    private byte[] bundle; private JSONObject preview, summary;
    private byte[] fileIn;

    synchronized JSONObject state() throws Exception {
        if ("offer".equals(stage) && System.currentTimeMillis() > expires) fail("This code expired. Start again for a new one.");
        JSONObject s = new JSONObject().put("role", role).put("stage", stage).put("transport", transport).put("error", error)
            .put("peer_platform", peerPlatform).put("expires_ms", expires).put("tries_left", CODE_TRIES - wrong);
        // Each device shows only its own code: R on the new device; S on the old one, and only after R was typed there.
        if ("receive".equals(role) && "code".equals(stage)) s.put("code", DeviceMove.shown(code));
        if ("send".equals(role) && receiverChecked && ("sending".equals(stage) || "frames".equals(stage))) s.put("code", DeviceMove.shown(senderCode));
        if ("offer".equals(stage)) s.put("offer", offerText);
        if ("send".equals(role) && "qr".equals(transport) && "code".equals(stage)) s.put("hello", helloText);
        if ("frames".equals(stage)) s.put("frames", new JSONArray(frames));
        if ("scan".equals(stage) && sid != null) s.put("session", DeviceMove.hex(sid));
        if (preview != null && "preview".equals(stage)) s.put("preview", preview);
        if (summary != null && "done".equals(stage)) s.put("summary", summary);
        if ("send".equals(role) && ("code".equals(stage) || "sending".equals(stage)) && "wifi".equals(transport)) s.put("ready", readyArrived);
        if ("file".equals(stage)) s.put("file_chosen", fileIn != null);
        if (!note.isEmpty()) s.put("note", note);
        return s;
    }
    synchronized String role() { return role; }
    synchronized String peerPlatform() { return peerPlatform; }
    synchronized String stage() { return stage; }
    /** A line for the person after a send (what stayed behind). */
    synchronized void note(String text) { note = text == null ? "" : text; changed.changed(); }

    /** Ends any move: closes the connection and forgets every key and the moved data. */
    synchronized void cancel() {
        generation++;
        closeQuietly();
        wipe(kSR); wipe(kRS); wipe(bundle); wipe(fileIn);
        kSR = kRS = bundle = fileIn = null; mine = null; sid = pubR = pubS = null;
        role = ""; stage = "idle"; transport = ""; error = ""; offerText = ""; helloText = ""; code = ""; senderCode = ""; peerPlatform = ""; note = ""; wrong = 0; receiverChecked = false;
        frames = new ArrayList<>(); preview = null; summary = null; readyArrived = false; sendConfirmed = false; readySent = false; expires = 0;
        changed.changed();
    }
    private void closeQuietly() {
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        try { if (socket != null) socket.close(); } catch (IOException ignored) { }
        server = null; socket = null;
    }
    private static void wipe(byte[] b) { if (b != null) Arrays.fill(b, (byte) 0); }
    private synchronized void fail(String message) {
        if ("error".equals(stage)) return; // the first reason stands (a closing socket afterwards says less)
        closeQuietly(); wipe(bundle); bundle = null; wipe(kSR); wipe(kRS); kSR = kRS = null;
        stage = "error"; error = message == null || message.isEmpty() ? "The copy stopped. Nothing was imported. Start again." : message;
        changed.changed();
    }
    private synchronized boolean current(int g) { return g == generation; }

    private KeyPair keys() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC"); g.initialize(new ECGenParameterSpec("secp256r1"), random); return g.generateKeyPair();
    }
    private void derive() throws Exception {
        byte[] shared = DeviceMove.ecdh(mine.getPrivate(), "receive".equals(role) ? pubS : pubR);
        DeviceMove.Session s = DeviceMove.session(shared, sid, pubR, pubS);
        wipe(shared);
        kSR = s.senderToReceiver; kRS = s.receiverToSender; code = s.code; senderCode = s.senderCode; wrong = 0; receiverChecked = false;
        mine = null; // one use
    }

    // ===================================================================== new device (receive)

    /** Shows an offer. `addresses` are this device's private IPv4 addresses; none means QR only. */
    synchronized JSONObject startReceive(String platform, List<String> addresses, Listener listener) throws Exception {
        cancel();
        role = "receive"; sid = new byte[16]; random.nextBytes(sid); mine = keys(); pubR = DeviceMove.publicBytes(mine);
        List<String> endpoints = new ArrayList<>();
        if (listener != null && addresses != null && !addresses.isEmpty()) {
            try {
                server = listener.open();
                for (String a : addresses) {
                    if (!DeviceMove.privateV4(a) || endpoints.size() >= 4) continue;
                    endpoints.add(a + ":" + server.getLocalPort());
                    try { DeviceMove.offerText(sid, pubR, "qt", platform, endpoints); } catch (IllegalArgumentException tooLong) { endpoints.remove(endpoints.size() - 1); }
                }
                if (endpoints.isEmpty()) { server.close(); server = null; }
            } catch (IOException noListening) { server = null; endpoints.clear(); }
        }
        offerText = DeviceMove.offerText(sid, pubR, endpoints.isEmpty() ? "q" : "qt", platform, endpoints);
        expires = System.currentTimeMillis() + DeviceMove.OFFER_LIFETIME_MS;
        stage = "offer";
        if (server != null) { final ServerSocket listening = server; final int g = generation; new Thread(() -> accept(listening, g), "p1w-move-accept").start(); }
        changed.changed();
        return state();
    }
    /** Exactly one connection; it must come from a private address and start with this move's hello. */
    private void accept(ServerSocket listening, int g) {
        Socket s = null;
        try {
            listening.setSoTimeout((int) Math.max(1000, expires - System.currentTimeMillis()));
            s = listening.accept();
            listening.close();
            String from = s.getInetAddress() == null ? "" : s.getInetAddress().getHostAddress();
            if (!DeviceMove.privateV4(from) && !allowLoopbackForTests) throw new IOException("That connection didn't come from your own network. Nothing was sent.");
            s.setSoTimeout(60_000);
            String line = readLine(s.getInputStream(), 200);
            synchronized (this) {
                if (!current(g) || !"offer".equals(stage)) { s.close(); return; }
                if (System.currentTimeMillis() > expires) throw new IOException("This code expired. Start again for a new one.");
                byte[] pub = DeviceMove.parseHello(line, sid);
                if (pub == null) throw new IOException("Another device tried to connect with a code from a different session. Nothing was sent. Start again.");
                pubS = pub; socket = s; transport = "wifi"; derive(); stage = "code";
                server = null;
                changed.changed();
            }
            readMove(s, g);
        } catch (Exception e) {
            try { if (s != null && !isSocket(s)) s.close(); } catch (IOException ignored) { }
            if (current(g) && "offer".equals(stageNow())) {
                if (e instanceof java.net.SocketTimeoutException) fail("This code expired. Start again for a new one.");
                else if (e instanceof IOException && e.getMessage() != null && !(e instanceof java.net.SocketException)) fail(e.getMessage());
                // A closed listener (cancel, or a hello QR scanned instead) is not an error.
            }
        }
    }
    private synchronized boolean isSocket(Socket s) { return s == socket; }
    private synchronized String stageNow() { return stage; }
    /** Tests only: lets two flows in one process talk over 127.0.0.1. Never set in the app. */
    boolean allowLoopbackForTests = false;

    /**
     * A computer's own code (P1WMV1:S): it has no camera, so it shows the code and listens, and this phone (which gets
     * the wallets) connects to it. Only the offer's private endpoints are dialled, at most four. After the hello line
     * this is the ordinary Wi-Fi receive: R shown here, S typed here, "ready", the records, "done".
     */
    synchronized JSONObject startReceiveFromSender(String text, Dialer dialer) throws Exception {
        DeviceMove.Offer o = DeviceMove.parseSenderOffer(text == null ? "" : text.trim());
        if (o == null) throw new Exception("That isn't a Parano1d wallet code from a computer. On the computer, open Move or sync devices › Send my wallets, and scan the code it shows.");
        cancel();
        role = "receive"; transport = "wifi"; sid = o.sid; pubS = o.pub; peerPlatform = o.platform;
        mine = keys(); pubR = DeviceMove.publicBytes(mine);
        final String hello = DeviceMove.helloText(sid, pubR);
        derive();
        expires = System.currentTimeMillis() + DeviceMove.OFFER_LIFETIME_MS;
        stage = "connecting"; changed.changed();
        final List<String> endpoints = new ArrayList<>(o.endpoints); final int g = generation;
        new Thread(() -> {
            Socket s = null;
            for (String e : endpoints) {
                int c = e.lastIndexOf(':');
                try { s = dialer.connect(e.substring(0, c), Integer.parseInt(e.substring(c + 1)), CONNECT_MS); break; } catch (Exception unreachable) { s = null; }
            }
            if (!current(g)) { try { if (s != null) s.close(); } catch (IOException ignored) { } return; }
            if (s == null) { fail("Couldn't reach the computer on this Wi-Fi. Put both on the same Wi-Fi network and start again, or use a backup file."); return; }
            try {
                s.getOutputStream().write((hello + "\n").getBytes(StandardCharsets.US_ASCII)); s.getOutputStream().flush();
                synchronized (this) { if (!current(g)) { s.close(); return; } socket = s; stage = "code"; changed.changed(); }
                readMove(s, g);
            } catch (Exception e) { if (current(g)) fail(message(e)); }
        }, "p1w-move-dial-sender").start();
        return state();
    }

    /** QR instead of Wi-Fi: the old device's hello, scanned from its screen. */
    synchronized JSONObject helloScanned(String text) throws Exception {
        if (!"receive".equals(role) || !"offer".equals(stage)) throw new Exception("Start on this device first.");
        if (System.currentTimeMillis() > expires) { fail("This code expired. Start again for a new one."); return state(); }
        byte[] pub = DeviceMove.parseHello(text == null ? "" : text.trim(), sid);
        if (pub == null) throw new Exception("That code is from a different session, or it isn't a Parano1d wallet code. Scan the code on your other device's Move or sync devices screen.");
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        server = null; pubS = pub; transport = "qr"; derive(); stage = "code";
        changed.changed();
        return state();
    }

    /** A wrong typed code: five tries in all, then the move stops on this device and nothing is sent or accepted. */
    private void wrongCode() throws Exception {
        wrong++;
        if (wrong >= CODE_TRIES) { fail("Too many wrong codes. Nothing was sent or imported. Start again on both devices."); throw new Exception(error); }
        int left = CODE_TRIES - wrong;
        throw new Exception("That code doesn't match. Check the code on the other device and type it again (" + left + (left == 1 ? " try" : " tries") + " left).");
    }

    /** The person typed code S from the old device. Wi-Fi: send "ready" and read the move. QR: scan its codes next. */
    synchronized JSONObject confirmReceive(String typedSenderCode) throws Exception {
        if (!"receive".equals(role) || !"code".equals(stage)) throw new Exception("There's no code to confirm.");
        if (!DeviceMove.codeMatches(typedSenderCode, senderCode)) wrongCode();
        if ("qr".equals(transport)) { stage = "scan"; changed.changed(); return state(); }
        stage = "receiving"; readySent = true; changed.changed();
        try { socket.getOutputStream().write(DeviceMove.record(kRS, 0, "ready".getBytes(StandardCharsets.UTF_8), true)); socket.getOutputStream().flush(); }
        catch (IOException closed) { fail("The connection closed. Nothing was imported. Start again."); }
        return state();
    }
    /**
     * Wi-Fi, new device: reads from the moment the old device connects. It sends nothing until "ready", so data before
     * that is refused, and the old device closing (a wrong code there, or Cancel) ends the move here too.
     */
    private void readMove(Socket s, int g) {
        try {
            s.setSoTimeout(READ_MS);
            java.io.PushbackInputStream in = new java.io.PushbackInputStream(s.getInputStream(), 1);
            int first = in.read();
            synchronized (this) {
                if (!current(g)) return;
                if (first < 0) { fail("Your other device stopped. Nothing was imported. Start again on both devices."); return; }
                if (!readySent) { fail("Your other device sent data before the codes were checked. Nothing was imported."); return; }
            }
            in.unread(first);
            DeviceMove.Reader reader = new DeviceMove.Reader(in, kSRFor(g), 0);
            ByteArrayOutputStream payload = new ByteArrayOutputStream();
            byte[] part;
            while ((part = reader.next()) != null) { payload.write(part); if (payload.size() > DeviceMove.MAX_STREAM) throw new IOException("This is too large to copy at once. Nothing was imported."); }
            received(g, payload.toByteArray());
        } catch (Exception e) { if (current(g) && !"preview".equals(stageNow()) && !"done".equals(stageNow())) fail(message(e)); }
    }
    private synchronized byte[] kSRFor(int g) throws IOException { if (!current(g) || kSR == null) throw new IOException("The copy stopped."); return kSR; }
    /** QR: the joined, checked frames (ColdScan's move mode). */
    synchronized JSONObject framesScanned(byte[] stream) throws Exception {
        if (!"receive".equals(role) || !"scan".equals(stage)) throw new Exception("Confirm the code first.");
        try { received(generation, DeviceMove.openStream(kSR, stream, 0)); }
        catch (Exception e) { fail(message(e)); }
        return state();
    }
    /** File: a chosen .p1wbackup, opened with its passphrase. */
    synchronized void fileChosen(byte[] data) throws Exception {
        cancel(); role = "receive"; transport = "file"; stage = "file";
        if (!DeviceMove.looksLikeFile(data)) { fail("This isn't a Parano1d backup file."); return; }
        fileIn = data; changed.changed();
    }
    synchronized JSONObject fileUnlock(String passphrase, DeviceMove.Argon2 argon) throws Exception {
        if (!"file".equals(stage) || fileIn == null) throw new Exception("Choose the backup file first.");
        byte[] json = DeviceMove.openFile(passphrase, fileIn, argon); // a wrong passphrase stays on this screen to try again
        wipe(fileIn); fileIn = null;
        accept(json);
        return state();
    }
    private void received(int g, byte[] payload) throws Exception {
        byte[] json;
        try { json = DeviceMove.decompress(payload, DeviceMove.MAX_BUNDLE); } finally { wipe(payload); }
        synchronized (this) { if (!current(g)) { wipe(json); return; } accept(json); }
    }
    private synchronized void accept(byte[] json) throws Exception {
        JSONObject b = DeviceMoveBundle.parse(json);
        bundle = json; preview = DeviceMoveBundle.preview(b);
        peerPlatform = preview.optString("platform");
        stage = "preview"; changed.changed();
    }
    /** The checked bundle, for Import. */
    synchronized JSONObject bundle() throws Exception {
        if (!"preview".equals(stage) || bundle == null) throw new Exception("Nothing is waiting to import.");
        return DeviceMoveBundle.parse(bundle);
    }
    /** After the caller saved: tell the old device (Wi-Fi), then forget everything. */
    synchronized void imported(JSONObject result) {
        if ("wifi".equals(transport) && socket != null && kRS != null) {
            try { socket.getOutputStream().write(DeviceMove.record(kRS, 1, "done".getBytes(StandardCharsets.UTF_8), true)); socket.getOutputStream().flush(); } catch (Exception closedAlready) { }
        }
        closeQuietly(); wipe(bundle); bundle = null; wipe(kSR); wipe(kRS); kSR = kRS = null;
        summary = result; preview = null; stage = "done"; changed.changed();
    }

    // ===================================================================== old device (send)

    /** The new device's offer, scanned. Connects only to its own private endpoints, else shows the hello as a QR. */
    synchronized JSONObject startSend(String offer, Dialer dialer) throws Exception {
        if (offer != null && offer.trim().startsWith("P1WMV1:S:")) throw new Exception("That code is from a computer that's sending its wallets. Use it on the device that should get them: Get wallets from my other device.");
        DeviceMove.Offer o = DeviceMove.parseOffer(offer == null ? "" : offer.trim());
        if (o == null) throw new Exception("That isn't a Parano1d wallet code. On the device that should get your wallets, choose Get wallets from my other device and scan the code it shows.");
        cancel();
        role = "send"; sid = o.sid; pubR = o.pub; peerPlatform = o.platform;
        mine = keys(); pubS = DeviceMove.publicBytes(mine);
        helloText = DeviceMove.helloText(sid, pubS);
        derive();
        stage = "connecting"; transport = o.endpoints.isEmpty() ? "qr" : "wifi";
        if (o.endpoints.isEmpty()) { stage = "code"; changed.changed(); return state(); }
        final List<String> endpoints = new ArrayList<>(o.endpoints); final int g = generation; final boolean canQr = o.caps.contains("q");
        final String hello = helloText; final byte[] rs = kRS;
        changed.changed();
        new Thread(() -> {
            Socket s = null;
            for (String e : endpoints) {
                int c = e.lastIndexOf(':');
                try { s = dialer.connect(e.substring(0, c), Integer.parseInt(e.substring(c + 1)), CONNECT_MS); break; } catch (Exception unreachable) { s = null; }
            }
            if (!current(g)) { try { if (s != null) s.close(); } catch (IOException ignored) { } return; }
            if (s == null) {
                synchronized (this) {
                    if (canQr) { transport = "qr"; stage = "code"; changed.changed(); }
                    else fail("The other device couldn't be reached on this Wi-Fi. Make sure both are on the same network, then start again.");
                }
                return;
            }
            try {
                s.setSoTimeout(READ_MS);
                s.getOutputStream().write((hello + "\n").getBytes(StandardCharsets.US_ASCII)); s.getOutputStream().flush();
                synchronized (this) { if (!current(g)) { s.close(); return; } socket = s; stage = "code"; changed.changed(); }
                DeviceMove.Reader reader = new DeviceMove.Reader(s.getInputStream(), rs, 0);
                byte[] ready = reader.next();
                if (ready == null || !reader.ended() || !"ready".equals(new String(ready, StandardCharsets.UTF_8))) throw new IOException("Your other device answered with something unexpected. Nothing was sent.");
                boolean go;
                synchronized (this) { if (!current(g)) return; readyArrived = true; go = sendConfirmed; changed.changed(); }
                if (go) sendNow(g);
            } catch (Exception e) { if (current(g) && !"sent".equals(stageNow())) fail(message(e)); }
        }, "p1w-move-connect").start();
        return state();
    }
    private byte[] pending; // the sealed move, waiting for "ready"

    /** The person typed code R from the new device. Nothing is sent, and S isn't shown, until it matches. */
    synchronized void checkReceiverCode(String typed) throws Exception {
        if (!"send".equals(role) || !"code".equals(stage)) throw new Exception("There's no code to confirm.");
        if (!DeviceMove.codeMatches(typed, code)) wrongCode();
        receiverChecked = true;
    }
    /** After R matched and the person approved on this device; `json` is the bundle (wiped here). Shows S. */
    synchronized JSONObject confirmSend(byte[] json) throws Exception {
        if (!"send".equals(role) || !"code".equals(stage) || !receiverChecked) { wipe(json); throw new Exception("Type the code shown on your other device first."); }
        byte[] sealed;
        try { sealed = DeviceMove.sealStream(kSR, DeviceMove.compress(json), 0); } finally { wipe(json); }
        if ("qr".equals(transport)) {
            List<String> list;
            try { list = DeviceMove.qrFrames(sealed, sid); }
            catch (Exception tooMany) { wipe(sealed); throw new Exception("That's too much to show as QR codes. Put both devices on the same Wi-Fi, turn off chat history, or use an encrypted backup file."); }
            wipe(sealed); frames = list; stage = "frames"; changed.changed(); return state();
        }
        pending = sealed; sendConfirmed = true; stage = "sending"; changed.changed();
        if (readyArrived) { final int g = generation; new Thread(() -> sendNow(g), "p1w-move-send").start(); }
        return state();
    }
    private void sendNow(int g) {
        Socket s; byte[] data; byte[] rs;
        synchronized (this) { if (!current(g) || pending == null || socket == null) return; s = socket; data = pending; pending = null; rs = kRS; stage = "sending"; changed.changed(); }
        try {
            OutputStream out = s.getOutputStream(); out.write(data); out.flush(); wipe(data);
            DeviceMove.Reader reader = new DeviceMove.Reader(s.getInputStream(), rs, 1);
            byte[] done = reader.next();
            if (done == null || !reader.ended() || !"done".equals(new String(done, StandardCharsets.UTF_8))) throw new IOException("Your other device didn't confirm it saved everything.");
            synchronized (this) { if (!current(g)) return; closeQuietly(); wipe(kSR); wipe(kRS); kSR = kRS = null; stage = "sent"; changed.changed(); }
        } catch (Exception e) {
            wipe(data);
            if (current(g)) fail(e instanceof java.net.SocketTimeoutException ? "Your other device didn't import in time. Nothing was changed on this device; start again if you still want to copy."
                : "Your other device closed the connection before saving. Nothing was changed on this device.");
        }
    }
    /** QR: the person finished showing the codes. */
    synchronized void framesShown() { if ("send".equals(role) && "frames".equals(stage)) { frames = new ArrayList<>(); wipe(kSR); wipe(kRS); kSR = kRS = null; stage = "sent"; changed.changed(); } }

    // ---- file (old device): the caller writes the bytes where the person chooses
    static byte[] sealFile(String passphrase, byte[] json, DeviceMove.Argon2 argon) throws Exception {
        try { return DeviceMove.sealFile(passphrase, json, argon); } finally { wipe(json); }
    }

    private static String message(Exception e) {
        String m = e.getMessage();
        if (e instanceof java.net.SocketTimeoutException) return "The other device stopped answering. Nothing was imported. Start again.";
        if (e instanceof java.net.SocketException || m == null || m.isEmpty()) return "The connection closed. Nothing was imported. Start again.";
        return m;
    }
    static String readLine(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        while (true) {
            int c = in.read();
            if (c < 0) throw new IOException("The connection closed. Nothing was sent.");
            if (c == '\n') break;
            if (b.size() >= max) throw new IOException("That device sent something that isn't a Parano1d wallet code. Nothing was sent.");
            b.write(c);
        }
        return new String(b.toByteArray(), StandardCharsets.US_ASCII);
    }
}
