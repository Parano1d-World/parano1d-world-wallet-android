// 17 Dec (handoff-all-1217-explain-dust-lookalike-nft-alert, iOS 115): the plain-sentence Explain line on history cards,
// "Explain this transaction" (cards and Explorer lookup), the small-deposits fold, look-alike senders on the row line,
// and kit 0108's "Change to your balance" on an NFT sale.
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const tx = (n) => n.repeat(64 / n.length);
const NFTBUY = tx('9b'), BUY = tx('b1'), SALE = tx('5a'), DUST1 = tx('d1'), DUST2 = tx('d2'), LOOK = tx('1c'), COIN = tx('c0'), REWARD = tx('e7');
const MARKET = 'o1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqzd5kxq';
const FUND = 'o1r3djxaz54k47kr54x76cwqkhl6xqucescv943m5m8uvc5w6x7euqct3h07';
const CONTACT = 'o1abcde' + 'x'.repeat(48) + 'zzzzz', TWIN = 'o1abcde' + 'y'.repeat(48) + 'zzzzz';
const STRANGER1 = 'o1' + 'k'.repeat(58), STRANGER2 = 'o1' + 'm'.repeat(58), BUYER = 'o1ksxzdyhg5s4w4wznua9qjw3rj2grvgk023dhhnzngzewqf6krvesj9gw8k';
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
        if (r.op === 'assets') return reply({ installed: true, holdings: { height: 400000, items: [], collections: [] }, listings: { items: [] }, markets: { items: [] } });
        if (r.op === 'block_times') return reply({ times: Object.fromEntries(r.heights.map(h => [h, 1797000000 + h])) });
        if (r.op === 'explorer_tx_body') return reply({ tx: { txid: r.txid, height: 398458, feeMicro: 9800, coinbase: false, inputOwner: f.MARKET },
          inputs: [{ n: 0, amountMicro: 117676311044 }, { n: 1, amountMicro: 1358132000 }],
          outputs: [{ n: 0, owner: state.profile.address, amountMicro: 1308122200 }, { n: 1, owner: f.BUYER, amountMicro: 0 }, { n: 2, owner: f.MARKET, amountMicro: 117726311044 }] });
        if (r.op === 'history_insights') {
          const me = state.profile.address;
          return reply({ address: me, rows: [
            { txid: f.BUY, height: 399990, received_micro: '1308122200', spent_micro: '1358132000', explorer_kind: 'token_buy', insight: { kind: 'token_buy', paid_micro: '50000000', fee_micro: '9800', change_micro: '1308122200', coin_micro: '1358132000', net_micro: '50009800' } },
            { txid: f.SALE, height: 399980, received_micro: '33100000', spent_micro: '100000', explorer_kind: 'nft_sale', insight: { kind: 'nft_sale', price_micro: '33100000', change_micro: '33000000', buyer: f.BUYER, from: f.BUYER, listing_slot: 1, height: 399980 } },
            { txid: f.DUST1, height: 399970, received_micro: '546', spent_micro: '0', with: f.STRANGER1, insight: { kind: 'plain' } },
            { txid: f.DUST2, height: 399960, received_micro: '1000', spent_micro: '0', with: f.STRANGER2 },
            { txid: f.LOOK, height: 399950, received_micro: '2000000', spent_micro: '0', insight: { kind: 'plain', from: f.TWIN } },
            { txid: f.COIN, height: 399940, received_micro: '300000', spent_micro: '0', coinbase: true },
            { txid: f.NFTBUY, height: 399995, received_micro: '6990200', spent_micro: '40100000', explorer_kind: 'nft_buy', insight: { kind: 'nft_buy', price_micro: '33000000', fee_micro: '9800', total_micro: '33109800', seller: f.BUYER, collection_id: 'c2'.repeat(32), serial: '12', metadata_hash: 'd3'.repeat(32), listing_root: 'a1'.repeat(32), listing_slot: 3, height: 399995 } },
            { txid: f.REWARD, height: 399930, received_micro: '400000', spent_micro: '0', insight: { kind: 'plain', from: f.FUND } }] });
        }
        return base(id, encoded);
      };
    }, { NFTBUY, BUY, SALE, DUST1, DUST2, LOOK, COIN, REWARD, MARKET, FUND, TWIN, BUYER, STRANGER1, STRANGER2 });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.evaluate((c) => { testState.chain = { height: 400000, balance: '1.000000' }; testState.backup_saved = true; testState.contacts = [{ name: 'Alex', address: c }]; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, CONTACT);
    await page.waitForFunction(() => !!assetState.data);
    await page.evaluate(() => { historyView.shown = 50; showHistory(); historyView.shown = 50; });
    await page.waitForFunction((t) => !!document.querySelector(`#history-list [data-txid="${t}"]`), BUY);
    await page.evaluate(() => { historyView.shown = 50; renderHistory(); });
    const rowText = (t) => page.locator(`#history-list [data-txid="${t}"]`).innerText();

    // Small deposits fold.
    assert.equal(await page.locator('#history-dust').count(), 1);
    assert.match(await page.locator('#history-dust').innerText(), /Small deposits · 2[\s\S]*Under 1 NOID from unknown senders · tap to show/);
    assert.match(await page.locator('#history-dust').getAttribute('aria-label'), /Never copy an address from history/);
    for (const t of [DUST1, DUST2]) assert.equal(await page.locator(`#history-list [data-txid="${t}"]`).count(), 0, 'folded');
    for (const t of [COIN, REWARD, LOOK]) assert.equal(await page.locator(`#history-list [data-txid="${t}"]`).count(), 1, 'mining, rewards and 1 NOID+ stay out of the fold');
    await page.click('#history-dust');
    for (const t of [DUST1, DUST2]) assert.equal(await page.locator(`#history-list [data-txid="${t}"]`).count(), 1, 'shown after a tap');
    assert.match(await page.locator('#history-dust').innerText(), /tap to fold away/);
    assert.ok((await rowText(DUST2)).includes(`${STRANGER2.slice(0, 9)}…`), 'kit 0108 `with` names the sender when nothing else does');
    await page.screenshot({ path: path.join(output, 'history-small-deposits.png') });
    await page.click('#history-dust');
    assert.equal(await page.locator(`#history-list [data-txid="${DUST1}"]`).count(), 0, 'folded again');
    checks.push('Small deposits: under 1 NOID from unknown senders fold into “Small deposits · 2”; tap shows, tap folds; never-copy hint; rewards and mining stay');

    // Look-alike sender.
    assert.match(await rowText(LOOK), /Look-alike address/);
    assert.equal(await page.locator(`#history-list [data-txid="${LOOK}"] .history-lookalike`).count(), 1);
    assert.equal(await page.locator(`#history-list [data-txid="${COIN}"] .history-lookalike`).count(), 0);
    assert.equal(await page.locator('#history-list .history-lookalike').count(), 1, 'only the look-alike row');
    checks.push('Look-alike: a sender that starts and ends like a contact shows “Look-alike address” (orange) on the row line');
    assert.match(await rowText(COIN), /^Mining reward/);
    assert.match(await rowText(REWARD), /^Staking reward/);

    // Explain lines.
    await page.click(`#history-list [data-txid="${BUY}"]`);
    assert.equal(await page.locator('#tx-explain').innerText(), 'You paid 50.000000 NOID to the market for tokens and a 0.009800 NOID network fee. The other 1308.122200 NOID came straight back as change.');
    await page.evaluate(() => { $('modal').close(); showHistory(); historyView.shown = 50; renderHistory(); });
    await page.click(`#history-list [data-txid="${SALE}"]`);
    const sale = await page.locator('#modal').innerText();
    assert.ok(sale.includes('Change to your balance') && sale.includes('+33.000000 NOID') && sale.includes('Sale price received'), 'kit 0108 change row');
    assert.equal(await page.locator('#tx-explain').innerText(), 'A buyer bought your NFT. The NFT went to them and 33.000000 NOID arrived in your wallet.');
    await page.evaluate(() => { $('modal').close(); showHistory(); historyView.shown = 50; renderHistory(); });
    await page.click(`#history-list [data-txid="${COIN}"]`);
    assert.equal(await page.locator('#tx-explain').innerText(), 'A block this wallet mined created 0.300000 NOID for it. Nobody sent it: the network pays each block’s miner.');
    await page.evaluate(() => { $('modal').close(); showHistory(); historyView.shown = 50; renderHistory(); });
    await page.click(`#history-list [data-txid="${REWARD}"]`);
    assert.equal(await page.locator('#tx-explain').innerText(), 'A staking reward from the O1 Network Fund.');
    await page.evaluate(() => { $('modal').close(); showHistory(); historyView.shown = 50; renderHistory(); });
    await page.click(`#history-list [data-txid="${LOOK}"]`);
    assert.equal(await page.locator('#tx-explain').innerText(), '2.000000 NOID arrived in this wallet.');
    await page.screenshot({ path: path.join(output, 'history-explain-line.png') });
    checks.push('Explain line on cards: token buy, NFT sale (with “Change to your balance”), mining, staking reward and receive sentences');

    // Explain this transaction (display only).
    await page.click('#modal details summary');
    await page.click('#explain-button');
    await page.locator('#explain-list').waitFor();
    const items = await page.locator('#explain-list li').allInnerTexts();
    assert.deepEqual(items, ['A token trade with the market', 'Paid by the market', '1308.122200 NOID to Main wallet', 'Tokens or an NFT went to a new owner record', '117726.311044 NOID to the market', 'Network fee 0.009800 NOID', 'Block 398,458']);
    assert.match(await page.locator('#explain-source').innerText(), /Display only: nothing was signed/);
    await page.screenshot({ path: path.join(output, 'history-explain-list.png') });
    assert.ok(await page.evaluate((t) => window.testCalls.some(c => c.op === 'explorer_tx_body' && c.txid === t), LOOK));
    await page.click('#explain-back');
    assert.equal(await page.locator('#tx-explain').count(), 1, 'back to the card');
    checks.push('“Explain this transaction”: kind, paid by, each output, fee and block; display only; Back returns to the card');

    // 18 Dec (kit 0112): an NFT bought from a listing has its own row and card.
    await page.evaluate(() => { $('modal').close(); showHistory(); historyView.shown = 50; renderHistory(); });
    const buyRow = await rowText(NFTBUY);
    assert.match(buyRow, /^Bought NFT #12/);
    assert.match(buyRow, /−33\.109800 NOID/);
    assert.equal(await page.locator(`#history-list [data-txid="${NFTBUY}"] .history-icon.nft-bought`).count(), 1);
    assert.ok(buyRow.includes(`${BUYER.slice(0, 9)}…`), 'the row line names the seller');
    await page.click('#history-filter [data-filter="sent"]').catch(async () => { await page.evaluate(() => { historyView.filter = 'sent'; renderHistory(); }); });
    assert.equal(await page.locator(`#history-list [data-txid="${NFTBUY}"]`).count(), 1, 'under Sent');
    await page.evaluate(() => { historyView.filter = 'all'; renderHistory(); });
    await page.click(`#history-list [data-txid="${NFTBUY}"]`);
    const buyCard = await page.locator('#modal').innerText();
    for (const line of ['NFT bought', 'Price paid', '33.000000 NOID', 'Network fee', '0.009800 NOID', 'Total from your balance', '−33.109800 NOID', 'Bought from', 'NFT went to', 'This wallet'])
      assert.ok(buyCard.includes(line), `buy card shows "${line}"`);
    assert.equal(await page.locator('#tx-explain').innerText(), 'You bought NFT #12 from a listing for 33.000000 NOID plus a 0.009800 NOID network fee. The NFT is now in your wallet and the seller was paid.');
    await page.screenshot({ path: path.join(output, 'history-nft-bought.png') });
    checks.push('NFT bought (kit 0112): “Bought NFT #12” row under Sent with the seller; card with price, fee, total, seller, “This wallet” and the Explain sentence');

    // Hidden balances hide the amounts in the sentence.
    await page.evaluate(() => { $('modal').close(); hideBalances = true; showHistory(); historyView.shown = 50; renderHistory(); });
    await page.click(`#history-list [data-txid="${BUY}"]`);
    assert.ok(!/[0-9]\.[0-9]/.test(await page.locator('#tx-explain').innerText()), 'no amounts when hidden');
    await page.evaluate(() => { $('modal').close(); hideBalances = false; });
    checks.push('Hide balances: the Explain sentence has no amounts');

    // Explorer lookup has Explain for any pasted id; Parano1d mode turns it off.
    await page.evaluate(() => { ExtraTab.set('explorer'); ExtraTab.open(); });
    await page.fill('#explorer-txid', 'AB'.repeat(32));
    await page.click('#explorer-explain');
    await page.locator('#explain-list').waitFor();
    assert.ok(await page.evaluate((t) => window.testCalls.some(c => c.op === 'explorer_tx_body' && c.txid === t), 'ab'.repeat(32)));
    await page.click('#explain-back');
    await page.locator('#explorer-txid').waitFor();
    await page.evaluate(() => { $('modal').close(); state.paranoid_mode = true; ExtraTab.open(); });
    assert.equal(await page.locator('#explorer-explain').count(), 0, 'off in Parano1d mode');
    await page.evaluate(() => { $('modal').close(); ExtraTab.set(''); state.paranoid_mode = false; });
    checks.push('Explorer lookup: “Explain this transaction” for a pasted id; off in Parano1d mode');
    assert.deepEqual(errors, []);
    for (const c of checks) console.log('✓ ' + c);
    console.log(`history-explain: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
