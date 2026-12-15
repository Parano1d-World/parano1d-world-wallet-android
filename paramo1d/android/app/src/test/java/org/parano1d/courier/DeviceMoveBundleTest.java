package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/** The move bundle: what goes, what is checked again, and that nothing on the receiving phone is ever replaced. */
public class DeviceMoveBundleTest {
    // ---- a valid NOID address for any 32 bytes (bech32m, as WalletKeys.validAddress checks)
    static String address(int seed) {
        byte[] b = new byte[32]; new java.util.Random(seed).nextBytes(b);
        int[] data = new int[52]; int acc = 0, bits = 0, n = 0;
        for (byte x : b) { acc = (acc << 8) | (x & 255); bits += 8; while (bits >= 5) { bits -= 5; data[n++] = (acc >> bits) & 31; } }
        if (bits > 0) data[n++] = (acc << (5 - bits)) & 31;
        int[] values = new int[3 + 52 + 6]; values[0] = 3; values[1] = 0; values[2] = 15;
        System.arraycopy(data, 0, values, 3, 52);
        long chk = 1; int[] gen = {0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3};
        for (int v : values) { long top = chk >> 25; chk = ((chk & 0x1ffffff) << 5) ^ v; for (int i = 0; i < 5; i++) if (((top >> i) & 1) != 0) chk ^= gen[i]; }
        chk ^= 0x2bc830a3L;
        String alphabet = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"; StringBuilder s = new StringBuilder("o1");
        for (int v : data) s.append(alphabet.charAt(v));
        for (int i = 0; i < 6; i++) s.append(alphabet.charAt((int) ((chk >> (5 * (5 - i))) & 31)));
        return s.toString();
    }
    static String seed(int k) { return String.format("%064x", k); }
    static String id(int k) { return String.format("%063x", k) + "f"; }

    /** A wallet core double: addresses from a table, contact cards and envelopes "signed" with a marker. */
    static final class FakeCore implements DeviceMoveBundle.Core {
        final Map<String, String> addresses = new HashMap<>();
        public String address(String seedHex, int index) { return DeviceMoveBundleTest.address(Integer.parseInt(seedHex.substring(56), 16) * 1000 + index); }
        public JSONObject contact(String invitation) throws Exception {
            JSONObject card = new JSONObject(new String(Base64.getUrlDecoder().decode(invitation.substring("paramo1d://contact/".length())), StandardCharsets.UTF_8));
            if (!"ok".equals(card.optString("sig"))) throw new Exception("bad signature");
            return card.getJSONObject("contact");
        }
        public JSONObject open(JSONObject envelope, String seedHex, long nowMs) throws Exception {
            if (!"ok".equals(envelope.optString("signature"))) throw new Exception("bad signature");
            if (nowMs != envelope.getJSONObject("data").getLong("created_ms")) throw new Exception("clock");
            String me = identity(seedHex), to = envelope.getJSONObject("data").getJSONObject("destination").getJSONObject("contact").getString("id");
            String from = envelope.getJSONObject("data").getJSONObject("sender").getString("id");
            if (!me.equals(to) && !me.equals(from)) throw new Exception("Message belongs to another contact");
            return new JSONObject().put("id", envelope.getString("id")).put("sender", envelope.getJSONObject("data").getJSONObject("sender")).put("message", new JSONObject().put("type", "text").put("text", envelope.getString("text_for_test")));
        }
        public JSONObject profile(String seedHex, String name) throws Exception {
            JSONObject contact = new JSONObject().put("id", identity(seedHex)).put("box_key", "b".repeat(64)).put("name", name).put("address", address(seedHex, 0));
            return new JSONObject().put("contact", contact).put("invite", card(contact));
        }
        static String identity(String seedHex) { return "1d" + seedHex.substring(2); }
    }
    static String card(JSONObject contact) throws Exception {
        return "paramo1d://contact/" + Base64.getUrlEncoder().withoutPadding().encodeToString(new JSONObject().put("contact", contact).put("sig", "ok").toString().getBytes(StandardCharsets.UTF_8));
    }
    static JSONObject envelope(String id, String from, String to, long created, String text) throws Exception {
        return new JSONObject().put("id", id).put("signature", "ok").put("text_for_test", text)
            .put("data", new JSONObject().put("created_ms", created).put("sender", new JSONObject().put("id", from).put("name", "x").put("box_key", "c".repeat(64)).put("address", address(9)))
                .put("destination", new JSONObject().put("type", "direct").put("contact", new JSONObject().put("id", to))));
    }

