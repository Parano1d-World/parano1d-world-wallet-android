package org.parano1d.courier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** iOS 58/60 chat requests: same wire text and the same two matching rules (testChatRequestCanBeWithdrawn and friends). */
public class ChatRequestsTest {
    private static final String INVITE = "paramo1d://contact/fixture-invite";
    private static final String A = "aa".repeat(32), B = "bb".repeat(32);
    private static JSONObject card(String id, String box) throws Exception {
        return new JSONObject().put("id", id).put("name", "Riley").put("address", "o1fixtureaddress").put("box_key", box);
    }

    @Test public void composeAndParseRoundTrip() throws Exception {
        String text = ChatRequests.compose("request", "  hi from the room  ", INVITE);
        assertEquals("Private chat request\n\nhi from the room\n\n" + INVITE, text);
        JSONObject parsed = ChatRequests.parse(text);
        assertEquals("request", parsed.getString("kind")); assertEquals("hi from the room", parsed.getString("note")); assertEquals(INVITE, parsed.getString("invitation"));
        assertEquals("Private chat accepted\n\n" + INVITE, ChatRequests.compose("accepted", "", INVITE));
        assertEquals("withdrawn", ChatRequests.parse(ChatRequests.compose("withdrawn", null, INVITE)).getString("kind"));
        assertEquals(200, ChatRequests.parse(ChatRequests.compose("request", "x".repeat(500), INVITE)).getString("note").length());
    }

    @Test public void otherTextIsNotARequest() {
        assertNull(ChatRequests.parse("hello"));
        assertNull(ChatRequests.parse("Private chat request\n\nno link here"));
        assertNull(ChatRequests.parse("Private chat request\n\nhttps://example.com/contact"));
        assertNull(ChatRequests.parse("Private chat request please\n\n" + INVITE));
        assertNull(ChatRequests.parse("Private chat request\n\n" + INVITE + " extra"));
    }

    @Test public void onlyTheSigningIdentityAndKeyMatch() throws Exception {
        assertTrue(ChatRequests.matches(card(A, "k1"), card(A, "k1")));
        assertFalse("another identity", ChatRequests.matches(card(B, "k1"), card(A, "k1")));
        assertFalse("same identity, another key", ChatRequests.matches(card(A, "k2"), card(A, "k1")));
        assertFalse(ChatRequests.matches(card(A, ""), card(A, "")));
    }

    @Test public void pendingRequestsExpireAndCanBeWithdrawn() throws Exception {
        JSONObject data = new JSONObject(); long now = 1_800_000_000_000L;
        ChatRequests.addPending(data, card(B, "k2"), now - ChatRequests.EXPIRES_MS - 1); // sent 30 days and a moment ago
        ChatRequests.addPending(data, card(A, "k1"), now);
        assertNotNull(ChatRequests.pendingCard(data, A, now));
        assertNull("expired after 30 days", ChatRequests.pendingCard(data, B, now));
        assertTrue(ChatRequests.remove(data, A));
        assertNull("withdrawn: a later acceptance can't add them", ChatRequests.pendingCard(data, A, now));
        assertNull(ChatRequests.card(new JSONObject().put("id", A)));
    }

    @Test public void newestRequestMessageDecidesWhatRequestsShows() throws Exception {
        JSONArray messages = new JSONArray()
            .put(new JSONObject().put("created_ms", 1).put("message", new JSONObject().put("type", "text").put("text", ChatRequests.compose("request", "", INVITE))))
            .put(new JSONObject().put("created_ms", 2).put("message", new JSONObject().put("type", "text").put("text", "just chatting")));
        assertEquals("request", ChatRequests.latestKind(messages));
        messages.put(new JSONObject().put("created_ms", 3).put("message", new JSONObject().put("type", "text").put("text", ChatRequests.compose("withdrawn", "", INVITE))));
        assertEquals("withdrawn", ChatRequests.latestKind(messages));
        assertNull(ChatRequests.latestKind(new JSONArray()));
    }
}
