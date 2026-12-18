// Social screen and the optional extra tab (13 Dec): the gateway's $NOID feed, shown with the store rules for posts by
// other people (word filter, Report post, Hide this account, contact line, not advice), and the extra tab choices.
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const days = Array.from({ length: 7 }, (_, i) => `2026-12-0${i + 1}`);
const FEED = {
  ok: true, sample: true, updatedAt: '2026-12-13T20:00:00.000Z', dataSource: 'fixture', window: '6w',
  totals: { posts: 40, likes: 300, reposts: 60, replies: 12, voices: 5 }, previous: { posts: 20, likes: 0, reposts: 60, replies: 0, voices: 5 },
  dayList: days, days, daily: { posts: [0, 1, 4, 9, 3, 0, 2] },
  voices: [
    { rank: 1, handle: 'alpha_one', name: 'Alpha', posts: 9, likes: 120, reposts: 20, replies: 3, days: [0, 1, 2, 3, 0, 0, 1] },
    { rank: 2, handle: 'beta_two', name: 'Beta', posts: 4, likes: 30, reposts: 5, replies: 1, days: [0, 0, 1, 0, 0, 2, 0] }],
  featured: [{ handle: 'alpha_one', name: 'Alpha', posts: [
    { id: '111', text: 'Holy shit $NOID verified on my phone', at: '2026-12-12T10:00:00.000Z', likes: 10, reposts: 2, replies: 1 },
    { id: '112', text: 'Try it on n' + 'oidium too', at: '2026-12-12T11:00:00.000Z', likes: 1, reposts: 0, replies: 0 }] },
    { handle: 'quiet_acct', name: 'Quiet', posts: [] }],
  topPosts: [{ handle: 'beta_two', name: 'Beta', id: '221', text: 'Most reposted $NOID post', at: '2026-12-11T09:00:00.000Z', likes: 20, reposts: 9, replies: 2 }],
};