    final FakeCore core = new FakeCore();
    static final String PEER = id(77);

    /** An Android phone with two wallets, a contact with its card, one without, and chats old and new. */
    JSONObject oldPhone() throws Exception {
        String s1 = seed(1), s2 = seed(2), me = FakeCore.identity(s1);
        JSONObject data = new JSONObject().put("seed_hex", s1).put("backup_verified_ms", 5L)
            .put("profile", core.profile(s1, "Alex's phone").getJSONObject("contact")).put("invite", core.profile(s1, "Alex's phone").getString("invite"))
            .put("wallets", new JSONArray()
                .put(new JSONObject().put("root", core.address(s1, 0)).put("origin", true).put("name", "Main wallet").put("selected", 1)
                    .put("accounts", new JSONArray().put(new JSONObject().put("index", 0).put("name", "Account 1").put("address", core.address(s1, 0))).put(new JSONObject().put("index", 1).put("name", "Savings").put("address", core.address(s1, 1)))))
                .put(new JSONObject().put("root", core.address(s2, 0)).put("seed_hex", s2).put("name", "Second").put("hidden", true).put("selected", 0)
                    .put("accounts", new JSONArray().put(new JSONObject().put("index", 0).put("name", "Account 1").put("address", core.address(s2, 0))))))
            .put("selected_root", core.address(s1, 0))
            .put("contacts", new JSONArray()
                .put(new JSONObject().put("id", PEER).put("box_key", "d".repeat(64)).put("name", "Dana").put("address", address(5)).put("invitation", card(new JSONObject().put("id", PEER).put("box_key", "d".repeat(64)).put("name", "Dana").put("address", address(5)))))
                .put(new JSONObject().put("id", id(88)).put("box_key", "e".repeat(64)).put("name", "Old friend").put("address", address(6))))
            .put("messages", new JSONArray()
                .put(new JSONObject().put("id", "m1").put("chat", "d:" + PEER).put("sender", new JSONObject().put("id", PEER)).put("message", new JSONObject().put("type", "text").put("text", "hi")).put("created_ms", 1000L).put("status", "received")
                    .put("envelope", envelope("m1", PEER, me, 1000L, "hi")))
                .put(new JSONObject().put("id", "m2").put("chat", "d:" + PEER).put("sender", new JSONObject().put("id", me)).put("message", new JSONObject().put("type", "text").put("text", "hello")).put("created_ms", 2000L).put("status", "sent")
                    .put("envelope", envelope("m2", me, PEER, 2000L, "hello")))
                .put(new JSONObject().put("id", "old1").put("chat", "d:" + id(88)).put("sender", new JSONObject().put("id", id(88))).put("message", new JSONObject().put("type", "text").put("text", "from before")).put("created_ms", 500L).put("status", "received"))
                .put(new JSONObject().put("id", "q1").put("chat", "d:" + PEER).put("sender", new JSONObject().put("id", me)).put("message", new JSONObject().put("type", "text").put("text", "unsent")).put("created_ms", 3000L).put("status", "queued").put("envelope", envelope("q1", me, PEER, 3000L, "unsent")))
                .put(new JSONObject().put("id", "c1").put("chat", "g:parano1d").put("sender", new JSONObject().put("id", PEER)).put("message", new JSONObject().put("type", "text").put("text", "community")).put("created_ms", 4000L).put("status", "received")))
            .put("accepted_senders", new JSONArray().put(PEER))
            .put("read_messages", new JSONObject().put("d:" + PEER, "m1"))
            .put("address_book", new JSONObject().put(core.address(s1, 0), new JSONObject().put("entries", new JSONArray().put(new JSONObject().put("address", address(7)).put("name", "Shop").put("icon", "globe").put("category", "Stores").put("favorite", true).put("contact_id", ""))).put("categories", new JSONArray().put(new JSONObject().put("name", "Stores").put("icon", "globe")))))
            // never moved:
            .put("wallet_links", new JSONArray().put(new JSONObject().put("sid", "s"))).put("link_connected", new JSONArray().put("x")).put("cold", new JSONObject().put("role", "watcher"))
            .put("prepared_payments", new JSONArray()).put("chain", new JSONObject().put("height", 9));
        return data;
    }
    JSONObject ui() throws Exception {
        String me = FakeCore.identity(seed(1));
        return new JSONObject().put("profile.avatar.mode." + me, "symbol").put("profile.avatar.symbol." + me, "star").put("contacts.favorites.v1", new JSONArray().put(PEER).toString()).put("send.layout.v2", "grid").put("pin_hint", "never");
    }
    JSONObject bundle(boolean nativeSection) throws Exception {
        DeviceMoveBundle.Stores s = new DeviceMoveBundle.Stores(oldPhone(), new JSONObject(), new JSONObject(), ui(), "dark", true);
        return DeviceMoveBundle.parse(DeviceMoveBundle.build(s, true, true, nativeSection, "internal", "1.0.0 (3)", 10_000L));
    }
    static DeviceMoveBundle.Stores fresh() { return new DeviceMoveBundle.Stores(new JSONObject(), new JSONObject(), new JSONObject(), new JSONObject(), "system", false); }

