package org.parano1d.courier;

import static org.junit.Assert.*;

import org.junit.Test;

/** 14 Dec (as iOS 100): Save as profile picture keeps the middle of the art for X's round crop. */
public class ProfilePictureTest {
    @Test public void theLargestCentredSquare() {
        assertArrayEquals(new int[]{0, 0, 800}, ProfilePicture.centreSquare(800, 800));
        assertArrayEquals("wide art: the middle", new int[]{200, 0, 600}, ProfilePicture.centreSquare(1000, 600));
        assertArrayEquals("tall art: the middle", new int[]{0, 150, 300}, ProfilePicture.centreSquare(300, 600));
        assertArrayEquals("odd sizes stay inside", new int[]{0, 0, 1}, ProfilePicture.centreSquare(1, 2));
        try { ProfilePicture.centreSquare(0, 10); fail(); } catch (IllegalArgumentException expected) { }
        assertEquals(400, ProfilePicture.SIZE);
    }
    @Test public void aSafeFileName() {
        assertEquals("Crew #12 profile.png", ProfilePicture.fileName("Crew #12"));
        assertEquals("NFT profile.png", ProfilePicture.fileName("../../"));
        assertEquals("NFT profile.png", ProfilePicture.fileName(null));
        assertFalse(ProfilePicture.fileName("a/b\\c:d").contains("/"));
    }
}
