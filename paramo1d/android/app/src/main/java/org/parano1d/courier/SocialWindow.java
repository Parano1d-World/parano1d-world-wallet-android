package org.parano1d.courier;

/**
 * 17 Dec 2026 (owner: "24,7,30,90,all"; the design notes): the Social ranges the phone
 * may ask the website for, and what to ask in turn. 90d is tried first, then all while the website still refuses 90d
 * (collection began 10 Dec 2026, so they're the same until then). 6w stays accepted for older screens.
 */
final class SocialWindow {
    private SocialWindow() { }

    static boolean valid(String window) {
        return window != null && window.matches("1d|7d|30d|90d|6w|all");
    }

    static String[] attempts(String window) {
        if (!valid(window)) throw new IllegalArgumentException("Unknown window.");
        return "90d".equals(window) ? new String[]{"90d", "all"} : new String[]{window};
    }
}
