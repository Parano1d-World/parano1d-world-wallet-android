package org.parano1d.courier;

/**
 * 14 Dec (as iOS 100): "Save as profile picture" for X. A square 400 × 400 image of the largest centred square of the
 * art, so X's round crop keeps the middle. Made on the phone; nothing is uploaded.
 */
final class ProfilePicture {
    private ProfilePicture() {}
    static final int SIZE = 400;

    /** The largest centred square of a width × height picture: {left, top, side}. */
    static int[] centreSquare(int width, int height) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("Image has no size.");
        int side = Math.min(width, height);
        return new int[]{(width - side) / 2, (height - side) / 2, side};
    }

    /** A safe file name: the NFT's name with only plain characters, then " profile.png". */
    static String fileName(String name) {
        String clean = name == null ? "" : name.replaceAll("[^A-Za-z0-9 #._-]", "").replaceAll("^[ .]+", "").trim();
        if (clean.length() > 60) clean = clean.substring(0, 60).trim();
        return (clean.isEmpty() ? "NFT" : clean) + " profile.png";
    }
}
