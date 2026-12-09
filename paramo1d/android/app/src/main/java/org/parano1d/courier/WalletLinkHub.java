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
            if (!response.isSuccessful() || !json.optBoolean("ok")) throw new RelayFailure(response.code(), json.optString("error", "Wallet Link is not answering."));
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
    static synchronized boolean isConnected(String origin) throws Exception {
        JSONArray a = connected(); for (int i = 0; i < a.length(); i++) if (origin.equals(a.optString(i))) return true; return false;
    }
    private static void setConnected(String origin, boolean on) throws Exception {
        JSONArray a = connected(), next = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (!origin.equals(a.optString(i))) next.put(a.optString(i));
        if (on) next.put(origin);
        host.data().put("link_connected", next);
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

    /** For the page: links, the offer waiting for Link, an address request waiting for an answer, and a notice. */
    static synchronized JSONObject view() throws Exception {
        JSONObject v = new JSONObject();
        JSONArray list = new JSONArray(), a = host == null || host.data() == null ? new JSONArray() : links();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.getJSONObject(i);
            list.put(new JSONObject().put("sid", s.getString("sid")).put("origin", s.getString("origin")).put("host", WalletLink.host(s.getString("origin")))
                .put("code", s.optString("code")).put("linked_ms", s.optLong("linked_ms")).put("active_ms", s.optLong("active_ms"))
                .put("verified", WalletLink.verifiedSite(s.getString("origin"))).put("reconnecting", Boolean.TRUE.equals(reconnecting.get(s.getString("sid"))))
                .put("connected", isConnected(s.getString("origin"))).put("trades", tradesAllowed(s.getString("origin"))));
        }
        v.put("links", list);
        if (offer != null) {
            JSONArray warnings = new JSONArray(); for (String w : WalletLink.warnings(offer.origin)) warnings.put(w);
            v.put("offer", new JSONObject().put("sid", offer.link.sid).put("origin", offer.origin).put("host", WalletLink.host(offer.origin))
                .put("code", offer.keys.code).put("warnings", warnings).put("verified", WalletLink.verifiedSite(offer.origin) && warnings.length() == 0));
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
        synchronized (WalletLinkHub.class) { if (link(parsed.sid) != null) throw new Exception("This phone is already linked with that code."); }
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
    static JSONObject accept(String sid, boolean allowTrades) throws Exception {
        Offer o;
        synchronized (WalletLinkHub.class) { o = offer; if (o == null || !o.link.sid.equals(sid)) throw new Exception("This link is no longer waiting. Scan the site's code again."); offer = null; }
        JSONObject session = WalletLink.session(o.link, o.origin, o.keys, System.currentTimeMillis(), o.ret);
        String hello = WalletLink.sealFor(session, new JSONObject().put("type", "hello").put("app", "android").put("name", "").put("v", 1));
        try { call("send", new JSONObject().put("sid", sid).put("to", "site").put("box", hello).put("walletPub", WalletLink.b64u(WalletLink.x963((java.security.interfaces.ECPublicKey) o.me.getPublic())))); }
        catch (RelayFailure failure) { throw new Exception(failure.status == 409 ? "Another wallet already answered this code." : "Couldn't link. Ask the site for a new code."); }
        synchronized (WalletLinkHub.class) { links().put(session); lastLinked = sid; host.save(); }
        setTrades(o.origin, allowTrades && WalletLink.warnings(o.origin).isEmpty());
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
                if (!other) { setConnected(origin, false); JSONArray t = host.data().optJSONArray("link_trades"), keep = new JSONArray(); for (int i = 0; t != null && i < t.length(); i++) if (!origin.equals(t.optString(i))) keep.put(t.optString(i)); host.data().put("link_trades", keep); }
                if (pendingRequest != null && origin.equals(pendingRequest.optString("origin")) && requestAnswer != null) requestAnswer.complete(null);
                Thread t = listeners.remove(sid); if (t != null) t.interrupt();
                reconnecting.remove(sid);
                if (ask != null && origin.equals(ask.optString("origin"))) { if (askAnswer != null) askAnswer.complete(false); ask = null; }
                if (sid.equals(lastLinked)) lastLinked = null;
                host.save();
            } catch (Exception ignored) { }
        }
        if (bye != null) { final String box = bye; new Thread(() -> { try { call("send", new JSONObject().put("sid", sid).put("to", "site").put("box", box)); } catch (Exception ignored) { } }, "wallet-link-bye").start(); }
        if (host != null) host.changed();
    }

    /** Erasing the wallet key forgets every link (nothing is sent: the keys are gone). */
    static synchronized void forgetAll(JSONObject target) {
        for (Thread t : listeners.values()) t.interrupt();
        listeners.clear(); reconnecting.clear(); offer = null; lastLinked = null;
        if (askAnswer != null) askAnswer.complete(false);
        ask = null;
        if (requestAnswer != null) requestAnswer.complete(null);
        pendingRequest = null;
        if (target != null) { target.remove("wallet_links"); target.remove("link_connected"); target.remove("link_trades"); }
    }

    /** After unlock: drop links idle for 24 h, and listen on the rest. */
    static void resumeAll() {
        if (host == null || !host.ready()) return;
        java.util.List<String> sids = new java.util.ArrayList<>();
        synchronized (WalletLinkHub.class) {
            try {
                JSONArray a = links(); long now = System.currentTimeMillis();
                for (int i = 0; i < a.length(); i++) { JSONObject s = a.getJSONObject(i); if (WalletLink.idle(s, now)) sids.add("-" + s.getString("sid")); else sids.add(s.getString("sid")); }
            } catch (Exception ignored) { return; }
        }
        for (String sid : sids) if (sid.startsWith("-")) disconnect(sid.substring(1), true); else start(sid);
    }
    /** Locking: nothing answers while locked (the keys stay, so the site reconnects after unlock without a new code). */
    static synchronized void pauseAll() {
        for (Thread t : listeners.values()) t.interrupt();
        listeners.clear();
        offer = null;
        if (requestAnswer != null) requestAnswer.complete(null);
        if (askAnswer != null) askAnswer.complete(false);
        ask = null;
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
                    call("send", new JSONObject().put("sid", sid).put("to", "site").put("box", sealed));
                } catch (Exception ignored) { }
                if ("p1w_disconnect".equals(method)) { disconnect(sid, false); return; }
            }
        }
    }
    private static int backoff(String sid, int fails) {
        fails++;
        synchronized (WalletLinkHub.class) { reconnecting.put(sid, true); }
        if (fails == 1) host.changed();
        try { Thread.sleep((long) Math.min(30_000, 1500 * Math.pow(2, Math.min(fails, 5)))); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); }
        return fails;
    }

    static JSONObject error(int code, String message) {
        try { return new JSONObject().put("error", new JSONObject().put("code", code).put("message", message)); }
        catch (Exception impossible) { return new JSONObject(); }
    }

    /** The same answers as iOS: the address only after the person approves, the verified balance, no blind signing. */
    static JSONObject answer(String origin, String method, Object params) throws Exception {
        if (host == null || !host.ready()) return error(4100, "Unlock the wallet first");
        switch (method) {
            case "p1w_chainId": return new JSONObject().put("result", "parano1d:mainnet");
            case "p1w_accounts": return new JSONObject().put("result", isConnected(origin) ? new JSONArray().put(host.address()) : new JSONArray());
            case "p1w_requestAccounts": {
                if (isConnected(origin)) return new JSONObject().put("result", new JSONArray().put(host.address()));
                java.util.concurrent.CompletableFuture<Boolean> answer = new java.util.concurrent.CompletableFuture<>();
                synchronized (WalletLinkHub.class) {
                    if (ask != null) return error(-32002, "A request from this site is already waiting in the wallet.");
                    ask = new JSONObject().put("id", Long.toString(System.nanoTime())).put("origin", origin).put("host", WalletLink.host(origin))
                        .put("verified", WalletLink.verifiedSite(origin) && WalletLink.warnings(origin).isEmpty());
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
                if (!tradesAllowed(origin)) return error(4200, "Approving trades from this site is switched off in this wallet (Settings → Privacy and network → Website sessions).");
                Object first = params instanceof JSONArray && ((JSONArray) params).length() > 0 ? ((JSONArray) params).opt(0) : null;
                Object raw = first instanceof JSONObject ? ((JSONObject) first).opt("request") : null;
                if ("trade".equals(SiteRequests.action(raw))) return error(4200, "Swaps from websites aren't in the Android wallet yet. Use the iPhone app or the web wallet for this.");
                JSONObject clean = SiteRequests.clean(raw);
                if (clean == null) return error(-32602, "This request is not one the wallet can check, so it cannot be approved.");
                if (!host.data().has("seed_hex")) return error(4100, "This wallet can't sign. Import a signing wallet first.");
                if (clean.getString("recipient").equals(host.address())) return error(-32602, "That is this wallet's own address.");
                java.util.concurrent.CompletableFuture<String> answer = new java.util.concurrent.CompletableFuture<>();
                synchronized (WalletLinkHub.class) {
                    if (pendingRequest != null || ask != null) return error(-32002, "A request from this site is already waiting in the wallet.");
                    pendingRequest = new JSONObject().put("id", Long.toString(System.nanoTime())).put("origin", origin).put("host", WalletLink.host(origin))
                        .put("verified", WalletLink.verifiedSite(origin) && WalletLink.warnings(origin).isEmpty()).put("request", clean);
                    requestAnswer = answer;
                }
                host.changed();
                String txid;
                try { txid = answer.get(5, TimeUnit.MINUTES); } catch (Exception timedOut) { txid = null; }
                synchronized (WalletLinkHub.class) { if (requestAnswer == answer) { pendingRequest = null; requestAnswer = null; } }
                host.changed();
                return txid != null && txid.matches("[0-9a-f]{64}") ? new JSONObject().put("result", new JSONObject().put("txid", txid)) : error(4001, "You rejected the request.");
            }
            default: return error(4200, "This wallet does not support that method."); // no raw message or transaction signing
        }
    }

    /** The wallet's own transfer review finished: the signed transfer's id, or null when the person didn't approve. */
    static synchronized void finishRequest(String id, String txid) {
        if (pendingRequest != null && pendingRequest.optString("id").equals(id) && requestAnswer != null) requestAnswer.complete(txid != null && txid.matches("[0-9a-f]{64}") ? txid : null);
    }

    /** The person answered "Connect <site>?" on the phone. */
    static synchronized void answerAsk(String id, boolean approve) {
        if (ask != null && ask.optString("id").equals(id) && askAnswer != null) askAnswer.complete(approve);
    }
}
