package org.parano1d.courier;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/** 14 Dec (as iOS 97/294): what counts as "the same terms" when a block lands during the approval steps. */
public class ReviewRefreshTest {
    private static JSONObject review() throws Exception {
        return new JSONObject().put("parent_hash", "aa").put("state_root", "bb").put("txid", "cc").put("candidate_height", 1001)
            .put("valid_until", 1100).put("input_count", 2).put("output_count", 3).put("kind", "native").put("authority", "noid1me")
            .put("request", new JSONObject().put("action", "transfer_token").put("asset_id", "d3").put("units", "5000000").put("recipient", "noid1me"))
            .put("fee_micronoid", "9000").put("fee_limit_micronoid", JSONObject.NULL).put("noid_debit_micronoid", "9000").put("noid_credit_micronoid", "0")
            .put("asset_id", "d3").put("minimum_output", JSONObject.NULL).put("pending_quote", JSONObject.NULL);
    }

    @Test public void blockBoundFieldsMayChange() throws Exception {
        JSONObject fresh = review().put("parent_hash", "a2").put("state_root", "b2").put("txid", "c2").put("candidate_height", 1002)
            .put("valid_until", 1101).put("input_count", 1).put("output_count", 2);
        assertTrue(ReviewRefresh.sameTerms(review(), fresh));
    }

    @Test public void aLowerFeeIsFineWhenOnlyTheFeeChangesTheDebit() throws Exception {
        assertTrue(ReviewRefresh.sameTerms(review(), review().put("fee_micronoid", "8000").put("noid_debit_micronoid", "8000")));
        assertFalse("debit minus fee changed", ReviewRefresh.sameTerms(review(), review().put("fee_micronoid", "8000")));
    }

    @Test public void aHigherFeeNeedsANewApproval() throws Exception {
        assertFalse(ReviewRefresh.sameTerms(review(), review().put("fee_micronoid", "9001").put("noid_debit_micronoid", "9001")));
    }

    @Test public void anyOtherChangeNeedsANewApproval() throws Exception {
        assertFalse(ReviewRefresh.sameTerms(review(), review().put("asset_id", "d4")));
        assertFalse(ReviewRefresh.sameTerms(review(), review().put("noid_credit_micronoid", "1")));
        assertFalse(ReviewRefresh.sameTerms(review(), review().put("minimum_output", "5")));
        assertFalse(ReviewRefresh.sameTerms(review(), review().put("authority", "noid1other")));
        assertFalse(ReviewRefresh.sameTerms(review(), review().put("request", review().getJSONObject("request").put("units", "5000001"))));
        assertFalse(ReviewRefresh.sameTerms(review(), review().put("request", review().getJSONObject("request").put("recipient", "noid1other"))));
        assertFalse("a new field", ReviewRefresh.sameTerms(review(), review().put("seller", "noid1x")));
        JSONObject missing = review(); missing.remove("asset_id");
        assertFalse("a missing field", ReviewRefresh.sameTerms(review(), missing));
    }

    @Test public void unreadableReviewsAreNeverTheSame() throws Exception {
        assertFalse(ReviewRefresh.sameTerms(review(), review().put("fee_micronoid", "lots")));
        assertFalse(ReviewRefresh.sameTerms(review(), null));
        JSONObject noFee = review(); noFee.remove("fee_micronoid");
        assertFalse(ReviewRefresh.sameTerms(review(), noFee));
    }
}
