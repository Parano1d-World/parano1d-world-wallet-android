// 16 Dec (owner, the design notes, iOS 107/108): Combine coins shows a live map:
// network coin space from the verified header, a section grid from this phone's verified State (only when it adds up),
// and this wallet's coins by what the plan does with them. Read-only: Review is the same Max payment to itself.
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await bridge(page);
    await page.addInitScript(() => {
      window.testKeepHome = true; window.testCalls = [];
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      const coin = (amount, slot, state) => ({ amount, slot, segment: slot >> 16, state });
      window.testPlan = { review_id: 'aa'.repeat(32), to: '', amount: '10709.733368', fee: '0.004200', total: '10709.737568', send_max: true, left_pieces: 1, height: 399321,
        coin_count: 4, coins: [coin('9990.000000', 5, 'used'), coin('961.617320', 70000, 'confirming'), coin('732.117050', 9 * 65536 + 3, 'used'), coin('0.500000', 148 * 65536, 'not_used')],
        space: { active_slot_count: 8388608, capacity: '16777216', log_slots: 24, occupancy_bps: 5000, growth_multiplier: 2 } };
      const segments = Array(256).fill(0); segments[0] = 8388608 - 3 * 32768; segments[1] = 32768; segments[9] = 32768; segments[148] = 32768;
      window.testSpace = { installed: true, verified: true, height: 399321, block_hash: 'ab'.repeat(32), log_slots: 24, capacity: '16777216', active_slot_count: 8388608, segment_size: 65536, segments };
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded); window.testCalls.push(r);
        const reply = result => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
        if (r.op === 'payment_preview') return reply(window.testPlan);
        if (r.op === 'state_space') return reply(window.testSpace);
        return base(id, encoded);
      };
    });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.evaluate(() => { testState.chain = { ...(testState.chain || {}), height: 399321, balance: '11684.234370', checked_at_ms: Date.now() }; testState.backup_saved = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });

    await page.evaluate(() => showCombineCoins());
    await page.locator('#combine-grid').waitFor();
    await page.locator('#combine-coins').waitFor();
    const preview = (await page.evaluate(() => window.testCalls)).filter(c => c.op === 'payment_preview')[0];
    assert.equal(preview.send_max, true); assert.equal(preview.address, await page.evaluate(() => state.profile.address), 'the same Max payment to this wallet');
    assert.equal((await page.evaluate(() => window.testCalls)).filter(c => /sign|authorize|send/.test(c.op)).length, 0, 'opening the map signs and sends nothing');

    const space = await page.locator('#combine-space').innerText();
    for (const line of ['NETWORK COIN SPACE', 'Live', '8,388,608 of 16,777,216 slots taken', '8,388,608 available · verified at block 399,321',
      'New coins cost 2× the growth fee once the table is 50% full, 4× at 75% and 8× at 90%. Combining adds no coins, so it never pays it.'])
      assert.ok(space.includes(line), `space shows "${line}"`);
    assert.equal(await page.locator('.combine-bar-fill').evaluate(e => e.style.width), '50%');
    assert.deepEqual(await page.locator('.combine-mark').evaluateAll(es => es.map(e => [e.className.split(' ')[1], e.style.left])), [['mark-50', '50%'], ['mark-75', '75%'], ['mark-90', '90%']]);
    checks.push('Network coin space: taken/capacity and available at the verified block, a bar with 50/75/90% marks, the growth-fee note');

    assert.equal(await page.locator('.combine-cell').count(), 256, '16 × 16 sections');
    assert.deepEqual(await page.locator('.combine-cell.mine').evaluateAll(es => es.map(e => e.title)), ['0', '1', '9', '148'], 'outlined: sections holding this wallet’s coins');
    assert.match(await page.locator('#combine-grid ~ small').first().innerText(), /^The network’s coin table in 256 sections\. Darker is fuller; outlined sections hold your coins\.$/);
    assert.equal(await page.locator('#combine-your-sections').innerText(), 'Your 4 coins are in sections 0, 1, 9 and 148. Each section holds 65,536 slots.');
    checks.push('Section grid: 256 cells, darker is fuller, your sections outlined and named');

    const coins = await page.locator('#combine-coins').innerText();
    assert.equal(await page.locator('.combine-coin.will').count(), 2); assert.equal(await page.locator('.combine-coin.confirming').count(), 1); assert.equal(await page.locator('.combine-coin.later').count(), 1);
    for (const line of ['2 coins become 1 · frees 1 slots', '1 in a transfer that’s still confirming (left out)', '1 wait for the next combine (504 per transfer)', 'Network fee 0.004200 NOID', 'Will combine', 'Confirming', 'Next round'])
      assert.ok(coins.includes(line), `coins show "${line}"`);
    const sizes = await page.locator('.combine-coin').evaluateAll(es => es.map(e => parseInt(e.style.getPropertyValue('--d'))));
    assert.ok(sizes[0] > sizes[1] && sizes[1] >= sizes[3], `sized by √amount (${sizes})`);
    await page.locator('#combine-coins').scrollIntoViewIfNeeded();
    await page.screenshot({ path: path.join(output, 'combine-map.png'), fullPage: true });
    checks.push('Your coins: circles by √amount coloured will combine / confirming / next round, and the summary lines');

    // Sections that don't add up to the header are never shown (the phone refuses them); no installed State → the note.
    await page.evaluate(() => { $('modal').close(); combineSpaceRead = null; window.testSpace = { installed: false }; showCombineCoins(); });
    await page.locator('#combine-grid-off').waitFor();
    assert.equal(await page.locator('#combine-grid-off').innerText(), 'The section map appears once this phone has installed the verified State (Device node).');
    assert.equal(await page.locator('.combine-cell').count(), 0);
    assert.ok(await page.locator('#combine-space').isVisible(), 'the bar and coins still show');
    checks.push('No installed State: the bar and coins, and the note in place of the grid');

    // 108: the last verified section read is kept for this app session, so reopening shows the grid at once.
    await page.evaluate(() => { $('modal').close(); combineSpaceRead = window.testSpaceKept = { ...window.testSpace, installed: true, verified: true, height: 1, block_hash: 'cd'.repeat(32), log_slots: 4, capacity: '16', active_slot_count: 3, segment_size: 1, segments: Array(16).fill(0).map((_, i) => i < 3 ? 1 : 0) };
      window.testSpace = new Promise(() => {}); });
    await page.evaluate(() => { window.Paramo1d.request = ((orig) => (id, encoded) => { const r = JSON.parse(encoded); if (r.op === 'state_space') return; return orig(id, encoded); })(window.Paramo1d.request); showCombineCoins(); });
    assert.equal(await page.locator('.combine-cell').count(), 16, 'the saved read shows at once while a new read is pending');
    checks.push('Reopening shows the last verified section read at once (kept for the app session)');

    // Review is unchanged: the same Max payment to this wallet.
    await page.evaluate(() => { window.testCalls = []; });
    await page.click('#combine-review');
    await page.waitForFunction(() => window.testCalls.some(c => c.op === 'payment_preview'));
    assert.equal((await page.evaluate(() => window.testCalls)).filter(c => c.op === 'payment_preview').pop().send_max, true);
    checks.push('Review ↗ opens the usual review of the Max payment to this wallet');

    assert.deepEqual(errors, []);
    for (const c of checks) console.log(`✓ ${c}`);
    console.log(`combine-map: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(error => { console.error(error); process.exit(1); });
