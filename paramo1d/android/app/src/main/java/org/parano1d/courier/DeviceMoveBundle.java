package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * What a move carries (P1WMV1 bundle v1, the design notes §7). Shared sections are written from this
 * phone's own stores and read from any platform. Android-only extras go in `native` with "platform":"android", sent
 * only to another Android phone or kept in a backup file.
 *
 * Never carried: Wallet Link links, paired mining computers, the app PIN and fingerprint settings, push or alert
 * registrations, the verified chain copy, pending payment journals, cold-signer state, any website's own login.
 *
 * Every master key is checked against its address and every account against its address before anything is saved;
 * every contact card's signature and every chat message's signature are checked again. Nothing on this phone is
 * replaced: only wallets, contacts, messages and addresses it doesn't have yet are added.
 */
final class DeviceMoveBundle {
    private DeviceMoveBundle() {}
    static final String KIND = "p1w-bundle";
    static final String[] AVATAR_FIELDS = {"mode", "monogram", "character", "nft", "symbol", "color"};
    /** Page settings that move between Android phones (UiStore keys). Never keys, codes or site logins. */
    static final String[] NATIVE_UI_KEYS = {"contacts.favorites.v1", "hidden-assets.v1", "send.layout.v2", "send.contactCategoriesVisible", "nft.gallery.grid", "mining-layout"};

    /** What the wallet core does for the bundle (the Rust core in the app; a test double in tests). */
    interface Core {
        String address(String seedHex, int index) throws Exception;
        /** A contact card checked by its signature: {id, box_key, name, address}. */
        JSONObject contact(String invitation) throws Exception;
        /** A chat envelope checked and opened for this identity: {id, sender, message}. */
        JSONObject open(JSONObject envelope, String seedHex, long nowMs) throws Exception;
        /** This phone's chat card for a master key: {contact, invite}. */
        JSONObject profile(String seedHex, String name) throws Exception;
    }

    /** This phone's stores, as the move reads and writes them. */
    static final class Stores {
        JSONObject data, older, requests, ui; String theme; boolean themeSet;
        Stores(JSONObject data, JSONObject older, JSONObject requests, JSONObject ui, String theme, boolean themeSet) {
            this.data = data; this.older = older == null ? new JSONObject() : older; this.requests = requests == null ? new JSONObject() : requests;
            this.ui = ui == null ? new JSONObject() : ui; this.theme = theme; this.themeSet = themeSet;
        }
        Stores copy() throws Exception {
            return new Stores(new JSONObject(data.toString()), new JSONObject(older.toString()), new JSONObject(requests.toString()), new JSONObject(ui.toString()), theme, themeSet);
        }
    }

    static final class Failure extends Exception { Failure(String message) { super(message); } }

    private static JSONArray arr(JSONObject o, String key) { JSONArray a = o == null ? null : o.optJSONArray(key); return a == null ? new JSONArray() : a; }
    private static String own(JSONObject data) { JSONObject p = data.optJSONObject("profile"); return p == null ? "" : p.optString("id"); }
    private static boolean hex64(String s) { return s != null && s.matches("[0-9a-f]{64}"); }

    // ======================================================================= build (old device)

