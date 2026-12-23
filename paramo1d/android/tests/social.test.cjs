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
  paused: 'Paused: monthly X read limit reached', collectingSince: '2026-12-10T17:45:10.000Z',
  feed: { top: [{ handle: 'beta_two', name: 'Beta', id: '221', text: 'Most reposted $NOID post', at: '2026-12-11T09:00:00.000Z', likes: 20, reposts: 9, replies: 2 }],
    latest: [{ handle: 'gamma_3', name: 'Gamma', id: '331', text: 'Latest $NOID post', at: '2026-12-13T09:00:00.000Z', likes: 1, reposts: 0, replies: 0 }] },
  topics: [{ tag: '$CSD', kind: 'ticker', posts: 30, voices: 16, thisWeek: 30, lastWeek: 3 }, { tag: '@parano1d_chain', kind: 'account', posts: 54, voices: 13, thisWeek: 54, lastWeek: 80 }],
  clock: Array.from({ length: 7 }, (_, d) => Array.from({ length: 24 }, (_, h) => (d === 0 && h === 14 ? 6 : d === 2 && h === 3 ? 2 : 0))),
  newVoices: [{ handle: 'newbie_1', name: 'Newbie', firstAt: '2026-12-12T00:03:39.000Z', id: '441', posts: 1 }], newCount: 3,
};
FEED.daily.likes = [0, 5, 40, 200, 30, 0, 25]; FEED.daily.voices = [0, 1, 2, 3, 2, 0, 1];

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
          return reply({ ...feed, window: r.window, ...(window.testSampleOff ? { sample: false } : {}) });
        }
        if (['open_link', 'report_email', 'explorer_tx'].includes(r.op)) return reply({ opening: true });
        if (['social_share_image', 'share'].includes(r.op)) return reply({ shared: true });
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
    // 18 Dec (iOS layout): compact header with the period menu and one notice line; pinned section tabs.
    assert.equal(await page.locator('#social-period').innerText(), '7D ▾');
    assert.equal(await page.locator('#social-notices').innerText(), 'New posts paused (monthly X read limit) · Since 2026-12-10 · Sample data');
    assert.deepEqual(await page.locator('#social-sections button').allInnerTexts(), ['Overview', 'Voices', 'Compare', 'Posts', 'Analytics']);
    assert.equal(await page.locator('#social-sections').evaluate(n => getComputedStyle(n).position), 'sticky');
    const text = await page.locator('#social-panel').innerText();
    for (const line of ['Community activity. Not advice.', 'Sample data', 'support@koajent.com', '40', '+100%', 'Alpha', '@alpha_one', 'TOP INFLUENCER', 'MOST REPOSTED', 'Most reposted $NOID post', 'No recent posts.', 'NEW VOICES', 'Newbie'])
      assert.ok(text.includes(line), `Social shows "${line}"`);
    assert.ok(!/\bshit\b/i.test(text), 'offensive word masked'); assert.ok(text.includes('Holy •••• $NOID'), 'masked with bullets of the same length');
    assert.ok(!/price|buy|\$[0-9]/i.test(text), 'no price or buy wording');
    assert.equal(await page.locator('.social-chart rect:not(.social-chart-hit)').count(), 7, 'history chart, one bar per day');
    assert.equal(await page.locator('.social-share').count(), 0, 'no share buttons on sample data');
    await page.screenshot({ path: path.join(output, 'social.png'), fullPage: true });
    checks.push('Layout: “7D ▾” period menu, one folded notice line, pinned Overview / Voices / Compare / Posts / Analytics tabs; Overview: totals, daily chart, top influencer, most reposted, tracked accounts, new voices; not advice; contact line; no prices');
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
    assert.ok(!hiddenText.includes('@alpha_one'), 'hidden from tracked accounts and the top influencer');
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

    // 17 Dec (owner: hover is fine, no need to click): touch and slide along the day bars shows each day's number.
    assert.match(await page.locator('#social-day-value').innerText(), /Touch and slide/);
    await page.locator('.social-chart').evaluate(n => n.scrollIntoView({ block: 'center' }));
    const box = await page.locator('.social-chart').boundingBox();
    const xAt = (i) => box.x + box.width * (i + 0.5) / 7, yMid = box.y + box.height / 2;
    await page.mouse.move(xAt(3), yMid); await page.mouse.down();
    assert.equal(await page.locator('#social-day-value').innerText(), `${days[3]} · 9 posts`);
    assert.equal(await page.locator('.social-chart rect.on').count(), 1);
    await page.locator('.social-chart-wrap').screenshot({ path: path.join(output, 'social-day.png') });
    await page.mouse.move(xAt(1), yMid);
    assert.equal(await page.locator('#social-day-value').innerText(), `${days[1]} · 1 post`, 'follows the finger');
    await page.mouse.move(xAt(5), box.y + 2);
    assert.equal(await page.locator('#social-day-value').innerText(), `${days[5]} · 0 posts`, 'a short or empty bar still answers along its full height');
    await page.mouse.up(); await page.mouse.move(box.x + box.width / 2, box.y - 200);
    assert.match(await page.locator('#social-day-value').innerText(), /Touch and slide/, 'lifting clears it');
    assert.equal(await page.locator('.social-chart rect.on').count(), 0);
    assert.equal(await page.evaluate((d) => document.querySelectorAll('.social-chart rect:not(.social-chart-hit)')[2].querySelector('title').textContent, days), `${days[2]} · 4 posts`, 'each bar carries its value for screen readers');
    checks.push('Day bars: touch and slide shows “date · N posts” above the chart and highlights the bar; lifting clears it');
    await page.click('#social-daily [data-metric="likes"]');
    assert.equal(await page.evaluate(() => document.querySelectorAll('.social-chart rect:not(.social-chart-hit)')[3].querySelector('title').textContent), `${days[3]} · 200 likes`);
    checks.push('Daily chart switches between posts, likes, reposts and voices');

    // Voices: ranked by influence (computed when the feed has none), profile sheet with Open on X.
    await page.click('#social-sections [data-section="voices"]');
    await page.locator('#social-voices').waitFor();
    assert.deepEqual(await page.locator('#social-voices .social-voice').evaluateAll(n => n.map(x => x.dataset.handle)), ['alpha_one', 'beta_two']);
    assert.equal(await page.locator('.social-heat').count(), 2, 'posting days for each voice');
    await page.click('[data-rank="posts"]');
    assert.match(await page.locator('#social-voices .social-voice').first().innerText(), /9 posts/);
    await page.click('#social-voices [data-handle="beta_two"]');
    await page.locator('#social-profile').waitFor();
    assert.match(await page.locator('#social-profile-rank').innerText(), /@beta_two · #2 of 2 voices · the last 7 days/);
    await page.click('#social-profile-x');
    assert.equal((await calls('open_link')).pop().url, 'https://x.com/beta_two');
    await page.evaluate(() => $('modal').close());
    assert.equal(await page.evaluate(() => localStorage.getItem('social.section')), 'voices', 'the section is remembered');
    checks.push('Voices: ranked by influence, reposts, likes, posts or replies; tap opens a profile sheet with numbers and Open on X');

    // Compare: two voices head to head.
    await page.click('#social-sections [data-section="compare"]');
    await page.locator('#social-compare').waitFor();
    assert.equal(await page.locator('#social-cmp-a').inputValue(), 'alpha_one');
    assert.equal(await page.locator('#social-cmp-b').inputValue(), 'beta_two');
    assert.deepEqual(await page.locator('.social-vs-row').evaluateAll(n => n.map(x => x.dataset.row)), ['posts', 'likes', 'reposts', 'replies', 'influence']);
    assert.match(await page.locator('[data-row="likes"]').innerText(), /120[\s\S]*30/);
    checks.push('Compare: any two voices head to head (posts, likes, reposts, replies, influence)');

    // Posts: top and latest.
    await page.click('#social-sections [data-section="posts"]');
    await page.locator('.social-post', { hasText: 'Most reposted' }).waitFor();
    await page.click('[data-posts="latest"]');
    await page.locator('.social-post', { hasText: 'Latest $NOID post' }).waitFor();
    checks.push('Posts: top and latest');

    // Analytics: topics this week vs last week (tap opens X), posting hours by weekday and UTC hour.
    await page.click('#social-sections [data-section="analytics"]');
    await page.locator('#social-topics').waitFor();
    assert.match(await page.locator('[data-tag="$CSD"]').innerText(), /↑ 27/);
    assert.match(await page.locator('[data-tag="@parano1d_chain"]').innerText(), /↓ 26/);
    await page.click('[data-tag="$CSD"]');
    assert.equal((await calls('open_link')).pop().url, 'https://x.com/search?q=%24CSD');
    await page.click('[data-tag="@parano1d_chain"]');
    assert.equal((await calls('open_link')).pop().url, 'https://x.com/parano1d_chain');
    assert.equal(await page.locator('#social-hours .social-hour').count(), 168);
    await page.click('[data-cell="0,14"]');
    assert.equal(await page.locator('#social-hour-value').innerText(), 'Mon 14:00 UTC · 6 posts');
    await page.screenshot({ path: path.join(output, 'social-analytics.png'), fullPage: true });
    checks.push('Analytics: topics with this week against last week (tap opens X); posting hours by weekday and UTC hour, tap for the number');

    // Share (handoff-all-1218-social-share-on-x; since 20 Dec handoff-all-1220-social-share-card-image): a 1200×628 card
    // picture plus the text through the system share sheet; never on sample data; only valid handles; never posts.
    await page.evaluate(() => { window.testSampleOff = true; });
    await page.evaluate(() => SocialUI.load(true));
    await page.click('#social-sections [data-section="overview"]');
    await page.locator('#social-share-top-voice').waitFor();
    const shot = async (id, name) => {
      const n = (await calls('social_share_image')).length;
      await page.click(id);
      await page.waitForFunction((n) => window.testCalls.filter(c => c.op === 'social_share_image').length > n, n);
      const c = (await calls('social_share_image')).pop();
      const png = Buffer.from(c.png_base64, 'base64');
      assert.equal(png.subarray(1, 4).toString(), 'PNG');
      assert.deepEqual([png.readUInt32BE(16), png.readUInt32BE(20)], [1200, 628], 'card size');
      require('node:fs').writeFileSync(path.join(output, `social-card-${name}.png`), png);
      return c.text;
    };
    const topText = await shot('#social-share-top-voice', 'influencer');
    assert.equal(topText, 'Top $NOID influencer on X in the last 7 days: @alpha_one, 78.0% of all influence. Ranked on Parano1d World. parano1dworld.com/social');
    assert.match(await shot('#social-share-top-post', 'post'), /^Top \$NOID post on X in the last 7 days: by @beta_two, 31 interactions\..* parano1dworld\.com\/social$/);
    assert.match(await shot('#social-share-trends', 'trends'), /^\$NOID on X in the last 7 days: \d+ posts/);
    assert.match(await shot('#social-share-top3', 'top3'), /^Top \$NOID voices on X in the last 7 days: 1\. @alpha_one 2\. @beta_two/);
    await page.click('#social-sections [data-section="compare"]');
    assert.match(await shot('#social-share-matchup', 'vs'), /^\$NOID head to head on X in the last 7 days: @alpha_one \d+ vs @beta_two \d+ influence\./);
    await page.click('#social-sections [data-section="voices"]');
    await page.click('#social-voices [data-handle="alpha_one"]');
    assert.match(await shot('#social-share-rank', 'rank'), /^@alpha_one is #1 of 2 \$NOID voices on X in the last 7 days\./);
    await page.evaluate(() => $('modal').close());
    assert.equal((await calls('open_link')).filter(c => /x\.com\/intent/.test(c.url)).length, 0, 'no X link is opened; the person picks X in the share sheet');
    const long = await page.evaluate(() => SocialUI.shareText('x'.repeat(400)));
    assert.equal(long.length, 280); assert.ok(long.endsWith('… parano1dworld.com/social'));
    // If a picture can't be made, the text is still shared.
    await page.evaluate(() => { window.__realToDataURL = HTMLCanvasElement.prototype.toDataURL; HTMLCanvasElement.prototype.toDataURL = () => 'data:,'; });
    await page.click('#social-sections [data-section="overview"]');
    await page.click('#social-share-top-voice');
    await page.waitForFunction(() => window.testCalls.some(c => c.op === 'share'));
    assert.match((await calls('share')).pop().text, /parano1dworld\.com\/social$/);
    await page.evaluate(() => { HTMLCanvasElement.prototype.toDataURL = window.__realToDataURL; });
    checks.push('Share: top influencer, top post, trends, top influencers, matchup and rank each send a 1200×628 card picture with the text ending parano1dworld.com/social; no X link; text-only if no picture; none on sample data');

    // Bottom tab bar hides while scrolling down on Social and returns on scroll up and when leaving.
    await page.click('#social-sections [data-section="overview"]');
    const scrollPanel = (y) => page.evaluate(async (y) => { $('social-panel').scrollTop = y; await new Promise(r => setTimeout(r, 80)); }, y);
    await scrollPanel(0);
    await scrollPanel(400);
    await page.waitForFunction(() => document.body.classList.contains('social-tabs-away'));
    await scrollPanel(100);
    await page.waitForFunction(() => !document.body.classList.contains('social-tabs-away'));
    await scrollPanel(400);
    await page.waitForFunction(() => document.body.classList.contains('social-tabs-away'));
    await page.evaluate(() => SocialUI.render(false));
    assert.equal(await page.evaluate(() => document.body.classList.contains('social-tabs-away')), false, 'back when leaving');
    await page.evaluate(() => SocialUI.render(true));
    checks.push('Tab bar hides while scrolling down on Social and returns on scroll up and when leaving');

    // Period menu.
    await page.click('#social-period');
    assert.deepEqual(await page.locator('.social-period-menu button').allInnerTexts(), ['24 hours', '7 days', '30 days', '90 days', 'All time']);
    let asked = (await calls('social_feed')).length;
    for (const key of ['1d', '90d', '30d', '7d']) {
      if (!(await page.locator('.social-period-menu').count())) await page.click('#social-period');
      await page.click(`.social-period-menu [data-window="${key}"]`); asked++;
      await page.waitForFunction((n) => window.testCalls.filter(c => c.op === 'social_feed').length === n, asked);
      assert.equal((await calls('social_feed')).pop().window, key);
      await page.locator('#social-totals').waitFor();
      assert.equal(await page.locator('#social-period').innerText(), `${{ '1d': '24H', '90d': '90D', '30d': '30D', '7d': '7D' }[key]} ▾`);
    }
    checks.push('Period menu 24 hours / 7 days / 30 days / 90 days / All time (as iOS); each asks for its window');

    // A refresh that keeps failing (after 2 retries) keeps the last data with a note; a new period with no data shows Try again.
    await page.evaluate(() => { window.testFeedFails = true; });
    const before3 = (await calls('social_feed')).length;
    await page.evaluate(() => SocialUI.load(true));
    await page.waitForFunction(() => /Couldn’t refresh/.test(document.getElementById('social-notices')?.textContent || ''));
    assert.equal((await calls('social_feed')).length, before3 + 3, 'tried 3 times');
    assert.equal(await page.locator('#social-totals').count(), 1, 'last data still shown');
    await page.click('#social-period'); await page.click('.social-period-menu [data-window="all"]');
    await page.locator('#social-error').waitFor({ timeout: 10000 });
    assert.match(await page.locator('#social-error').innerText(), /unavailable/);
    await page.evaluate(() => { window.testFeedFails = false; });
    await page.getByRole('button', { name: 'Try again' }).click();
    await page.locator('#social-totals').waitFor();
    checks.push('Failed refresh: 2 retries, then “Couldn’t refresh. Showing the last update.”; with nothing to show, an orange note and Try again');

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