    @Test public void theBundleCarriesTheSharedSectionsAndNothingElse() throws Exception {
        JSONObject b = bundle(false);
        String text = b.toString();
        assertEquals(1, b.getInt("v")); assertEquals("p1w-bundle", b.getString("kind")); assertEquals("android", b.getJSONObject("source").getString("platform"));
        assertEquals(2, b.getJSONArray("wallets").length());
        JSONObject w0 = b.getJSONArray("wallets").getJSONObject(0);
        assertEquals(seed(1), w0.getString("master_hex")); assertEquals(core.address(seed(1), 0), w0.getString("address")); assertTrue(w0.getBoolean("verified"));
        assertEquals(1, w0.getInt("selected_account")); assertEquals(2, w0.getJSONArray("accounts").length());
        assertTrue(b.getJSONArray("wallets").getJSONObject(1).getBoolean("hidden"));
        assertTrue(b.getBoolean("key_passphrase"));
        assertEquals("only the contact with its signed card", 1, b.getJSONArray("contacts").length());
        JSONArray packets = b.getJSONArray("chats").getJSONObject(0).getJSONArray("packets");
        assertEquals("signed private messages only: not the old one, the queued one or community", 2, packets.length());
        assertTrue(packets.getJSONObject(0).getBoolean("received")); assertFalse(packets.getJSONObject(1).getBoolean("received"));
        assertEquals(PEER, packets.getJSONObject(0).getString("contact"));
        assertEquals("symbol", b.getJSONObject("profile").getJSONObject(core.address(seed(1), 0)).getJSONObject("avatar").getString("mode"));
        assertEquals("dark", b.getJSONObject("settings").getString("appearance"));
        assertEquals(1, b.getJSONArray("address_book").length());
        assertFalse("no Android section for another platform", b.has("native"));
        for (String never : new String[]{"wallet_links", "link_connected", "\"cold\"", "prepared_payments", "pin_hint", "\"chain\""}) assertFalse(never, text.contains(never));
        JSONObject n = bundle(true).getJSONObject("native");
        assertEquals("android", n.getString("platform"));
        assertEquals(1, n.getJSONArray("contacts").length()); assertEquals(1, n.getJSONArray("messages").length());
        assertEquals("grid", n.getJSONObject("ui").getString("send.layout.v2")); assertFalse(n.getJSONObject("ui").has("pin_hint"));
    }

