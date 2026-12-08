package org.parano1d.courier;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

public class ForgetRequestTest {
    private static final String ID = "ab".repeat(32), SIG = "cd".repeat(64);

    @Test public void onlyOkAndAlreadyReceivedCountAsSent() {
        assertTrue(ForgetRequest.accepted(200));
        assertTrue(ForgetRequest.accepted(409));
        for (int status : new int[]{0, 201, 301, 401, 404, 429, 500, 503}) assertFalse(String.valueOf(status), ForgetRequest.accepted(status));
    }

    @Test public void bodyCarriesIdentityTimeAndSignature() throws Exception {
        JSONObject body = ForgetRequest.body(new JSONObject().put("id", ID).put("path", "/v1/chat/forget/" + ID).put("signature", SIG).put("time_ms", "1765000000000"));
        assertEquals(ID, body.getString("identity"));
        assertEquals(1765000000000L, body.getLong("ts"));
        assertEquals(SIG, body.getString("sig"));
        assertEquals(3, body.length());
    }

    @Test public void bodyRefusesAnyOtherPath() {
        for (String path : new String[]{"/v1/chat/forget/" + "ef".repeat(32), "/v1/push/register/" + ID, "/v1/inbox/" + ID}) {
            try { ForgetRequest.body(new JSONObject().put("id", ID).put("path", path).put("signature", SIG).put("time_ms", "1")); fail(path); }
            catch (Exception expected) { }
        }
    }

    @Test public void notSentLineMatchesIos() {
        assertEquals("Your request to hide your posts could not be sent. Email support@koajent.com to ask.", ForgetRequest.NOT_SENT);
    }
}
