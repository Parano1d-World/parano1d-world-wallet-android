package org.parano1d.courier;

import static org.junit.Assert.assertEquals;

import java.math.BigInteger;
import org.junit.Test;

/** iOS 221 alert wording: short recipient and tx ID, trimmed NOID amounts. */
public class WalletAlertsTest {
    @Test public void shortensAddressesAndTransactionIds() {
        assertEquals("o1abc1…9f3d", WalletAlerts.shortAddress("o1abc1" + "x".repeat(30) + "9f3d"));
        assertEquals("8a41c2…e07b", WalletAlerts.shortTx("8a41c2" + "0".repeat(54) + "e07b"));
    }
    @Test public void formatsNoidLikeIos() {
        assertEquals("2", WalletAlerts.noid(BigInteger.valueOf(2_000_000)));
        assertEquals("0.0001", WalletAlerts.noid(BigInteger.valueOf(100)));
        assertEquals("1,250.5", WalletAlerts.noid(BigInteger.valueOf(1_250_500_000)));
        assertEquals("355,400", WalletAlerts.block(355_400));
    }
    /** iOS 236: per-asset switches start from the old combined ones; sends pick the switch of their asset. */
    @Test public void perAssetSwitchesStartFromTheCombinedOnes() {
        assertEquals(WalletAlerts.ASSETS, WalletAlerts.startsFrom(WalletAlerts.TOKENS_IN));
        assertEquals(WalletAlerts.ASSETS, WalletAlerts.startsFrom(WalletAlerts.NFTS_IN));
        assertEquals(WalletAlerts.SENDS, WalletAlerts.startsFrom(WalletAlerts.TOKENS_OUT));
        assertEquals(WalletAlerts.SENDS, WalletAlerts.startsFrom(WalletAlerts.NFT_CHANGES));
        assertEquals(null, WalletAlerts.startsFrom(WalletAlerts.BALANCE));
        assertEquals(WalletAlerts.SENDS, WalletAlerts.sendSwitch("noid"));
        assertEquals(WalletAlerts.TOKENS_OUT, WalletAlerts.sendSwitch("token"));
        assertEquals(WalletAlerts.NFT_CHANGES, WalletAlerts.sendSwitch("nft"));
    }
    /** iOS 236 mistake 6: no "left this wallet" alert within 30 minutes of a send or resend from this phone. */
    @Test public void quietForThirtyMinutesAfterALocalSend() {
        long sent = 1_000_000_000L;
        org.junit.Assert.assertTrue(WalletAlerts.quietAfterLocalSend(sent, sent + 29 * 60_000L));
        org.junit.Assert.assertFalse(WalletAlerts.quietAfterLocalSend(sent, sent + 31 * 60_000L));
        org.junit.Assert.assertFalse(WalletAlerts.quietAfterLocalSend(0, sent));
    }
    /** 17 Dec: "Your NFT sold" — nothing on the first run, nothing already seen, nothing over 3 days old. */
    @Test public void nftSoldOnlyForNewRecentSales() throws Exception {
        org.json.JSONArray rows = new org.json.JSONArray()
            .put(new org.json.JSONObject().put("txid", "a").put("height", 1000).put("insight", new org.json.JSONObject().put("kind", "nft_sale").put("price_micro", "33100000").put("serial", "12")))
            .put(new org.json.JSONObject().put("txid", "b").put("height", 990).put("insight", new org.json.JSONObject().put("kind", "token_buy").put("price_micro", "1")))
            .put(new org.json.JSONObject().put("txid", "c").put("height", 1000 - 8641).put("insight", new org.json.JSONObject().put("kind", "nft_sale").put("price_micro", "5")))
            .put(new org.json.JSONObject().put("txid", "d").put("height", 999).put("insight", new org.json.JSONObject().put("kind", "nft_sale").put("price_micro", "5")));
        assertEquals(0, WalletAlerts.soldToAlert(null, rows, 1000).size());
        java.util.Set<String> seen = new java.util.HashSet<>(java.util.Arrays.asList("d"));
        java.util.List<org.json.JSONObject> out = WalletAlerts.soldToAlert(seen, rows, 1000);
        assertEquals(1, out.size());
        assertEquals("a", out.get(0).getString("txid"));
        assertEquals(0, WalletAlerts.soldToAlert(seen, rows, 0).size());
    }
}
