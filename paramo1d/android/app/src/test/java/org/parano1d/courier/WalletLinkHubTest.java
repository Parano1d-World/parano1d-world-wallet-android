package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.security.KeyPair;
import java.util.Random;

/** Attack tests for Wallet Link (owner, 11 Dec: "try to break it"). */
public class WalletLinkHubTest {
    static final String SITE = "https://parano1dworld.com", OTHER = "https://example.org";
    static final String A = "o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759";
    static final String B = "o1nlk24kspy066fhe68kukqmjv6du082utgsld48ns74mp9ar7f8dq3cndeu";

    JSONObject data; String address; boolean ready;

    @Before public void host() throws Exception {
        data = new JSONObject().put("seed_hex", "00").put("chain", new JSONObject().put("balance", "12.500000").put("checked_at_ms", System.currentTimeMillis()));
        address = A; ready = true;
        WalletLinkHub.host = new WalletLinkHub.Host() {
            public JSONObject data() { return data; }
            public void save() { }
            public String address() { return address; }
            public boolean ready() { return ready; }
            public boolean networkOff() { return false; }
            public void changed() { }
        };
    }
    @After public void clear() { WalletLinkHub.forgetAll(data); WalletLinkHub.host = null; }

    private static byte[] bytes(JSONObject o) { return o.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8); }
    private static int code(JSONObject reply) { return reply.optJSONObject("error") == null ? 0 : reply.optJSONObject("error").optInt("code"); }
    private static JSONArray transfer(String to) throws Exception {
        return new JSONArray().put(new JSONObject().put("request", new JSONObject().put("action", "transfer_token").put("asset_id", "ab".repeat(32)).put("units", "5").put("recipient", to)));
    }

    @Test public void aSiteSeesOnlyTheWalletThePersonApproved() throws Exception {
        assertEquals("not connected: no address", 0, WalletLinkHub.answer(SITE, "p1w_accounts", null).getJSONArray("result").length());
        assertEquals(4100, code(WalletLinkHub.answer(SITE, "p1w_balanceState", null)));
        WalletLinkHub.setConnected(SITE, true);
        assertEquals(A, WalletLinkHub.answer(SITE, "p1w_accounts", null).getJSONArray("result").getString(0));
        assertEquals("12500000", WalletLinkHub.answer(SITE, "p1w_balanceState", null).getJSONObject("result").getString("total"));
        assertEquals("another site learns nothing", 0, WalletLinkHub.answer(OTHER, "p1w_accounts", null).getJSONArray("result").length());

        // The person switches to another wallet on this phone: the site must not learn it, read its balance or ask it
        // for a transfer without a new approval.
        address = B;
        assertEquals(0, WalletLinkHub.answer(SITE, "p1w_accounts", null).getJSONArray("result").length());
        assertEquals(4100, code(WalletLinkHub.answer(SITE, "p1w_balanceState", null)));
        WalletLinkHub.setTrades(SITE, true);
        assertEquals(4100, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", transfer(A))));
        // Back on the approved wallet it is connected again, with no new prompt.
        address = A;
        assertEquals(A, WalletLinkHub.answer(SITE, "p1w_accounts", null).getJSONArray("result").getString(0));
        // Approving the second wallet switches transfer approvals for that site off again.
        address = B;
        WalletLinkHub.setConnected(SITE, true);
        assertFalse(WalletLinkHub.tradesAllowed(SITE));
        address = A;
        assertEquals("one wallet per site", 0, WalletLinkHub.answer(SITE, "p1w_accounts", null).getJSONArray("result").length());
    }

    @Test public void oldSavedConnectionsAreAskedAgain() throws Exception {
        data.put("link_connected", new JSONArray().put(SITE));
        assertFalse(WalletLinkHub.isConnected(SITE));
        data.put("link_connected", new JSONArray().put(SITE + ".evil.example " + A));
        assertFalse("a longer look-alike origin never matches", WalletLinkHub.isConnected(SITE));
    }

    @Test public void nothingIsAnsweredWhileLocked() throws Exception {
        WalletLinkHub.setConnected(SITE, true); WalletLinkHub.setTrades(SITE, true);
        ready = false;
        for (String m : new String[]{"p1w_accounts", "p1w_requestAccounts", "p1w_balanceState", "p1w_nativeRequest", "p1w_chainId"})
            assertEquals(m, 4100, code(WalletLinkHub.answer(SITE, m, transfer(B))));
        // 22 Dec (as iOS 132): plain wording, never "release checks".
        assertEquals("Unlock the Parano1d Wallet app, then try again.", WalletLinkHub.answer(SITE, "p1w_nativeRequest", transfer(B)).getJSONObject("error").getString("message"));
    }

    /** 22 Dec (handoff-ios-android-1222-walletlink-locked-stake-burn §5): an address question asked again by the same site replaces the first. */
    @Test public void theSameSiteAskingAgainReplacesItsWaitingQuestion() throws Exception {
        java.util.concurrent.CompletableFuture<JSONObject> first = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(SITE, "p1w_requestAccounts", null); } catch (Exception e) { throw new RuntimeException(e); } });
        for (int k = 0; k < 400 && !WalletLinkHub.view().has("ask"); k++) Thread.sleep(10);
        String firstId = WalletLinkHub.view().getJSONObject("ask").getString("id");
        assertEquals("another site still waits its turn", -32002, code(WalletLinkHub.answer(OTHER, "p1w_requestAccounts", null)));
        java.util.concurrent.CompletableFuture<JSONObject> second = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(SITE, "p1w_requestAccounts", null); } catch (Exception e) { throw new RuntimeException(e); } });
        assertEquals(4001, code(first.get(10, java.util.concurrent.TimeUnit.SECONDS)));
        for (int k = 0; k < 400 && (!WalletLinkHub.view().has("ask") || WalletLinkHub.view().getJSONObject("ask").getString("id").equals(firstId)); k++) Thread.sleep(10);
        WalletLinkHub.answerAsk(WalletLinkHub.view().getJSONObject("ask").getString("id"), true);
        assertEquals(A, second.get(10, java.util.concurrent.TimeUnit.SECONDS).getJSONArray("result").getString(0));
    }

    @Test public void stakeLocksWaitForTheWalletsOwnReviewInTheInternalEdition() throws Exception {
        // 13 Dec: with staking approvals on (internal edition), a well-formed lock waits for the person's answer on the
        // wallet's own review, whatever the trade switch says; anything else is refused before it shows.
        AssetSend.stakingApprovals = true;
        try {
            WalletLinkHub.setConnected(SITE, true); WalletLinkHub.setTrades(SITE, false);
            JSONObject terms = new JSONObject().put("action", "lock_token").put("asset_id", "d39e112bd3b6fb5bc3d26e9a32676a888850d11de25c8390cd8b5a18e7de4eb8").put("units", "12500000").put("unlock_height", 652433);
            JSONObject extra = new JSONObject(terms.toString()).put("recipient", B);
            assertEquals("an extra field is refused", -32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", new JSONArray().put(new JSONObject().put("request", extra)))));
            java.util.concurrent.CompletableFuture<JSONObject> reply = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(SITE, "p1w_nativeRequest", new JSONArray().put(new JSONObject().put("request", terms))); } catch (Exception e) { throw new RuntimeException(e); } });
            String id = waitFor("request");
            JSONObject shown = WalletLinkHub.view().getJSONObject("request").getJSONObject("request");
            assertEquals("lock_token", shown.getString("action"));
            assertFalse("no recipient on a lock", shown.has("recipient"));
            WalletLinkHub.finishRequest(id, null);
            assertEquals("closing the review answers no", 4001, code(reply.get(5, java.util.concurrent.TimeUnit.SECONDS)));
        } finally { AssetSend.stakingApprovals = false; WalletLinkHub.setConnected(SITE, false); }
    }

    @Test public void aReplyIsRetriedAndSurvivesLeavingTheApp() throws Exception {
        // 13 Dec (iOS 91/289, website kit 0094): Reject then straight back to the browser must still deliver the 4001.
        WalletLinkHub.Sender saved = WalletLinkHub.sender; long pause = WalletLinkHub.replyPauseMs;
        try {
            WalletLinkHub.replyPauseMs = 1;
            java.util.List<JSONObject> sent = new java.util.ArrayList<>(); int[] calls = {0};
            WalletLinkHub.sender = body -> { if (++calls[0] < 3) throw new java.io.IOException("offline"); sent.add(body); };
            Thread.currentThread().interrupt(); // the app locked or went to the background while answering
            WalletLinkHub.sendReply("sid1", "sealed-reply");
            assertTrue("the interrupt is kept for the caller", Thread.interrupted());
            assertEquals("tried until it went through", 3, calls[0]);
            assertEquals(1, sent.size());
            assertEquals("sealed-reply", sent.get(0).getString("box"));
            assertEquals("site", sent.get(0).getString("to"));
            calls[0] = 0; sent.clear();
            WalletLinkHub.sender = body -> { calls[0]++; throw new java.io.IOException("offline"); };
            WalletLinkHub.sendReply("sid1", "sealed-reply");
            assertEquals("gives up after 4 tries", 4, calls[0]);
        } finally { WalletLinkHub.sender = saved; WalletLinkHub.replyPauseMs = pause; }
    }

    @Test public void wakeLeavesAWaitingQuestionAlone() throws Exception {
        // 13 Dec (iOS A3b): coming to the front restarts the relay waits, except while a site's question is on screen.
        ready = false; assertFalse("locked: nothing to wake", WalletLinkHub.wakeAllowed()); WalletLinkHub.wake();
        ready = true; assertTrue(WalletLinkHub.wakeAllowed());
        WalletLinkHub.setConnected(SITE, false);
        java.util.concurrent.CompletableFuture<JSONObject> reply = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(SITE, "p1w_requestAccounts", null); } catch (Exception e) { throw new RuntimeException(e); } });
        String id = waitFor("ask");
        assertFalse("the address question is being answered", WalletLinkHub.wakeAllowed());
        WalletLinkHub.wake();
        assertTrue("the question is still there", WalletLinkHub.view().has("ask"));
        WalletLinkHub.answerAsk(id, false);
        reply.get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(WalletLinkHub.wakeAllowed());
    }

    @Test public void stakingLocksAreRefusedWithoutTheTradeSwitch() throws Exception {
        // 13 Dec (ONE staking handoff): the SDK can't review lock_token, so it is refused with 4200 whatever the trade switch says.
        WalletLinkHub.setConnected(SITE, true);
        JSONArray lock = new JSONArray().put(new JSONObject().put("request", new JSONObject().put("action", "lock_token")
            .put("asset_id", "d39e112bd3b6fb5bc3d26e9a32676a888850d11de25c8390cd8b5a18e7de4eb8").put("units", "12500000").put("unlock_height", 652433)));
        for (boolean trades : new boolean[]{false, true}) {
            WalletLinkHub.setTrades(SITE, trades);
            JSONObject answer = WalletLinkHub.answer(SITE, "p1w_nativeRequest", lock);
            assertEquals(4200, code(answer));
            assertTrue(answer.toString(), answer.toString().contains("This wallet does not offer staking yet."));
        }
        WalletLinkHub.setConnected(SITE, false);
        assertEquals("still needs a connection first", 4100, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", lock)));
    }

    @Test public void transfersNeedTheSwitchAndAnExactShape() throws Exception {
        WalletLinkHub.setConnected(SITE, true);
        assertEquals("switch off", 4200, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", transfer(B))));
        WalletLinkHub.setTrades(SITE, true);
        assertEquals("to this wallet itself", -32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", transfer(A))));
        assertEquals("swaps are refused", 4200, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", new JSONArray().put(new JSONObject().put("request", new JSONObject().put("action", "trade"))))));
        for (Object bad : new Object[]{null, "x", new JSONArray(), new JSONArray().put("x"), new JSONArray().put(new JSONObject()), new JSONArray().put(new JSONObject().put("request", "transfer_token")),
                new JSONArray().put(new JSONObject().put("request", new JSONObject().put("action", "transfer_token").put("asset_id", "ab".repeat(32)).put("units", "5").put("recipient", B).put("fee", "1")))})
            assertEquals(String.valueOf(bad), -32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", bad)));
        for (String m : new String[]{"p1w_signMessage", "eth_sendTransaction", "p1w_exportKey", "", "__proto__"})
            assertEquals("no blind signing: " + m, 4200, code(WalletLinkHub.answer(SITE, m, null)));
        assertFalse("the key never appears in an answer", WalletLinkHub.answer(SITE, "p1w_balanceState", null).toString().contains("seed"));
    }

    /** Thousands of malformed links, sealed boxes and requests: never a crash, never an accepted forgery. */
    @Test public void fuzz() throws Exception {
        Random r = new Random(20261211);
        String good = "https://parano1dworld.com/walletlink#p1wc1." + WalletLinkTest.SID + "." + WalletLinkTest.SITE_PUB;
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_.#/:%\u0000‮ é";
        int parsed = 0;
        for (int i = 0; i < 20000; i++) {
            String s;
            int kind = r.nextInt(4);
            if (kind == 0) { StringBuilder b = new StringBuilder(); int n = r.nextInt(400); for (int k = 0; k < n; k++) b.append(alphabet.charAt(r.nextInt(alphabet.length()))); s = b.toString(); }
            else { char[] c = good.toCharArray(); int flips = 1 + r.nextInt(3); for (int k = 0; k < flips; k++) c[r.nextInt(c.length)] = alphabet.charAt(r.nextInt(alphabet.length())); s = new String(c); if (kind == 3) s = s.substring(0, r.nextInt(s.length())); }
            WalletLink.Link link = WalletLink.parse(s);
            if (link != null) { parsed++; assertEquals(22, link.sid.length()); assertEquals(87, link.sitePub.length()); assertNotNull("a parsed key is always a real curve point", WalletLink.publicKey(WalletLink.unb64u(link.sitePub))); }
            WalletLink.originOk(s); WalletLink.neverReason("https://" + s.replace('\u0000', 'x')); WalletLink.sameOriginReturn(s, SITE); WalletLink.host(s);
        }
        assertTrue("only a handful of one-character changes still parse (changed sid letters)", parsed < 4000);

        WalletLink.Link link = WalletLink.parse(good);
        KeyPair me = WalletLinkTest.wallet();
        WalletLink.Keys keys = WalletLink.derive(me, link.sitePub, link.sid, SITE);
        JSONObject session = WalletLink.session(link, SITE, keys, 1000, null);
        String real = WalletLink.seal(keys.s2w, link.sid, "s2w", 1, bytes(new JSONObject().put("id", "1").put("method", "p1w_accounts")));
        int opened = 0;
        for (int i = 0; i < 5000; i++) {
            char[] c = real.toCharArray(); c[r.nextInt(c.length)] ^= (char) (1 + r.nextInt(30));
            try { if (WalletLink.openFor(new JSONObject(session.toString()), new String(c)) != null) opened++; } catch (Exception refused) { }
        }
        assertEquals("a changed sealed message is never accepted", 0, opened);
        // The two spellings the fuzz run found on 11 Dec: a "+1" counter, and a last character with spare bits changed.
        try { assertNull(WalletLink.openFor(new JSONObject(session.toString()), "+" + real)); } catch (Exception refused) { }
        assertNull("one spelling only", WalletLink.unb64u("AAECAwQFBgcICQoLDA0ODx"));
        assertNotNull(WalletLink.unb64u("AAECAwQFBgcICQoLDA0ODw"));
        assertNull("a link whose id is spelled another way is refused", WalletLink.parse("p1wc1.AAECAwQFBgcICQoLDA0ODx." + WalletLinkTest.SITE_PUB));
        assertNotNull(WalletLink.openFor(session, real));
        try { assertNull("a replay is refused", WalletLink.openFor(session, real)); } catch (Exception refused) { }
        // A message sealed for the other direction, or for another origin, is refused.
        try { assertNull(WalletLink.openFor(new JSONObject(WalletLink.session(link, SITE, keys, 1000, null).toString()), WalletLink.seal(keys.w2s, link.sid, "w2s", 1, bytes(new JSONObject().put("id", "1"))))); } catch (Exception refused) { }
        WalletLink.Keys wrong = WalletLink.derive(me, link.sitePub, link.sid, "https://parano1dworld.com.evil.example");
        assertNotEquals("another origin gives another code and other keys", keys.code, wrong.code);
        try { assertNull(WalletLink.openFor(new JSONObject(WalletLink.session(link, SITE, keys, 1000, null).toString()), WalletLink.seal(wrong.s2w, link.sid, "s2w", 1, bytes(new JSONObject().put("id", "1"))))); } catch (Exception refused) { }

        for (int i = 0; i < 5000; i++) {
            JSONObject q = new JSONObject();
            String[] names = {"action", "asset_id", "collection_id", "units", "serial", "recipient", "fee", "memo", "to"};
            Object[] values = {"transfer_token", "transfer_nft", "trade", "ab".repeat(32), "AB".repeat(32), B, A, "o1x", 0, -1, 1, 1.5, 1e30, Double.NaN, true, JSONObject.NULL, "", "5", "05", "18446744073709551616", "99999999999999999999999", new JSONArray(), new JSONObject()};
            int fields = r.nextInt(6);
            for (int k = 0; k < fields; k++) { Object v = values[r.nextInt(values.length)]; if (v instanceof Double && (((Double) v).isNaN() || ((Double) v).isInfinite())) v = "NaN"; q.put(names[r.nextInt(names.length)], v); }
            JSONObject clean = SiteRequests.clean(q);
            if (clean == null) continue;
            assertTrue(clean.getString("action").startsWith("transfer_"));
            assertEquals("exactly the action and its three fields", 4, clean.length());
            assertTrue(WalletKeys.validAddress(clean.getString("recipient")));
            if (clean.has("units")) assertTrue(clean.getString("units").matches("[1-9][0-9]{0,19}"));
            if (clean.has("serial")) assertTrue(clean.getString("serial").matches("[0-9]{1,12}"));
        }
    }

    // ---- 11 Dec, handoff-all-1211-wallet-link-origin-claimed (rules 1, 3, 5, 7) ----
    private static String waitFor(String key) throws Exception {
        for (int i = 0; i < 400; i++) { JSONObject v = WalletLinkHub.view().optJSONObject(key); if (v != null) return v.getString("id"); Thread.sleep(10); }
        throw new AssertionError("no " + key + " appeared");
    }
    private JSONObject askAndAnswer(String site, boolean approve) throws Exception {
        java.util.concurrent.CompletableFuture<JSONObject> reply = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(site, "p1w_requestAccounts", null); } catch (Exception e) { throw new RuntimeException(e); } });
        WalletLinkHub.answerAsk(waitFor("ask"), approve);
        JSONObject out = reply.get(10, java.util.concurrent.TimeUnit.SECONDS);
        for (int i = 0; i < 400 && WalletLinkHub.view().has("ask"); i++) Thread.sleep(10);
        return out;
    }
    private void links(String... sidOrigin) throws Exception {
        JSONArray a = new JSONArray();
        for (int i = 0; i < sidOrigin.length; i += 2) a.put(new JSONObject().put("sid", sidOrigin[i]).put("origin", sidOrigin[i + 1]).put("code", "123 456"));
        data.put("wallet_links", a);
    }
    private java.util.List<String> sids() throws Exception {
        java.util.List<String> out = new java.util.ArrayList<>(); JSONArray a = data.optJSONArray("wallet_links");
        for (int i = 0; a != null && i < a.length(); i++) out.add(a.getJSONObject(i).getString("sid"));
        return out;
    }

    @Test public void noSiteIsEverShownAsChecked() throws Exception {
        links("s1", SITE);
        JSONObject v = WalletLinkHub.view();
        assertFalse("our own name is claimed too", v.getJSONArray("links").getJSONObject(0).has("verified"));
        assertFalse(v.toString().contains("verified"));
    }

    @Test public void threeRejectionsInTwoMinutesEndTheLink() throws Exception {
        links("s1", SITE, "s2", OTHER);
        assertEquals(4001, code(askAndAnswer(SITE, false)));
        assertEquals(4001, code(askAndAnswer(SITE, false)));
        assertEquals("two rejections keep the link", java.util.Arrays.asList("s1", "s2"), sids());
        assertEquals(4001, code(askAndAnswer(SITE, false)));
        assertEquals("the third ends only that site's link", java.util.Arrays.asList("s2"), sids());
        assertTrue(WalletLinkHub.view().optString("notice").contains("turned down three times in two minutes"));
        assertEquals("another site is unaffected", A, askAndAnswer(OTHER, true).getJSONArray("result").getString(0));
    }

    @Test public void rejectionsAreCountedInATwoMinuteWindow() {
        WalletLinkHub.Refusals r = new WalletLinkHub.Refusals();
        long t = 1_000_000;
        assertFalse(r.refused(SITE, t)); assertFalse(r.refused(SITE, t + 1000));
        assertFalse(r.refused(OTHER, t + 1500));
        assertTrue(r.refused(SITE, t + 2000));
        assertFalse("the count starts again", r.refused(SITE, t + 3000));
        WalletLinkHub.Refusals slow = new WalletLinkHub.Refusals();
        for (int i = 0; i < 20; i++) assertFalse("rejections a minute apart never add up to three in two minutes", slow.refused(SITE, t + i * (WalletLinkHub.Refusals.WINDOW_MS / 2 + 1)));
        WalletLinkHub.Refusals back = new WalletLinkHub.Refusals();
        back.refused(SITE, t); back.refused(SITE, t + 10);
        assertFalse("a clock that jumps backwards starts a new count", back.refused(SITE, t - 99_999_999L));
    }

    private static JSONArray noid(Object to, Object amount) throws Exception {
        return new JSONArray().put(new JSONObject().put("request", new JSONObject().put("action", "transfer_noid").put("recipient", to).put("amount_micronoid", amount)));
    }

    /** 17 Dec (handoff-all-1217-walletlink-native-apps-and-noid-send §2): plain NOID payment requests. */
    @Test public void noidPaymentsNeedTheirOwnSwitchAnExactShapeAndAMatchingSignedPayment() throws Exception {
        WalletLinkHub.setConnected(SITE, true);
        WalletLinkHub.setTrades(SITE, true);
        // 19 Dec (owner: "Ask in the moment"): off by default, whatever the trade switch says; with no saved backup the
        // wallet answers 4100 before it asks (askingFirstWhenPaymentsAreOff covers the question itself).
        assertFalse(WalletLinkHub.paymentsAllowed(SITE));
        assertEquals(4100, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid(B, "12500000"))));
        WalletLinkHub.setPayments(SITE, true);
        assertTrue(WalletLinkHub.paymentsAllowed(SITE)); assertFalse(WalletLinkHub.paymentsAllowed(OTHER));
        assertEquals("a number, not a digits string", -32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid(B, 12500000))));
        assertEquals("zero", -32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid(B, "0"))));
        assertEquals("a fraction", -32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid(B, "12.5"))));
        assertEquals("not an address", -32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid("o1nope", "5"))));
        JSONArray extra = noid(B, "5"); extra.getJSONObject(0).getJSONObject("request").put("fee_micronoid", "1");
        assertEquals("an extra field (the wallet picks the fee)", -32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", extra)));
        assertEquals("to this wallet itself", -32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid(A, "5"))));

        java.util.concurrent.CompletableFuture<JSONObject> reply = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid(B, "12500000")); } catch (Exception e) { throw new RuntimeException(e); } });
        String id = waitFor("request");
        // 22 Dec (as iOS 132): the same site asking again replaces the request nothing has approved yet; that one gets 4001.
        java.util.concurrent.CompletableFuture<JSONObject> askedAgain = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid(B, "12500000")); } catch (Exception e) { throw new RuntimeException(e); } });
        JSONObject replaced = reply.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(4001, code(replaced));
        assertEquals("A newer request from this site replaced this one.", replaced.getJSONObject("error").getString("message"));
        for (int k = 0; k < 400 && WalletLinkHub.view().getJSONObject("request").getString("id").equals(id); k++) Thread.sleep(10);
        reply = askedAgain; id = WalletLinkHub.view().getJSONObject("request").getString("id");
        assertEquals("transfer_noid", WalletLinkHub.view().getJSONObject("request").getJSONObject("request").getString("action"));
        assertTrue("the payment the site asked for", WalletLinkHub.noidRequestFor(B, new java.math.BigInteger("12500000")));
        assertFalse("another amount is not it", WalletLinkHub.noidRequestFor(B, new java.math.BigInteger("12500001")));
        assertFalse("another recipient is not it", WalletLinkHub.noidRequestFor(A, new java.math.BigInteger("12500000")));
        // The site only gets a payment this phone signed to that recipient for exactly that amount.
        data.put("prepared_payments", new JSONArray().put(new JSONObject().put("txid", "ab".repeat(32)).put("to", B).put("amount", "12.500001"))
            .put(new JSONObject().put("txid", "cd".repeat(32)).put("to", B).put("amount", "12.500000")));
        WalletLinkHub.finishRequest(id, "ab".repeat(32));
        assertEquals("a different amount is a no", 4001, code(reply.get(10, java.util.concurrent.TimeUnit.SECONDS)));
        for (int k = 0; k < 400 && WalletLinkHub.view().has("request"); k++) Thread.sleep(10);
        java.util.concurrent.CompletableFuture<JSONObject> again = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid(B, "12500000")); } catch (Exception e) { throw new RuntimeException(e); } });
        WalletLinkHub.finishRequest(waitFor("request"), "cd".repeat(32));
        assertEquals("cd".repeat(32), again.get(10, java.util.concurrent.TimeUnit.SECONDS).getJSONObject("result").getString("txid"));
        // Turning the switch off answers a waiting payment request no.
        java.util.concurrent.CompletableFuture<JSONObject> third = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(SITE, "p1w_nativeRequest", noid(B, "7")); } catch (Exception e) { throw new RuntimeException(e); } });
        waitFor("request");
        WalletLinkHub.setPayments(SITE, false);
        assertEquals(4001, code(third.get(10, java.util.concurrent.TimeUnit.SECONDS)));
        assertEquals("micro from a review amount", "12500000", WalletLinkHub.micro("12.500000").toString());
        assertNull(WalletLinkHub.micro("12.5000001")); assertNull(WalletLinkHub.micro("-1"));
    }

    private java.util.concurrent.CompletableFuture<JSONObject> ask(String origin, JSONArray params) {
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(origin, "p1w_nativeRequest", params); } catch (Exception e) { throw new RuntimeException(e); } });
    }
    private void gone() throws Exception { for (int k = 0; k < 400 && WalletLinkHub.view().has("request"); k++) Thread.sleep(10); }

    /** 19 Dec (handoff-all-1219-names-common-walletpay-history §2, as iOS 119): with payment requests off, ask first. */
    @Test public void askingFirstWhenPaymentsAreOff() throws Exception {
        WalletLinkHub.setConnected(SITE, true);
        data.put("backup_saved_ms", 1L);
        // Not now: 4200 with the same wording as before, and the switch stays off.
        java.util.concurrent.CompletableFuture<JSONObject> first = ask(SITE, noid(B, "12500000"));
        String id = waitFor("request");
        JSONObject shown = WalletLinkHub.view().getJSONObject("request");
        assertTrue(shown.getBoolean("ask_payments"));
        assertEquals("12500000", shown.getJSONObject("request").getString("amount_micronoid"));
        assertEquals(B, shown.getJSONObject("request").getString("recipient"));
        WalletLinkHub.finishRequest(id, "ab".repeat(32)); // a payment can't be approved past the question
        JSONObject no = first.get(10, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(4200, code(no));
        assertEquals(WalletLinkHub.PAYMENTS_OFF, no.getJSONObject("error").getString("message"));
        assertFalse(WalletLinkHub.paymentsAllowed(SITE));
        gone();
        java.util.concurrent.CompletableFuture<JSONObject> second = ask(SITE, noid(B, "12500000"));
        WalletLinkHub.answerPaymentsAsk(waitFor("request"), false);
        assertEquals(4200, code(second.get(10, java.util.concurrent.TimeUnit.SECONDS)));
        assertFalse(WalletLinkHub.paymentsAllowed(SITE));
        gone();
        // Allow and review: the switch turns on for this site only and the same request waits for the Send review.
        java.util.concurrent.CompletableFuture<JSONObject> third = ask(SITE, noid(B, "12500000"));
        String asked = waitFor("request");
        WalletLinkHub.answerPaymentsAsk("someone-else", true);
        assertFalse("another request id changes nothing", WalletLinkHub.paymentsAllowed(SITE));
        WalletLinkHub.answerPaymentsAsk(asked, true);
        assertTrue(WalletLinkHub.paymentsAllowed(SITE)); assertFalse(WalletLinkHub.paymentsAllowed(OTHER));
        assertFalse(WalletLinkHub.view().getJSONObject("request").has("ask_payments"));
        assertTrue(WalletLinkHub.noidRequestFor(B, new java.math.BigInteger("12500000")));
        data.put("prepared_payments", new JSONArray().put(new JSONObject().put("txid", "cd".repeat(32)).put("to", B).put("amount", "12.500000")));
        WalletLinkHub.finishRequest(asked, "cd".repeat(32));
        assertEquals("cd".repeat(32), third.get(10, java.util.concurrent.TimeUnit.SECONDS).getJSONObject("result").getString("txid"));
        // Kept on this phone for history: "Paid parano1dworld.com".
        JSONArray paid = WalletLinkHub.view().getJSONArray("paid");
        assertEquals(1, paid.length());
        assertEquals("cd".repeat(32), paid.getJSONObject(0).getString("txid"));
        assertEquals(SITE, paid.getJSONObject(0).getString("origin"));
        // The switch can still be turned off; then the next request asks again.
        WalletLinkHub.setPayments(SITE, false);
        gone();
        java.util.concurrent.CompletableFuture<JSONObject> fourth = ask(SITE, noid(B, "1"));
        String fourthId = waitFor("request");
        assertTrue(WalletLinkHub.view().getJSONObject("request").getBoolean("ask_payments"));
        WalletLinkHub.answerPaymentsAsk(fourthId, false);
        assertEquals(4200, code(fourth.get(10, java.util.concurrent.TimeUnit.SECONDS)));
    }

    /** 20 Dec (handoff-all-1220-parano1d-names-live §5, as iOS 122): a site may ask to burn only a names NFT. */
    @Test public void sitesMayBurnOnlyNameNfts() throws Exception {
        WalletLinkHub.setConnected(SITE, true);
        JSONArray other = new JSONArray().put(new JSONObject().put("request", new JSONObject().put("action", "burn_nft").put("collection_id", "ab".repeat(32)).put("serial", 3)));
        assertEquals(-32602, code(WalletLinkHub.answer(SITE, "p1w_nativeRequest", other)));
        JSONArray name = new JSONArray().put(new JSONObject().put("request", new JSONObject().put("action", "burn_nft").put("collection_id", NoidNames.OFFICIAL_COLLECTION).put("serial", 3)));
        java.util.concurrent.CompletableFuture<JSONObject> reply = ask(SITE, name);
        String id = waitFor("request");
        assertEquals("burn_nft", WalletLinkHub.view().getJSONObject("request").getJSONObject("request").getString("action"));
        WalletLinkHub.finishRequest(id, "ef".repeat(32), "@Rocky");
        assertEquals("ef".repeat(32), reply.get(10, java.util.concurrent.TimeUnit.SECONDS).getJSONObject("result").getString("txid"));
        JSONObject burn = WalletLinkHub.view().getJSONArray("burns").getJSONObject(0);
        assertEquals("rocky", burn.getString("name"));
        assertEquals("3", burn.getString("serial"));
        assertEquals(0, WalletLinkHub.view().getJSONArray("paid").length());
        // Not connected: asked to connect first, like every native request.
        assertEquals(4100, code(WalletLinkHub.answer(OTHER, "p1w_nativeRequest", name)));
    }

    @Test public void transferRejectionsEndTheLinkToo() throws Exception {
        links("s1", SITE);
        WalletLinkHub.setConnected(SITE, true); WalletLinkHub.setTrades(SITE, true);
        for (int i = 0; i < 3; i++) {
            java.util.concurrent.CompletableFuture<JSONObject> reply = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(SITE, "p1w_nativeRequest", transfer(B)); } catch (Exception e) { throw new RuntimeException(e); } });
            String id = waitFor("request");
            assertTrue("the approval knows a site asked for this recipient", WalletLinkHub.requestFor(B));
            assertFalse(WalletLinkHub.requestFor(A));
            if (i == 0) {
                WalletLinkHub.setConnected(OTHER, true); WalletLinkHub.setTrades(OTHER, true);
                assertTrue(WalletLinkHub.answer(OTHER, "p1w_nativeRequest", transfer(B)).getJSONObject("error").getString("message").contains("Another site's request"));
            }
            WalletLinkHub.finishRequest(id, i == 1 ? "not-a-txid" : null);
            assertEquals(4001, code(reply.get(10, java.util.concurrent.TimeUnit.SECONDS)));
            for (int k = 0; k < 400 && WalletLinkHub.view().has("request"); k++) Thread.sleep(10);
        }
        assertTrue(sids().isEmpty());
        assertFalse("the ended link's site loses address access", WalletLinkHub.isConnected(SITE));
        assertFalse(WalletLinkHub.tradesAllowed(SITE));
        java.util.concurrent.CompletableFuture<JSONObject> ok = java.util.concurrent.CompletableFuture.supplyAsync(() -> { try { return WalletLinkHub.answer(OTHER, "p1w_nativeRequest", transfer(B)); } catch (Exception e) { throw new RuntimeException(e); } });
        WalletLinkHub.finishRequest(waitFor("request"), "cd".repeat(32));
        assertEquals("cd".repeat(32), ok.get(10, java.util.concurrent.TimeUnit.SECONDS).getJSONObject("result").getString("txid"));
    }

    @Test public void oneLinkPerSiteName() throws Exception {
        links("s1", SITE, "s2", SITE, "s3", OTHER);
        WalletLinkHub.setConnected(SITE, true); WalletLinkHub.setTrades(SITE, true);
        WalletLinkHub.setConnected(OTHER, true);
        WalletLinkHub.endLinksFor(SITE);
        assertEquals(java.util.Arrays.asList("s3"), sids());
        assertFalse("a new link starts with no address access", WalletLinkHub.isConnected(SITE));
        assertFalse("and transfers off", WalletLinkHub.tradesAllowed(SITE));
        assertTrue("other sites keep theirs", WalletLinkHub.isConnected(OTHER));
    }

    @Test public void relayTextIsNeverShown() {
        WalletLinkHub.RelayFailure f = WalletLinkHub.relayFailure(500);
        assertEquals("Wallet Link is not answering.", f.getMessage());
        assertEquals(500, f.status);
    }

    // ---- 14 Dec (owner, as iOS 98/295): Disconnect sites when locked; paused / resumed / bye ----
    private JSONObject realLink() throws Exception {
        WalletLink.Link link = WalletLink.parse("p1wc1.AAECAwQFBgcICQoLDA0ODw." + WalletLinkTest.SITE_PUB);
        WalletLink.Keys keys = WalletLink.derive(WalletLinkTest.wallet(), link.sitePub, link.sid, SITE);
        return WalletLink.session(link, SITE, keys, System.currentTimeMillis(), null);
    }
    private java.util.List<JSONObject> capture(Runnable action, int expected) throws Exception {
        WalletLinkHub.Sender saved = WalletLinkHub.sender;
        java.util.List<JSONObject> sent = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        try {
            WalletLinkHub.sender = sent::add;
            action.run();
            for (int i = 0; i < 300 && sent.size() < expected; i++) Thread.sleep(10);
            Thread.sleep(50);
            return new java.util.ArrayList<>(sent);
        } finally { WalletLinkHub.sender = saved; }
    }

    @Test public void theLockSettingHasFiveChoicesAndFifteenMinutesByDefault() throws Exception {
        assertEquals(900, WalletLinkHub.lockSeconds());
        assertEquals(900, WalletLinkHub.view().getLong("lock_seconds"));
        for (long c : new long[]{0, 120, 900, 3600, -1}) { WalletLinkHub.setLockSeconds(c); assertEquals(c, WalletLinkHub.lockSeconds()); }
        try { WalletLinkHub.setLockSeconds(60); fail("only the listed times"); } catch (Exception expected) { }
        data.put("link_lock_seconds", 77);
        assertEquals("an unknown saved value falls back to the default", 900, WalletLinkHub.lockSeconds());
    }

    @Test public void pausedSaysWhenTheLinkEnds() throws Exception {
        JSONObject p = WalletLinkHub.pausedMessage(900);
        assertEquals("paused", p.getString("type")); assertEquals(900, p.getLong("ends_after")); assertEquals(2, p.length());
        assertFalse("Never has no end time", WalletLinkHub.pausedMessage(-1).has("ends_after"));
        long t = 1_000_000;
        assertFalse(WalletLinkHub.endsAfterLock(t, t + 900_000, 900));
        assertTrue(WalletLinkHub.endsAfterLock(t, t + 900_001, 900));
        assertTrue("right away", WalletLinkHub.endsAfterLock(t, t, 0));
        assertFalse("never", WalletLinkHub.endsAfterLock(t, t + 86_400_000L * 30, -1));
        assertTrue("a clock that went back counts as too long", WalletLinkHub.endsAfterLock(t, t - 1, 3600));
    }

    @Test public void lockingTellsTheSiteOnceAndUnlockingInTimeResumes() throws Exception {
        data.put("wallet_links", new JSONArray().put(realLink()));
        java.util.List<JSONObject> paused = capture(WalletLinkHub::pauseAll, 1);
        assertEquals("one paused message", 1, paused.size());
        assertEquals("site", paused.get(0).getString("to"));
        assertTrue(data.optLong("link_locked_ms") > 0);
        assertEquals("locking again sends nothing more", 0, capture(WalletLinkHub::pauseAll, 1).size());
        java.util.concurrent.atomic.AtomicReference<java.util.List<String>> kept = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.List<JSONObject> resumed = capture(() -> kept.set(WalletLinkHub.afterUnlock(System.currentTimeMillis())), 1);
        assertEquals("one resumed message", 1, resumed.size());
        assertEquals(1, kept.get().size()); assertEquals(1, data.getJSONArray("wallet_links").length());
        assertFalse(data.has("link_locked_ms"));
        assertEquals("unlock bookkeeping runs once per lock", 0, capture(() -> WalletLinkHub.afterUnlock(System.currentTimeMillis()), 1).size());
    }

    @Test public void aLockLongerThanTheSettingEndsTheLinkAfterUnlock() throws Exception {
        WalletLinkHub.setLockSeconds(120);
        data.put("wallet_links", new JSONArray().put(realLink()));
        capture(WalletLinkHub::pauseAll, 1);
        data.put("link_locked_ms", System.currentTimeMillis() - 121_000);
        java.util.concurrent.atomic.AtomicReference<java.util.List<String>> kept = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.List<JSONObject> sent = capture(() -> kept.set(WalletLinkHub.afterUnlock(System.currentTimeMillis())), 1);
        assertTrue("nothing to listen on", kept.get().isEmpty());
        assertEquals("the link is forgotten", 0, data.getJSONArray("wallet_links").length());
        assertEquals("the site is told bye", 1, sent.size());
    }

    @Test public void rightAwayEndsEveryLinkAtLock() throws Exception {
        WalletLinkHub.setLockSeconds(0);
        data.put("wallet_links", new JSONArray().put(realLink()));
        java.util.List<JSONObject> sent = capture(WalletLinkHub::pauseAll, 1);
        assertEquals(0, data.getJSONArray("wallet_links").length());
        assertEquals("bye, sent at once", 1, sent.size());
        assertFalse(data.has("link_locked_ms"));
    }

    @Test public void neverKeepsTheLinkThroughALongLock() throws Exception {
        WalletLinkHub.setLockSeconds(-1);
        data.put("wallet_links", new JSONArray().put(realLink()));
        capture(WalletLinkHub::pauseAll, 1);
        data.put("link_locked_ms", System.currentTimeMillis() - 10 * 3_600_000L);
        assertEquals(1, WalletLinkHub.afterUnlock(System.currentTimeMillis()).size());
    }
}