    @Test public void aFreshPhoneGetsEverythingChecked() throws Exception {
        DeviceMoveBundle.Stores s = fresh();
        JSONObject summary = DeviceMoveBundle.apply(bundle(true), s, core, 20_000L);
        JSONObject d = s.data;
        assertEquals(seed(1), d.getString("seed_hex"));
        assertEquals("Alex's phone", d.getJSONObject("profile").getString("name"));
        assertEquals(2, d.getJSONArray("wallets").length());
        assertTrue(d.getJSONArray("wallets").getJSONObject(0).getBoolean("origin"));
        assertEquals(seed(2), d.getJSONArray("wallets").getJSONObject(1).getString("seed_hex"));
        assertTrue(d.getJSONArray("wallets").getJSONObject(1).optBoolean("hidden"));
        assertEquals(1, d.getJSONArray("wallets").getJSONObject(0).getInt("selected"));
        assertTrue(d.optLong("backup_verified_ms") > 0);
        assertEquals(2, summary.getInt("contacts")); assertEquals(2, d.getJSONArray("contacts").length());
        assertTrue(d.getJSONArray("contacts").getJSONObject(0).getString("invitation").startsWith("paramo1d://contact/"));
        assertEquals(3, summary.getInt("messages"));
        JSONArray m = d.getJSONArray("messages");
        assertEquals("received", m.getJSONObject(0).getString("status")); assertEquals("sent", m.getJSONObject(1).getString("status"));
        assertTrue("the signed original is kept, so it can move again", m.getJSONObject(0).has("envelope"));
        assertEquals("m1", d.getJSONObject("read_messages").getString("d:" + PEER));
        assertEquals(1, summary.getInt("addresses"));
        String me = d.getJSONObject("profile").getString("id");
        assertEquals("symbol", s.ui.getString("profile.avatar.mode." + me));
        assertEquals("dark", s.theme);
        assertEquals("grid", s.ui.getString("send.layout.v2"));
        assertTrue(summary.getBoolean("key_passphrase"));
        assertFalse(d.has("wallet_links")); assertFalse(d.has("cold"));
    }

    @Test public void aRepeatMoveAddsOnlyWhatIsMissingAndReplacesNothing() throws Exception {
        DeviceMoveBundle.Stores s = fresh();
        DeviceMoveBundle.apply(bundle(true), s, core, 20_000L);
        // The person renames things and gets a new message on the new phone, then moves again.
        s.data.getJSONArray("wallets").getJSONObject(0).put("name", "Renamed");
        s.data.getJSONArray("contacts").getJSONObject(0).put("name", "Dana (new phone)");
        s.ui.put("send.layout.v2", "list"); s.theme = "light";
        String before = s.data.getJSONArray("messages").toString();
        JSONObject again = DeviceMoveBundle.apply(bundle(true), s, core, 30_000L);
        assertEquals(0, again.getInt("wallets")); assertEquals(0, again.getInt("contacts")); assertEquals(0, again.getInt("messages")); assertEquals(0, again.getInt("addresses"));
        assertEquals("Renamed", s.data.getJSONArray("wallets").getJSONObject(0).getString("name"));
        assertEquals("Dana (new phone)", s.data.getJSONArray("contacts").getJSONObject(0).getString("name"));
        assertEquals(before, s.data.getJSONArray("messages").toString());
        assertEquals("list", s.ui.getString("send.layout.v2")); assertEquals("light", s.theme);
    }

    @Test public void aPhoneWithItsOwnWalletKeepsItAndAddsTheOthers() throws Exception {
        DeviceMoveBundle.Stores s = fresh();
        String mine = seed(3);
        s.data.put("seed_hex", mine).put("profile", core.profile(mine, "Other").getJSONObject("contact"));
        WalletAccounts.ensure(s.data);
        JSONObject summary = DeviceMoveBundle.apply(bundle(false), s, core, 20_000L);
        assertEquals(mine, s.data.getString("seed_hex"));
        assertEquals("Other", s.data.getJSONObject("profile").getString("name"));
        assertEquals(3, s.data.getJSONArray("wallets").length());
        assertEquals(2, summary.getInt("wallets"));
        assertEquals("another identity's chats stay on the old device", 0, summary.getInt("messages"));
        assertTrue(summary.getJSONArray("notes").toString().contains("another wallet's chat identity"));
    }

