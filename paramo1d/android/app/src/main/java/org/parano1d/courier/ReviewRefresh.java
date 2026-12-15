package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/**
 * A new block during the approval steps (14 Dec, as iOS 97/294). When the reviewed parent is no longer the device's
 * verified tip at the final check, the wallet plans the same request again on the new verified tip. It signs that new
 * plan only when the person's approved review and the new review agree on everything except the fields that belong to
 * the block, and the fee is no higher. Otherwise the new review is shown and nothing is signed.
 */
final class ReviewRefresh {
    private ReviewRefresh() {}

    /** Fields that change with the block, not with what the person approved. The fee and debit have their own rule. */
    static final Set<String> BLOCK_BOUND = new HashSet<>(Arrays.asList(
        "parent_hash", "state_root", "txid", "candidate_height", "valid_until", "input_count", "output_count",
        "fee_micronoid", "noid_debit_micronoid"));

    /**
     * True only when the fresh review has the same terms as the approved one: the new fee is at most the approved fee,
     * the NOID debit minus the fee is unchanged, and every other field is identical.
     */
    static boolean sameTerms(JSONObject approved, JSONObject fresh) {
        if (approved == null || fresh == null) return false;
        try {
            BigInteger approvedFee = new BigInteger(approved.getString("fee_micronoid"));
            BigInteger freshFee = new BigInteger(fresh.getString("fee_micronoid"));
            if (freshFee.signum() < 0 || freshFee.compareTo(approvedFee) > 0) return false;
            BigInteger approvedDebit = new BigInteger(approved.getString("noid_debit_micronoid"));
            BigInteger freshDebit = new BigInteger(fresh.getString("noid_debit_micronoid"));
            if (!approvedDebit.subtract(approvedFee).equals(freshDebit.subtract(freshFee))) return false;
            Set<String> keys = new HashSet<>();
            for (Iterator<String> i = approved.keys(); i.hasNext(); ) keys.add(i.next());
            for (Iterator<String> i = fresh.keys(); i.hasNext(); ) keys.add(i.next());
            for (String key : keys) {
                if (BLOCK_BOUND.contains(key)) continue;
                if (!same(approved.opt(key), fresh.opt(key))) return false;
            }
            return true;
        } catch (Exception unreadable) {
            return false;
        }
    }

    static boolean same(Object a, Object b) {
        boolean aNull = a == null || a == JSONObject.NULL, bNull = b == null || b == JSONObject.NULL;
        if (aNull || bNull) return aNull && bNull;
        if (a instanceof JSONObject || b instanceof JSONObject) {
            if (!(a instanceof JSONObject) || !(b instanceof JSONObject)) return false;
            JSONObject x = (JSONObject) a, y = (JSONObject) b;
            if (x.length() != y.length()) return false;
            for (Iterator<String> i = x.keys(); i.hasNext(); ) {
                String key = i.next();
                if (!y.has(key) || !same(x.opt(key), y.opt(key))) return false;
            }
            return true;
        }
        if (a instanceof JSONArray || b instanceof JSONArray) {
            if (!(a instanceof JSONArray) || !(b instanceof JSONArray)) return false;
            JSONArray x = (JSONArray) a, y = (JSONArray) b;
            if (x.length() != y.length()) return false;
            for (int i = 0; i < x.length(); i++) if (!same(x.opt(i), y.opt(i))) return false;
            return true;
        }
        if (a instanceof Number && b instanceof Number) return new java.math.BigDecimal(a.toString()).compareTo(new java.math.BigDecimal(b.toString())) == 0;
        return a.getClass() == b.getClass() && a.equals(b);
    }
}
