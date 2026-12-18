// 17 Dec (handoff-all-1217-history-nft-sales-and-token-buys, owner: every kind of transaction gets good visuals):
// explorer-reported rows, a token buy that is not a deposit, NFT sales with their art when tied to a saved listing,
// and the row line "time · who" (a name, else a short address; never the transaction ID).
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const BUY = '951ac9819eeb2718e0a4c4c1f5b1d2d71bd62d8f9bb39b9c9459135439fbec5b', SALE = '629fc94559867bc43a97656165b0383b8eb7d4cebb28cee7bc285449d37a03ea';
const OLD_SALE = '17a44b5e4e95b86c1f49ca62fdbf5b47e57c9c73b8afc02bdcbfe60410db20f5', DEPOSIT = '7e814ba88dba05fe14dee839a4089e1506fb2e2c117ca274bcebe25f00b58701';
const OUT = '87e29904' + '0'.repeat(56), BUYER = 'o1ksxzdyhg5s4w4wznua9qjw3rj2grvgk023dhhnzngzewqf6krvesj9gw8k', SAFETRADE = 'o1hk70wqcqkxjx7stha3xaz8g0mz7akz2wzf49z2dwce3wxmy2jveqqnx9sy';
const ROOT = 'ab'.repeat(32);
(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await bridge(page);
    await page.addInitScript((f) => {
      window.testKeepHome = true; window.testCalls = [];
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded); window.testCalls.push(r);
        const reply = result => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
        if (r.op === 'asset_pending') return reply({ entries: [] });
        if (r.op === 'assets') return reply({ installed: true, holdings: { height: 400000, items: [], collections: [{ collection_id: 'c1', metadata_hash: 'collhash' }] },
          listings: { items: [{ type: 'listing', root: f.ROOT, collection_id: 'c1', serial: '12', seller: state?.profile?.address, ask_micronoid: '33100000', metadata_hash: 'nfthash' }] }, markets: { items: [] } });
        if (r.op === 'asset_media') return reply(r.hash === 'collhash' ? { name: 'Cool Cats' } : { name: 'Cool Cat 12', thumbnail: 'data:image/gif;base64,R0lGODlhAQABAAAAACw=' });
        if (r.op === 'block_times') return reply({ times: Object.fromEntries(r.heights.map(h => [h, 1797000000 + h])) });
        if (r.op === 'history_insights') {
          window.sentListings = r.listings;
          const me = state.profile.address;
          return reply({ address: me, rows: [
            { txid: f.BUY, height: 398458, received_micro: '1308122200', spent_micro: '0', insight: { kind: 'token_buy', paid_micro: '50000000', fee_micro: '9800', change_micro: '1308122200', coin_micro: '1358132000', net_micro: '50009800' } },
            { txid: f.SALE, height: 394749, received_micro: '33100000', spent_micro: '0', insight: { kind: 'nft_sale', price_micro: '33100000', buyer: f.BUYER, from: f.BUYER, listing_slot: 602508, height: 394749,
              collection_id: 'c1', serial: '12', metadata_hash: 'nfthash', collection_hash: 'collhash', listing_root: f.ROOT } },
            { txid: f.OLD_SALE, height: 372774, received_micro: '33100000', spent_micro: '0', insight: { kind: 'nft_sale', price_micro: '33100000', buyer: f.BUYER, from: f.BUYER, listing_slot: 602547, height: 372774 } },
            { txid: f.DEPOSIT, height: 383195, received_micro: '1518180200', spent_micro: '0', insight: { kind: 'plain', from: f.SAFETRADE } },
            { txid: f.OUT, height: 376929, received_micro: '44984800', spent_micro: '49993800' }] });
        }
        return base(id, encoded);
      };
    }, { BUY, SALE, OLD_SALE, DEPOSIT, OUT, BUYER, SAFETRADE, ROOT });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.evaluate(() => { testState.chain = { height: 400000, balance: '1.000000' }; testState.backup_saved = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.waitForFunction(() => !!assetState.data);
    const saved = await page.evaluate(() => OwnListings.list(state.profile.address));
    assert.equal(saved.length, 1); assert.equal(saved[0].root, 'ab'.repeat(32)); assert.equal(saved[0].collection_hash, 'collhash');
    checks.push('Listings memory: this wallet’s verified listings are saved on the phone (root, collection, serial, ask, picture hashes)');

    await page.evaluate(() => showHistory());
    await page.waitForFunction((t) => !!document.querySelector(`#history-list [data-txid="${t}"]`), BUY);
    assert.equal((await page.evaluate(() => window.sentListings)).length, 1, 'the saved listings go with the request');
    const rowText = (t) => page.locator(`#history-list [data-txid="${t}"]`).innerText();
    assert.match(await rowText(BUY), /Bought tokens[\s\S]*−50\.009800 NOID/);
    assert.ok(!/1308|Received/.test(await rowText(BUY)), 'a token buy is not a deposit');
    assert.equal(await page.locator(`#history-list [data-txid="${BUY}"] .history-icon.coin`).count(), 1, 'NOID coin icon');
    checks.push('Token buy: “Bought tokens −50.0098 NOID” with the NOID coin, not “Received +1308”');
    await page.click('#history-filter-swaps');
    assert.equal(await page.locator(`#history-list [data-txid="${BUY}"]`).count(), 1, 'under Swaps');
    await page.click('#history-filter-all');
    await page.click(`#history-list [data-txid="${BUY}"]`);
    const buyCard = await page.locator('#modal').innerText();
    for (const line of ['Bought tokens', 'You paid', '50.009800 NOID', 'Paid to the market', '50.000000 NOID', 'Network fee', '0.009800 NOID', 'Change back to you', '1308.122200 NOID', 'Not a deposit', 'Explorer-reported activity'])
      assert.ok(buyCard.includes(line), `token-buy card shows "${line}"`);
    assert.ok(!buyCard.includes('Total increase'));
    await page.screenshot({ path: path.join(output, 'history-token-buy.png') });
    await page.evaluate(() => { $('modal').close(); showHistory(); });
    checks.push('Token-buy card: paid to the market, network fee, change back to you, “Not a deposit…”, explorer-reported');

    await page.locator(`#history-list [data-txid="${SALE}"] img`).waitFor();
    assert.match(await rowText(SALE), /Sold Cool Cats #12[\s\S]*\+33\.100000 NOID/);
    assert.equal(await page.locator(`#history-list [data-txid="${SALE}"] .history-badge`).count(), 1, 'tag badge on the art');
    assert.match(await rowText(OLD_SALE), /NFT sold[\s\S]*\+33\.100000 NOID/, 'no tie, no art: “NFT sold”');
    await page.click(`#history-list [data-txid="${SALE}"]`);
    const saleCard = await page.locator('#modal').innerText();
    for (const line of ['NFT sold', 'You sold Cool Cats #12 for', '33.100000 NOID', 'Sale price received', 'NFT went to', 'The buyer'])
      assert.ok(saleCard.includes(line), `sale card shows "${line}"`);
    await page.screenshot({ path: path.join(output, 'history-nft-sale.png') });
    await page.evaluate(() => { $('modal').close(); showHistory(); });
    checks.push('NFT sale: “Sold Cool Cats #12 +33.1 NOID” with its art and a tag badge; “NFT sold” when not tied; card “You sold … for X NOID”, “Sale price received”, “NFT went to: The buyer”');

    // The row line: time · who. Never a transaction ID.
    const short = (a) => `${a.slice(0, 9)}…${a.slice(-6)}`;
    assert.match(await rowText(SALE), new RegExp(`· ${short(BUYER).replace('…', '\\u2026')}`));
    assert.match(await rowText(DEPOSIT), /^Received[\s\S]*· o1hk70wqc…eqqnx9sy|^Received/);
    assert.ok((await rowText(DEPOSIT)).includes(short(SAFETRADE)), 'a deposit names its sender (short address)');
    assert.ok((await rowText(BUY)).includes(' · Main wallet') || (await rowText(BUY)).includes(' · Your wallet'), 'a token buy is with this wallet');
    assert.match(await rowText(OUT), /^Sent[\s\S]*−5\.009000 NOID/);
    await page.evaluate((s) => { AddressBook.save?.call; state.contacts = [...(state.contacts || []), { name: 'SafeTrade desk', address: s }]; renderHistory(); }, SAFETRADE);
    assert.ok((await rowText(DEPOSIT)).includes('· SafeTrade desk'), 'a known contact by name');
    const all = await page.locator('#history-list').innerText();
    for (const t of [BUY, SALE, OLD_SALE, DEPOSIT]) { assert.ok(!all.includes(t.slice(0, 8)), `no txid on the row line (${t.slice(0, 8)})`); }
    await page.screenshot({ path: path.join(output, 'history-rows.png') });
    checks.push('Row line “time · who”: the buyer or sender by contact name or short address, this wallet for a token buy; never the transaction ID');

    // Parano1d mode: explorer rows are not shown.
    await page.evaluate(() => { state.paranoid_mode = true; renderHistory(); });
    assert.equal(await page.locator(`#history-list [data-txid="${BUY}"]`).count(), 0);
    checks.push('Parano1d mode: no explorer-reported rows');
    assert.deepEqual(errors, []);
    for (const c of checks) console.log('✓ ' + c);
    console.log(`history-insights: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
