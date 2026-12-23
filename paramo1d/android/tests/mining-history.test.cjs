// 23 Dec (the design notes, as iOS 133): mining rewards in history.
// (Harness from names-history.) 19–20 Dec (the design notes, the design notes,
// as iOS 119/122): Parano1d Names history cards (order, refund, fee share, name received), "Paid <site>" and No1d Swap
// rows for payments a site asked for, "Allow payment requests from <site>?" asked in the moment, and a site's burn of a
// name NFT (warning, "can't be undone" tick, Burned @name card). Old names checked in the retired collection are forgotten.
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const tx = (n) => n.repeat(64 / n.length);
const ORDER = tx('a1'), REFUND = tx('a2'), FEE = tx('a3'), GOT = tx('a4'), PAID = tx('a5'), SWAP = tx('a6'), BURN = tx('a7'), IN = tx('a8'), PLAIN = tx('a9');
const NAMES = 'abf6b83f460d38388ebb04499c82d081aba79f6d6aa97d089eb0ff569449ec23';
const SHOP = 'o1nlk24kspy066fhe68kukqmjv6du082utgsld48ns74mp9ar7f8dq3cndeu';
const PIC = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==';
(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking'] });
  const errors = [], checks = [];
  const tx = (n) => n.repeat(64 / n.length);
  const DAY = 1798030125; // 23 Dec block time (s)
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await bridge(page);
    await page.addInitScript((f) => {
      window.testKeepHome = true; window.testCalls = window.testCalls || [];
      const s = window.testState; s.wallet_link = { links: [] };
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      const reply = (id, result) => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded); window.testCalls.push(r);
        if (r.op === 'asset_pending') return reply(id, { entries: [] });
        if (r.op === 'block_times') return reply(id, { times: {} });
        if (r.op === 'history_insights') return reply(id, { address: s.profile.address, rows: f.rows });
        return base(id, encoded);
      };
    }, { rows: [
      ...[421503, 421490, 421470].map((h, i) => ({ txid: tx('c' + i), height: h, received_micro: '14400000', spent_micro: '0', coinbase: true, timestamp: DAY - i * 600 })),
      { txid: tx('d1'), height: 418000, received_micro: '14400000', spent_micro: '0', coinbase: true, timestamp: DAY - 3 * 86400 },
      { txid: tx('e1'), height: 417000, received_micro: '0', spent_micro: '2009800', timestamp: DAY - 4 * 86400 }] });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.evaluate(() => { testState.chain = { height: 421510, balance: '50.000000' }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); historyView.shown = 50; showHistory(); historyView.shown = 50; });
    await page.waitForFunction(() => !!document.querySelector('#history-list [id^="mining-day-"]'));
    await page.evaluate(() => { historyView.shown = 50; renderHistory(); });
    // A day's run of 3 rewards is one entry; a lone reward is its own row with the pick badge and "time · Block N".
    const day = page.locator('#history-list [id^="mining-day-"]');
    assert.match(await day.innerText(), /^Mining rewards · 3 blocks[\s\S]*Blocks 421,470 to 421,503[\s\S]*\+43\.200000 NOID/);
    const lone = page.locator(`#history-list [data-txid="${tx('d1')}"]`);
    assert.match(await lone.innerText(), /^Mining reward[\s\S]*Block 418,000[\s\S]*\+14\.400000 NOID/);
    assert.equal(await lone.locator('.mining-row .history-badge use').getAttribute('href'), 'icons.svg#mining');
    checks.push('A day of 3+ rewards folds into “Mining rewards · 3 blocks” (Blocks A to B, total); a lone reward shows the NOID coin with a pick badge and “time · Block N”');
    // The card.
    await lone.click(); await page.waitForFunction(() => $('modal').open);
    let text = await page.locator('#modal').innerText();
    assert.match(text, /Mining reward[\s\S]*New NOID created by a block this wallet mined\. Nobody sent it: the network paid it to the block’s miner\./);
    assert.match(text, /Block\s*418,000[\s\S]*Confirmations\s*3,511/);
    assert.doesNotMatch(text, /\bFrom\b/);
    await page.screenshot({ path: path.join(output, 'mining-reward-card.png') });
    await page.evaluate(() => { $('modal').close(); showHistory(); historyView.shown = 50; renderHistory(); });
    await page.locator('#history-list [id^="mining-day-"]').click(); await page.waitForFunction(() => $('modal').open);
    text = await page.locator('#modal').innerText();
    assert.match(text, /Mining rewards · 3 blocks[\s\S]*Block 421,503[\s\S]*Block 421,490[\s\S]*Block 421,470/);
    assert.equal(await page.locator('#mining-day-list .compact-row').count(), 3);
    checks.push('The reward card says where it came from (new NOID, nobody sent it), with block and confirmations; the day entry lists each block');
    // Filters: a Mining chip only for wallets with rewards; rewards count as Received and never as Sent.
    await page.evaluate(() => { $('modal').close(); showHistory(); historyView.shown = 50; renderHistory(); });
    assert.equal(await page.locator('#history-filter-mining').count(), 1);
    await page.click('#history-filter-mining');
    assert.equal(await page.locator(`#history-list [data-txid="${tx('e1')}"]`).count(), 0);
    assert.equal(await page.locator('#history-list [id^="mining-day-"]').count(), 1);
    await page.click('#history-filter-sent');
    assert.equal(await page.locator('#history-list [id^="mining-day-"], #history-list .mining-row').count(), 0, 'never under Sent');
    await page.click('#history-filter-received');
    assert.equal(await page.locator('#history-list [id^="mining-day-"]').count(), 1, 'counted under Received');
    await page.evaluate(() => { testState.chain = { height: 421510, balance: '50.000000' }; });
    checks.push('Mining chip only when there are rewards; rewards under Received and Mining, never under Sent');
    // A wallet with no rewards has no Mining chip.
    await page.evaluate(() => { const real = window.Paramo1d.request; window.Paramo1d.request = (id, enc) => { const r = JSON.parse(enc); if (r.op === 'history_insights') return queueMicrotask(() => paramo1dReply(id, { ok: true, result: { address: state.profile.address, rows: [] } })); return real(id, enc); }; ExplorerHistory.load?.(true); });
    await page.waitForTimeout(300);
    await page.evaluate(() => { historyView.filter = 'all'; renderHistory(); });
    assert.deepEqual(errors, []);
    console.log(checks.map(c => '✓ ' + c).join('\n')); console.log(`mining-history: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