    private void refused(JSONObject b, String expect) throws Exception {
        DeviceMoveBundle.Stores s = fresh(); String before = s.data.toString();
        try { DeviceMoveBundle.apply(b, s, core, 1L); fail("imported a bad bundle"); }
        catch (DeviceMoveBundle.Failure f) { assertTrue(f.getMessage(), f.getMessage().contains(expect)); }
        assertEquals("nothing saved", before, s.data.toString());
    }
    @Test public void aKeyThatDoesNotMatchItsAddressStopsEverything() throws Exception {
        JSONObject b = bundle(false); b.getJSONArray("wallets").getJSONObject(1).put("master_hex", seed(9));
        refused(b, "doesn't match its address");
        b = bundle(false); b.getJSONArray("wallets").getJSONObject(0).getJSONArray("accounts").getJSONObject(1).put("address", address(4242));
        refused(b, "account's address doesn't match");
        b = bundle(false); b.getJSONArray("wallets").put(new JSONObject(b.getJSONArray("wallets").getJSONObject(0).toString()));
        refused(b, "repeats a wallet");
        b = bundle(false); b.getJSONArray("wallets").getJSONObject(0).put("master_hex", "zz");
        refused(b, "damaged");
        try { DeviceMoveBundle.parse("{\"v\":2,\"kind\":\"p1w-bundle\"}".getBytes(StandardCharsets.UTF_8)); fail(); } catch (DeviceMoveBundle.Failure expected) { }
        try { DeviceMoveBundle.parse("not json".getBytes(StandardCharsets.UTF_8)); fail(); } catch (DeviceMoveBundle.Failure expected) { }
    }

    @Test public void forgedContactsAndMessagesAreLeftOut() throws Exception {
        JSONObject b = bundle(false);
        String forged = card(new JSONObject().put("id", id(99)).put("box_key", "f".repeat(64)).put("name", "Mallory").put("address", address(8))).replace("paramo1d://contact/", "paramo1d://contact/x");
        b.getJSONArray("contacts").put(new JSONObject().put("invitation", forged));
        JSONArray packets = b.getJSONArray("chats").getJSONObject(0).getJSONArray("packets");
        JSONObject bad = new JSONObject(packets.getJSONObject(0).toString()).put("id", "m9");
        JSONObject env = new JSONObject(new String(Base64.getDecoder().decode(bad.getString("envelope")), StandardCharsets.UTF_8)).put("id", "m9").put("signature", "forged");
        packets.put(bad.put("envelope", Base64.getEncoder().encodeToString(env.toString().getBytes(StandardCharsets.UTF_8))));
        JSONObject wrongPeer = new JSONObject(packets.getJSONObject(0).toString()).put("contact", id(55));
        JSONObject env2 = new JSONObject(new String(Base64.getDecoder().decode(wrongPeer.getString("envelope")), StandardCharsets.UTF_8)).put("id", "m8");
        packets.put(wrongPeer.put("id", "m8").put("envelope", Base64.getEncoder().encodeToString(env2.toString().getBytes(StandardCharsets.UTF_8))));
        DeviceMoveBundle.Stores s = fresh();
        JSONObject summary = DeviceMoveBundle.apply(b, s, core, 1L);
        assertEquals(1, summary.getInt("contacts"));
        assertEquals(2, summary.getInt("messages"));
        String notes = summary.getJSONArray("notes").toString();
        assertTrue(notes, notes.contains("contact card didn't check out")); assertTrue(notes, notes.contains("2 messages didn't check out"));
    }

    @Test public void aBundleFromAnotherPlatformIsReadToo() throws Exception {
        // An iPhone bundle: no Android section, an iOS one this phone ignores, and an unknown future key.
        JSONObject b = bundle(false);
        b.getJSONObject("source").put("platform", "ios");
        b.put("native", new JSONObject().put("platform", "ios").put("defaults", new JSONObject().put("x", "y")).put("files", new JSONArray()));
        b.put("future_section", new JSONObject().put("a", 1));
        b.getJSONArray("wallets").getJSONObject(0).remove("accounts"); // older iOS wallets have no account list
        DeviceMoveBundle.Stores s = fresh();
        JSONObject summary = DeviceMoveBundle.apply(b, s, core, 1L);
        assertEquals(2, summary.getInt("wallets"));
        assertEquals(1, s.data.getJSONArray("wallets").getJSONObject(0).getJSONArray("accounts").length());
        assertEquals(0, summary.getInt("settings") - 1); // the theme only
        assertTrue(DeviceMoveBundle.preview(b).getString("platform").equals("ios"));
    }