(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await bridge(page);
    await page.addInitScript((feed) => {
      window.testKeepHome = true; window.testCalls = []; window.testFeedFails = false;
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded); window.testCalls.push(r);
        const reply = result => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
        if (r.op === 'social_feed') {
          if (window.testFeedFails) return queueMicrotask(() => window.paramo1dReply(id, { ok: false, error: 'Social is unavailable right now. Try again later.' }));
          return reply({ ...feed, window: r.window });
        }
        if (['open_link', 'report_email', 'explorer_tx'].includes(r.op)) return reply({ opening: true });
        return base(id, encoded);
      };
    }, FEED);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile && typeof ExtraTab === 'object');
    const calls = (op) => page.evaluate((op) => window.testCalls.filter(c => c.op === op), op);

    // No extra tab until one is picked.
    assert.equal(await page.locator('.mobile-tabs [data-tab="extra"]').isHidden(), true, 'empty by default');
    const before = Number(await page.locator('.mobile-tabs').getAttribute('data-count'));
    await page.evaluate(() => openSettingsPage('appearance'));
    assert.match(await page.locator('#extra-tab-row').innerText(), /Extra tab\s+None/);
    await page.click('#extra-tab-row');
    for (const id of ['none', 'send', 'receive', 'contacts', 'receipts', 'explorer', 'walletlink', 'social']) await page.locator(`#extra-tab-${id}`).waitFor();
    const settingsText = await page.locator('#modal').innerText();
    for (const g of ['Everyday', 'Wallet tools', 'Community']) assert.ok(settingsText.toLowerCase().includes(g.toLowerCase()), `group ${g}`);
    assert.equal(await page.locator('#extra-tab-none').getAttribute('aria-checked'), 'true');
    checks.push('Settings → Appearance → Main tabs → Extra tab: None, then Everyday / Wallet tools / Community; empty by default');

    await page.click('#extra-tab-social');
    await page.locator('#extra-tab-social[aria-checked="true"]').waitFor();
    await page.evaluate(() => openSettingsPage('appearance'));
    assert.match(await page.locator('#extra-tab-row').innerText(), /Extra tab\s+Social/);
    await page.evaluate(() => $('modal').close());
    const tabButton = page.locator('.mobile-tabs [data-tab="extra"]');
    assert.equal(await tabButton.isVisible(), true);
    assert.match(await tabButton.innerText(), /Social/);
    assert.equal(Number(await page.locator('.mobile-tabs').getAttribute('data-count')), before + 1, 'tab count updated for label sizing');
    checks.push('Picking Social adds a Social tab at the end of the bar (labels shrink with more tabs)');

    await tabButton.click();
    await page.locator('#social-totals').waitFor();
    assert.equal(await tabButton.evaluate(b => b.classList.contains('active')), true, 'the extra tab is shown as active');
    assert.equal(await page.locator('#wallet-panel').isHidden(), true);
    const first = await calls('social_feed');
    assert.equal(first.length, 1); assert.equal(first[0].window, '7d', 'opens on 7D, like iOS');
    const text = await page.locator('#social-panel').innerText();
    for (const line of ['Community activity. Not advice.', 'Sample data', 'support@koajent.com', '40', '+100%', 'Alpha', '@alpha_one', 'TOP VOICES', 'MOST REPOSTED', 'Most reposted $NOID post', 'No recent posts.'])
      assert.ok(text.includes(line), `Social shows "${line}"`);
    assert.ok(!/\bshit\b/i.test(text), 'offensive word masked'); assert.ok(text.includes('Holy •••• $NOID'), 'masked with bullets of the same length');
    assert.ok(!/price|buy|\$[0-9]/i.test(text), 'no price or buy wording');
    assert.equal(await page.locator('.social-chart rect:not(.social-chart-hit)').count(), 7, 'history chart, one bar per day');
    assert.equal(await page.locator('.social-heat').count(), 2, 'posting days for each voice');
    await page.screenshot({ path: path.join(output, 'social.png'), fullPage: true });
    checks.push('Social: totals vs the previous window, posts from tracked accounts, most reposted, top voices with days, history; “Sample data”; not advice; contact line; no prices');
    checks.push('Word filter on the phone: whole words masked');

    // View on X and Report post.
    await page.locator('.social-post', { hasText: 'Holy' }).getByRole('button', { name: 'View on X' }).click();
    await page.waitForFunction(() => window.testCalls.some(c => c.op === 'open_link'));
    assert.equal((await calls('open_link')).pop().url, 'https://x.com/alpha_one/status/111');
    await page.locator('.social-post', { hasText: 'Holy' }).getByRole('button', { name: 'Report post' }).click();
    await page.waitForFunction(() => window.testCalls.some(c => c.op === 'report_email'));
    const rep = (await calls('report_email')).pop();
    assert.match(rep.subject, /Report post/); assert.ok(rep.body.includes('https://x.com/alpha_one/status/111') && rep.body.includes('@alpha_one'));
    checks.push('View on X opens the post; Report post opens an email to support with the post link');

    // Hide this account: gone at once, everywhere, and can be shown again.
    await page.locator('.social-post', { hasText: 'Holy' }).getByRole('button', { name: 'Hide this account' }).click();
    await page.locator('#social-unhide').waitFor();
    const hiddenText = await page.locator('#social-panel').innerText();
    assert.ok(!hiddenText.includes('@alpha_one'), 'hidden from tracked accounts and top voices');
    assert.equal(await page.evaluate(() => JSON.parse(localStorage.getItem('social-hidden'))[0]), 'alpha_one');
    await page.click('#social-unhide');
    await page.locator('.social-post', { hasText: 'Holy' }).waitFor();
    checks.push('Hide this account: removed from every list on this phone at once; “Show hidden accounts” brings them back');

    // The Play edition leaves out posts naming the other wallet site.
    const internal = await page.locator('.social-post', { hasText: 'Try it on' }).count();
    await page.evaluate(() => { window.PARANO1D_EDITION = 'store'; SocialUI.draw(); });
    assert.equal(internal, 1); assert.equal(await page.locator('.social-post', { hasText: 'Try it on' }).count(), 0);
    await page.evaluate(() => { window.PARANO1D_EDITION = 'internal'; SocialUI.draw(); });
    checks.push('Play edition: posts naming the other wallet site are left out');

    // Windows.
    // 17 Dec (owner: hover is fine, no need to click): touch and slide along the day bars shows each day's number.
    assert.match(await page.locator('#social-day-value').innerText(), /Touch and slide/);
    await page.locator('.social-chart').scrollIntoViewIfNeeded();
    const box = await page.locator('.social-chart').boundingBox();
    const xOf = (i) => box.x + box.width * (i + 0.5) / 7, y = box.y + box.height - 2;
    await page.mouse.move(xOf(3), y); await page.mouse.down();
    assert.equal(await page.locator('#social-day-value').innerText(), `${days[3]} · 9 posts`);
    assert.equal(await page.locator('.social-chart rect.on').count(), 1);
    await page.locator('.social-chart-wrap').screenshot({ path: path.join(output, 'social-day.png') });
    await page.mouse.move(xOf(1), y);
    assert.equal(await page.locator('#social-day-value').innerText(), `${days[1]} · 1 post`, 'follows the finger');
    await page.mouse.move(xOf(5), box.y + 3);
    assert.equal(await page.locator('#social-day-value').innerText(), `${days[5]} · 0 posts`, 'a short or empty bar still answers along its full height');
    await page.mouse.up(); await page.mouse.move(box.x + box.width / 2, box.y - 60);
    assert.match(await page.locator('#social-day-value').innerText(), /Touch and slide/, 'lifting clears it');
    assert.equal(await page.locator('.social-chart rect.on').count(), 0);
    assert.equal(await page.evaluate((d) => document.querySelectorAll('.social-chart rect:not(.social-chart-hit)')[2].querySelector('title').textContent, days), `${days[2]} · 4 posts`, 'each bar carries its value for screen readers');
    checks.push('Day bars: touch and slide shows “date · N posts” above the chart and highlights the bar; lifting clears it');
    assert.deepEqual(await page.locator('.social-windows button').allInnerTexts(), ['24H', '7D', '30D', '90D', 'All']);
    let asked = 1;
    for (const key of ['1d', '90d', '30d', '7d']) {
      await page.click(`.social-windows [data-window="${key}"]`); asked++;
      await page.waitForFunction((n) => window.testCalls.filter(c => c.op === 'social_feed').length === n, asked);
      assert.equal((await calls('social_feed')).pop().window, key);
      await page.locator(`.social-windows [data-window="${key}"][aria-pressed="true"]`).waitFor();
    }
    checks.push('Picker 24H / 7D / 30D / 90D / All (as iOS); each asks for its window');

    // A failure is shown, with Try again.
    await page.evaluate(() => { window.testFeedFails = true; });
    await page.click('.social-windows [data-window="all"]');
    await page.locator('#social-error').waitFor();
    assert.match(await page.locator('#social-error').innerText(), /unavailable/);
    await page.evaluate(() => { window.testFeedFails = false; });
    await page.getByRole('button', { name: 'Try again' }).click();
    await page.locator('#social-totals').waitFor();
    checks.push('Feed unavailable: an orange note and Try again');

    // Other choices: Explorer looks up a transaction id; None removes the tab and returns Home.
    await page.evaluate(() => ExtraTab.set('explorer'));
    assert.equal(await page.evaluate(() => tab), 'wallet', 'leaving Social returns Home');
    assert.match(await tabButton.innerText(), /Explorer/);
    await tabButton.click();
    await page.locator('#explorer-txid').fill('abc');
    await page.click('#explorer-go');
    await page.getByText('Paste a 64-character transaction id.').waitFor();
    await page.locator('#explorer-txid').fill('AB'.repeat(32));
    await page.click('#explorer-go');
    await page.waitForFunction(() => window.testCalls.some(c => c.op === 'explorer_tx'));
    assert.equal((await calls('explorer_tx')).pop().txid, 'ab'.repeat(32));
    await page.evaluate(() => $('modal').close());
    checks.push('Explorer tab: checks the id, then opens it in the explorer');
    await page.evaluate(() => ExtraTab.set('receipts'));
    await tabButton.click();
    await page.waitForFunction(() => $('modal').open);
    await page.evaluate(() => $('modal').close());
    checks.push('Receipts tab opens the receipts list');
    await page.evaluate(() => ExtraTab.set(''));
    assert.equal(await tabButton.isHidden(), true);
    assert.equal(Number(await page.locator('.mobile-tabs').getAttribute('data-count')), before);
    checks.push('None: the extra tab goes away');

    assert.deepEqual(errors, []);
    for (const c of checks) console.log('✓ ' + c);
    console.log(`social: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
