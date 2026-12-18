package org.parano1d.courier;

import org.junit.Test;
import static org.junit.Assert.*;

public class SiteApprovalTest {
    static final String ME = "o1me0000000000000000000000000000abcd", OTHER = "o1other00000000000000000000000000wxyz";

    @Test public void aSiteTransferToSomeoneElseNeedsTheLast4WithoutAPassphrase() {
        assertTrue(SiteApproval.needsLast4(true, false, OTHER, ME));
        assertFalse("the passphrase is asked instead", SiteApproval.needsLast4(true, true, OTHER, ME));
        assertFalse("the phone's own sends never had it", SiteApproval.needsLast4(false, false, OTHER, ME));
    }

    @Test public void tokensStayingInThisWalletSkipTheLast4() {
        assertFalse("a stake, or a move to itself", SiteApproval.needsLast4(true, false, ME, ME));
    }

    @Test public void anUnknownOwnAddressNeverSkipsIt() {
        assertTrue(SiteApproval.needsLast4(true, false, ME, ""));
        assertTrue(SiteApproval.needsLast4(true, false, ME, null));
        assertTrue(SiteApproval.needsLast4(true, false, null, ME));
        assertTrue("a different case is a different address", SiteApproval.needsLast4(true, false, ME.toUpperCase(), ME));
    }

    @Test public void last4() {
        assertTrue(SiteApproval.last4Matches(OTHER, " WXYZ "));
        assertFalse(SiteApproval.last4Matches(OTHER, "wxy"));
        assertFalse(SiteApproval.last4Matches("abc", "abc"));
        assertFalse(SiteApproval.last4Matches(null, "wxyz"));
    }

    @Test public void aSitesPaymentAboveFiveHundredNoidNeedsItsOwnConfirmation() {
        assertFalse(SiteApproval.overSiteLimit(new java.math.BigInteger("500000000")));
        assertTrue(SiteApproval.overSiteLimit(new java.math.BigInteger("500000001")));
        assertFalse(SiteApproval.overSiteLimit(null));
    }
}
