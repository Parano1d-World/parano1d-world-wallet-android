package org.parano1d.courier;

/**
 * The owner's trading-rules key (the design notes, 12 Dec): the only Ed25519 key whose
 * signed /.well-known/p1w-features.json may switch trading on or off. The same key is pinned on iOS and on the website
 * (FEATURES_KEYS). Files signed by any other key, the test key included, are ignored.
 *
 * Android refuses every trade a website asks for (4200), whatever the file says, so nothing reads this file yet. When
 * Android gets its own swap review, it checks the file against this key only, and a file can only ever switch
 * trading off further, never on where Android refuses it.
 */
final class FeatureRules {
    private FeatureRules() {}
    static final String KEY_HEX = "08ecdfba93da254899c2e45e5b873b71139fe9a764f12a9bd3320cc5eeb1dec2";
}
