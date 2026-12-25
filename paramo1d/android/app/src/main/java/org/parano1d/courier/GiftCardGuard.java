package org.parano1d.courier;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 24 Dec 2026 (the design notes §3): a gift card can now hold an NFT (a
 * Parano1d name sent as a gift card). This phone's claim and take back move only NOID, which would leave the NFT on the
 * card with nothing left to pay for moving it. Until the claim moves NFTs first, a card that holds any NFT is never
 * swept here. A check that can't be made is "unknown", never "clean": the claim waits.
 */
final class GiftCardGuard {
    private GiftCardGuard() { }
    static final String UNKNOWN = "Couldn't check whether this card also holds a name or another NFT. Nothing was moved. Open the NFTs tab once so this phone can check, or try again in a moment.";

    /** The NFTs this phone's own verified State shows on the card; null when that State isn't set up on this phone. */
    static JSONArray verifiedNfts(JSONObject assets, String card) {
        if (assets == null || !assets.optBoolean("installed")) return null;
        JSONObject holdings = assets.optJSONObject("holdings"); JSONArray items = holdings == null ? null : holdings.optJSONArray("items"), out = new JSONArray();
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null && "nft".equals(item.optString("type")) && card.equals(item.optString("owner"))) out.put(item);
        }
        return out;
    }

    /**
     * The website's name pointer for the card address (/api/names/by-address/&lt;card&gt;), used only when the phone has no
     * verified State: "" = it answered and the card has no name, a name = it holds one, null = no usable answer.
     */
    static String pointerName(int code, byte[] body) {
        JSONObject json;
        try { json = new JSONObject(new String(body == null ? new byte[0] : body, java.nio.charset.StandardCharsets.UTF_8)); } catch (Exception notJson) { return null; }
        if (json.optBoolean("unavailable")) return null; // website kit 0134: the names service couldn't be asked
        if (code == 200) {
            String name = json.optString("name").trim().toLowerCase(java.util.Locale.ROOT);
            if (name.startsWith("@")) name = name.substring(1);
            if (name.isEmpty() || json.isNull("name")) return "";
            return name.matches("[a-z0-9._-]{1,64}") ? name : null;
        }
        return code == 404 ? "" : null; // a JSON "not found" is an answer; an outage page or another error is not
    }

    /**
     * The website's holdings for the card address (/api/explorer/holdings?id=&lt;card&gt;): how many of its "assets" are
     * NFTs. null = no usable answer (not 200, not JSON, or no "assets" list). Used only when the phone has no verified State.
     */
    static Integer explorerNftCount(int code, byte[] body) {
        if (code != 200) return null;
        JSONObject json;
        try { json = new JSONObject(new String(body == null ? new byte[0] : body, java.nio.charset.StandardCharsets.UTF_8)); } catch (Exception notJson) { return null; }
        JSONArray assets = json.optJSONArray("assets");
        if (assets == null || json.optBoolean("unavailable")) return null;
        int n = 0;
        for (int i = 0; i < assets.length(); i++) { JSONObject a = assets.optJSONObject(i); if (a != null && "nft".equals(a.optString("type"))) n++; }
        return n;
    }

    /**
     * What gift_check adds to its answer. The phone's verified State decides when it is set up. Without it, the website's
     * holdings list must have answered: the name pointer alone can't clear a card (before website kit 0134 an outage reads
     * as "no name", and it never sees other NFTs or private names). Any source that shows an NFT stops the sweep.
     * Throws UNKNOWN when nothing could say the card is clean.
     */
    static JSONObject verdict(JSONArray verified, String pointer, Integer explorerNfts) throws Exception {
        JSONObject out = new JSONObject();
        int count = Math.max(verified == null ? 0 : verified.length(), explorerNfts == null ? 0 : explorerNfts);
        boolean named = pointer != null && !pointer.isEmpty();
        if (named) count = Math.max(1, count);
        if (count == 0 && verified == null && explorerNfts == null) throw new Exception(UNKNOWN);
        out.put("holds_nft", count > 0).put("nft_count", count);
        if (named) out.put("nft_name", pointer);
        if (verified != null && verified.length() > 0) { JSONObject first = verified.getJSONObject(0); out.put("nft_collection", first.optString("collection_id")).put("nft_serial", first.optString("serial")).put("nft_metadata_hash", first.optString("metadata_hash")); }
        return out;
    }
}
