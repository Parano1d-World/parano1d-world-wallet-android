package org.parano1d.courier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** The iPhone Bluetooth frames (iOS NearbyWire) and long writes from an iPhone. */
public class NearbyBleTest {
    @Test public void aFrameSplitIntoPiecesComesBackWhole() throws Exception {
        byte[] packet = new byte[1500]; Arrays.fill(packet, (byte) 'x');
        byte[] frame = NearbyBle.encode(packet);
        assertEquals(0, frame[0]); assertEquals(0, frame[1]); assertEquals(0x05, frame[2]); assertEquals((byte) 0xDC, frame[3]);
        NearbyBle.FrameDecoder decoder = new NearbyBle.FrameDecoder(); List<byte[]> out = null;
        for (int at = 0; at < frame.length; at += 182) {
            out = decoder.feed(Arrays.copyOfRange(frame, at, Math.min(frame.length, at + 182)));
            if (at + 182 < frame.length) assertTrue(out.isEmpty());
        }
        assertEquals(1, out.size()); assertArrayEquals(packet, out.get(0));
    }
    @Test public void piecesOverFiveHundredTwelveAndBadLengthsAreRefused() throws Exception {
        try { new NearbyBle.FrameDecoder().feed(new byte[513]); fail(); } catch (Exception expected) { }
        try { new NearbyBle.FrameDecoder().feed(new byte[]{0, 0, 0, 0}); fail(); } catch (Exception expected) { }
        try { new NearbyBle.FrameDecoder().feed(new byte[]{0x7f, 0, 0, 0}); fail(); } catch (Exception expected) { }
    }
    @Test public void aLongWriteIsJoinedInOrderUpToFiveHundredTwelveBytes() {
        byte[] piece = "{\"id\":\"abc\"}".repeat(40).getBytes(StandardCharsets.UTF_8); // 480 bytes
        NearbyBle.PreparedWrite parts = new NearbyBle.PreparedWrite();
        for (int at = 0; at < piece.length; at += 182) assertTrue(parts.append(at, Arrays.copyOfRange(piece, at, Math.min(piece.length, at + 182))));
        assertArrayEquals(piece, parts.bytes());
        assertFalse("out of order", new NearbyBle.PreparedWrite().append(10, new byte[5]));
        NearbyBle.PreparedWrite big = new NearbyBle.PreparedWrite();
        assertTrue(big.append(0, new byte[500]));
        assertFalse("over 512 bytes", big.append(500, new byte[13]));
    }
    @Test public void aRefusedPacketIsOfferedAgainAfterTwoMinutes() {
        assertFalse(NearbyBle.stillRefused(null, 1_000));
        assertTrue(NearbyBle.stillRefused(1_000L, 1_000 + 119_000));
        assertFalse(NearbyBle.stillRefused(1_000L, 1_000 + 120_000));
        assertFalse("a clock that moved back never blocks", NearbyBle.stillRefused(5_000L, 1_000));
    }
    @Test public void onlyAnInvalidPacketIsRefused() {
        assertEquals(0x0E, NearbyBle.refusalCode(true));
        assertEquals(0x11, NearbyBle.refusalCode(false));
    }
    @Test public void reconnectWaitsAreCappedAtFiveSeconds() {
        assertEquals(2_000, NearbyBle.backoffMs(1));
        assertEquals(4_000, NearbyBle.backoffMs(2));
        assertEquals(5_000, NearbyBle.backoffMs(3));
        assertEquals(5_000, NearbyBle.backoffMs(40));
    }
    @Test public void aQuietLinkIsCheckedAndASilentOneDropped() {
        assertFalse(NearbyBle.linkCheckDue(1_000, 0, 1_000 + 9_000));
        assertTrue(NearbyBle.linkCheckDue(1_000, 0, 1_000 + 10_000));
        assertFalse("one check at a time", NearbyBle.linkCheckDue(1_000, 11_000, 30_000));
        assertFalse(NearbyBle.linkDead(0, 50_000));
        assertFalse(NearbyBle.linkDead(10_000, 15_000));
        assertTrue(NearbyBle.linkDead(10_000, 15_001));
    }
}
