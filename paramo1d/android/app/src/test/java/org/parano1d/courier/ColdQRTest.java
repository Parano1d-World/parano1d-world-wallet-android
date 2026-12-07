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

    /** FROZEN (the design notes): the same values as iOS testColdQRFormatOneIsFrozen.
     *  If this ever fails, do NOT edit the expected values: the change belongs in a new format number. */
    @Test public void coldQRFormatOneIsFrozen() throws Exception {
        byte[] body = new byte[1000]; for (int i = 0; i < 1000; i++) body[i] = (byte) ((i * 7 + 3) % 256);
        List<String> frames = ColdQR.frames(body, "0a1b2c3d");
        assertEquals(3, frames.size());
        assertTrue(frames.get(0).startsWith("P1C1/0a1b2c3d/1/3/HpvDjL+GC57DGRiwZfm1JHbFSaeC4OeZC+2M44aNI3"));
        assertEquals("1d942532ab2bcbb33d013853bab5e7c17bd9f1bb1c929c22c375a9f7e49eeb35",
            ColdQR.hex(java.security.MessageDigest.getInstance("SHA-256").digest(String.join("\n", frames).getBytes(StandardCharsets.UTF_8))));
        // A frame written by any format-1 build, as text, must always read back.
        ColdQR.Assembler reader = new ColdQR.Assembler();
        assertEquals(ColdQR.Assembler.DONE, reader.add("P1C1/11111111/1/1/kH0ykBbfG2NC878oeuy/IAbE3y4BrJ6AIrmL7Wl+dadjb2xkLXYx"));
        assertArrayEquals("cold-v1".getBytes(StandardCharsets.UTF_8), reader.body);
        assertEquals("P1C1", ColdQR.TAG); assertEquals(420, ColdQR.CHUNK); assertEquals(1, ColdQR.FORMAT);
        boolean speaksOne = false; for (int v : ColdQR.SPEAKS) speaksOne |= v == 1; assertTrue("every build must keep speaking format 1", speaksOne);
        // Format-1 messages exactly as an older phone writes them, with and without fields added later.
        byte[] address = "{\"v\":1,\"kind\":\"address\",\"address\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        assertEquals("x", ColdQR.message(address, "address").getString("address"));
        assertNotNull(ColdQR.message("{\"v\":1,\"kind\":\"address\",\"address\":\"x\",\"speaks\":[1,2],\"extra\":true}".getBytes(StandardCharsets.UTF_8), "address"));
        assertNotNull(ColdQR.message("{\"v\":1,\"kind\":\"signed\",\"session\":\"0a1b2c3d\",\"txid\":\"t\",\"intent\":\"AA==\"}".getBytes(StandardCharsets.UTF_8), "signed"));
        assertTrue(!ColdQR.newer(address));
        byte[] future = "{\"v\":2,\"kind\":\"address\",\"address\":\"x\"}".getBytes(StandardCharsets.UTF_8);
        assertNull(ColdQR.message(future, "address")); assertTrue(ColdQR.newer(future));
        // Version choice: an older signer announces nothing; an unknown newer format is never chosen.
        assertEquals(1, ColdQR.agreed(null)); assertEquals(1, ColdQR.agreed(new org.json.JSONArray("[1,2]"))); assertEquals(1, ColdQR.agreed(new org.json.JSONArray("[2]")));
        assertEquals("[1]", ColdQR.speaks().toString());
    }
}
