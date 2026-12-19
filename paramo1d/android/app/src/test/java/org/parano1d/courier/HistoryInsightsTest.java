package org.parano1d.courier;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 17 Dec: real mainnet answers from /api/explorer/tx (public chain data): a token buy, an NFT sale and a deposit. */
public class HistoryInsightsTest {
    static final String ME = "o1fixtureownwallet00000000000000000000000000000000000000000000";
    static final String BUY = "951ac9819eeb2718e0a4c4c1f5b1d2d71bd62d8f9bb39b9c9459135439fbec5b";
    static final String SALE = "629fc94559867bc43a97656165b0383b8eb7d4cebb28cee7bc285449d37a03ea";
    static final String DEPOSIT = "7e814ba88dba05fe14dee839a4089e1506fb2e2c117ca274bcebe25f00b58701";

    static JSONObject fixture(String txid) throws Exception {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(HistoryInsightsTest.class.getResourceAsStream("/history-fixtures-1217.jsonl"), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) { JSONObject o = new JSONObject(line); if (txid.equals(o.getJSONObject("tx").getString("txid"))) return o; }
        }
        throw new AssertionError("no fixture " + txid);
    }

    @Test public void aTokenBuyIsNotADeposit() throws Exception {
        JSONObject i = HistoryInsights.classify(fixture(BUY), ME, BUY, 1308122200L, 0L);
        assertEquals("token_buy", i.getString("kind"));
        assertEquals("50000000", i.getString("paid_micro"));
        assertEquals("9800", i.getString("fee_micro"));
        assertEquals("1308122200", i.getString("change_micro"));
        assertEquals("1358132000", i.getString("coin_micro"));
        assertEquals("50009800", i.getString("net_micro"));
        assertFalse("the market is never named as the sender", i.has("from"));
    }

    @Test public void anNftSaleIsTheBuyersPayment() throws Exception {
        JSONObject i = HistoryInsights.classify(fixture(SALE), ME, SALE, 33100000L, 0L);
        assertEquals("nft_sale", i.getString("kind"));
        assertEquals("33100000", i.getString("price_micro"));
        assertEquals("o1ksxzdyhg5s4w4wznua9qjw3rj2grvgk023dhhnzngzewqf6krvesj9gw8k", i.getString("buyer"));
        assertEquals(i.getString("buyer"), i.getString("from"));
        assertEquals(602508L, i.getLong("listing_slot"));
        assertEquals(394749L, i.getLong("height"));
        assertEquals("33000000", i.getString("change_micro"));
    }

    @Test public void aDepositStaysAPlainReceivedWithItsSender() throws Exception {
        JSONObject i = HistoryInsights.classify(fixture(DEPOSIT), ME, DEPOSIT, 1518180200L, 0L);
        assertEquals("plain", i.getString("kind"));
        assertEquals("o1hk70wqcqkxjx7stha3xaz8g0mz7akz2wzf49z2dwce3wxmy2jveqqnx9sy", i.getString("from"));
    }

    @Test public void anyCheckFailingLeavesItPlain() throws Exception {
        // Change not equal to the received amount, one NOID off in the coin, a spent row, another txid, a second payout.
        assertEquals("plain", HistoryInsights.classify(fixture(BUY), ME, BUY, 1308122201L, 0L).getString("kind"));
        JSONObject off = fixture(BUY); off.getJSONArray("inputs").getJSONObject(1).put("amountMicro", 1358132001L);
        assertEquals("plain", HistoryInsights.classify(off, ME, BUY, 1308122200L, 0L).getString("kind"));
        assertEquals("plain", HistoryInsights.classify(fixture(SALE), ME, SALE, 33100000L, 5L).getString("kind"));
        assertNull(HistoryInsights.classify(fixture(SALE), ME, BUY, 33100000L, 0L));
        JSONObject twice = fixture(SALE); twice.getJSONArray("outputs").getJSONObject(2).put("owner", ME);
        assertEquals("plain", HistoryInsights.classify(twice, ME, SALE, 33100000L, 0L).getString("kind"));
        JSONObject noRecord = fixture(SALE); noRecord.getJSONArray("inputs").getJSONObject(0).put("amountMicro", 100001L);
        assertEquals("plain", HistoryInsights.classify(noRecord, ME, SALE, 33100000L, 0L).getString("kind"));
        JSONObject mine = fixture(SALE); mine.getJSONObject("tx").put("inputOwner", ME);
        JSONObject own = HistoryInsights.classify(mine, ME, SALE, 33100000L, 0L);
        assertEquals("plain", own.getString("kind")); assertFalse("this wallet is never its own sender", own.has("from"));
        JSONObject bad = new JSONObject().put("ok", false);
        assertNull(HistoryInsights.classify(bad, ME, SALE, 1, 0));
    }

    @Test public void aListingIsTiedOnlyByItsSlotAtAnEarlierBlock() throws Exception {
        String root = "ab".repeat(32);
        JSONObject answer = new JSONObject().put("ok", true).put("root", root)
            .put("matches", new JSONArray().put(new JSONObject().put("txid", "cd".repeat(32)).put("height", 390000).put("n", 1).put("slot", 602508)));
        assertTrue(HistoryInsights.listingMatches(answer, root, 602508, 394749));
        assertFalse("another slot", HistoryInsights.listingMatches(answer, root, 602509, 394749));
        assertFalse("created at or after the sale", HistoryInsights.listingMatches(answer, root, 602508, 390000));
        assertFalse("an answer for another root", HistoryInsights.listingMatches(answer, "ef".repeat(32), 602508, 394749));
        assertFalse(HistoryInsights.listingMatches(new JSONObject().put("ok", false), root, 602508, 394749));
    }
    /** 17 Dec (kit 0108): the explorer may count this wallet's own listing record or coin as spent. */
    @Test public void kit0108SpentAmountsStillClassify() throws Exception {
        assertTrue(HistoryInsights.candidate(5, 0, false));
        assertTrue(HistoryInsights.candidate(5, 100000, false));
        assertFalse(HistoryInsights.candidate(5, 100001, false));
        assertTrue(HistoryInsights.candidate(5, 9_000_000, true));
        assertFalse(HistoryInsights.candidate(0, 0, true));
        JSONObject sale = HistoryInsights.classify(fixture(SALE), ME, SALE, 33100000L, 100000L);
        assertEquals("nft_sale", sale.getString("kind"));
        assertEquals("33000000", sale.getString("change_micro"));
        assertEquals("plain", HistoryInsights.classify(fixture(SALE), ME, SALE, 33100000L, 99999L).getString("kind"));
        JSONObject buy0 = HistoryInsights.classify(fixture(BUY), ME, BUY, 1308122200L, 0L);
        long coin = Long.parseLong(buy0.getString("coin_micro"));
        assertEquals("token_buy", HistoryInsights.classify(fixture(BUY), ME, BUY, 1308122200L, coin, true).getString("kind"));
        assertEquals("plain", HistoryInsights.classify(fixture(BUY), ME, BUY, 1308122200L, coin - 1, true).getString("kind"));
        assertEquals("plain", HistoryInsights.classify(fixture(BUY), ME, BUY, 1308122200L, coin, false).getString("kind"));
    }
    /** 18 Dec (kit 0112): an NFT this wallet bought from a listing, checked against the transaction body. */
    @Test public void nftBuyIsCheckedAgainstTheBody() throws Exception {
        String tx = "b0".repeat(32), seller = HistoryInsights.MARKET.replace("zd5kxq", "zd5kxq"), root = "a1".repeat(32), coll = "c2".repeat(32), hash = "d3".repeat(32);
        // A seller that is a valid address and not this wallet.
        seller = "o1ksxzdyhg5s4w4wznua9qjw3rj2grvgk023dhhnzngzewqf6krvesj9gw8k";
        java.util.function.Supplier<JSONObject> body = () -> { try { return new JSONObject().put("ok", true)
            .put("tx", new JSONObject().put("txid", tx).put("height", 401000).put("feeMicro", 9800).put("inputOwner", ME))
            .put("inputs", new org.json.JSONArray().put(new JSONObject().put("amountMicro", 100000).put("slot", 3)).put(new JSONObject().put("amountMicro", 40000000).put("slot", 0)))
            .put("outputs", new org.json.JSONArray().put(new JSONObject().put("owner", ME).put("amountMicro", 0))
                .put(new JSONObject().put("owner", "o1ksxzdyhg5s4w4wznua9qjw3rj2grvgk023dhhnzngzewqf6krvesj9gw8k").put("amountMicro", 33100000))
                .put(new JSONObject().put("owner", ME).put("amountMicro", 6990200))); } catch (Exception e) { throw new RuntimeException(e); } };
        JSONObject sale = new JSONObject().put("listing_root", root).put("collection_id", coll).put("serial", "12").put("metadata_hash", hash).put("ask_micro", "33000000").put("seller", seller);
        JSONObject b = HistoryInsights.classifyBuy(body.get(), ME, tx, 6990200L, 40100000L, sale);
        assertEquals("nft_buy", b.getString("kind"));
        assertEquals("33000000", b.getString("price_micro"));
        assertEquals("33109800", b.getString("total_micro"));
        assertEquals("9800", b.getString("fee_micro"));
        assertEquals(3, b.getLong("listing_slot"));
        assertEquals(401000, b.getLong("height"));
        assertEquals("12", b.getString("serial"));
        assertNull(HistoryInsights.classifyBuy(body.get(), ME, tx, 40100000L, 6990200L, sale));                                  // net positive
        assertNull(HistoryInsights.classifyBuy(body.get(), ME, tx, 6990200L, 40100000L, new JSONObject(sale.toString()).put("seller", ME)));  // seller is me
        assertNull(HistoryInsights.classifyBuy(body.get(), ME, tx, 6990200L, 40100000L, new JSONObject(sale.toString()).put("listing_root", "x")));
        JSONObject noAsset = body.get(); noAsset.getJSONArray("outputs").getJSONObject(0).put("owner", seller);
        assertNull(HistoryInsights.classifyBuy(noAsset, ME, tx, 6990200L, 40100000L, sale));                                        // the NFT didn't come here
        JSONObject noListing = body.get(); noListing.getJSONArray("inputs").getJSONObject(0).put("amountMicro", 200000);
        assertNull(HistoryInsights.classifyBuy(noListing, ME, tx, 6990200L, 40100000L, sale));                                       // no listing record
        assertNull(HistoryInsights.classifyBuy(body.get(), ME, "ff".repeat(32), 6990200L, 40100000L, sale));                         // another tx
        // The body's own nftSale when the row has none.
        JSONObject own = body.get(); own.put("nftSale", new JSONObject().put("listingRoot", root).put("collectionId", coll).put("serial", 12).put("metadataHash", hash).put("askMicro", "33000000").put("seller", seller));
        assertEquals("nft_buy", HistoryInsights.classifyBuy(own, ME, tx, 6990200L, 40100000L, null).getString("kind"));
        // The listing must be older and in the purchase's listing slot.
        JSONObject out = new JSONObject().put("ok", true).put("root", root).put("matches", new org.json.JSONArray().put(new JSONObject().put("slot", 3).put("height", 400000)));
        assertTrue(HistoryInsights.listingMatches(out, root, 3, 401000));
        assertFalse(HistoryInsights.listingMatches(out, root, 2, 401000));
        assertFalse(HistoryInsights.listingMatches(out, root, 3, 400000));
    }
}