    @Test public void aWatchOnlyPhoneMovesItsAddress() throws Exception {
        JSONObject data = new JSONObject().put("watch_address", address(3));
        byte[] json = DeviceMoveBundle.build(new DeviceMoveBundle.Stores(data, null, null, null, "system", false), false, true, false, "official", "1", 1L);
        JSONObject b = DeviceMoveBundle.parse(json);
        assertFalse(b.has("wallets")); assertEquals(address(3), b.getJSONArray("watch_only").getString(0));
        DeviceMoveBundle.Stores s = fresh();
        DeviceMoveBundle.apply(b, s, core, 1L);
        assertEquals(address(3), s.data.getString("watch_address"));
    }

    @Test public void keysAreSortedAndTheJsonIsPlain() throws Exception {
        byte[] json = DeviceMoveBundle.build(new DeviceMoveBundle.Stores(oldPhone(), null, null, ui(), "dark", true), false, true, false, "internal", "1", 1L);
        String text = new String(json, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("{\"address_book\":"));
        assertTrue(text.indexOf("\"kind\"") < text.indexOf("\"wallets\""));
        new JSONObject(text);
    }

    @Test public void theSignedOriginalsNeverReachThePage() throws Exception {
        JSONArray list = oldPhone().getJSONArray("messages");
        JSONArray shown = ChatPolicy.messages(list, false);
        assertEquals(list.length(), shown.length());
        for (int i = 0; i < shown.length(); i++) assertFalse(shown.getJSONObject(i).has("envelope"));
        assertTrue("the stored copy keeps it", list.getJSONObject(0).has("envelope"));
        assertEquals("hi", shown.getJSONObject(0).getJSONObject("message").getString("text"));
        JSONArray paranoid = ChatPolicy.messages(list, true);
        for (int i = 0; i < paranoid.length(); i++) { assertFalse(paranoid.getJSONObject(i).has("envelope")); assertTrue(paranoid.getJSONObject(i).getString("chat").startsWith("d:")); }
        JSONObject older = new JSONObject().put("messages", new JSONArray().put(new JSONObject(list.getJSONObject(0).toString()).put("id", "o9")));
        JSONArray olderShown = ChatInbox.olderFor(older, new JSONObject().put("messages", new JSONArray()), "d:" + PEER);
        assertEquals(1, olderShown.length()); assertFalse(olderShown.getJSONObject(0).has("envelope"));
    }

    @Test public void anAndroidOnlyLookMovesOnlyToAnotherAndroidPhone() throws Exception {
        DeviceMoveBundle.Stores old = new DeviceMoveBundle.Stores(oldPhone(), null, null, ui(), "cyber", true);
        JSONObject toIphone = DeviceMoveBundle.parse(DeviceMoveBundle.build(old, false, false, false, "internal", "1", 1L));
        assertEquals("system", toIphone.getJSONObject("settings").getString("appearance"));
        old = new DeviceMoveBundle.Stores(oldPhone(), null, null, ui(), "cyber", true);
        JSONObject toAndroid = DeviceMoveBundle.parse(DeviceMoveBundle.build(old, false, false, true, "internal", "1", 1L));
        DeviceMoveBundle.Stores s = fresh();
        DeviceMoveBundle.apply(toAndroid, s, core, 1L);
        assertEquals("cyber", s.theme);
        DeviceMoveBundle.Stores mine = fresh(); mine.theme = "light"; mine.themeSet = true;
        DeviceMoveBundle.apply(toAndroid, mine, core, 1L);
        assertEquals("a look already chosen stays", "light", mine.theme);
    }

    @Test public void whatStaysBehindOnAnotherPlatformIsCounted() throws Exception {
        DeviceMoveBundle.Stores s = new DeviceMoveBundle.Stores(oldPhone(), null, null, ui(), "dark", true);
        int[] left = DeviceMoveBundle.leftBehind(s);
        assertEquals("the old message without its signed copy; not the queued one or community", 1, left[0]);
        assertEquals("the contact without its card", 1, left[1]);
        assertEquals("1 older message and 1 older contact stayed on this phone: they were saved before this version kept the signed copies another kind of device needs. They go to another Android phone, or into a backup file.", DeviceMoveBundle.leftBehindNote(left));
        assertEquals("", DeviceMoveBundle.leftBehindNote(new int[]{0, 0}));
    }
}
