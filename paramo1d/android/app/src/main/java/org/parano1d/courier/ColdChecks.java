package org.parano1d.courier;

import java.util.Collection;
import java.util.Set;

/**
 * Cold wallet "Go fully offline" rules (iOS 92/290, 13 Dec 2026). Pure, so they are unit-tested without a phone.
 *  - Only a real link is a way out: Wi-Fi, cellular, Ethernet, USB, Bluetooth tethering or satellite. A network that
 *    is only a VPN tunnel (for example a kill switch kept up in Airplane mode) with nothing under it counts as offline.
 *    With a real link up, a VPN changes nothing: still online. Unknown capabilities count as online (fail closed).
 *  - Bluetooth: "off" when absent or off; "off_app" when it is on but this app isn't allowed to use it (Android 12+
 *    with Nearby devices refused); "on" otherwise; "unknown" when the phone won't say (never passes).
 */
final class ColdChecks {
    private ColdChecks() { }
    // NetworkCapabilities.TRANSPORT_*: cellular 0, wifi 1, bluetooth 2, ethernet 3, vpn 4, wifi aware 5, lowpan 6,
    // usb 8, thread 9, satellite 10. Wi-Fi Aware, LoWPAN and Thread are local radios: also counted as a way out.
    static final int VPN = 4;

    /** Each entry is one network's transports; null means that network's capabilities couldn't be read. */
    static boolean online(Collection<Set<Integer>> networks) {
        if (networks == null) return true;
        for (Set<Integer> transports : networks) {
            if (transports == null) return true;
            for (int t : transports) if (t != VPN) return true;
        }
        return false;
    }

    /** enabled: null when the phone won't say. appAllowed: this app may use Bluetooth (always true before Android 12). */
    static String bluetooth(boolean present, Boolean enabled, boolean appAllowed) {
        if (!present) return "off";
        if (enabled == null) return "unknown";
        if (!enabled) return "off";
        return appAllowed ? "on" : "off_app";
    }

    static boolean offline(boolean online, String bluetooth) {
        return !online && ("off".equals(bluetooth) || "off_app".equals(bluetooth));
    }
}
