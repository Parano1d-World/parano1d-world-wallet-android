package org.parano1d.courier;

import static org.junit.Assert.*;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;

/** iOS 92/290 (13 Dec): a VPN tunnel with nothing under it is offline; Bluetooth this app can't use is off for this app. */
public class ColdChecksTest {
    private static Set<Integer> t(Integer... transports) { return new HashSet<>(Arrays.asList(transports)); }

    @Test public void onlyARealLinkIsAWayOut() {
        assertFalse("no networks", ColdChecks.online(Collections.emptyList()));
        assertFalse("a kill-switch VPN tunnel alone in Airplane mode", ColdChecks.online(List.of(t(4))));
        assertFalse("a network with no transports", ColdChecks.online(List.of(t())));
        assertTrue("Wi-Fi", ColdChecks.online(List.of(t(1))));
        assertTrue("cellular", ColdChecks.online(List.of(t(0))));
        assertTrue("Ethernet", ColdChecks.online(List.of(t(3))));
        assertTrue("USB", ColdChecks.online(List.of(t(8))));
        assertTrue("Bluetooth tethering", ColdChecks.online(List.of(t(2))));
        assertTrue("a VPN over Wi-Fi is still online", ColdChecks.online(List.of(t(4, 1))));
        assertTrue("a VPN plus a separate cellular network", ColdChecks.online(List.of(t(4), t(0))));
        assertTrue("capabilities unreadable: fail closed", ColdChecks.online(Collections.singletonList(null)));
        assertTrue("no list: fail closed", ColdChecks.online(null));
    }

    @Test public void bluetoothThisAppCantUseIsOffForThisApp() {
        assertEquals("off", ColdChecks.bluetooth(false, null, false));
        assertEquals("off", ColdChecks.bluetooth(true, false, true));
        assertEquals("off", ColdChecks.bluetooth(true, false, false));
        assertEquals("on", ColdChecks.bluetooth(true, true, true));
        assertEquals("off_app", ColdChecks.bluetooth(true, true, false));
        assertEquals("unknown", ColdChecks.bluetooth(true, null, true));
        assertTrue(ColdChecks.offline(false, "off"));
        assertTrue(ColdChecks.offline(false, "off_app"));
        assertFalse(ColdChecks.offline(false, "on"));
        assertFalse("can't tell never passes", ColdChecks.offline(false, "unknown"));
        assertFalse(ColdChecks.offline(true, "off"));
    }
}
