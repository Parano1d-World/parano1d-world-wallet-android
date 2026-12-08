package org.parano1d.courier;

import org.json.JSONObject;

/** iOS 73 "Delete data": the signed request asking parano1dworld.com to hide this identity's public #parano1d posts. */
final class ForgetRequest {
    private ForgetRequest() { }
    static final String URL = "https://parano1dworld.com/api/chat/forget";
    static final String NOT_SENT = "Your request to hide your posts could not be sent. Email support@koajent.com to ask.";

    /** 200 (hidden or already hidden) and 409 (already received) count as sent; anything else offers the email. */
    static boolean accepted(int status) { return status == 200 || status == 409; }

    /** {identity, ts, sig} from the core's forget_auth answer, which signs only /v1/chat/forget/<own identity>. */
    static JSONObject body(JSONObject auth) throws Exception {
        String id = auth.getString("id"), path = auth.getString("path"), sig = auth.getString("signature");
        if (!id.matches("[0-9a-f]{64}") || !path.equals("/v1/chat/forget/" + id) || !sig.matches("[0-9a-f]{128}")) throw new Exception("Invalid forget authorization");
        return new JSONObject().put("identity", id).put("ts", Long.parseLong(auth.getString("time_ms"))).put("sig", sig);
    }
}
