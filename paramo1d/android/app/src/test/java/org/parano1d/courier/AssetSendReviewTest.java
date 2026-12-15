package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

/**
 * 14 Dec: the review waiting for approval must survive between "prepare" and "approve". Each chain step gets a fresh
 * snapshot of the wallet data, so it is kept in memory, for the wallet that prepared it, and taken once.
 */
public class AssetSendReviewTest {
    static final String A = "o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759";
    static final String B = "o1nlk24kspy066fhe68kukqmjv6du082utgsld48ns74mp9ar7f8dq3cndeu";
    private static JSONObject snapshot(String owner) throws Exception { return new JSONObject().put("profile", new JSONObject().put("address", owner)); }
    @After public void clear() { AssetSend.forget(); }

    @Test public void aReviewSurvivesIntoTheNextSnapshotAndIsTakenOnce() throws Exception {
        AssetSend.keep(snapshot(A), new JSONObject().put("review_hash", "h1"));
        JSONObject approveSnapshot = snapshot(A); // a new snapshot, as each chain step gets
        assertNotNull(AssetSend.take(approveSnapshot, "h1"));
        assertNull("taken once", AssetSend.take(snapshot(A), "h1"));
    }

    @Test public void anotherHashLeavesTheReviewWaiting() throws Exception {
        AssetSend.keep(snapshot(A), new JSONObject().put("review_hash", "h1"));
        assertNull(AssetSend.take(snapshot(A), "h2"));
        assertNull(AssetSend.take(snapshot(A), null));
        assertNotNull(AssetSend.take(snapshot(A), "h1"));
    }

    @Test public void anotherWalletCannotApproveIt() throws Exception {
        AssetSend.keep(snapshot(A), new JSONObject().put("review_hash", "h1"));
        assertNull(AssetSend.take(snapshot(B), "h1"));
        assertNull("and it is dropped", AssetSend.take(snapshot(A), "h1"));
    }

    @Test public void lockingForgetsIt() throws Exception {
        AssetSend.keep(snapshot(A), new JSONObject().put("review_hash", "h1"));
        AssetSend.forget();
        assertNull(AssetSend.take(snapshot(A), "h1"));
    }
}
