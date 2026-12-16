// ONE staking (handoff-ios-android-1213-one-staking §3): a token output whose unlock_height is above the verified height
// is locked. It counts in the total, never in what can be sent, and the wallet says when it opens. A site's lock request
// is refused (4200) in WalletLinkHubTest; here: Home, the Send screen and a site's transfer request.
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const ME = 'o1fixture-alice', ONE = 'd39e112bd3b6fb5bc3d26e9a32676a888850d11de25c8390cd8b5a18e7de4eb8';
const TO = 'o1nlk24kspy066fhe68kukqmjv6du082utgsld48ns74mp9ar7f8dq3cndeu';
(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await bridge(page);
    await page.addInitScript(([me, one]) => {
      window.testKeepHome = true; window.testCalls = [];
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      const out = (units, unlock) => ({ type: 'token', asset_id: one, owner: me, units, unlock_height: String(unlock), metadata_hash: 'one' });
      window.testAssets = { installed: true, holdings: { height: 1000, items: [out('5000000', 0), out('12500000', 2000), out('1000000', 900), out('2500000', 1500)], collections: [] }, listings: { items: [] }, markets: { items: [] } };
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded); window.testCalls.push(r);
        const reply = result => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
        if (r.op === 'asset_pending') return reply({ entries: [] });
        if (r.op === 'assets') return reply(window.testAssets);
        if (r.op === 'asset_media') return reply({ name: 'ONE', symbol: 'ONE' });
        // 15 Dec (website handoff): the fund's payouts and the estimate, as the phone's staking_info answers them.
        if (r.op === 'staking_info') return reply({ payouts: { count: 2, total_micro: '4341069594', recent: [{ txid: '77'.repeat(32), height: 990, ts: 1, amount_micro: '2170977897' }] },
          avg_daily_micro: '230400000', avg_over_days: 7, est_daily_micro: '829440', share_pct: '0.36', ...(r.preview_units ? { preview_est_daily_micro: '100000', preview_share_pct: '0.04' } : {}) });
        if (r.op === 'asset_send_prepare' && r.action === 'lock_token') return reply({ review: { txid: 'ab'.repeat(32), fee_micronoid: '9000' }, review_hash: 'cd'.repeat(32), request: { action: 'transfer_token', asset_id: r.asset_id, units: r.units, recipient: me }, lock: { asset_id: r.asset_id, units: r.units, unlock_height: r.unlock_height }, candidate_height: 1001, expires_in_ms: 60000 });
        if (r.op === 'asset_send_approve') {
          // 14 Dec: the first approval can meet a new block whose terms differ; the phone answers with a new review.
          if (window.testNewBlock && r.review_hash === 'cd'.repeat(32)) { window.testNewBlock = false; return reply({ needs_approval: true, review: { txid: 'ef'.repeat(32), fee_micronoid: '12000' }, review_hash: '12'.repeat(32), request: { action: 'transfer_token', asset_id: one, units: '5000000', recipient: me }, lock: { asset_id: one, units: '5000000', unlock_height: 21161 }, candidate_height: 1002, expires_in_ms: 60000 }); }
          return reply({ txid: r.review_hash === '12'.repeat(32) ? 'ef'.repeat(32) : 'ab'.repeat(32), submitted: true });
        }
        return base(id, encoded);
      };
    }, [ME, ONE]);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.evaluate(() => { testState.chain = { height: 1000, balance: '1.000000' }; testState.backup_saved = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    const row = page.locator('#token-rows .token-row').first();
    await row.waitFor();
    assert.match(await row.innerText(), /21\.000000/, 'locked ONE counts in the total');
    const locked = await row.locator('.asset-locked').innerText();
    assert.match(locked, /^15 locked in 2 stakes · next ~.+$/, '15 Dec (iOS 104): the total locked and the NEXT unlock');
    checks.push('Home: total includes locked ONE; “N locked in 2 stakes · next ~<date>” with the earliest unlock');
    await page.screenshot({ path: path.join(output, 'staking-home.png') });

    await row.click();
    await page.getByText(/6\.000000 can be sent; 15\.000000 locked/).waitFor();
    const staked = await page.locator('#staked-section').innerText();
    assert.match(staked, /STAKED[\s\S]*2\.500000 No One staked[\s\S]*Unlocks #1,500[\s\S]*12\.500000 No One staked[\s\S]*Unlocks #2,000/, '15 Dec (iOS 103): the token page lists each locked amount, soonest first');
    assert.equal(await page.locator('#staked-section .stake-card').count(), 2, 'one card per stake');
    // 15 Dec (handoff-all-1215-staking-estimate-big-number): each stake's estimate, a total card, then payouts only.
    await page.locator('#stake-total').waitFor();
    const rows = await page.locator('#staked-section .stake-card .stake-est-row').allInnerTexts();
    assert.equal(rows.length, 2, 'a row in each stake card');
    assert.match(rows[0], /≈ 0\.138[\s\S]*NOID a day[\s\S]*≈ 0\.02 NOID[\s\S]*by unlock/, 'soonest stake: its share by weight, and what it makes by its unlock');
    assert.match(rows[1], /≈ 0\.691[\s\S]*NOID a day[\s\S]*≈ 0\.24 NOID/);
    const total = await page.locator('#stake-total').innerText();
    for (const line of ['TOTAL ESTIMATED REWARD', '2 stakes', '≈ 0.829', 'NOID a day', '≈ 0.26 NOID by the last unlock',
      'Estimated ≈ 0.8294 NOID a day · 0.36% of all locked ONE × the fund’s average of 230.4 NOID a day over the last 7 days. An estimate, not a promise: the fund decides each payout.'])
      assert.ok(total.includes(line), `total card shows "${line}"`);
    const big = await page.locator('.stake-total-value').evaluate(e => ({ size: parseFloat(getComputedStyle(e).fontSize), weight: Number(getComputedStyle(e).fontWeight) }));
    assert.ok(big.size >= 32 && big.weight >= 800, `big and heavy (${JSON.stringify(big)})`);
    const order = await page.evaluate(() => [...document.querySelectorAll('#staked-section > *')].map(e => e.id || e.className.split(' ')[0]));
    assert.ok(order.indexOf('stake-total') === order.lastIndexOf('staked-row') + 1 && order.indexOf('stake-rewards') === order.indexOf('stake-total') + 1, `total after the last stake, then payouts (${order})`);
    const rewards = await page.locator('#stake-rewards').innerText();
    for (const line of ['Staking rewards', 'NOID from the fund: 4341.069594 · 2 payouts', 'Staking reward', '+2170.977897 NOID'])
      assert.ok(rewards.includes(line), `payouts show "${line}"`);
    assert.ok(!rewards.includes('Estimated'), 'the estimate moved to the total card');
    assert.match(await page.locator('#stake-auto-unlock').innerText(), /Nothing to claim/);
    assert.ok(!/APY|guaranteed|earn/i.test(await page.locator('#staked-section').innerText()), 'neutral wording');
    await page.locator('#staked-section').screenshot({ path: path.join(output, 'stake-estimate.png') });
    // 15 Dec (by locked ONE): 230 + 100 ONE with 0.56 NOID a day → 0.39 and 0.17, whatever the terms; 10 days left → 3.9.
    const ex = await page.evaluate(() => { const at = 100000, s = stakeSplit('560000', [{ at, units: 230000000n, from: at - 90 * 2880 }, { at: at + 1, units: 100000000n, from: at + 1 - 7 * 2880 }], at - 10 * 2880);
      return [approxNoid(s.rows.get(100000).daily, 2), approxNoid(s.rows.get(100001).daily, 2), approxNoid(s.rows.get(100000).byUnlock, 2), stakeSplit('0', [{ at, units: 1n, from: 0 }], 1), stakeSplit('5', [], 1), typeof stakeTermBps]; });
    assert.deepEqual(ex, ['≈ 0.39', '≈ 0.17', '≈ 3.9', null, null, 'undefined']);
    assert.ok(!(await page.locator('#staked-section').innerText()).includes('staked weight'), 'no weight wording');
    checks.push('Token page: a card per stake with its own estimate (a day, and by unlock), a total card after the last stake, then the fund’s payouts; nothing to claim; the split by locked ONE matches the handoff’s example');
    assert.deepEqual(await page.evaluate(() => [stakeStart(21161, 1000), stakeStart(1500, 1000)]), [{ from: 968, about: true }, { from: 0, about: true }], 'a start this phone did not sign comes from the 7/30/90-day terms, marked about');

    const fields = page.locator('#modal input');
    await fields.nth(0).fill(TO); await fields.nth(1).fill('7');
    await page.locator('#modal .primary-button').first().click();
    await page.getByText('That is more than you can send now. Locked tokens can’t be sent until their unlock block.').waitFor();
    assert.equal(page.isClosed(), false);
    assert.equal((await page.evaluate(() => window.testCalls)).filter(c => c.op === 'asset_send_prepare').length, 0, 'nothing prepared above what can be sent');
    checks.push('Send: shows what can be sent and what is locked; more than the unlocked amount is refused before any plan');
    await page.evaluate(() => $('modal').close());

    // A linked site's transfer request for more than the unlocked amount is refused before the plan.
    const answered = await page.evaluate((one) => new Promise(resolve => AssetSendUI.siteReview({ action: 'transfer_token', asset_id: one, units: '7000000', recipient: 'o1nlk24kspy066fhe68kukqmjv6du082utgsld48ns74mp9ar7f8dq3cndeu' }, { host: 'parano1dworld.com', origin: 'https://parano1dworld.com' }, resolve)), ONE);
    assert.equal(answered, null, 'the site gets a no');
    assert.equal((await page.evaluate(() => window.testCalls)).filter(c => c.op === 'asset_send_prepare').length, 0);
    checks.push('Wallet Link transfer request above the unlocked amount: refused, nothing prepared');

    // A site's lock request (13 Dec, internal edition): checks first, then the wallet's own stake review.
    const lockAsk = (units, at) => page.evaluate(([one, units, at]) => new Promise(resolve => { window.lockDone = resolve; AssetSendUI.siteReview({ action: 'lock_token', asset_id: one, units, unlock_height: at }, { host: 'parano1dworld.com', origin: 'https://parano1dworld.com' }, txid => resolve(txid)); }), [ONE, units, at]);
    assert.equal(await lockAsk('7000000', 1500), null, 'more than the unlocked ONE is refused');
    assert.equal(await lockAsk('1000000', 1000), null, 'an unlock block at or below the tip is refused');
    assert.equal(await lockAsk('1000000', 1000 + 90 * 2880 + 65), null, 'longer than the longest period is refused');
    assert.equal((await page.evaluate(() => window.testCalls)).filter(c => c.op === 'asset_send_prepare').length, 0, 'nothing planned for a refused lock');
    const answer = page.evaluate(([one]) => new Promise(resolve => AssetSendUI.siteReview({ action: 'lock_token', asset_id: one, units: '5000000', unlock_height: 21161 }, { host: 'parano1dworld.com', origin: 'https://parano1dworld.com' }, resolve)), [ONE]);
    await page.locator('#stake-approve').waitFor();
    const text = await page.locator('#modal').innerText();
    for (const line of ['Stake ONE (lock tokens)', 'Requested by', 'parano1dworld.com', '5.000000 No One', '21,161 · about', 'Your own address', 'Not possible'])
      assert.ok(text.includes(line), `stake review shows "${line}"`);
    await page.screenshot({ path: path.join(output, 'staking-review.png') });
    assert.equal(await page.locator('#stake-approve').isDisabled(), true, 'needs the tick');
    assert.equal(await page.locator('#stake-last4').count(), 0, '15 Dec (iOS 104): no type-the-last-4 step for a stake');
    await page.locator('#stake-preview-estimate:not([hidden])').waitFor();
    assert.equal(await page.locator('#stake-preview-estimate .stake-estimate-value').innerText(), '≈ 0.1 NOID');
    assert.match(await page.locator('#stake-preview-estimate').innerText(), /0\.04% of all locked ONE × the fund’s average of 230\.4 NOID a day over the last 7 days/);
    const previewAsk = (await page.evaluate(() => window.testCalls)).filter(c => c.op === 'staking_info' && c.preview_units).pop();
    assert.equal(previewAsk.preview_units, '5000000', 'the preview is by the units being locked (15 Dec: by locked ONE)');
    await page.check('#stake-confirm');
    assert.equal(await page.locator('#stake-approve').isDisabled(), false, 'the tick (and the screen lock) approve it');
    const mine = await page.evaluate(() => state.profile.address);
    await page.click('#stake-approve');
    assert.equal(await answer, 'ab'.repeat(32), 'the site gets the transaction id');
    const approved = (await page.evaluate(() => window.testCalls)).filter(c => c.op === 'asset_send_approve').pop();
    assert.equal(approved.confirmed_to, mine); assert.equal(approved.site_request, true); assert.equal(approved.typed_last4, '');
    checks.push('Site lock request: refused above the unlocked ONE or outside the allowed blocks; otherwise the wallet\'s stake review (lock, unlock block with date, your own address, no early unlock, the estimated reward), the tick only, then the txid');

    // With Hide balances on, the amount is left out of the locked line.
    await page.evaluate(() => { hideBalances = true; renderAssets(); });
    assert.match(await page.locator('#token-rows .asset-locked').first().innerText(), /^Part locked · next unlock ~/);
    checks.push('Hide balances: “Part locked · next unlock ~<date>”, no amount');

    // 14 Dec: a block lands during the approval and the terms change: nothing is signed, the new review is shown,
    // the site is not answered yet, and the second approval signs the new review.
    await page.evaluate(() => { hideBalances = false; renderAssets(); window.testNewBlock = true; window.siteAnswer = undefined; });
    const renewed = page.evaluate(([one]) => new Promise(resolve => AssetSendUI.siteReview({ action: 'lock_token', asset_id: one, units: '5000000', unlock_height: 21161 }, { host: 'parano1dworld.com', origin: 'https://parano1dworld.com' }, txid => { window.siteAnswer = txid; resolve(txid); })), [ONE]);
    await page.locator('#stake-approve').waitFor();
    await page.check('#stake-confirm'); await page.click('#stake-approve');
    await page.waitForFunction(() => document.querySelector('#stake-technical')?.textContent.includes('efefefefefef'));
    assert.equal(await page.evaluate(() => window.siteAnswer), undefined, 'the site is not answered while the new review waits');
    assert.equal(await page.locator('#stake-confirm').isChecked(), false, 'the new review needs its own tick');
    assert.match(await page.locator('#modal').innerText(), /0\.012000 NOID/);
    await page.check('#stake-confirm'); await page.click('#stake-approve');
    assert.equal(await renewed, 'ef'.repeat(32), 'the second approval signs the new review');
    const both = (await page.evaluate(() => window.testCalls)).filter(c => c.op === 'asset_send_approve').slice(-2).map(c => c.review_hash);
    assert.deepEqual(both, ['cd'.repeat(32), '12'.repeat(32)]);
    checks.push('New block with different terms during approval: nothing signed, the new review is shown and needs its own approval; the site gets the new transaction id');
    assert.equal(await page.locator('#stake-technical').evaluate(d => d.open), false, 'IDs are folded under Technical details');

    // 14 Dec (as iOS 98/295): a stake signed on this phone has its own history card.
    await page.evaluate(([one]) => { state.stakes = [{ txid: 'ab'.repeat(32), asset_id: one, units: '230000000', locked_height: 1000, unlock_height: 21161, at_ms: Date.now(), fee: '0.009000', site: 'parano1dworld.com', owner: state.profile.address }];
      state.chain = { ...(state.chain || {}), height: 1000 + 10080 }; showHistory(); }, [ONE]);
    const card = page.locator('.stake-row').first();
    await card.waitFor();
    const cardText = await card.innerText();
    assert.match(cardText, /Staked 230\.000000 No One/);
    await page.click('#history-filter-stakes');
    assert.equal(await page.locator('#history-list .stake-row').count(), 1, 'the Stakes chip shows the stake');
    await page.click('#history-filter-sent');
    assert.equal(await page.locator('#history-list .stake-row').count(), 0, 'and Sent leaves it out');
    await page.click('#history-filter-all');
    const bar = Number(await card.locator('.stake-bar').getAttribute('aria-valuenow'));
    assert.ok(bar === 50, `bar halfway (${bar})`);
    await card.click();
    const detail = await page.locator('#modal').innerText();
    for (const line of ['Lock period: 7 days', 'Amount staked', 'Staked 230.000000 No One', 'Locked at #1,000', 'Unlocks #21,161', 'Your wallet', 'Not possible', 'Technical details']) assert.ok(detail.includes(line), `stake card shows "${line}"`);
    assert.ok(!detail.includes('Asked by') && !detail.includes('parano1dworld.com'), '15 Dec (owner): History doesn’t name the site that asked; the approval did');
    assert.ok(!detail.includes('abababab'), 'the txid is folded under Technical details');
    await page.locator('#modal #stake-rewards').waitFor();
    assert.match(await page.locator('#modal #stake-rewards').innerText(), /NOID from the fund: 4341\.069594 · 2 payouts/);
    assert.match(await page.locator('#modal').innerText(), /Nothing to claim/);
    await page.screenshot({ path: path.join(output, 'stake-history.png') });
    checks.push('History: a stake card (Staked 230 No One, Amount staked first, Locked at #N … Unlocks #M with a bar, days left, your wallet, no early unlock, no site line, rewards); IDs under Technical details');
    // 15 Dec: a payment from the O1 Network Fund reads "Staking reward"; any other stays "Received".
    await page.evaluate(() => { $('modal').close(); state.receipts = [{ txid: '77'.repeat(32), height: 990, amount: '2.170977', verified: true, direction: 'received' }, { txid: '88'.repeat(32), height: 980, amount: '1.000000', verified: true, direction: 'received' }];
      state.staking_rewards = ['77'.repeat(32)]; showHistory(); });
    await page.locator(`#history-list [data-txid="${'77'.repeat(32)}"]`).waitFor();
    assert.match(await page.locator(`#history-list [data-txid="${'77'.repeat(32)}"]`).innerText(), /Staking reward[\s\S]*\+2\.170977 NOID/);
    assert.match(await page.locator(`#history-list [data-txid="${'88'.repeat(32)}"]`).innerText(), /^Received/);
    checks.push('History: a payment from the fund reads “Staking reward”');
    assert.deepEqual(errors, []);
    for (const c of checks) console.log('✓ ' + c);
    console.log(`staking: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
