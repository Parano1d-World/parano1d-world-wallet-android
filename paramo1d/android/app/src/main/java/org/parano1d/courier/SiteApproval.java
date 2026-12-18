package org.parano1d.courier;

/**
 * The extra step for a transfer a website asked for (rule 4, 11 Dec; changed 15 Dec as iOS 104). A site's name is
 * claimed, not proven, so a transfer to anyone else needs the key passphrase (when one is set) or the last 4
 * characters of the recipient typed on the review. Tokens that stay at this wallet's own address (a stake, or a
 * plain move to itself) never leave the wallet, so they skip the last-4 step; the passphrase is still asked when set.
 */
final class SiteApproval {
    private SiteApproval() { }

    static boolean needsLast4(boolean siteAsked, boolean keyPassphraseSet, String to, String ownAddress) {
        if (!siteAsked || keyPassphraseSet) return false;
        return to == null || ownAddress == null || ownAddress.isEmpty() || !to.equals(ownAddress);
    }

    /** 17 Dec (§2): a payment a site asks for above the per-site limit (500 NOID) needs its own confirmation. */
    static final java.math.BigInteger SITE_LIMIT_MICRO = java.math.BigInteger.valueOf(500_000_000L);
    static boolean overSiteLimit(java.math.BigInteger micro) { return micro != null && micro.compareTo(SITE_LIMIT_MICRO) > 0; }

    static boolean last4Matches(String to, String typed) {
        if (to == null || typed == null || to.length() < 4) return false;
        return typed.trim().equalsIgnoreCase(to.substring(to.length() - 4));
    }
}