    /**
     * The bundle JSON (sorted keys). `nativeSection` when the receiver is another Android phone, or for a backup file.
     */
    static byte[] build(Stores s, boolean keyPassphrase, boolean includeChats, boolean nativeSection, String edition, String app, long now) throws Exception {
        JSONObject data = s.data, b = new JSONObject();
        b.put("v", 1).put("kind", KIND).put("created_ms", now)
         .put("source", new JSONObject().put("platform", "android").put("edition", edition).put("app", app));
        List<String> roots = new ArrayList<>();
        if (data.has("seed_hex")) {
            WalletAccounts.ensure(data);
            JSONArray out = new JSONArray(), list = WalletAccounts.wallets(data);
            for (int i = 0; i < list.length(); i++) {
                JSONObject w = list.getJSONObject(i);
                String root = w.getString("root");
                JSONObject item = new JSONObject().put("master_hex", WalletAccounts.seed(data, w)).put("address", root)
                    .put("verified", w.optBoolean("origin") ? data.optLong("backup_verified_ms") > 0 : w.optBoolean("verified"))
                    .put("hidden", w.optBoolean("hidden")).put("created_ms", w.optBoolean("origin") ? data.optLong("created_ms", now) : w.optLong("created_ms", now));
                if (!w.optString("name").isEmpty()) item.put("name", w.getString("name"));
                JSONArray accounts = new JSONArray(), rows = arr(w, "accounts");
                for (int j = 0; j < rows.length(); j++) {
                    JSONObject a = rows.getJSONObject(j);
                    accounts.put(new JSONObject().put("index", a.getInt("index")).put("address", a.getString("address")).put("name", a.optString("name", "Account " + (a.getInt("index") + 1))).put("used", a.optBoolean("used")));
                }
                item.put("accounts", accounts).put("selected_account", w.optInt("selected"));
                out.put(item); roots.add(root);
            }
            b.put("wallets", out).put("selected", data.optString("selected_root", roots.get(0)))
             .put("default", data.optString("default_root", data.optString("selected_root", roots.get(0))))
             .put("order", new JSONArray(roots)).put("key_passphrase", keyPassphrase);
        } else if (WalletKeys.validAddress(data.optString("watch_address"))) {
            b.put("watch_only", new JSONArray().put(data.getString("watch_address")));
        }
        // Contacts: only those with their signed card (kept from this version on); the new device checks each again.
        JSONArray contacts = new JSONArray(), legacy = new JSONArray();
        for (int i = 0; i < arr(data, "contacts").length(); i++) {
            JSONObject c = arr(data, "contacts").getJSONObject(i);
            if (c.optString("invitation").startsWith("paramo1d://contact/")) contacts.put(new JSONObject().put("invitation", c.getString("invitation")).put("approved_ms", c.optLong("approved_ms", now)));
            else legacy.put(c);
        }
        b.put("contacts", contacts);
        b.put("favorite_contacts", favorites(s.ui));
        int messagesLeft = 0;
        JSONArray legacyMessages = new JSONArray();
        if (includeChats && data.has("seed_hex")) {
            String me = own(data);
            JSONArray packets = new JSONArray();
            Set<String> seen = new HashSet<>();
            messagesLeft += packets(arr(data, "messages"), "main", me, packets, legacyMessages, seen);
            messagesLeft += packets(arr(s.older, "messages"), "older", me, packets, legacyMessages, seen);
            messagesLeft += packets(arr(s.requests, "messages"), "requests", me, packets, legacyMessages, seen);
            JSONArray read = new JSONArray(); JSONObject marks = data.optJSONObject("read_messages");
            if (marks != null) for (Iterator<String> it = marks.keys(); it.hasNext(); ) { String scope = it.next(); if (scope.startsWith("d:") && !marks.optString(scope).isEmpty()) read.put(marks.getString(scope)); }
            JSONArray order = new JSONArray(), safetyOrder = data.optJSONObject("chat_safety") == null ? new JSONArray() : arr(data.getJSONObject("chat_safety"), "order");
            for (int i = 0; i < safetyOrder.length() && order.length() < 500; i++) { String id = safetyOrder.optString(i).replaceFirst("^d:", ""); if (hex64(id)) order.put(id); }
            JSONObject chat = new JSONObject().put("identity", me).put("packets", packets).put("read", read)
                .put("accepted", new JSONArray(arr(data, "accepted_senders").toString())).put("order", order).put("archived", new JSONArray());
            if (hex64(me)) b.put("chats", new JSONArray().put(chat));
        }
        JSONArray book = new JSONArray(); JSONObject books = data.optJSONObject("address_book");
        for (String root : roots) {
            JSONObject one = books == null ? null : books.optJSONObject(root);
            if (one == null || arr(one, "entries").length() == 0 && arr(one, "categories").length() == 0) continue;
            JSONArray entries = new JSONArray();
            for (int i = 0; i < arr(one, "entries").length(); i++) {
                JSONObject e = arr(one, "entries").getJSONObject(i);
                JSONObject row = new JSONObject().put("address", e.getString("address")).put("name", e.optString("name")).put("favorite", e.optBoolean("favorite")).put("icon", e.optString("icon", "initials")).put("category", e.optString("category"));
                if (!e.optString("contact_id").isEmpty()) row.put("contact", e.getString("contact_id"));
                entries.put(row);
            }
            book.put(new JSONObject().put("root", root).put("entries", entries).put("categories", new JSONArray(arr(one, "categories").toString())));
        }
        b.put("address_book", book);
        JSONObject profile = new JSONObject();
        if (!roots.isEmpty()) {
            JSONObject item = new JSONObject(), avatar = new JSONObject();
            for (String f : AVATAR_FIELDS) { String v = s.ui.optString("profile.avatar." + f + "." + own(data), null); if (v != null) avatar.put(f, v); }
            if (avatar.length() > 0) item.put("avatar", avatar);
            if (data.optString("invite").startsWith("paramo1d://contact/")) item.put("chat_invitation", data.getString("invite"));
            if (item.length() > 0) profile.put(originRoot(data), item);
        }
        b.put("profile", profile);
        String look = java.util.Arrays.asList("system", "light", "dark").contains(s.theme) ? s.theme : "system";
        b.put("settings", new JSONObject().put("appearance", look).put("hide_balances", false)
            .put("privacy_level", data.optJSONObject("prefs") == null ? "fast" : data.getJSONObject("prefs").optString("privacy_level", "fast")).put("chat_auto_translate", false));
        if (nativeSection) {
            JSONObject ui = new JSONObject();
            for (String key : NATIVE_UI_KEYS) if (s.ui.has(key)) ui.put(key, s.ui.getString(key));
            JSONObject nat = new JSONObject().put("platform", "android").put("contacts", legacy).put("messages", legacyMessages).put("ui", ui);
            if (s.theme != null && ANDROID_THEMES.contains(s.theme)) nat.put("theme", s.theme);
            b.put("native", nat);
        }
        byte[] json = sorted(b).toString().getBytes(StandardCharsets.UTF_8);
        if (json.length > DeviceMove.MAX_BUNDLE) throw new Failure("There's too much to copy at once. Leave out chat history, then copy the chats with a backup file.");
        return json;
    }
    /**
     * What a move to another platform leaves behind: private messages and contacts saved before this version kept
     * their signed originals. They still move to another Android phone and in a move file. {messages, contacts}
     */
    static int[] leftBehind(Stores s) {
        int messages = 0, contacts = 0;
        for (JSONArray list : new JSONArray[]{arr(s.data, "messages"), arr(s.older, "messages"), arr(s.requests, "messages")})
            for (int i = 0; i < list.length(); i++) { JSONObject m = list.optJSONObject(i); if (m != null && m.optString("chat").startsWith("d:") && !m.has("envelope") && !"queued".equals(m.optString("status"))) messages++; }
        JSONArray c = arr(s.data, "contacts");
        for (int i = 0; i < c.length(); i++) if (!c.optJSONObject(i).optString("invitation").startsWith("paramo1d://contact/")) contacts++;
        return new int[]{messages, contacts};
    }
    static String leftBehindNote(int[] counts) {
        if (counts[0] == 0 && counts[1] == 0) return "";
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (counts[0] > 0) parts.add(counts[0] + (counts[0] == 1 ? " older message" : " older messages"));
        if (counts[1] > 0) parts.add(counts[1] + (counts[1] == 1 ? " older contact" : " older contacts"));
        return String.join(" and ", parts) + " stayed on this phone: they were saved before this version kept the signed copies another kind of device needs. They go to another Android phone, or into a backup file.";
    }
    static String originRoot(JSONObject data) {
        JSONArray list = WalletAccounts.wallets(data);
        for (int i = 0; i < list.length(); i++) if (list.optJSONObject(i).optBoolean("origin")) return list.optJSONObject(i).optString("root");
        JSONObject p = data.optJSONObject("profile"); return p == null ? "" : p.optString("address");
    }
    private static JSONArray favorites(JSONObject ui) {
        JSONArray out = new JSONArray();
        try { JSONArray list = new JSONArray(ui.optString("contacts.favorites.v1", "[]")); for (int i = 0; i < list.length(); i++) if (hex64(list.optString(i))) out.put(list.getString(i)); }
        catch (Exception unreadable) { }
        return out;
    }
    /** Private-chat messages with their signed original go in `packets`; older ones (no original) only to Android. */
    private static int packets(JSONArray list, String box, String me, JSONArray out, JSONArray legacy, Set<String> seen) throws Exception {
        int left = 0;
        for (int i = 0; i < list.length(); i++) {
            JSONObject m = list.optJSONObject(i); if (m == null) continue;
            String chat = m.optString("chat"), id = m.optString("id");
            if (!chat.matches("d:[0-9a-f]{64}") || id.isEmpty() || !seen.add(id)) continue;
            if ("queued".equals(m.optString("status"))) continue; // still waiting to go: it stays with the old phone's outbox
            JSONObject envelope = m.optJSONObject("envelope");
            if (envelope == null) { legacy.put(new JSONObject(m.toString()).put("box", box)); left++; continue; }
            JSONObject sender = m.optJSONObject("sender");
            boolean received = sender != null && !me.equals(sender.optString("id"));
            out.put(new JSONObject().put("id", id).put("contact", chat.substring(2)).put("received", received).put("date_ms", m.optLong("created_ms"))
                .put("envelope", Base64.getEncoder().encodeToString(envelope.toString().getBytes(StandardCharsets.UTF_8))).put("box", box));
        }
        return left;
    }
    /** JSON with keys sorted at every level. */
    static Object sorted(Object v) throws Exception {
        if (v instanceof JSONObject) {
            JSONObject o = (JSONObject) v; List<String> keys = new ArrayList<>(); for (Iterator<String> it = o.keys(); it.hasNext(); ) keys.add(it.next());
            java.util.Collections.sort(keys);
            StringBuilder s = new StringBuilder("{");
            for (int i = 0; i < keys.size(); i++) { if (i > 0) s.append(','); s.append(JSONObject.quote(keys.get(i))).append(':').append(sorted(o.get(keys.get(i)))); }
            return new Raw(s.append('}').toString());
        }
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v; StringBuilder s = new StringBuilder("[");
            for (int i = 0; i < a.length(); i++) { if (i > 0) s.append(','); s.append(sorted(a.get(i))); }
            return new Raw(s.append(']').toString());
        }
        if (v instanceof String) return JSONObject.quote((String) v);
        if (v instanceof Number) return JSONObject.numberToString((Number) v);
        if (v instanceof Boolean) return v.toString();
        if (v == JSONObject.NULL || v == null) return "null";
        return JSONObject.quote(String.valueOf(v));
    }
    private static final class Raw { final String text; Raw(String t) { text = t; } @Override public String toString() { return text; } }

    // ======================================================================= read and apply (new device)

    static JSONObject parse(byte[] json) throws Failure {
        try {
            if (json.length > DeviceMove.MAX_BUNDLE) throw new Exception();
            JSONObject b = new JSONObject(new String(json, StandardCharsets.UTF_8));
            if (b.optInt("v", -1) != 1 || !KIND.equals(b.optString("kind"))) throw new Exception();
            return b;
        } catch (Exception bad) { throw new Failure("This isn't a Parano1d wallet copy, or it's from a newer app version. Update this app and try again. Nothing was imported."); }
    }

    /** A short description shown before the person imports it. */
    static JSONObject preview(JSONObject b) throws Exception {
        int messages = 0; Set<String> conversations = new HashSet<>();
        JSONArray chats = arr(b, "chats");
        for (int i = 0; i < chats.length(); i++) { JSONArray p = arr(chats.optJSONObject(i), "packets"); messages += p.length(); for (int j = 0; j < p.length(); j++) conversations.add(chats.getJSONObject(i).optString("identity") + p.getJSONObject(j).optString("contact")); }
        int addresses = 0; JSONArray book = arr(b, "address_book"); for (int i = 0; i < book.length(); i++) addresses += arr(book.optJSONObject(i), "entries").length();
        JSONObject nat = b.optJSONObject("native");
        boolean android = nat != null && "android".equals(nat.optString("platform"));
        return new JSONObject().put("wallets", arr(b, "wallets").length()).put("contacts", arr(b, "contacts").length() + (android ? arr(nat, "contacts").length() : 0))
            .put("conversations", conversations.size()).put("messages", messages + (android ? arr(nat, "messages").length() : 0)).put("addresses", addresses)
            .put("key_passphrase", b.optBoolean("key_passphrase")).put("watch_only", arr(b, "watch_only").length() > 0 ? arr(b, "watch_only").optString(0) : JSONObject.NULL)
            .put("platform", b.optJSONObject("source") == null ? "" : b.getJSONObject("source").optString("platform"));
    }

    /** One checked wallet from a move. */
    static final class Moved { String master, address, name; boolean verified, hidden; long created; JSONArray accounts; int selected; }

    /** Checks every wallet: each master key must give its address, each account its address, or nothing is imported. */
    static List<Moved> checkWallets(JSONObject b, Core core) throws Exception {
        List<Moved> out = new ArrayList<>();
        if (!b.has("wallets")) return out;
        JSONArray list = b.optJSONArray("wallets");
        if (list == null || list.length() < 1 || list.length() > WalletAccounts.MAX_WALLETS) throw new Failure("The copied wallet list is damaged. Nothing was imported.");
        Set<String> masters = new HashSet<>(), addresses = new HashSet<>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject w = list.optJSONObject(i);
            if (w == null || !hex64(w.optString("master_hex")) || !WalletKeys.validAddress(w.optString("address"))) throw new Failure("A copied wallet is damaged. Nothing was imported.");
            Moved m = new Moved(); m.master = w.getString("master_hex"); m.address = w.getString("address");
            if (!m.address.equals(core.address(m.master, 0))) throw new Failure("A copied wallet's key doesn't match its address. Nothing was imported.");
            if (!masters.add(m.master) || !addresses.add(m.address)) throw new Failure("The copied wallet list repeats a wallet. Nothing was imported.");
            String name = w.optString("name", "").trim();
            m.name = name.isEmpty() || name.length() > 40 || name.codePoints().anyMatch(Character::isISOControl) ? "" : name;
            m.verified = w.optBoolean("verified"); m.hidden = w.optBoolean("hidden"); m.created = Math.max(0, w.optLong("created_ms"));
            m.accounts = new JSONArray();
            JSONArray rows = w.optJSONArray("accounts");
            if (rows == null) rows = new JSONArray().put(new JSONObject().put("index", 0).put("address", m.address).put("name", "Account 1"));
            if (rows.length() < 1 || rows.length() > 128) throw new Failure("A copied wallet's accounts are damaged. Nothing was imported.");
            Set<Integer> indexes = new HashSet<>();
            for (int j = 0; j < rows.length(); j++) {
                JSONObject a = rows.optJSONObject(j);
                if (a == null || !(a.opt("index") instanceof Number) || !WalletKeys.validAddress(a.optString("address")) || !(a.opt("name") instanceof String)) throw new Failure("A copied wallet's accounts are damaged. Nothing was imported.");
                int index = a.getInt("index");
                if (index < 0 || index > 100000 || !indexes.add(index)) throw new Failure("A copied wallet's accounts are damaged. Nothing was imported.");
                if (!a.getString("address").equals(core.address(m.master, index))) throw new Failure("A copied account's address doesn't match its key. Nothing was imported.");
                String label = a.getString("name").trim();
                if (label.isEmpty() || label.length() > 40 || label.codePoints().anyMatch(Character::isISOControl)) label = "Account " + (index + 1);
                JSONObject row = new JSONObject().put("index", index).put("name", label).put("address", a.getString("address"));
                if (a.optBoolean("used")) row.put("used", true);
                if (m.accounts.length() < WalletAccounts.MAX_ACCOUNTS) m.accounts.put(row);
            }
            if (!indexes.contains(0)) { m.accounts.put(new JSONObject().put("index", 0).put("name", "Account 1").put("address", m.address)); }
            int selected = w.optInt("selected_account", 0);
            m.selected = indexes.contains(selected) ? selected : 0;
            out.add(m);
        }
        return out;
    }

    /**
     * Applies a checked bundle to copies of this phone's stores and returns them with a summary. The caller saves the
     * returned stores; if anything here fails, nothing is saved.
     */
    static JSONObject apply(JSONObject b, Stores into, Core core, long now) throws Exception {
        Stores s = into;
        JSONObject data = s.data, summary = new JSONObject().put("wallets", 0).put("contacts", 0).put("messages", 0).put("addresses", 0).put("settings", 0);
        JSONArray notes = new JSONArray();
        List<Moved> moved = checkWallets(b, core);
        // ---- wallets
        if (!moved.isEmpty()) {
            if (!data.has("seed_hex")) {
                Moved first = moved.get(0);
                if (data.has("watch_address")) { data.remove("watch_address"); data.remove("watch_key"); data.put("chain", new JSONObject()); }
                data.put("seed_hex", first.master);
                String name = "Parano1d user";
                JSONObject card = b.optJSONObject("profile") == null ? null : b.getJSONObject("profile").optJSONObject(first.address);
                String identityId = core.profile(first.master, name).getJSONObject("contact").getString("id");
                if (card != null && card.optString("chat_invitation").startsWith("paramo1d://contact/")) {
                    try { JSONObject c = core.contact(card.getString("chat_invitation")); if (identityId.equals(c.optString("id")) && !c.optString("name").trim().isEmpty()) name = c.getString("name").trim(); }
                    catch (Exception unreadable) { notes.put("The chat name couldn't be read, so it was set to \"Parano1d user\". Change it in Settings."); }
                }
                JSONObject profile = core.profile(first.master, name);
                data.put("profile", profile.getJSONObject("contact")).put("invite", profile.getString("invite")).put("profile_named", !"Parano1d user".equals(name));
                if (first.verified) data.put("backup_saved_ms", now).put("backup_verified_ms", now);
                if (first.created > 0) data.put("created_ms", first.created);
                JSONArray wallets = new JSONArray();
                for (int i = 0; i < moved.size(); i++) {
                    Moved m = moved.get(i);
                    JSONObject w = new JSONObject().put("root", m.address).put("name", m.name.isEmpty() ? (i == 0 ? "Main wallet" : "Wallet " + (i + 1)) : m.name)
                        .put("accounts", m.accounts).put("selected", m.selected);
                    if (i == 0) w.put("origin", true); else w.put("seed_hex", m.master).put("verified", m.verified).put("created_ms", m.created);
                    wallets.put(w);
                }
                Set<String> roots = new LinkedHashSet<>(); for (Moved m : moved) roots.add(m.address);
                JSONArray order = b.optJSONArray("order");
                if (order != null && order.length() == roots.size()) {
                    Set<String> named = new LinkedHashSet<>(); for (int i = 0; i < order.length(); i++) named.add(order.optString(i));
                    if (named.equals(roots)) {
                        JSONArray reordered = new JSONArray();
                        for (String r : named) for (int i = 0; i < wallets.length(); i++) if (wallets.getJSONObject(i).getString("root").equals(r)) reordered.put(wallets.getJSONObject(i));
                        wallets = reordered;
                    }
                }
                String selected = roots.contains(b.optString("selected")) ? b.getString("selected") : first.address;
                data.put("wallets", wallets).put("selected_root", selected);
                if (roots.contains(b.optString("default"))) data.put("default_root", b.getString("default"));
                int visible = 0;
                for (int i = 0; i < moved.size(); i++) {
                    Moved m = moved.get(i);
                    if (m.hidden && !m.address.equals(selected)) for (int j = 0; j < wallets.length(); j++) if (wallets.getJSONObject(j).getString("root").equals(m.address)) wallets.getJSONObject(j).put("hidden", true);
                }
                for (int j = 0; j < wallets.length(); j++) if (!wallets.getJSONObject(j).optBoolean("hidden")) visible++;
                if (visible == 0) for (int j = 0; j < wallets.length(); j++) wallets.getJSONObject(j).remove("hidden");
                data.put("chain", new JSONObject());
                summary.put("wallets", moved.size()).put("new_identity", true);
            } else {
                WalletAccounts.ensure(data);
                JSONArray list = WalletAccounts.wallets(data);
                Set<String> have = new HashSet<>(), masters = new HashSet<>();
                for (int i = 0; i < list.length(); i++) { have.add(list.getJSONObject(i).getString("root")); masters.add(WalletAccounts.seed(data, list.getJSONObject(i))); }
                int added = 0;
                for (Moved m : moved) {
                    if (have.contains(m.address)) continue;
                    if (masters.contains(m.master)) throw new Failure("Wallet identity collision. Nothing was imported.");
                    if (list.length() >= WalletAccounts.MAX_WALLETS) { notes.put("This phone holds up to " + WalletAccounts.MAX_WALLETS + " wallets, so some weren't added."); break; }
                    list.put(new JSONObject().put("root", m.address).put("seed_hex", m.master).put("name", m.name.isEmpty() ? "Wallet " + (list.length() + 1) : m.name)
                        .put("accounts", m.accounts).put("selected", m.selected).put("verified", m.verified).put("created_ms", m.created));
                    have.add(m.address); masters.add(m.master); added++;
                }
                data.put("wallets", list);
                summary.put("wallets", added);
            }
            summary.put("key_passphrase", b.optBoolean("key_passphrase"));
        } else if (arr(b, "watch_only").length() > 0 && !data.has("seed_hex") && !data.has("watch_address")) {
            String watch = arr(b, "watch_only").optString(0);
            if (WalletKeys.validAddress(watch)) { data.put("watch_address", watch); summary.put("watch_only", watch); }
        }
        // ---- contacts: every signed card is checked again here
        String me = own(data);
        JSONArray contacts = arr(data, "contacts"); data.put("contacts", contacts);
        Set<String> known = new HashSet<>(); for (int i = 0; i < contacts.length(); i++) known.add(contacts.getJSONObject(i).optString("id"));
        int addedContacts = 0, refused = 0;
        JSONArray rows = arr(b, "contacts");
        for (int i = 0; i < rows.length() && i < 1000; i++) {
            JSONObject row = rows.optJSONObject(i); String invitation = row == null ? "" : row.optString("invitation");
            if (invitation.isEmpty() || invitation.length() > 4096) { refused++; continue; }
            JSONObject c;
            try { c = core.contact(invitation); } catch (Exception badCard) { refused++; continue; }
            String id = c.optString("id");
            if (!hex64(id) || id.equals(me) || known.contains(id) || contacts.length() >= 1000) continue;
            contacts.put(new JSONObject().put("id", id).put("box_key", c.getString("box_key")).put("name", c.optString("name")).put("address", c.optString("address"))
                .put("invitation", invitation).put("approved_ms", row.optLong("approved_ms", now)));
            known.add(id); addedContacts++;
            ChatInbox.accept(data, id);
        }
        if (refused > 0) notes.put(refused == 1 ? "One contact card didn't check out and wasn't added." : refused + " contact cards didn't check out and weren't added.");
        // ---- favourite contacts (added to this phone's own list)
        JSONArray favs = arr(b, "favorite_contacts");
        if (favs.length() > 0) {
            Set<String> current = new LinkedHashSet<>(); JSONArray mine = favorites(s.ui); for (int i = 0; i < mine.length(); i++) current.add(mine.getString(i));
            for (int i = 0; i < favs.length() && current.size() < 250; i++) if (hex64(favs.optString(i))) current.add(favs.getString(i));
            s.ui.put("contacts.favorites.v1", new JSONArray(current).toString());
        }
        // ---- chats: only this phone's chat identity; each message's signature is checked again, nothing replaced
        int addedMessages = 0, skippedIdentities = 0, badMessages = 0;
        JSONArray chats = arr(b, "chats");
        if (chats.length() > 32) throw new Failure("The copied chats are damaged. Nothing was imported.");
        if (chats.length() > 0 && data.has("seed_hex")) {
            Set<String> have = new HashSet<>();
            for (JSONArray list : new JSONArray[]{arr(data, "messages"), arr(s.older, "messages"), arr(s.requests, "messages"), arr(data, "observations")})
                for (int i = 0; i < list.length(); i++) have.add(list.optJSONObject(i) == null ? "" : list.getJSONObject(i).optString("id"));
            have.addAll(ChatHistory.clearedIds(data, now));
            JSONArray main = arr(data, "messages"); data.put("messages", main);
            JSONArray older = new JSONArray(), requestsAdded = new JSONArray();
            for (int c = 0; c < chats.length(); c++) {
                JSONObject chat = chats.optJSONObject(c);
                if (chat == null || !hex64(chat.optString("identity")) || chat.optJSONArray("packets") == null || chat.getJSONArray("packets").length() > 25200) throw new Failure("The copied chats are damaged. Nothing was imported.");
                if (!chat.getString("identity").equals(me)) { skippedIdentities++; continue; }
                JSONArray packets = chat.getJSONArray("packets");
                for (int i = 0; i < packets.length(); i++) {
                    JSONObject p = packets.optJSONObject(i);
                    if (p == null || p.optString("id").isEmpty() || p.optString("id").length() > 128 || !(p.opt("received") instanceof Boolean) || p.optLong("date_ms") <= 0
                        || !(p.opt("envelope") instanceof String) || !java.util.Arrays.asList("main", "older", "requests").contains(p.optString("box")))
                        throw new Failure("A copied message is damaged. Nothing was imported.");
                    if (have.contains(p.getString("id"))) continue;
                    JSONObject local = openPacket(p, data, core);
                    if (local == null) { badMessages++; continue; }
                    have.add(local.getString("id")); addedMessages++;
                    String box = p.getString("box");
                    if (box.equals("requests")) requestsAdded.put(local.put("status", "received"));
                    else if (box.equals("older")) older.put(local);
                    else main.put(local);
                }
                JSONArray accepted = arr(chat, "accepted");
                for (int i = 0; i < accepted.length() && i < 5000; i++) if (hex64(accepted.optString(i))) ChatInbox.accept(data, accepted.getString(i));
                JSONObject marks = data.optJSONObject("read_messages"); if (marks == null) { marks = new JSONObject(); data.put("read_messages", marks); }
                Set<String> read = new HashSet<>(); JSONArray readList = arr(chat, "read"); for (int i = 0; i < readList.length() && i < 5000; i++) read.add(readList.optString(i));
                for (int i = 0; i < main.length(); i++) {
                    JSONObject m = main.getJSONObject(i); String scope = m.optString("chat");
                    if (read.contains(m.optString("id")) && scope.startsWith("d:") && !marks.has(scope)) marks.put(scope, m.getString("id"));
                }
            }
            if (older.length() > 0) { ChatInbox.addOlder(s.older, older); }
            for (int i = 0; i < requestsAdded.length(); i++) ChatInbox.addRequest(s.requests, requestsAdded.getJSONObject(i));
        } else if (chats.length() > 0) skippedIdentities = chats.length();
        if (skippedIdentities > 0) notes.put("Chats that belong to another wallet's chat identity stay on the other device.");
        if (badMessages > 0) notes.put(badMessages == 1 ? "One message didn't check out and wasn't added." : badMessages + " messages didn't check out and weren't added.");
        // ---- address book (only for wallets on this phone)
        Set<String> roots = new HashSet<>(); JSONArray wl = WalletAccounts.wallets(data); for (int i = 0; i < wl.length(); i++) roots.add(wl.getJSONObject(i).getString("root"));
        if (data.has("watch_address")) roots.add(data.getString("watch_address"));
        JSONObject books = data.optJSONObject("address_book"); if (books == null) { books = new JSONObject(); }
        int addedAddresses = 0; JSONArray bookRows = arr(b, "address_book");
        for (int i = 0; i < bookRows.length() && i < 16; i++) {
            JSONObject item = bookRows.optJSONObject(i); if (item == null || !roots.contains(item.optString("root"))) continue;
            JSONObject book = books.optJSONObject(item.getString("root")); if (book == null) { book = new JSONObject().put("entries", new JSONArray()).put("categories", new JSONArray()); books.put(item.getString("root"), book); }
            JSONArray entries = arr(book, "entries"), categories = arr(book, "categories"); book.put("entries", entries).put("categories", categories);
            Set<String> cats = new HashSet<>(); for (int j = 0; j < categories.length(); j++) cats.add(categories.getJSONObject(j).optString("name"));
            JSONArray incomingCats = arr(item, "categories");
            for (int j = 0; j < incomingCats.length() && categories.length() < 30; j++) {
                JSONObject c = incomingCats.optJSONObject(j); if (c == null) continue;
                String name = c.optString("name").trim(), icon = c.optString("icon", "initials");
                if (name.isEmpty() || name.length() > 40 || !cats.add(name)) continue;
                categories.put(new JSONObject().put("name", name).put("icon", ICONS.contains(icon) ? icon : "initials"));
            }
            Set<String> addresses = new HashSet<>(); for (int j = 0; j < entries.length(); j++) addresses.add(entries.getJSONObject(j).optString("address"));
            JSONArray incoming = arr(item, "entries");
            for (int j = 0; j < incoming.length() && entries.length() < 250; j++) {
                JSONObject e = incoming.optJSONObject(j); if (e == null) continue;
                String address = e.optString("address"), name = e.optString("name").trim(), icon = e.optString("icon", "initials"), contact = e.optString("contact", "");
                if (!WalletKeys.validAddress(address) || name.isEmpty() || name.length() > 60 || !addresses.add(address)) continue;
                String category = e.optString("category", ""); if (category.length() > 40) category = category.substring(0, 40);
                entries.put(new JSONObject().put("address", address).put("name", name).put("favorite", e.optBoolean("favorite")).put("icon", ICONS.contains(icon) ? icon : "initials")
                    .put("category", category).put("contact_id", contact.length() <= 128 ? contact : ""));
                addedAddresses++;
            }
        }
        if (books.length() > 0) data.put("address_book", books);
        // ---- profile picture choices for the wallet that holds this phone's chat identity (only if none is set)
        JSONObject profiles = b.optJSONObject("profile");
        String origin = originRoot(data);
        if (profiles != null && hex64(me) && profiles.optJSONObject(origin) != null) {
            JSONObject avatar = profiles.getJSONObject(origin).optJSONObject("avatar");
            boolean any = false; for (String f : AVATAR_FIELDS) if (s.ui.has("profile.avatar." + f + "." + me)) any = true;
            if (avatar != null && !any) for (String f : AVATAR_FIELDS) { String v = avatar.optString(f, null); if (v != null && v.length() <= 200) s.ui.put("profile.avatar." + f + "." + me, v); }
        }
        // ---- settings: only what this phone hasn't set
        int settings = 0;
        JSONObject set = b.optJSONObject("settings");
        if (set != null && !s.themeSet && java.util.Arrays.asList("system", "light", "dark").contains(set.optString("appearance"))) { s.theme = set.getString("appearance"); s.themeSet = true; settings++; }
        // ---- Android extras (from another Android phone or an Android backup file)
        JSONObject nat = b.optJSONObject("native");
        if (nat != null && "android".equals(nat.optString("platform"))) {
            if (settings > 0 && ANDROID_THEMES.contains(nat.optString("theme"))) s.theme = nat.getString("theme"); // the same look on another Android phone
            JSONArray legacy = arr(nat, "contacts");
            for (int i = 0; i < legacy.length() && contacts.length() < 1000; i++) {
                JSONObject c = legacy.optJSONObject(i); if (c == null) continue;
                String id = c.optString("id");
                if (!hex64(id) || id.equals(me) || known.contains(id) || !hex64(c.optString("box_key")) || c.optString("name").length() > 80 || !WalletKeys.validAddress(c.optString("address"))) continue;
                contacts.put(new JSONObject().put("id", id).put("box_key", c.getString("box_key")).put("name", c.optString("name")).put("address", c.getString("address")));
                known.add(id); addedContacts++;
            }
            if (data.has("seed_hex")) {
                JSONArray legacyMessages = arr(nat, "messages"), main = arr(data, "messages"), older = new JSONArray();
                Set<String> have = new HashSet<>();
                for (JSONArray list : new JSONArray[]{main, arr(s.older, "messages"), arr(s.requests, "messages")}) for (int i = 0; i < list.length(); i++) have.add(list.optJSONObject(i) == null ? "" : list.getJSONObject(i).optString("id"));
                for (int i = 0; i < legacyMessages.length() && i < 25200; i++) {
                    JSONObject m = legacyMessages.optJSONObject(i); if (m == null) continue;
                    String id = m.optString("id"), chat = m.optString("chat"), box = m.optString("box");
                    if (id.isEmpty() || id.length() > 128 || have.contains(id) || !chat.matches("d:[0-9a-f]{64}") || m.optJSONObject("sender") == null || m.optJSONObject("message") == null) continue;
                    String sender = m.getJSONObject("sender").optString("id");
                    if (!sender.equals(me) && !sender.equals(chat.substring(2))) continue;
                    JSONObject local = new JSONObject().put("id", id).put("chat", chat).put("sender", m.getJSONObject("sender")).put("message", m.getJSONObject("message"))
                        .put("created_ms", m.optLong("created_ms")).put("status", sender.equals(me) ? "sent" : "received");
                    have.add(id); addedMessages++;
                    if (box.equals("requests")) ChatInbox.addRequest(s.requests, local); else if (box.equals("older")) older.put(local); else main.put(local);
                }
                data.put("messages", main);
                if (older.length() > 0) ChatInbox.addOlder(s.older, older);
            }
            JSONObject ui = nat.optJSONObject("ui");
            if (ui != null) for (String key : NATIVE_UI_KEYS) {
                if (key.equals("contacts.favorites.v1") || ui.optString(key, null) == null || s.ui.has(key) || ui.getString(key).length() > 256 * 1024) continue;
                s.ui.put(key, ui.getString(key)); settings++;
            }
        }
        summary.put("contacts", addedContacts).put("messages", addedMessages).put("addresses", addedAddresses).put("settings", settings).put("notes", notes);
        return summary;
    }
    static final Set<String> ANDROID_THEMES = new HashSet<>(java.util.Arrays.asList("system", "light", "dark", "world", "cyber", "terminal"));
    static final Set<String> ICONS = new HashSet<>(java.util.Arrays.asList("initials", "person.fill", "man", "woman", "cpu.fill", "laptopcomputer", "desktopcomputer", "iphone", "globe", "gamecontroller.fill"));

    /** Checks and opens one moved message for this phone's identity, or null when it doesn't check out. */
    private static JSONObject openPacket(JSONObject p, JSONObject data, Core core) {
        try {
            byte[] raw = Base64.getDecoder().decode(p.getString("envelope"));
            if (raw.length < 1 || raw.length > 1_048_576) return null;
            JSONObject envelope = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            JSONObject inner = envelope.getJSONObject("data");
            long created = inner.getLong("created_ms");
            // The signature and the message ID are checked as on arrival; the clock is the message's own, since a
            // moved message may be older than its delivery lifetime.
            JSONObject opened = core.open(envelope, data.getString("seed_hex"), created);
            String id = opened.getString("id"), me = own(data);
            if (!id.equals(p.getString("id"))) return null;
            JSONObject sender = opened.getJSONObject("sender");
            JSONObject destination = inner.getJSONObject("destination");
            if (!"direct".equals(destination.optString("type"))) return null;
            String to = destination.getJSONObject("contact").optString("id"), from = sender.optString("id");
            String peer;
            if (me.equals(to) && !me.equals(from)) peer = from; else if (me.equals(from) && !me.equals(to)) peer = to; else return null;
            if (!peer.equals(p.optString("contact")) || p.getBoolean("received") != !me.equals(from)) return null;
            JSONObject message = opened.getJSONObject("message");
            if ("relay_update".equals(message.optString("type"))) return null;
            return new JSONObject().put("id", id).put("chat", "d:" + peer).put("sender", sender).put("message", message).put("created_ms", created)
                .put("status", me.equals(from) ? "sent" : "received").put("envelope", envelope);
        } catch (Exception doesNotCheckOut) { return null; }
    }
}
