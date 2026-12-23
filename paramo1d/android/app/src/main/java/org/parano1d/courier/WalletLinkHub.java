package org.parano1d.courier;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Wallet Link sessions on this phone (internal edition only). A website shows a QR code or an "Open the app" link;
 * this phone checks the 6-digit code with the person, and only after Link does anything leave the phone. Then it
 * answers the site's requests through the website's relay, sealed end to end (WalletLink). Links are remembered in the
 * Keystore-encrypted store ("wallet_links") so the site reconnects without a new code; they are forgotten after 24 h
 * idle, on Disconnect, on the site's "bye", on a relay 404 and when the wallet key is erased. A relay 503 only means
 * "try again". While the app is locked nothing answers; after unlock the links resume quietly.
 * The site gets only the address the person approves and the verified balance. Token and NFT transfers a site asks for
 * go through this wallet's own transfer review and a fresh approval, only when the person has switched them on for that
 * site (off by default). Swaps aren't offered from Android yet.
 */
final class WalletLinkHub {
    private WalletLinkHub() {}

    /** What the hub needs from the app. */
    interface Host {
        JSONObject data();
        void save() throws Exception;
        String address() throws Exception;
        boolean ready();      // unlocked, wallet loaded, network allowed
        boolean networkOff(); // Offline mode, or App VPN blocking direct traffic
        void changed();       // re-render the page
    }
    static volatile Host host;

    static final class RelayFailure extends Exception {
        final int status;
        RelayFailure(int status, String message) { super(message); this.status = status; }
    }
    /** Rule 7 (11 Dec): only this wallet's own wording is ever shown; whatever text the relay sends is ignored. */
    static RelayFailure relayFailure(int status) { return new RelayFailure(status, "Wallet Link is not answering."); }

    private static final okhttp3.OkHttpClient client = new okhttp3.OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build();

