package org.parano1d.courier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

/** iOS 61 ColdQR: frame format, any-order assembly, hash check, sessions. */
public class ColdQRTest {
    @Test public void framesRoundTripInAnyOrderAndMatchTheIphoneFormat() throws Exception {
        byte[] body = new byte[3000]; new java.util.Random(7).nextBytes(body);
        List<String> frames = ColdQR.frames(body, "a1b2c3d4");
        assertEquals((3000 + 32 + 419) / 420, frames.size());
        assertTrue(frames.get(0).startsWith("P1C1/a1b2c3d4/1/" + frames.size() + "/"));
        Collections.reverse(frames);
        ColdQR.Assembler assembler = new ColdQR.Assembler(); int step = 0;
        for (String frame : frames) step = assembler.add(frame);
        assertEquals(ColdQR.Assembler.DONE, step);
        assertArrayEquals(body, assembler.body);
    }
    @Test public void damagedOrForeignCodesAreRefused() {
        ColdQR.Assembler assembler = new ColdQR.Assembler();
        assertEquals(ColdQR.Assembler.IGNORED, assembler.add("o1qqqq"));
        assertEquals(ColdQR.Assembler.FAILED, assembler.add("P1C1/zzzz0000/1/1/AAAA"));
        List<String> frames = ColdQR.frames("hello".getBytes(StandardCharsets.UTF_8), "00000000");
        String bad = frames.get(0).substring(0, frames.get(0).length() - 4) + "AAAA";
        assertEquals(ColdQR.Assembler.FAILED, assembler.add(bad));
    }
    @Test public void messagesUseSortedKeysAndVersionOne() throws Exception {
        JSONObject address = new JSONObject().put("v", 1).put("kind", "address").put("address", "o1abc");
        assertEquals("{\"address\":\"o1abc\",\"kind\":\"address\",\"v\":1}", ColdQR.canonical(address));
        ColdQR.Assembler assembler = new ColdQR.Assembler();
        for (String frame : ColdQR.frames(address, "00000000")) assembler.add(frame);
        assertNotNull(ColdQR.message(assembler.body, "address"));
        assertNull(ColdQR.message(assembler.body, "signed"));
    }
}
