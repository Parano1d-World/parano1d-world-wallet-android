// Wallet Link on Android (internal edition, 8 Dec; the design notes): Settings › Website
// sessions, the Link screen (site, look-alike warnings, the 6-digit code, nothing sent until Link), the address
// request, "Back to <site>", Disconnect, in both editions (Play since 9 Dec). The protocol itself is WalletLinkTest.
const assert = require('node:assert/strict');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const path = require('node:path');
const { bridge, server, output } = require('./ui.test.cjs');
const LINK = 'https://parano1dworld.com/walletlink#p1wc1.AAECAwQFBgcICQoLDA0ODw.BGv4XV_oRZixDKYZnsCczX013NcZX90dx3N6DGcAbvJRuVLyXuwd7tH8oZGDiZBGY1fTFK37fpdguNmvyPOala0';
async function extras(page) {
  await page.addInitScript(() => {
    window.testKeepHome = true;
    const s = window.testState; s.wallet_link = { links: [] };
    const base = window.Paramo1d.request.bind(window.Paramo1d);
    const reply = (id, r) => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(r)) }));
    window.Paramo1d.request = (id, encoded) => {
      const r = JSON.parse(encoded); window.testCalls.push(r);
      const w = s.wallet_link;
      if (r.op === 'wallet_link_open' && String(r.text).includes('AAECAwQFBgcICQoLDA0ODw') && w.links.some(l => l.sid === 'AAECAwQFBgcICQoLDA0ODw')) return reply(id, { ...w, reopened: 'parano1dworld.com' });
      if (r.op === 'wallet_link_open') { const origin = window.testOrigin || 'https://parano1dworld.com'; w.offer = { sid: 'AAECAwQFBgcICQoLDA0ODw', origin, host: origin.slice(8), code: '482 266', warnings: origin.includes('evil') ? ['This site uses a name like Parano1d World but is not their official address.'] : [], verified: !origin.includes('evil') }; return reply(id, w); }
      if (r.op === 'wallet_link_accept') { const o = w.offer; delete w.offer; w.links.push({ sid: o.sid, origin: o.origin, host: o.host, code: o.code, verified: o.verified, connected: false, reconnecting: false }); w.back = { sid: o.sid, host: o.host }; return reply(id, w); }
      if (r.op === 'wallet_link_cancel') { delete w.offer; return reply(id, s); }
      if (r.op === 'wallet_link_answer') { if (r.approve) w.links.forEach(l => l.connected = true); delete w.ask; return reply(id, s); }
      if (r.op === 'wallet_link_back' || r.op === 'wallet_link_notice_clear') { delete w.back; delete w.notice; return reply(id, s); }
      if (r.op === 'asset_send_prepare') return reply(id, { review_hash: 'rh1', expires_in_ms: 60000, review: { fee_micronoid: '150', txid: 'cd'.repeat(32) } });
      if (r.op === 'asset_send_approve') return reply(id, { txid: 'cd'.repeat(32), submitted: true });
      if (r.op === 'asset_pending') return reply(id, { entries: [] });
      if (r.op === 'wallet_link_request_done') { delete w.request; return reply(id, s); }
      if (r.op === 'payment_preview') { const amount = window.testPreviewAmount || r.amount; return reply(id, { review_id: 'pv1', to: r.address, amount, fee: '0.009000', total: (Number(amount) + 0.009).toFixed(6) }); }
      if (r.op === 'payment_send') return reply(id, { txid: 'ef'.repeat(32), submitted: true, state: s });
      if (r.op === 'wallet_link_payments') { w.links.forEach(l => { if (l.origin === r.origin) l.payments = r.enabled; }); return reply(id, s); }
      if (r.op === 'wallet_link_trades') { w.links.forEach(l => { if (l.origin === r.origin) l.trades = r.enabled; }); return reply(id, s); }
      if (r.op === 'wallet_link_disconnect') { w.links = w.links.filter(l => l.sid !== r.sid); return reply(id, s); }
      if (r.op === 'wallet_link_lock_time') { w.lock_seconds = r.seconds; return reply(id, s); }
      return base(id, encoded);
    };
  });
}
(async () => {
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking'] });
  const errors = [], checks = [];
  const calls = (page, op) => page.evaluate(o => testCalls.filter(c => c.op === o), op);
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.message));
    await bridge(page); await extras(page);
    // Records whether Link and Connect were switched off at the moment they appeared (accidental-tap guard, 11 Dec).
    await page.addInitScript(() => { window.wlGuard = {}; new MutationObserver(() => { for (const id of ['wl-link', 'wl-ask-yes']) { const b = document.getElementById(id); if (b && !b.dataset.seen) { b.dataset.seen = '1'; (window.wlGuard[id] ||= []).push(b.disabled); } } }).observe(document, { childList: true, subtree: true }); });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile && !!window.WalletLinkUI);
    await page.evaluate(() => openSettingsPage('privacynet'));
    await page.locator('#settings-walletlink').click();
    await page.locator('#wl-scan').waitFor();
    checks.push('Settings › Privacy and network › Website sessions: Scan a site’s code and paste');

    // 13 Dec (iOS A2): Link is on only with text; anything that isn't a link stays in the field with the reason; Go submits.
    assert.equal(await page.locator('#wl-paste-link').isDisabled(), true, 'Link is off with an empty field');
    await page.fill('#wl-paste', 'hello there'); await page.click('#wl-paste-link');
    assert.equal(await page.locator('#wl-paste-note').innerText(), 'That isn’t a Wallet Link. Copy the whole link from the site, then paste it here.');
    assert.equal(await page.inputValue('#wl-paste'), 'hello there', 'the text stays');
    assert.equal((await calls(page, 'wallet_link_open')).length, 0);
    await page.fill('#wl-paste', `  ${LINK}\n `); await page.press('#wl-paste', 'Enter');
    await page.locator('#wl-code').waitFor();
    assert.equal((await calls(page, 'wallet_link_open')).at(-1).text, LINK, 'spaces and line breaks around a pasted link are ignored');
    checks.push('Paste row: Link off until there is text; non-links keep the text with a reason; Go submits a trimmed link');
    assert.equal(await page.locator('#wl-code').innerText(), '482 266');
    assert.equal(await page.locator('#wl-host').innerText(), 'parano1dworld.com');
    assert.equal(await page.locator('#wl-verified').count(), 0, 'no site is shown as checked, ours included');
    assert.match(await page.locator('#wl-claimed').innerText(), /Only link if you pressed Connect on this site yourself, just now\. A link someone sent you can show any site’s name\./);
    assert.doesNotMatch(await page.locator('#modal-content').innerText(), /checked site|verified site|official|This is the Parano1d World site/i);
    assert.equal((await calls(page, 'wallet_link_accept')).length, 0, 'nothing is sent before Link');
    assert.match(await page.locator('#modal-content').innerText(), /Swaps from websites aren’t in the Android wallet yet/);
    checks.push('Link screen: host, “only link if you pressed Connect yourself” warning (no site shown as checked), the 6-digit code; nothing sent before Link; transfer requests off by default; says swaps aren’t on Android yet');

    assert.equal(await page.locator('#wl-allow-transfers').isChecked(), false, 'transfer requests are off by default');
    assert.deepEqual(await page.evaluate(() => window.wlGuard['wl-link']), [true], 'Link is off at the moment the screen appears');
    await page.click('#wl-link');
    await page.locator('#wl-back').waitFor();
    assert.equal((await calls(page, 'wallet_link_accept')).at(-1).sid, 'AAECAwQFBgcICQoLDA0ODw');
    assert.equal((await calls(page, 'wallet_link_accept')).at(-1).allow_trades, false);
    assert.equal(await page.locator('#wl-back').innerText(), 'Back to parano1dworld.com');
    await page.click('#wl-back');
    assert.equal((await calls(page, 'wallet_link_back')).length, 1);
    checks.push('Link sends the sealed hello (native), then “Back to <site>” for the linked origin');

    await page.evaluate(() => { testState.wallet_link.ask = { id: 'q1', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', verified: true }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.locator('#wl-ask-yes').waitFor();
    assert.match(await page.locator('#modal-title').innerText(), /Connect parano1dworld\.com\?/);
    assert.match(await page.locator('#wl-ask-claimed').innerText(), /Only link if you pressed Connect on this site yourself/);
    assert.doesNotMatch(await page.locator('#modal-content').innerText(), /Checked site/);
    assert.deepEqual(await page.evaluate(() => window.wlGuard['wl-ask-yes']), [true], 'Connect is off at the moment the prompt appears');
    await page.click('#wl-ask-yes');
    assert.equal((await calls(page, 'wallet_link_answer')).at(-1).approve, true);
    checks.push('A site’s address request asks “Connect <site>?” and answers only what the person picks');

    // A site's token transfer: the wallet's own review, then the txid goes back; closing the review answers no.
    const TO = 'o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759';
    await page.evaluate(TO => { testState.backup_saved = true; testState.wallet_link.request = { id: 'r1', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', verified: true, request: { action: 'transfer_token', asset_id: 'ab'.repeat(32), units: '2500000', recipient: TO } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, TO);
    await page.locator('#asset-site').waitFor();
    assert.match(await page.locator('#asset-site').innerText(), /Requested by\s+parano1dworld\.com/);
    assert.equal((await calls(page, 'asset_send_prepare')).at(-1).units, '2500000');
    assert.match(await page.locator('#asset-site-warning').innerText(), /A website asked for this transfer/);
    await page.check('#asset-confirm');
    assert.equal(await page.locator('#modal-content button.primary-button').last().isDisabled(), true, 'a site transfer needs the last 4 characters too');
    await page.fill('#asset-last4', 'zzzz');
    assert.equal(await page.locator('#modal-content button.primary-button').last().isDisabled(), true, 'wrong characters keep it off');
    await page.fill('#asset-last4', TO.slice(-4).toUpperCase());
    assert.ok((await page.locator('#asset-last4').boundingBox()).width > 120, 'the last-4 box is a full-width field, not a checkbox-sized one');
    await page.locator('#modal-content button.primary-button').last().click();
    await page.waitForFunction(() => testCalls.some(c => c.op === 'wallet_link_request_done'));
    let done = (await calls(page, 'wallet_link_request_done')).at(-1);
    const order = await page.evaluate(() => testCalls.map(c => c.op).filter(op => op === 'asset_send_approve' || op === 'wallet_link_request_done'));
    assert.deepEqual(order, ['asset_send_approve', 'wallet_link_request_done'], 'the site hears nothing before the approval (a late close of the previous window must not answer no)');
    assert.equal(done.id, 'r1'); assert.equal(done.txid, 'cd'.repeat(32));
    const approved = (await calls(page, 'asset_send_approve')).at(-1);
    assert.equal(approved.site_request, true); assert.equal(approved.typed_last4, TO.slice(-4).toUpperCase());
    await page.evaluate(TO => { testState.wallet_link.request = { id: 'r2', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', verified: true, request: { action: 'transfer_nft', collection_id: 'ef'.repeat(32), serial: '7', recipient: TO } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, TO);
    await page.locator('#asset-site').waitFor();
    await page.evaluate(() => $('modal').close());
    await page.waitForFunction(() => testCalls.filter(c => c.op === 'wallet_link_request_done').length === 2);
    done = (await calls(page, 'wallet_link_request_done')).at(-1);
    assert.equal(done.id, 'r2'); assert.equal(done.txid, undefined, 'closing the review answers no');
    checks.push('A site’s token/NFT transfer opens the wallet’s own review (“Requested by <site>”, red warning, last 4 characters typed); approve returns only the txid, closing answers no');
    // 15 Dec (iOS 104 asks): a site's plain transfer to this same wallet. Android already refuses it before any plan
    // (it would only cost a fee), so it can never stand in for a stake; a stake is a lock_token request.
    const before = (await calls(page, 'asset_send_prepare')).length;
    await page.evaluate(() => { testState.wallet_link.request = { id: 'r3', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', verified: true, request: { action: 'transfer_token', asset_id: 'ab'.repeat(32), units: '1000000', recipient: state.profile.address } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.waitForFunction(() => testCalls.filter(c => c.op === 'wallet_link_request_done').length === 3);
    done = (await calls(page, 'wallet_link_request_done')).at(-1);
    assert.equal(done.id, 'r3'); assert.equal(done.txid, undefined, 'the site gets a no');
    assert.equal((await calls(page, 'asset_send_prepare')).length, before, 'nothing planned');
    checks.push('A site’s plain transfer to this same wallet is refused before any plan (a stake must be a lock_token request)');

    // 17 Dec (handoff-all-1217-walletlink-native-apps-and-noid-send §2/§3): a desktop app asks for a plain NOID payment.
    await page.evaluate(TO => { testState.wallet_link.request = { id: 'r4', origin: 'app:no1dswap', host: 'no1dswap (desktop app)', request: { action: 'transfer_noid', recipient: TO, amount_micronoid: '600000000' } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, TO);
    await page.locator('#noid-site').waitFor();
    const preview = (await calls(page, 'payment_preview')).at(-1);
    assert.equal(preview.address, TO); assert.equal(preview.amount, '600.000000'); assert.equal(preview.allow_max, false, 'the wallet picks the fee and coins, never Max');
    const sheet = await page.locator('#modal').innerText();
    for (const line of ['Check this payment request', 'Requested by', 'no1dswap (desktop app)', 'isn’t checked by a browser', 'Full address', '600.000000', '0.009000', 'Type the last 4 characters', 'more than this site’s limit of 500 NOID'])
      assert.ok(sheet.includes(line), `NOID request review shows "${line}"`);
    await page.click('#sheet-approve'); await page.click('#sheet-approve');
    await page.waitForTimeout(200);
    assert.equal((await calls(page, 'payment_send')).length, 0, 'nothing is signed without the last 4 characters');
    await page.fill('#noid-site-last4', TO.slice(-4));
    await page.click('#sheet-approve');
    await page.waitForTimeout(200);
    assert.equal((await calls(page, 'payment_send')).length, 0, 'nor above the limit without its own confirmation');
    await page.check('#noid-site-limit');
    await page.click('#sheet-approve');
    await page.waitForFunction(() => testCalls.filter(c => c.op === 'wallet_link_request_done').length === 4);
    const paid = (await calls(page, 'payment_send')).at(-1);
    assert.equal(paid.typed_last4, TO.slice(-4)); assert.equal(paid.over_limit_confirmed, true);
    done = (await calls(page, 'wallet_link_request_done')).at(-1);
    assert.equal(done.id, 'r4'); assert.equal(done.txid, 'ef'.repeat(32));
    await page.screenshot({ path: path.join(output, 'walletlink-noid-request.png') });
    await page.evaluate(() => { if ($('modal').open) $('modal').close(); });
    // A plan that differs from the request is never shown or signed.
    const sends = (await calls(page, 'payment_send')).length;
    await page.evaluate(TO => { window.testPreviewAmount = '5.000001'; testState.wallet_link.request = { id: 'r5', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', request: { action: 'transfer_noid', recipient: TO, amount_micronoid: '5000000' } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, TO);
    await page.waitForFunction(() => testCalls.filter(c => c.op === 'wallet_link_request_done').length === 5);
    done = (await calls(page, 'wallet_link_request_done')).at(-1);
    assert.equal(done.id, 'r5'); assert.equal(done.txid, undefined); assert.equal((await calls(page, 'payment_send')).length, sends);
    await page.evaluate(() => { delete window.testPreviewAmount; });
    // Closing the review answers no.
    await page.evaluate(TO => { testState.wallet_link.request = { id: 'r6', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', request: { action: 'transfer_noid', recipient: TO, amount_micronoid: '5000000' } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, TO);
    await page.locator('#noid-site').waitFor();
    assert.equal(await page.locator('#noid-site-limit-row').count(), 0, 'no limit step at or under 500 NOID');
    assert.match(await page.locator('#noid-site-warning').innerText(), /A website asked for this payment/);
    await page.evaluate(() => $('modal').close());
    await page.waitForFunction(() => testCalls.filter(c => c.op === 'wallet_link_request_done').length === 6);
    assert.equal((await calls(page, 'wallet_link_request_done')).at(-1).txid, undefined);
    checks.push('A site’s or desktop app’s NOID payment request (transfer_noid): the wallet’s own Send review with who asks (app label), full address, amount, fee and total; last 4 characters; its own confirmation above 500 NOID; only then signed, and the txid goes back; a plan that differs or closing answers no');

    await page.evaluate(() => { window.testOrigin = 'https://parano1dworld-evil.com'; WalletLinkUI.open('x'); });
    await page.locator('.wl-warning').first().waitFor();
    assert.equal(await page.locator('#wl-verified').count(), 0, 'no checked-site line for a look-alike');
    await page.click('#wl-cancel');
    assert.equal((await calls(page, 'wallet_link_cancel')).length >= 1, true);
    checks.push('Look-alike site: red warning, no checked-site line; Cancel sends nothing');

    await page.evaluate(() => { $('modal').close(); openSettingsPage('privacynet'); });
    await page.locator('#settings-walletlink').click();
    await page.locator('.wl-row').first().waitFor();
    assert.match(await page.locator('.wl-row').first().innerText(), /Connected · code 482 266/);
    await page.locator('.wl-transfers-toggle').first().check();
    assert.equal((await calls(page, 'wallet_link_trades')).at(-1).enabled, true);
    await page.locator('.wl-payments-toggle').first().check();
    assert.equal((await calls(page, 'wallet_link_payments')).at(-1).enabled, true);
    checks.push('Per-site “Transfer requests” and “Allow payment requests” switches in Website sessions');
    // 14 Dec (owner, as iOS 98/295): Disconnect sites when locked, 15 minutes by default.
    const lockRows = await page.locator('button[id^="wl-lock-"]').evaluateAll(n => n.map(x => [x.id, x.getAttribute('aria-checked') || (x.classList.contains('checked') ? 'true' : '')]));
    assert.deepEqual(lockRows.map(r => r[0]), ['wl-lock-0', 'wl-lock-120', 'wl-lock-900', 'wl-lock-3600', 'wl-lock-never']);
    assert.match(await page.locator('#modal').innerText(), /Disconnect sites when locked/i);
    assert.match(await page.locator('#wl-lock-note').innerText(), /Never still ends a link after a day/);
    const checkedId = async () => page.locator('button[id^="wl-lock-"]').evaluateAll(n => n.filter(x => x.getAttribute('aria-checked') === 'true').map(x => x.id));
    assert.deepEqual(await checkedId(), ['wl-lock-900'], 'After 15 minutes by default');
    await page.click('#wl-lock-0');
    await page.waitForFunction(() => testCalls.some(c => c.op === 'wallet_link_lock_time'));
    assert.equal((await calls(page, 'wallet_link_lock_time')).at(-1).seconds, 0);
    await page.locator('#wl-lock-never').waitFor(); await page.click('#wl-lock-never');
    await page.waitForFunction(() => testCalls.filter(c => c.op === 'wallet_link_lock_time').length === 2);
    assert.equal((await calls(page, 'wallet_link_lock_time')).at(-1).seconds, -1);
    assert.deepEqual(await checkedId(), ['wl-lock-never']);
    checks.push('Disconnect sites when locked: Right away, 2 min, 15 min (default), 1 hour, Never; the choice is saved');
    // The site's "Open the app" reuses the paired link: no new Link screen, no error, just what that site is waiting on.
    await page.evaluate(() => { window.__toastsSeen = []; const t = window.toast; window.toast = m => { window.__toastsSeen.push(String(m)); return t(m); }; });
    const opensBefore = (await calls(page, 'wallet_link_open')).length;
    await page.evaluate(L => window.parano1dOpenWalletLink(L), LINK);
    await page.waitForFunction(n => testCalls.filter(c => c.op === 'wallet_link_open').length > n, opensBefore);
    await page.waitForFunction(() => window.__toastsSeen.length > 0);
    assert.match((await page.evaluate(() => window.__toastsSeen)).join(' '), /Already linked with parano1dworld\.com/);
    assert.equal(await page.locator('#wl-code').count(), 0, 'no second Link screen for an already-paired link');
    checks.push('Opening an already-paired link just brings the app forward (no new Link screen, no error)');
    await page.locator('.wl-row button').first().click();
    await page.waitForFunction(() => document.querySelectorAll('.wl-row').length === 0);
    checks.push('Linked sites are listed (Connected · code, never “checked”) and Disconnect ends one');

    const store = await browser.newPage();
    store.on('pageerror', e => errors.push('store: ' + e.message));
    await store.route('**/edition.js', route => route.fulfill({ contentType: 'text/javascript', body: "window.PARANO1D_EDITION = 'store';" }));
    await bridge(store); await extras(store);
    await store.goto(`http://127.0.0.1:${server.address().port}/`);
    await store.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await store.evaluate(() => openSettingsPage('privacynet'));
    assert.equal(await store.locator('#settings-walletlink').count(), 1);
    assert.equal(await store.evaluate(() => typeof window.WalletLinkUI), 'object');
    checks.push('Play edition: Website sessions row and Wallet Link are there too (9 Dec)');

    assert.deepEqual(errors, []);
    console.log(checks.map(c => '✓ ' + c).join('\n')); console.log(`walletlink: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