    private static JSONObject call(String path, JSONObject body) throws Exception {
        okhttp3.Request.Builder request = new okhttp3.Request.Builder().url(WalletLink.RELAY + path)
            .header("x-p1w-client", WalletLink.CLIENT).header("Accept", "application/json");
        if (body != null) request.post(okhttp3.RequestBody.create(body.toString().getBytes(StandardCharsets.UTF_8), okhttp3.MediaType.get("application/json")));
        try (okhttp3.Response response = client.newCall(request.build()).execute()) {
            JSONObject json = new JSONObject();
            if (response.body() != null) try (InputStream in = response.body().byteStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192]; int n;
                while ((n = in.read(buffer)) >= 0) { if (out.size() + n > 1024 * 1024) throw new Exception("Wallet Link reply too large"); out.write(buffer, 0, n); }
                try { json = new JSONObject(out.toString(StandardCharsets.UTF_8.name())); } catch (Exception notJson) { json = new JSONObject(); }
            }
            if (!response.isSuccessful() || !json.optBoolean("ok")) throw relayFailure(response.code());
            return json;
        }
    }

    // ---- state (guarded by WalletLinkHub.class)
    private static final class Offer {
        final WalletLink.Link link; final String origin, ret; final KeyPair me; final WalletLink.Keys keys;
        Offer(WalletLink.Link link, String origin, String ret, KeyPair me, WalletLink.Keys keys) { this.link = link; this.origin = origin; this.ret = ret; this.me = me; this.keys = keys; }
    }
    private static Offer offer;
    private static String notice;
    private static final Map<String, Thread> listeners = new HashMap<>();
    private static final Map<String, Boolean> reconnecting = new HashMap<>();
    /** A site asked to see the address (p1w_requestAccounts) and waits for the person. */
    private static JSONObject ask; private static java.util.concurrent.CompletableFuture<Boolean> askAnswer;
    private static String lastLinked; // sid of the link just made, for "Back to <site>"
    /** A site's transfer request waiting for the wallet's own review (one at a time). */
    private static JSONObject pendingRequest; private static java.util.concurrent.CompletableFuture<String> requestAnswer;

    /**
     * Rule 5 (11 Dec, as iOS 85): three rejections within two minutes end the link. "Don't connect" and a transfer
     * request that ends without a transfer both count. Kept in memory only.
     */
    static final class Refusals {
        static final long WINDOW_MS = 2 * 60_000L;
        static final int LIMIT = 3;
        private final Map<String, java.util.ArrayDeque<Long>> seen = new HashMap<>();
        /** Records one rejection; true when it is the third within the window (the count then starts again). */
        synchronized boolean refused(String origin, long now) {
            java.util.ArrayDeque<Long> times = seen.computeIfAbsent(origin, o -> new java.util.ArrayDeque<>());
            while (!times.isEmpty() && (now - times.peekFirst() >= WINDOW_MS || now < times.peekFirst())) times.pollFirst();
            times.addLast(now);
            if (times.size() < LIMIT) return false;
            seen.remove(origin); return true;
        }
        synchronized void clear(String origin) { seen.remove(origin); }
        synchronized void clearAll() { seen.clear(); }
    }
    static final Refusals refusals = new Refusals();
    /** Each linked site keeps one quiet connection open; more than this is refused until one is disconnected. */
    static final int MAX_LINKS = 12;
    /** Ends every link with this site name (each told "bye"). */
    static void endLinksFor(String origin) {
        java.util.List<String> sids = new java.util.ArrayList<>();
        synchronized (WalletLinkHub.class) {
            try { JSONArray a = links(); for (int i = 0; i < a.length(); i++) if (origin.equals(a.getJSONObject(i).optString("origin"))) sids.add(a.getJSONObject(i).getString("sid")); }
            catch (Exception ignored) { }
        }
        for (String sid : sids) disconnect(sid, true);
    }
    private static void endAfterRejections(String origin) {
        endLinksFor(origin);
        synchronized (WalletLinkHub.class) { notice = "The link with " + WalletLink.host(origin) + " has ended: it was turned down three times in two minutes. Link again from the site if you meant to."; }
        if (host != null) host.changed();
    }
    private static String waiting(JSONObject pending, String origin) {
        return pending != null && !origin.equals(pending.optString("origin")) ? "Another site's request is waiting in the wallet. Answer it there first." : "A request from this site is already waiting in the wallet.";
    }

    private static JSONArray links() throws Exception {
        JSONObject d = host.data(); JSONArray a = d.optJSONArray("wallet_links");
        if (a == null) { a = new JSONArray(); d.put("wallet_links", a); }
        return a;
    }
    private static JSONObject link(String sid) throws Exception {
        JSONArray a = links();
        for (int i = 0; i < a.length(); i++) if (sid.equals(a.getJSONObject(i).optString("sid"))) return a.getJSONObject(i);
        return null;
    }
    private static JSONArray connected() throws Exception {
        JSONObject d = host.data(); JSONArray a = d.optJSONArray("link_connected");
        if (a == null) { a = new JSONArray(); d.put("link_connected", a); }
        return a;
    }
    /**
     * A site is connected to ONE wallet address: the one the person approved ("origin address"). After switching to
     * another wallet on this phone the site is not connected until the person approves again, so it never learns a
     * second address, or asks for a transfer from a wallet it was never shown, without a new approval (11 Dec review).
     * Entries saved before this (the origin alone) count as not connected.
     */
    static synchronized boolean isConnected(String origin) throws Exception {
        String want = origin + " " + host.address();
        JSONArray a = connected(); for (int i = 0; i < a.length(); i++) if (want.equals(a.optString(i))) return true; return false;
    }
    static synchronized void setConnected(String origin, boolean on) throws Exception {
        JSONArray a = connected(), next = new JSONArray();
        String entry = on ? origin + " " + host.address() : null; boolean otherAddress = false;
        for (int i = 0; i < a.length(); i++) {
            String e = a.optString(i);
            if (e.equals(origin) || e.startsWith(origin + " ")) { if (on && !e.equals(entry)) otherAddress = true; continue; }
            next.put(e);
        }
        if (on) next.put(entry);
        host.data().put("link_connected", next);
        // A different wallet than before: transfer approvals for this site start switched off again.
        if (otherAddress) { JSONArray t = host.data().optJSONArray("link_trades"), keep = new JSONArray(); for (int i = 0; t != null && i < t.length(); i++) if (!origin.equals(t.optString(i))) keep.put(t.optString(i)); host.data().put("link_trades", keep); dropPayments(origin); }
    }

    /** Per-site switch for transfer approvals ("link_trades"); off until the person turns it on for that site. */
    static synchronized boolean tradesAllowed(String origin) throws Exception {
        JSONArray a = host.data().optJSONArray("link_trades"); if (a == null) return false;
        for (int i = 0; i < a.length(); i++) if (origin.equals(a.optString(i))) return true; return false;
    }
    static synchronized void setTrades(String origin, boolean on) throws Exception {
        JSONArray a = host.data().optJSONArray("link_trades"), next = new JSONArray();
        for (int i = 0; a != null && i < a.length(); i++) if (!origin.equals(a.optString(i))) next.put(a.optString(i));
        if (on) next.put(origin);
        host.data().put("link_trades", next);
        if (!on && pendingRequest != null && origin.equals(pendingRequest.optString("origin")) && requestAnswer != null) requestAnswer.complete(null);
        host.save();
    }

    /** 17 Dec (§2): per-site switch for plain NOID payment requests ("link_payments"); off until the person turns it on. */
    static synchronized boolean paymentsAllowed(String origin) throws Exception {
        JSONArray a = host.data().optJSONArray("link_payments"); if (a == null) return false;
        for (int i = 0; i < a.length(); i++) if (origin.equals(a.optString(i))) return true; return false;
    }
    static synchronized void setPayments(String origin, boolean on) throws Exception {
        dropPayments(origin);
        if (on) host.data().getJSONArray("link_payments").put(origin);
        if (!on && pendingRequest != null && origin.equals(pendingRequest.optString("origin")) && requestAnswer != null
            && pendingRequest.optJSONObject("request") != null && "transfer_noid".equals(pendingRequest.getJSONObject("request").optString("action"))) requestAnswer.complete(null);
        host.save();
    }
    private static void dropPayments(String origin) throws Exception {
        JSONArray a = host.data().optJSONArray("link_payments"), next = new JSONArray();
        for (int i = 0; a != null && i < a.length(); i++) if (!origin.equals(a.optString(i))) next.put(a.optString(i));
        host.data().put("link_payments", next);
    }
    /** A payment a site asked for, waiting now, to this recipient for exactly this many micro-NOID. */
    static synchronized boolean noidRequestFor(String recipient, java.math.BigInteger micro) {
        if (pendingRequest == null || recipient == null || micro == null) return false;
        JSONObject r = pendingRequest.optJSONObject("request");
        return r != null && "transfer_noid".equals(r.optString("action")) && recipient.equals(r.optString("recipient")) && micro.toString().equals(r.optString("amount_micronoid"));
    }
    /** Micro-NOID from a review's "12.500000" amount, or null. */
    static java.math.BigInteger micro(String noid) {
        if (noid == null || !noid.matches("[0-9]{1,13}(\\.[0-9]{1,6})?")) return null;
        return new BigDecimal(noid).movePointRight(6).toBigIntegerExact();
    }
    /** A site's NOID request is answered only with a payment this phone signed to that recipient for exactly that amount. */
    static boolean noidTxMatches(JSONObject request, JSONArray prepared, String txid) {
        if (request == null || prepared == null || txid == null || !txid.matches("[0-9a-f]{64}")) return false;
        for (int i = 0; i < prepared.length(); i++) {
            JSONObject p = prepared.optJSONObject(i);
            if (p == null || !txid.equals(p.optString("txid"))) continue;
            java.math.BigInteger m = micro(p.optString("amount"));
            return request.optString("recipient").equals(p.optString("to")) && m != null && m.toString().equals(request.optString("amount_micronoid"));
        }
        return false;
    }

    static final int MAX_REMEMBERED = 300;
    /** Records a sent site payment (`link_paid`) or a site-asked name burn (`link_burns`), newest last, at most 300 each. */
    static void remember(JSONObject asked, String txid, String origin, String burnName) throws Exception {
        String action = asked.optString("action");
        String key = "transfer_noid".equals(action) ? "link_paid" : "burn_nft".equals(action) ? "link_burns" : null;
        if (key == null) return;
        JSONObject entry = new JSONObject().put("txid", txid).put("origin", origin).put("host", WalletLink.host(origin)).put("app", WalletLink.isApp(origin));
        if (key.equals("link_burns")) {
            entry.put("collection_id", asked.getString("collection_id")).put("serial", asked.getString("serial"));
            String name = NoidNames.normalize(burnName);
            if (name != null) entry.put("name", name);
        }
        JSONArray old = host.data().optJSONArray(key), next = new JSONArray();
        int start = old == null ? 0 : Math.max(0, old.length() - (MAX_REMEMBERED - 1));
        for (int i = start; old != null && i < old.length(); i++) if (!txid.equals(old.optJSONObject(i) == null ? "" : old.optJSONObject(i).optString("txid"))) next.put(old.get(i));
        next.put(entry);
        host.data().put(key, next);
        host.save();
    }

    /** For the page: links, the offer waiting for Link, an address request waiting for an answer, and a notice. */
    static synchronized JSONObject view() throws Exception {
        JSONObject v = new JSONObject();
        JSONArray list = new JSONArray(), a = host == null || host.data() == null ? new JSONArray() : links();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.getJSONObject(i);
            list.put(new JSONObject().put("sid", s.getString("sid")).put("origin", s.getString("origin")).put("host", WalletLink.host(s.getString("origin")))
                .put("code", s.optString("code")).put("linked_ms", s.optLong("linked_ms")).put("active_ms", s.optLong("active_ms"))
                .put("reconnecting", Boolean.TRUE.equals(reconnecting.get(s.getString("sid"))))
                .put("connected", isConnected(s.getString("origin"))).put("trades", tradesAllowed(s.getString("origin")))
                .put("payments", paymentsAllowed(s.getString("origin"))).put("app", WalletLink.isApp(s.getString("origin"))));
        }
        v.put("links", list);
        if (host != null && host.data() != null) {
            v.put("paid", host.data().optJSONArray("link_paid") == null ? new JSONArray() : host.data().getJSONArray("link_paid"));
            v.put("burns", host.data().optJSONArray("link_burns") == null ? new JSONArray() : host.data().getJSONArray("link_burns"));
        }
        v.put("lock_seconds", lockSeconds());
        if (offer != null) {
            JSONArray warnings = new JSONArray(); for (String w : WalletLink.warnings(offer.origin)) warnings.put(w);
            v.put("offer", new JSONObject().put("sid", offer.link.sid).put("origin", offer.origin).put("host", WalletLink.host(offer.origin))
                .put("code", offer.keys.code).put("warnings", warnings));
        }
        if (ask != null) v.put("ask", ask);
        if (pendingRequest != null) v.put("request", pendingRequest);
        if (notice != null) v.put("notice", notice);
        if (lastLinked != null) { JSONObject s = link(lastLinked); if (s != null && s.has("return")) v.put("back", new JSONObject().put("sid", lastLinked).put("host", WalletLink.host(s.getString("origin")))); }
        return v;
    }
    static synchronized void clearNotice() { notice = null; lastLinked = null; }

    /** A scanned code, pasted text or tapped link: reads the site from the relay and shows the code to check. */
    static JSONObject open(String text) throws Exception {
        WalletLink.Link parsed = WalletLink.parse(text);
        if (parsed == null) throw new Exception("That isn't a Wallet Link code. Ask the site for a new one.");
        if (host.networkOff()) throw new Exception("Turn off Offline mode to link a website.");
        // The site's "Open the app" (an approval waiting, or coming back) reuses the link it was paired with. Nothing new is
        // trusted or sent: the app just comes forward and shows what that site is waiting on (9 Dec, website one-tap reply).
        synchronized (WalletLinkHub.class) {
            JSONObject existing = link(parsed.sid);
            if (existing != null) { JSONObject v = view(); v.put("reopened", WalletLink.host(existing.getString("origin"))); return v; }
        }
        synchronized (WalletLinkHub.class) { if (links().length() >= MAX_LINKS) throw new Exception("This wallet is already linked with " + MAX_LINKS + " sites. Disconnect one in Settings first."); }
        JSONObject info;
        try { info = call("info?sid=" + parsed.sid, null); }
        catch (RelayFailure failure) { throw new Exception(failure.status == 404 ? "This code has expired. Ask the site for a new one." : "Wallet Link is not answering. Check the connection and try again."); }
        String origin = info.optString("origin");
        if (!WalletLink.originOk(origin)) throw new Exception("Only secure (https) sites can connect.");
        String never = WalletLink.neverReason(origin); // same rule as the website's site check (vectors siteCases)
        if (never != null) throw new Exception("This site can't link with your wallet: " + never + ".");
        if (info.optBoolean("paired")) throw new Exception("Another wallet already answered this code. If that wasn't you, ask the site for a new code.");
        KeyPair me = WalletLink.newKeyPair();
        WalletLink.Keys keys = WalletLink.derive(me, parsed.sitePub, parsed.sid, origin);
        synchronized (WalletLinkHub.class) { offer = new Offer(parsed, origin, info.optString("return", null), me, keys); notice = null; lastLinked = null; }
        host.changed();
        return view();
    }
    static synchronized void cancel() { offer = null; }

    /** The person pressed Link: only now does anything leave the phone (the hello, sealed). */
    static JSONObject accept(String sid, boolean allowTrades) throws Exception { return accept(sid, allowTrades, false); }
    /** 17 Dec (§2): the link screen's "Allow payment requests from this site" (off unless ticked). */
    static JSONObject accept(String sid, boolean allowTrades, boolean allowPayments) throws Exception {
        Offer o;
        synchronized (WalletLinkHub.class) {
            o = offer; if (o == null || !o.link.sid.equals(sid)) throw new Exception("This link is no longer waiting. Scan the site's code again.");
            if (links().length() >= MAX_LINKS) throw new Exception("This wallet is already linked with " + MAX_LINKS + " sites. Disconnect one in Settings first.");
            offer = null;
        }
        JSONObject session = WalletLink.session(o.link, o.origin, o.keys, System.currentTimeMillis(), o.ret);
        String hello = WalletLink.sealFor(session, new JSONObject().put("type", "hello").put("app", "android").put("name", "").put("v", 1));
        try { call("send", new JSONObject().put("sid", sid).put("to", "site").put("box", hello).put("walletPub", WalletLink.b64u(WalletLink.x963((java.security.interfaces.ECPublicKey) o.me.getPublic())))); }
        catch (RelayFailure failure) { throw new Exception(failure.status == 409 ? "Another wallet already answered this code." : "Couldn't link. Ask the site for a new code."); }
        // Rule 3 (11 Dec): one link per site name. A new link ends the earlier ones (each told "bye") and starts with no
        // address access and only the transfer setting chosen just now.
        endLinksFor(o.origin);
        synchronized (WalletLinkHub.class) { setConnected(o.origin, false); links().put(session); lastLinked = sid; host.save(); }
        setTrades(o.origin, allowTrades && WalletLink.warnings(o.origin).isEmpty());
        setPayments(o.origin, allowPayments);
        start(sid);
        host.changed();
        return view();
    }

    /** "Back to <site>": the page the site gave, only when it is on exactly the linked origin. */
    static synchronized String backUrl(String sid) throws Exception {
        JSONObject s = link(sid); if (s == null) return null;
        return WalletLink.sameOriginReturn(s.optString("return", null), s.getString("origin"));
    }

    /** Disconnect: tells the site (when asked), forgets the keys and the site's address permission. */
    static void disconnect(String sid, boolean tellSite) {
        String bye = null; String origin = null;
        synchronized (WalletLinkHub.class) {
            try {
                JSONObject s = link(sid); if (s == null) return;
                origin = s.getString("origin");
                if (tellSite) try { bye = WalletLink.sealFor(s, new JSONObject().put("type", "bye")); } catch (Exception ignored) { }
                JSONArray a = links(), next = new JSONArray();
                for (int i = 0; i < a.length(); i++) if (!sid.equals(a.getJSONObject(i).optString("sid"))) next.put(a.getJSONObject(i));
                host.data().put("wallet_links", next);
                boolean other = false; for (int i = 0; i < next.length(); i++) if (origin.equals(next.getJSONObject(i).optString("origin"))) other = true;
                if (!other) refusals.clear(origin);
                if (!other) { setConnected(origin, false); JSONArray t = host.data().optJSONArray("link_trades"), keep = new JSONArray(); for (int i = 0; t != null && i < t.length(); i++) if (!origin.equals(t.optString(i))) keep.put(t.optString(i)); host.data().put("link_trades", keep); dropPayments(origin); }
                if (pendingRequest != null && origin.equals(pendingRequest.optString("origin")) && requestAnswer != null) requestAnswer.complete(null);
                Thread t = listeners.remove(sid); if (t != null) t.interrupt();
                reconnecting.remove(sid);
                if (ask != null && origin.equals(ask.optString("origin"))) { if (askAnswer != null) askAnswer.complete(false); ask = null; }
                if (sid.equals(lastLinked)) lastLinked = null;
                host.save();
            } catch (Exception ignored) { }
        }
        if (bye != null) { final String box = bye; new Thread(() -> sendReply(sid, box), "wallet-link-bye").start(); } // bye is retried like replies (15 Dec)
        if (host != null) host.changed();
    }

    /** Erasing the wallet key forgets every link (nothing is sent: the keys are gone). */
    static synchronized void forgetAll(JSONObject target) {
        for (Thread t : listeners.values()) t.interrupt();
        listeners.clear(); reconnecting.clear(); offer = null; lastLinked = null; notice = null;
        refusals.clearAll();
        if (askAnswer != null) askAnswer.complete(false);
        ask = null;
        if (requestAnswer != null) requestAnswer.complete(null);
        pendingRequest = null;
        if (target != null) { target.remove("wallet_links"); target.remove("link_connected"); target.remove("link_trades"); target.remove("link_payments"); target.remove("link_paid"); target.remove("link_burns"); }
    }

    /** After unlock: drop links idle for 24 h, and listen on the rest. */
    static void resumeAll() {
        if (host == null || !host.ready()) return;
        for (String sid : afterUnlock(System.currentTimeMillis())) start(sid);
    }

    // ---- 14 Dec (owner, as iOS 98/295): "Disconnect sites when locked", and the site is told paused / resumed / bye ----
    /** Right away, after 2 minutes, after 15 minutes (default), after 1 hour, never (-1). Never still ends after 24 h unused. */
    static final long[] LOCK_CHOICES = {0, 120, 900, 3600, -1};
    static final long LOCK_DEFAULT = 900;
    static synchronized long lockSeconds() {
        long v = host == null || host.data() == null ? LOCK_DEFAULT : host.data().optLong("link_lock_seconds", LOCK_DEFAULT);
        for (long c : LOCK_CHOICES) if (c == v) return v;
        return LOCK_DEFAULT;
    }
    static synchronized void setLockSeconds(long seconds) throws Exception {
        boolean known = false; for (long c : LOCK_CHOICES) if (c == seconds) known = true;
        if (!known) throw new Exception("Choose one of the listed times.");
        host.data().put("link_lock_seconds", seconds); host.save();
    }
    /** What the site is told when the wallet locks: {"type":"paused","ends_after":seconds}, without ends_after for Never. */
    static JSONObject pausedMessage(long seconds) throws Exception {
        JSONObject m = new JSONObject().put("type", "paused");
        if (seconds > 0) m.put("ends_after", seconds);
        return m;
    }
    /** After unlock: true when the links have outlived the setting and end (each told "bye"). */
    static boolean endsAfterLock(long lockedAtMs, long nowMs, long seconds) {
        if (seconds < 0) return false;                 // Never (the 24 h idle rule still applies)
        if (seconds == 0) return true;                 // Right away (already ended at lock)
        return nowMs - lockedAtMs > seconds * 1000L || nowMs < lockedAtMs;
    }
    /**
     * Unlock bookkeeping, once per lock: links idle for 24 h end; after a lock longer than the setting every link ends
     * (told "bye"); otherwise each link is told "resumed". Returns the links to listen on.
     */
    static java.util.List<String> afterUnlock(long now) {
        java.util.List<String> keep = new java.util.ArrayList<>(), end = new java.util.ArrayList<>(), resumed = new java.util.ArrayList<>();
        synchronized (WalletLinkHub.class) {
            try {
                JSONObject d = host.data();
                long lockedAt = d.optLong("link_locked_ms", 0);
                boolean wasLocked = lockedAt > 0, endAll = wasLocked && endsAfterLock(lockedAt, now, lockSeconds());
                if (wasLocked) { d.remove("link_locked_ms"); host.save(); }
                JSONArray a = links();
                for (int i = 0; i < a.length(); i++) {
                    JSONObject s = a.getJSONObject(i); String sid = s.getString("sid");
                    if (endAll || WalletLink.idle(s, now)) { end.add(sid); continue; }
                    keep.add(sid);
                    if (wasLocked) try { resumed.add(sid + " " + WalletLink.sealFor(s, new JSONObject().put("type", "resumed"))); } catch (Exception ignored) { }
                }
                if (!resumed.isEmpty()) host.save();
            } catch (Exception ignored) { return keep; }
        }
        for (String sid : end) disconnect(sid, true);
        if (!resumed.isEmpty()) tell(resumed);
        return keep;
    }
    /** Sends each "sid box" pair to its site, in the background (retried like replies). */
    private static void tell(java.util.List<String> boxes) {
        Thread t = new Thread(() -> { for (String pair : boxes) { int cut = pair.indexOf(' '); sendReply(pair.substring(0, cut), pair.substring(cut + 1)); } }, "wallet-link-notice");
        t.setDaemon(true); t.start();
    }
    /**
     * The app came to the front (iOS 287 A3b, 13 Dec): every link stops its old relay wait, which may be stuck after a
     * network change or sleeping in its retry pause, and asks the relay at once, so a waiting request shows without
     * delay. Never while a site's address question or transfer request is on screen: that wait is answering it.
     */
    static boolean wakeAllowed() {
        Host h = host; if (h == null || !h.ready()) return false;
        synchronized (WalletLinkHub.class) { return pendingRequest == null && ask == null; }
    }
    static void wake() {
        if (host == null || !host.ready()) return;
        synchronized (WalletLinkHub.class) {
            if (pendingRequest != null || ask != null) return;
            for (Thread t : listeners.values()) t.interrupt();
            listeners.clear(); // a replaced wait never handles what it receives (see listen)
        }
        resumeAll();
    }
    /**
     * Locking: nothing answers while locked. The keys stay, so the site reconnects after unlock without a new code, unless
     * "Disconnect sites when locked" ends the links: right away (each told "bye" now), or after unlock once the lock has
     * lasted longer than the setting. Each site is told "paused" (14 Dec), once per lock.
     */
    static synchronized void pauseAll() {
        for (Thread t : listeners.values()) t.interrupt();
        listeners.clear();
        offer = null;
        if (requestAnswer != null) requestAnswer.complete(null);
        if (askAnswer != null) askAnswer.complete(false);
        ask = null;
        try {
            JSONObject d = host == null ? null : host.data();
            if (d == null || d.optLong("link_locked_ms", 0) > 0) return; // not loaded, or this lock was already told
            JSONArray a = links(); if (a.length() == 0) return;
            long seconds = lockSeconds();
            if (seconds == 0) {
                java.util.List<String> sids = new java.util.ArrayList<>();
                for (int i = 0; i < a.length(); i++) sids.add(a.getJSONObject(i).getString("sid"));
                for (String sid : sids) disconnect(sid, true);
                return;
            }
            d.put("link_locked_ms", System.currentTimeMillis());
            java.util.List<String> paused = new java.util.ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject s = a.getJSONObject(i);
                try { paused.add(s.getString("sid") + " " + WalletLink.sealFor(s, pausedMessage(seconds))); } catch (Exception ignored) { }
            }
            host.save();
            if (!paused.isEmpty()) tell(paused);
        } catch (Exception ignored) { }
    }

    private static synchronized void start(String sid) {
        if (listeners.containsKey(sid)) return;
        Thread t = new Thread(() -> listen(sid), "wallet-link");
        t.setDaemon(true); listeners.put(sid, t); t.start();
    }

    private static void listen(String sid) {
        int fails = 0;
        while (!Thread.currentThread().isInterrupted()) {
            JSONObject s; String origin; long after;
            synchronized (WalletLinkHub.class) {
                if (listeners.get(sid) != Thread.currentThread()) return;
                try { s = link(sid); } catch (Exception e) { return; }
                if (s == null) { listeners.remove(sid); return; }
                origin = s.optString("origin"); after = s.optLong("after");
                if (WalletLink.idle(s, System.currentTimeMillis())) { listeners.remove(sid); new Thread(() -> disconnect(sid, true)).start(); return; }
            }
            if (host == null || !host.ready()) { synchronized (WalletLinkHub.class) { if (listeners.get(sid) == Thread.currentThread()) listeners.remove(sid); } return; }
            JSONObject got;
            try {
                got = call("recv?sid=" + sid + "&side=wallet&after=" + after, null);
                if (fails > 0) { synchronized (WalletLinkHub.class) { reconnecting.remove(sid); } host.changed(); }
                fails = 0;
            } catch (RelayFailure failure) {
                if (failure.status == 404) { // the relay no longer knows this link: it has ended
                    disconnect(sid, false);
                    synchronized (WalletLinkHub.class) { notice = "The link with " + WalletLink.host(origin) + " has ended."; }
                    host.changed(); return;
                }
                fails = backoff(sid, fails); continue; // 503 and anything else: try again, never "forget"
            } catch (Exception network) { fails = backoff(sid, fails); continue; }
            JSONArray msgs = got.optJSONArray("msgs");
            for (int i = 0; msgs != null && i < msgs.length(); i++) {
                JSONObject m = msgs.optJSONObject(i); if (m == null) continue;
                long n = m.optLong("n", -1); String box = m.optString("box", null);
                JSONObject request;
                synchronized (WalletLinkHub.class) {
                    try {
                        if (listeners.get(sid) != Thread.currentThread()) return; // replaced by wake(): the new wait gets this message
                        JSONObject live = link(sid); if (live == null) return;
                        if (n > live.optLong("after")) live.put("after", n);
                        request = box == null ? null : WalletLink.openFor(live, box);
                        if (request != null) live.put("active_ms", System.currentTimeMillis());
                        host.save();
                    } catch (Exception refused) { request = null; }
                }
                if (request == null) continue;
                if ("bye".equals(request.optString("type"))) {
                    disconnect(sid, false);
                    synchronized (WalletLinkHub.class) { notice = WalletLink.host(origin) + " ended the link."; }
                    host.changed(); return;
                }
                String id = request.optString("id"), method = request.optString("method");
                if (id.isEmpty() || id.length() > 40 || method.isEmpty()) continue;
                JSONObject reply;
                try { reply = answer(origin, method, request.opt("params")); } catch (Exception e) { reply = error(4900, "The wallet couldn't answer. Try again."); }
                try {
                    reply.put("id", id);
                    String sealed;
                    synchronized (WalletLinkHub.class) { JSONObject live = link(sid); if (live == null) return; sealed = WalletLink.sealFor(live, reply); host.save(); }
                    sendReply(sid, sealed);
                } catch (Exception ignored) { }
                if ("p1w_disconnect".equals(method)) { disconnect(sid, false); return; }
            }
        }
    }
    /**
     * 13 Dec (iOS 91/289): a reply must reach the site even when the person goes straight back to the browser after
     * Approve or Reject. The same sealed reply is tried up to 4 times (0.5, 1, 2 s apart), and leaving the app or
     * locking it (which interrupts this thread) does not cut the send short. Replies stay in order: each link has one
     * thread, and it sends one reply before reading the next request.
     */
    static int replyTries = 4; static long replyPauseMs = 500;
    interface Sender { void send(JSONObject body) throws Exception; }
    static Sender sender = body -> call("send", body);
    static void sendReply(String sid, String sealed) {
        boolean interrupted = Thread.interrupted();
        try {
            for (int i = 0; i < replyTries; i++) {
                try { sender.send(new JSONObject().put("sid", sid).put("to", "site").put("box", sealed)); return; }
                catch (Exception failed) {
                    if (Thread.interrupted()) interrupted = true;
                    if (i + 1 < replyTries) try { Thread.sleep(replyPauseMs << i); } catch (InterruptedException again) { interrupted = true; }
                }
            }
        } finally { if (interrupted) Thread.currentThread().interrupt(); }
    }
    private static int backoff(String sid, int fails) {
        fails++;
        synchronized (WalletLinkHub.class) { reconnecting.put(sid, true); }
        if (fails == 1) host.changed();
        try { Thread.sleep((long) Math.min(30_000, 1500 * Math.pow(2, Math.min(fails, 5)))); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
        return fails;
    }

    static final String LOCKED = "Unlock the Parano1d Wallet app, then try again.";
    static final String REPLACED = "replaced";
    /**
     * 22 Dec (as iOS 132): a newer request from the same site replaces an older one nothing has approved yet (that one
     * is answered 4001), so a site that asked again after a dropped connection isn't refused with -32002.
     * Another site's open request still gets -32002. Call while holding the class lock.
     */
    private static void replaceSameSite(String origin) {
        if (pendingRequest != null && origin.equals(pendingRequest.optString("origin")) && requestAnswer != null && !requestAnswer.isDone()) {
            requestAnswer.complete(REPLACED); pendingRequest = null; requestAnswer = null;
        }
        if (ask != null && origin.equals(ask.optString("origin")) && askAnswer != null && !askAnswer.isDone()) {
            askAnswer.complete(false); ask = null; askAnswer = null;
        }
    }
    static JSONObject error(int code, String message) {
        try { return new JSONObject().put("error", new JSONObject().put("code", code).put("message", message)); }
        catch (Exception impossible) { return new JSONObject(); }
    }

    /** The same answers as iOS: the address only after the person approves, the verified balance, no blind signing. */
    static JSONObject answer(String origin, String method, Object params) throws Exception {
        // 22 Dec (handoff-ios-android-1222-walletlink-locked-stake-burn, as iOS 132): plain wording. While locked the links
        // are paused; a request the site sends then waits at the relay and shows as soon as the wallet is unlocked.
        if (host == null || !host.ready()) return error(4100, LOCKED);
        switch (method) {
            case "p1w_chainId": return new JSONObject().put("result", "parano1d:mainnet");
            case "p1w_accounts": return new JSONObject().put("result", isConnected(origin) ? new JSONArray().put(host.address()) : new JSONArray());
            case "p1w_requestAccounts": {
                if (isConnected(origin)) return new JSONObject().put("result", new JSONArray().put(host.address()));
                java.util.concurrent.CompletableFuture<Boolean> answer = new java.util.concurrent.CompletableFuture<>();
                synchronized (WalletLinkHub.class) {
                    replaceSameSite(origin);
                    if (ask != null) return error(-32002, waiting(ask, origin));
                    if (pendingRequest != null) return error(-32002, waiting(pendingRequest, origin));
                    ask = new JSONObject().put("id", Long.toString(System.nanoTime())).put("origin", origin).put("host", WalletLink.host(origin));
                    askAnswer = answer;
                }
                host.changed();
                boolean approved;
                try { approved = answer.get(120, TimeUnit.SECONDS); } catch (Exception timedOut) { approved = false; }
                synchronized (WalletLinkHub.class) { if (askAnswer == answer) { ask = null; askAnswer = null; } if (approved) { setConnected(origin, true); host.save(); } }
                host.changed();
                return approved ? new JSONObject().put("result", new JSONArray().put(host.address())) : error(4001, "You rejected the request.");
            }
            case "p1w_balanceState": {
                if (!isConnected(origin)) return error(4100, "Connect this site to the wallet first (p1w_requestAccounts).");
                JSONObject chain = host.data().optJSONObject("chain");
                String balance = chain == null ? "" : chain.optString("balance", "");
                if (!balance.matches("[0-9]{1,13}(\\.[0-9]{1,6})?")) return error(4900, "Balance unavailable until this phone verifies it.");
                String micro = new BigDecimal(balance).movePointRight(6).toBigIntegerExact().toString();
                long checked = chain.optLong("checked_at_ms", 0);
                boolean stale = checked <= 0 || System.currentTimeMillis() - checked > 5 * 60_000L;
                return new JSONObject().put("result", new JSONObject().put("address", host.address()).put("total", micro).put("spendable", micro)
                    .put("pending", "0").put("pendingTxs", 0).put("readyAtBlock", JSONObject.NULL).put("stale", stale));
            }
            case "p1w_disconnect": synchronized (WalletLinkHub.class) { setConnected(origin, false); host.save(); } return new JSONObject().put("result", true);
            case "p1w_nativeRequest": {
                // Token and NFT transfers only, through the wallet's own review and a fresh approval (handoff 1208 DEX setup).
                if (!isConnected(origin)) return error(4100, "Connect this site to the wallet first (p1w_requestAccounts).");
                Object firstEarly = params instanceof JSONArray && ((JSONArray) params).length() > 0 ? ((JSONArray) params).opt(0) : null;
                // ONE staking (13 Dec): a lock is not a trade, so the trade switch doesn't decide it. This wallet's SDK has no
                // lock plan it can review, and it never signs a plan it can't check.
                Object lockRaw = firstEarly instanceof JSONObject ? ((JSONObject) firstEarly).opt("request") : null;
                // 17 Dec (§2): a plain NOID send is not a trade either. Off by default per site or app; the wallet's own
                // Send review, with the extra checks for a site's request, and one waiting request per site.
                if ("transfer_noid".equals(SiteRequests.action(lockRaw))) {
                    JSONObject pay = SiteRequests.cleanNoid(lockRaw);
                    if (pay == null) return error(-32602, "This payment request is not one the wallet can check. Nothing was signed.");
                    if (!host.data().has("seed_hex")) return error(4100, "This wallet can't sign. Import a signing wallet first.");
                    if (pay.getString("recipient").equals(host.address())) return error(-32602, "That is this wallet's own address.");
                    // 19 Dec (owner: "Ask in the moment", as iOS 119): with payment requests off for this site, the wallet
                    // asks first ("Allow payment requests from <site>?"); Not now answers 4200 as before.
                    if (!paymentsAllowed(origin)) {
                        if (host.data().optLong("backup_saved_ms") <= 0) return error(4100, "Save a backup in this wallet first, then ask again.");
                        return waitForApproval(origin, pay, true);
                    }
                    return waitForApproval(origin, pay);
                }
                // 20 Dec (handoff-all-1220-parano1d-names-live §5, as iOS 122): the names page asks to burn a name NFT.
                // Only the Parano1d Names collection or a retired names collection; the review shows the warning and needs
                // the "can't be undone" tick. There is no burn button in the app itself.
                if ("burn_nft".equals(SiteRequests.action(lockRaw))) {
                    JSONObject burn = SiteRequests.cleanBurn(lockRaw);
                    if (burn == null) return error(-32602, "Only Parano1d Names NFTs can be burned from a site. Nothing was signed.");
                    if (!host.data().has("seed_hex")) return error(4100, "This wallet can't sign. Import a signing wallet first.");
                    return waitForApproval(origin, burn);
                }
                if ("lock_token".equals(SiteRequests.action(lockRaw))) {
                    if (!AssetSend.stakingApprovals) return error(4200, "This wallet does not offer staking yet. Nothing was signed.");
                    JSONObject lock = SiteRequests.cleanLock(lockRaw);
                    if (lock == null) return error(-32602, "This request is not one the wallet can check, so it cannot be approved.");
                    if (!host.data().has("seed_hex")) return error(4100, "This wallet can't sign. Import a signing wallet first.");
                    return waitForApproval(origin, lock);
                }
                if (!tradesAllowed(origin)) return error(4200, "Approving trades from this site is switched off in this wallet (Settings → Privacy and network → Website sessions).");
                Object first = params instanceof JSONArray && ((JSONArray) params).length() > 0 ? ((JSONArray) params).opt(0) : null;
                Object raw = first instanceof JSONObject ? ((JSONObject) first).opt("request") : null;
                if ("trade".equals(SiteRequests.action(raw))) return error(4200, "Swaps from websites aren't in the Android wallet yet. Use the iPhone app or the web wallet for this.");
                JSONObject clean = SiteRequests.clean(raw);
                if (clean == null) return error(-32602, "This request is not one the wallet can check, so it cannot be approved.");
                if (!host.data().has("seed_hex")) return error(4100, "This wallet can't sign. Import a signing wallet first.");
                if (clean.getString("recipient").equals(host.address())) return error(-32602, "That is this wallet's own address.");
                return waitForApproval(origin, clean);
            }
            default: return error(4200, "This wallet does not support that method."); // no raw message or transaction signing
        }
    }

    /** The wallet's own transfer review finished: the signed transfer's id, or null when the person didn't approve. */
    static void finishRequest(String id, String txid) { finishRequest(id, txid, null); }
    /** `burnName`: the name the review showed for a burned name NFT (kept for its history card), or null. */
    static void finishRequest(String id, String txid, String burnName) {
        String origin; boolean end;
        synchronized (WalletLinkHub.class) {
            if (pendingRequest == null || !pendingRequest.optString("id").equals(id) || requestAnswer == null || requestAnswer.isDone()) return;
            // 19 Dec: a payment still waiting on "Allow payment requests?" can't be approved past it.
            if (pendingRequest.optBoolean("ask_payments")) { requestAnswer.complete(NOT_NOW); return; }
            boolean sent = txid != null && txid.matches("[0-9a-f]{64}");
            JSONObject asked = pendingRequest.optJSONObject("request");
            if (sent && asked != null && "transfer_noid".equals(asked.optString("action")))
                try { sent = noidTxMatches(asked, host.data().optJSONArray("prepared_payments"), txid); } catch (Exception unreadable) { sent = false; }
            origin = pendingRequest.optString("origin");
            // 19/20 Dec (as iOS 119/122): kept on this phone only, for history: which site asked for a payment, and a
            // name NFT burned at a site's request. Never sent anywhere.
            if (sent && asked != null) try { remember(asked, txid, origin, burnName); } catch (Exception notSaved) { }
            end = !sent && refusals.refused(origin, System.currentTimeMillis());
            requestAnswer.complete(sent ? txid : null);
        }
        if (end) endAfterRejections(origin);
    }

    /** The transfer a site is waiting on goes to this address (the review sends it to the stricter approval). */
    /** Shows one site request on the wallet's own review and waits up to 5 minutes for the person's answer. */
    private static JSONObject waitForApproval(String origin, JSONObject clean) throws Exception { return waitForApproval(origin, clean, false); }
    /** 19 Dec: answered "Not now" to "Allow payment requests from <site>?" (or it went away before Allow). */
    static final String NOT_NOW = "not-now";
    static final String PAYMENTS_OFF = "Payment requests from this site are switched off in this wallet (Settings → Privacy and network → Website sessions).";
    private static JSONObject waitForApproval(String origin, JSONObject clean, boolean askPayments) throws Exception {
        java.util.concurrent.CompletableFuture<String> answer = new java.util.concurrent.CompletableFuture<>();
        JSONObject mine;
        synchronized (WalletLinkHub.class) {
            replaceSameSite(origin);
            if (pendingRequest != null) return error(-32002, waiting(pendingRequest, origin));
            if (ask != null) return error(-32002, waiting(ask, origin));
            pendingRequest = new JSONObject().put("id", Long.toString(System.nanoTime())).put("origin", origin).put("host", WalletLink.host(origin)).put("request", clean);
            if (askPayments) pendingRequest.put("ask_payments", true).put("app", WalletLink.isApp(origin));
            mine = pendingRequest;
            requestAnswer = answer;
        }
        host.changed();
        String txid;
        try { txid = answer.get(5, TimeUnit.MINUTES); } catch (Exception timedOut) { txid = null; }
        boolean stillAsking;
        synchronized (WalletLinkHub.class) { stillAsking = mine.optBoolean("ask_payments"); if (requestAnswer == answer) { pendingRequest = null; requestAnswer = null; } }
        host.changed();
        if (REPLACED.equals(txid)) return error(4001, "A newer request from this site replaced this one.");
        if (NOT_NOW.equals(txid) || (txid == null && stillAsking)) return error(4200, PAYMENTS_OFF);
        return txid != null && txid.matches("[0-9a-f]{64}") ? new JSONObject().put("result", new JSONObject().put("txid", txid)) : error(4001, "You rejected the request.");
    }
    /**
     * 19 Dec (as iOS 119): the answer to "Allow payment requests from <site>?". Allow and review turns the site's switch
     * on and keeps the request waiting for the normal Send review; Not now answers 4200 and the switch stays off.
     */
    static void answerPaymentsAsk(String id, boolean allow) throws Exception {
        String origin;
        synchronized (WalletLinkHub.class) {
            if (pendingRequest == null || !pendingRequest.optString("id").equals(id) || !pendingRequest.optBoolean("ask_payments") || requestAnswer == null || requestAnswer.isDone()) return;
            if (!allow) { requestAnswer.complete(NOT_NOW); return; }
            origin = pendingRequest.optString("origin");
            pendingRequest.remove("ask_payments");
            dropPayments(origin);
            host.data().getJSONArray("link_payments").put(origin);
            host.save();
        }
        host.changed();
    }

    static synchronized boolean requestFor(String recipient) {
        if (pendingRequest == null || recipient == null || recipient.isEmpty()) return false;
        JSONObject r = pendingRequest.optJSONObject("request");
        return r != null && recipient.equals(r.optString("recipient"));
    }

    /** The person answered "Connect <site>?" on the phone. */
    static void answerAsk(String id, boolean approve) {
        String origin; boolean end;
        synchronized (WalletLinkHub.class) {
            if (ask == null || !ask.optString("id").equals(id) || askAnswer == null || askAnswer.isDone()) return;
            origin = ask.optString("origin");
            end = !approve && refusals.refused(origin, System.currentTimeMillis());
            askAnswer.complete(approve);
        }
        if (end) endAfterRejections(origin);
    }
}
