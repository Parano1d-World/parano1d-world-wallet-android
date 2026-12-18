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
}
