// iOS parity on Android (after update 199) and update 1625 (phone control): Offline mode, Auto-lock, wallet
// activity alerts, watch-only address change, Quick Send, Wallets and accounts, and "Phone control off" on a
// mining computer. Screenshots go to the courier-preview folder (parity-*.png).
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const microNoidText = (v) => String(v).replace(/,/g, '').replace(/\.?0+$/, '') || '0';
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const ROOT = 'o1fixture-alice', SECOND = 'o1fixtureaccount2xxxxxxxxxxxxxxxxx', OTHER = 'o1separatewalletxxxxxxxxxxxxxxxxxx';
const BOB = 'o1' + 'b'.repeat(40), RECENT = 'o1' + 'c'.repeat(40);

async function extras(page) {
  await page.addInitScript(([root, second, other, bobAddress, recent]) => {
    window.testKeepHome = true;
    const base = window.Paramo1d.request.bind(window.Paramo1d);
    const s = window.testState;
    s.contacts[0].address = bobAddress;
    s.chain = { height: 2000, balance: '12.500000' };
    s.prepared_payments = [{ txid: 'ef'.repeat(32), to: recent, amount: '1.000000', fee: '0.010000', submitted: true }];
    s.backup_saved = true; s.wallet_name = 'Main wallet';
    s.alerts = { balance: false, assets: false, nft_changes: false, sends: false, messages: true, foreground: true, allowed: true };
    s.auto_lock_seconds = 60; s.offline = false; s.app_version = '1.0.0 (168)';
    s.accounts = { selected_root: root, default_root: root, wallets: [{ root, name: 'Main wallet', origin: true, selected: 0, scan_next: 0, accounts: [{ index: 0, name: 'Account 1', address: root }] }] };
    window.testRigState = 'control_off';
    window.testVoice = { mining_status: false, mining_stop: false, mining_start_stop: false, confirm_start_stop: true, chat_read: false, chat_send: false, car_available: true };
    window.testMiningAlerts = { offline: false, safety: false, hot: false, stopped: false, rejects: false, margin: 5, any: false, allowed: true, background: true };
    window.testBook = { entries: [], categories: [] };
    const nft = (c, serial, hash) => ({ type: 'nft', collection_id: c, serial: String(serial), owner: root, metadata_hash: hash });
    window.testAssets = { installed: true, holdings: { height: 2000, items: [nft('a'.repeat(64), 3, 'm3'), nft('a'.repeat(64), 7, 'm7'), nft('b'.repeat(64), 1, 'm1')],
      collections: [{ collection_id: 'a'.repeat(64), metadata_hash: 'col-a' }, { collection_id: 'b'.repeat(64), metadata_hash: 'col-b' }] }, listings: { items: [] }, markets: { items: [] } };
    window.Paramo1d.request = (id, encoded) => {
      const request = JSON.parse(encoded); window.testCalls?.push(request);
      const reply = result => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
      const fail = error => queueMicrotask(() => window.paramo1dReply(id, { ok: false, error }));
      const view = () => reply(s);
      if (request.op === 'asset_pending') return reply({ entries: [] });
      if (request.op === 'prefs_set') { s.prefs = { ...(s.prefs || {}) }; for (const k of Object.keys(request)) if (k !== 'op') s.prefs[k] = request[k]; return view(); }
      if (request.op === 'speed_health') return reply({ summary: [{ op: 'sync', name: 'Chain check', median_ms: 5000, failed: 0 }, { op: 'payment_preview', name: 'Review', median_ms: 800, failed: 1 }],
        entries: [{ op: 'payment_preview', name: 'Review', work_ms: 1200, ok: false, at_ms: Date.now(), detail: 'Receipt … for … failed' }, { op: 'sync', name: 'Chain check', work_ms: 5000, ok: true, at_ms: Date.now() }] });
      if (request.op === 'offline_mode') { s.offline = request.enabled; return view(); }
      if (request.op === 'auto_lock') { s.auto_lock_seconds = request.seconds; return view(); }
      if (request.op === 'alerts_set') { for (const k of Object.keys(request)) if (k !== 'op') s.alerts[k] = request[k]; return view(); }
      if (request.op === 'watch_start') { s.watch_address = request.address; s.profile = { ...s.profile, address: request.address }; return view(); }
      if (request.op === 'app_code_set') { if (!/^[0-9]{6}$/.test(request.code)) return fail('Enter exactly 6 digits.'); s.app_code = { set: true, kind: request.kind, erase_on_ten: false, attempts: 0 }; window.testCode = request.code; return view(); }
      if (request.op === 'app_code_erase') { s.app_code.erase_on_ten = request.enabled; return view(); }
      if (request.op === 'book_list') return reply(window.testBook);
      if (request.op === 'book_save') { window.testBook.entries = window.testBook.entries.filter(e => e.address !== request.address).concat([{ address: request.address, name: request.name, favorite: request.favorite, icon: request.icon, category: request.category, contact_id: request.contact_id }]); return reply(window.testBook); }
      if (request.op === 'book_remove') { window.testBook.entries = window.testBook.entries.filter(e => e.address !== request.address); return reply(window.testBook); }
      if (request.op === 'category_save') { window.testBook.categories.push({ name: request.name, icon: request.icon }); return reply(window.testBook); }
      // iOS 61 cold wallet: the native side owns every rule; this mock only keeps the role and what the screens draw.
      if (request.op === 'screen_bright') return reply({ on: request.on });
      if (request.op.startsWith('cold_')) {
        s.cold = { ...(window.testCold || {}), ...(s.cold || {}) };
        if (request.op === 'cold_prepare') return view();
        if (request.op === 'cold_role') { if (request.role === 'signer' && !s.cold.offline) return fail('Turn on Airplane mode first.'); s.cold.role = request.role; }
        if (request.op === 'cold_cancel') { delete s.cold.review; delete s.cold.answer; delete s.cold.pending; }
        if (request.op === 'cold_scan') return reply({});
        return view();
      }
      if (request.op === 'assets') return reply(window.testAssets);
      if (request.op === 'asset_media') return reply({ name: request.hash === 'col-a' ? 'Pixel Guards' : request.hash === 'col-b' ? 'Ocean Cats' : `Item ${request.hash}`, thumbnail: 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10"><rect width="10" height="10" fill="#3a7"/></svg>') });
      if (request.op === 'contact_holdings') return reply({ height: 1995, items: [{ type: 'nft', collection_id: 'b'.repeat(64), serial: '42', owner: request.address, metadata_hash: 'm42' }], collections: [{ collection_id: 'b'.repeat(64), metadata_hash: 'col-b' }] });
      if (request.op === 'wallet_key_reveal') return reply({ key_hex: 'ab12'.repeat(16), address: root });
      if (request.op === 'wallet_key_check') { if (request.key_hex !== 'ab12'.repeat(16)) return fail('That doesn’t match this wallet’s key. Check each group and try again.'); return view(); }
      if (request.op === 'paste_address') return reply({ address: bobAddress });
      if (request.op === 'payment_preview') return reply({ review_id: 'r1', to: request.address, amount: request.amount, fee: '0.010000', total: '3.135000' });
      if (request.op === 'accounts_add') { const w = s.accounts.wallets[0]; w.accounts.push({ index: 1, name: 'Account 2', address: second }); w.selected = 1; s.profile = { ...s.profile, address: second }; s.wallet_name = 'Main wallet · Account 2'; return view(); }
      if (request.op === 'accounts_select') { const w = s.accounts.wallets.find(x => x.root === request.root); s.accounts.selected_root = w.root; if (request.index !== undefined) w.selected = request.index; s.profile = { ...s.profile, address: w.accounts.find(a => a.index === w.selected).address }; return view(); }
      if (request.op === 'accounts_scan') { s.accounts.wallets[0].scan_next = 20; return reply({ ...s, scan_found: 0, scan_range: '1–20' }); }
      if (request.op === 'mining_voice') return reply({ ...window.testVoice, paranoid: !!s.paranoid_mode });
      if (request.op === 'mining_voice_set') { const v = window.testVoice; for (const k of Object.keys(request)) if (k !== 'op') v[k] = request[k]; if (request.mining_start_stop) v.mining_stop = false; else if (request.mining_stop) v.mining_start_stop = false; return reply({ ...v, paranoid: !!s.paranoid_mode }); }
      if (request.op === 'mining_list') return reply({ rigs: window.testRigs || [{ id: 'r1', label: 'Garage GPU rig', deviceName: 'Pixel' }], addresses: [] });
      if (request.op === 'mining_order') { const by = new Map(window.testRigs.map(r => [r.id, r])); window.testRigs = request.ids.map(i => by.get(i)); return reply({ rigs: window.testRigs }); }
      if (request.op === 'accounts_order') { const by = new Map(s.accounts.wallets.map(w => [w.root, w])); s.accounts.wallets = request.roots.map(r => by.get(r)); return view(); }
      if (request.op === 'mining_status' && window.testRigStatus) return reply({ id: request.id, received: Date.now(), status: window.testRigStatus(request.id) });
      if (request.op === 'mining_tune') { window.testTuned = request.changes; return reply({ id: request.id, received: Date.now(), applied: window.testApplied || 'saved', status: window.testRigStatus(request.id) }); }
      if (request.op === 'mining_alerts') return reply(window.testMiningAlerts);
      if (request.op === 'mining_alerts_set') {
        if (window.testNotificationsRefused && ['offline', 'safety', 'hot', 'stopped', 'rejects'].some(k => request[k] === true)) return fail('Allow notifications in Android settings to receive mining alerts.');
        Object.assign(window.testMiningAlerts, request); window.testMiningAlerts.any = ['offline', 'safety', 'hot', 'stopped', 'rejects'].some(k => window.testMiningAlerts[k]); return reply(window.testMiningAlerts);
      }
      if (request.op === 'mining_status') return reply(window.testRigState === 'control_off'
        ? { id: 'r1', received: Date.now(), phone_control_off: true }
        : { id: 'r1', received: Date.now(), status: { running: true, launched: { mode: 'gpu-pool', pool: 'pool.example:3333' }, telemetry: { hashrateText: '41.2 MH/s', accepted: 3 } } });
      if (request.op === 'mining_parse') return reply({ code: 'ABCDEFGHJKLM' });
      if (request.op === 'mining_pair') return fail('Phone control is off on that computer. Turn on Allow control from a phone in its mining dashboard, then show a new pairing QR.');
      if (request.op === 'mining_remove') { if (window.testRigs) window.testRigs = window.testRigs.filter(r => r.id !== request.id); return reply({ rigs: window.testRigs || [] }); }
      return base(id, encoded);
    };
  }, [ROOT, SECOND, OTHER, BOB, RECENT]);
}

async function open(browser, edition, errors, init) {
  const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
  if (init) await page.addInitScript(init);
  page.on('pageerror', error => errors.push(`${edition}: ${error.stack || error.message}`));
  if (edition === 'store') await page.route('**/edition.js', route => route.fulfill({ contentType: 'text/javascript', body: "window.PARANO1D_EDITION = 'store';" }));
  await bridge(page); await extras(page);
  await page.goto(`http://127.0.0.1:${server.address().port}/`);
  await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
  await page.evaluate(() => { testState.settings.theme = 'dark'; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); selectTab('wallet'); });
  return page;
}
const shot = async (page, name) => { await page.waitForTimeout(300); await page.screenshot({ path: path.join(output, `parity-${name}.png`) }); };
const modalText = (page) => page.locator('#modal-content').innerText();
const calls = (page, op) => page.evaluate((o) => testCalls.filter(c => c.op === o), op);

(async () => {
  await fs.mkdir(output, { recursive: true });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] }); // no calls to Google during tests
  const errors = [], checks = [];
  try {
    const page = await open(browser, 'store', errors);

    // App PIN or password (iOS AppCodeSetupView), required once a wallet exists, then the erase-after-10 setting.
    await page.evaluate(() => { testState.app_code = { set: false, kind: '', erase_on_ten: false, attempts: 0 }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.locator('#app-code-setup:not([hidden])').waitFor();
    assert.match(await page.locator('#app-code-setup').innerText(), /Make it personal\.[\s\S]*separate from your phone’s screen lock/);
    assert.equal(await page.locator('#app-code-cancel').count(), 0, 'required: no Cancel');
    assert.deepEqual(await page.locator('.app-code-kinds button').allTextContents(), ['6-digit PIN', '4-digit PIN', 'Password']);
    await shot(page, 'app-code-setup');
    await page.locator('#app-code-input').fill('123456'); await page.locator('#app-code-continue').click();
    assert.match(await page.locator('.app-code-error').innerText(), /less predictable/);
    await page.locator('#app-code-input').fill('583920'); await page.locator('#app-code-continue').click();
    assert.match(await page.locator('#app-code-setup h1').innerText(), /Confirm your code\./);
    await page.locator('#app-code-input').fill('583921'); await page.locator('#app-code-continue').click();
    assert.match(await page.locator('.app-code-error').innerText(), /did not match/);
    assert.match(await page.locator('#app-code-setup h1').innerText(), /Confirm your code\./);
    await page.locator('#app-code-input').fill('583920'); await page.locator('#app-code-continue').click();
    await page.locator('#app-code-setup').waitFor({ state: 'hidden' });
    assert.equal(await page.evaluate(() => window.testCode), '583920');
    await page.evaluate(() => openSettingsPage('security'));
    assert.match(await page.locator('#app-code-row').innerText(), /Change app 6-digit PIN/);
    await page.locator('#erase-ten-row [role="switch"]').click();
    assert.match(await modalText(page), /tenth confirmed wrong app PIN\/password entry deletes the local wallet key/);
    await shot(page, 'erase-ten-confirm');
    await page.locator('#erase-ten-confirm').click();
    await page.waitForFunction(() => state.app_code.erase_on_ten === true);
    await page.locator('#erase-ten-row').waitFor();
    await shot(page, 'app-code-settings');
    await page.locator('#close-modal').click().catch(() => {});
    checks.push('app code: required setup like iOS (6/4/password, predictable PIN refused, confirm must match), Change app PIN row, erase-after-10 with confirmation');

    // Offline mode: Settings › Network toggle; Home says so and Update balance is off.
    await page.evaluate(() => openSettingsPage('network'));
    await page.locator('#offline-row').waitFor();
    assert.match(await page.locator('#offline-row').innerText(), /Offline mode[\s\S]*Bluetooth keeps working[\s\S]*Turns on by itself/);
    await page.locator('#offline-row [role="switch"]').click();
    await page.waitForFunction(() => state.offline === true);
    await shot(page, 'offline-setting');
    await page.locator('#close-modal').click();
    assert.equal(await page.locator('#node-status-text').textContent(), 'Offline mode');
    assert.equal(await page.locator('#sync-button').isDisabled(), true);
    assert.match(await page.locator('#balance-description').textContent(), /Offline mode is on/);
    await shot(page, 'offline-home');
    await page.evaluate(() => native('offline_mode', { enabled: false }).then(s => { state = s; render(); }));
    checks.push('offline mode: Network toggle, Home chip "Offline mode", Update balance disabled');

    // Auto-lock: Wallet › Auto-lock with the iOS choices.
    await page.evaluate(() => openSettingsPage('security'));
    assert.match(await page.locator('#auto-lock-row').innerText(), /Auto-lock[\s\S]*1 minute/);
    assert.equal(await page.locator('#lock-now').count(), 1);
    await page.locator('#auto-lock-row').click();
    const choices = await page.locator('#modal-content [role="radio"] strong').allTextContents();
    assert.deepEqual(choices, ['Off while app is open', '30 seconds', '1 minute', '5 minutes', '15 minutes']);
    await page.locator('#auto-lock-300').click();
    await page.waitForFunction(() => state.auto_lock_seconds === 300);
    assert.equal(await page.locator('#auto-lock-300').getAttribute('aria-checked'), 'true');
    assert.match(await modalText(page), /Off keeps the wallet open until you lock it or leave the app/);
    await shot(page, 'auto-lock');
    checks.push('auto-lock: 5 iOS choices, selection saved, explanation');

    // Wallet activity alerts.
    await page.evaluate(() => openSettingsPage('notifications'));
    const alertTitles = await page.locator('#modal-content [id^="alert-"] strong').allTextContents();
    assert.deepEqual(alertTitles, ['NOID', 'Tokens', 'NFTs', 'NOID', 'Tokens', 'NFTs', 'New private messages', 'Show alerts while the app is open']);
    const alertIds = await page.locator('#modal-content [id^="alert-"]').evaluateAll(rows => rows.map(r => r.id));
    assert.deepEqual(alertIds.slice(0, 6), ['alert-balance', 'alert-tokens_in', 'alert-nfts_in', 'alert-sends', 'alert-tokens_out', 'alert-nft_changes']);
    assert.match(await modalText(page), /RECEIVED[\s\S]*SENT[\s\S]*also alerted if anything leaves this wallet from somewhere else/i);
    await page.locator('#alert-balance [role="switch"]').click();
    await page.waitForFunction(() => state.alerts.balance === true);
    assert.deepEqual((await calls(page, 'alerts_set')).at(-1), { op: 'alerts_set', balance: true });
    await shot(page, 'alerts');
    checks.push('alerts: Received and Sent switches per asset (iOS 236), private messages, show while open');

    // Quick Send: layout setting, people strips, Paste, percentages, same review.
    await page.evaluate(() => openSettingsPage('wallet'));
    await page.locator('#send-layout').selectOption('quick');
    assert.match(await page.locator('#modal-content').innerText(), /Both layouts use the same review and confirmation\./);
    await page.locator('#close-modal').click();
    await page.evaluate(() => showSend());
    assert.match(await page.locator('#modal-title, .modal-title, #modal h2').first().innerText().catch(() => modalText(page)), /^Send$/, 'iOS 229: Quick is the default and titled Send');
    const text = await modalText(page);
    assert.match(text, /Recent recipients[\s\S]*Connected contacts/);
    assert.equal(await page.locator('.quick-person').count(), 2);
    await page.locator('.quick-person', { hasText: 'Bob' }).click();
    assert.match(await page.locator('#quick-chosen').innerText(), /Bob/);
    await page.locator('.quick-percent button', { hasText: '25%' }).click();
    assert.equal(await page.locator('.quick-amount').inputValue(), '3.125000');
    await shot(page, 'quick-send');
    await page.locator('.quick-paste').click();
    await page.waitForFunction(() => document.querySelector('.quick-person.active'));
    await page.locator('#modal-content .primary-button', { hasText: 'Review payment' }).click();
    await page.waitForFunction(() => /Check your payment/.test(document.querySelector('#modal')?.innerText || ''));
    const preview = (await calls(page, 'payment_preview')).at(-1);
    assert.equal(preview.address, BOB); assert.equal(preview.amount, '3.125000');
    assert.equal(preview.allow_max, true, 'From Send, an amount short only by the fee may become Max');
    await page.locator('#close-modal').click();
    // iOS 229: compact recipient with Change, and Max (everything spendable minus the fee) in the percent row.
    await page.evaluate(() => showSend());
    await page.locator('.quick-person', { hasText: 'Bob' }).click();
    assert.match(await page.locator('#quick-short-address').innerText(), /^.{9}….{6}$/);
    assert.equal(await page.locator('#quick-change').count(), 1);
    await page.locator('#quick-max-button').click();
    assert.equal(await page.locator('#quick-max').isVisible(), true);
    assert.match(await page.locator('#quick-max').innerText(), /Max[\s\S]*Everything spendable minus the fee/);
    await shot(page, 'quick-send-max');
    await page.locator('#modal-content .primary-button', { hasText: 'Review payment' }).click();
    await page.waitForFunction(() => /Check your payment/.test(document.querySelector('#modal')?.innerText || ''));
    const maxPreview = (await calls(page, 'payment_preview')).at(-1);
    assert.equal(maxPreview.send_max, true); assert.equal(maxPreview.amount, undefined);
    await page.locator('#close-modal').click();
    // iOS 230 item 3: plan quietly 0.7 s after typing, from saved data only; Review reuses that plan.
    await page.evaluate(() => { testCalls.length = 0; showSend(); });
    await page.locator('.quick-person', { hasText: 'Bob' }).click();
    await page.locator('.quick-amount').fill('2');
    await page.waitForFunction(() => testCalls.some(c => c.op === 'payment_preview'), null, { timeout: 4000 });
    const quiet = await calls(page, 'payment_preview');
    assert.equal(quiet.length, 1); assert.equal(quiet[0].use_cached, true); assert.equal(quiet[0].amount, '2');
    await page.locator('#modal-content .primary-button', { hasText: 'Review payment' }).click();
    await page.waitForFunction(() => /Check your payment/.test(document.querySelector('#modal')?.innerText || ''));
    assert.equal((await calls(page, 'payment_preview')).length, 1, 'Review reused the quiet plan');
    await page.locator('#close-modal').click();
    // A different amount after the quiet plan is planned again on Review (never a stale plan).
    await page.evaluate(() => { testCalls.length = 0; showSend(); });
    await page.locator('.quick-person', { hasText: 'Bob' }).click();
    await page.locator('.quick-amount').fill('2');
    await page.waitForFunction(() => testCalls.some(c => c.op === 'payment_preview'), null, { timeout: 4000 });
    await page.evaluate(() => { const i = document.querySelector('.quick-amount'); i.value = '2.5'; });
    await page.locator('#modal-content .primary-button', { hasText: 'Review payment' }).click();
    await page.waitForFunction(() => /Check your payment/.test(document.querySelector('#modal')?.innerText || ''));
    const replanned = await calls(page, 'payment_preview');
    assert.equal(replanned.length, 2); assert.equal(replanned[1].amount, '2.5');
    await page.locator('#close-modal').click();
    await page.evaluate(() => localStorage.setItem('send.layout.v2', 'standard'));
    checks.push('quiet planning (iOS 230): one saved-data plan after typing, reused only when everything matches');

    // iOS 230 item 4: large-payment pause, off by default; the hold shows Cancel and says nothing is signed.
    await page.evaluate(() => openSettingsPage('security'));
    assert.match(await modalText(page), /LARGE PAYMENTS[\s\S]*Pause before large payments[\s\S]*wait 10 seconds so you can cancel/i);
    assert.equal(await page.locator('#large-payments-threshold').count(), 0, 'off by default: no amount field');
    await page.locator('#large-payments-row [role="switch"]').click();
    await page.waitForFunction(() => state.prefs?.large_payments === true);
    assert.equal(await page.locator('#large-payments-threshold').inputValue(), '1000');
    await page.locator('#large-payments-threshold').fill('0');
    await page.locator('#large-payments-threshold').dispatchEvent('change');
    await page.waitForFunction(() => state.prefs?.large_payments_threshold === '0');
    await page.waitForSelector('#large-payments-invalid');
    await shot(page, 'large-payments');
    await page.locator('#close-modal').click();
    await page.evaluate(() => { window.testHoldCancelled = 0; window.Paramo1d.cancelLargeHold = () => { window.testHoldCancelled++; }; window.parano1dLargeHold(10, '1500', 'o1abcdefghijklmnopqrstuvwxyz0123'); });
    assert.match(await page.locator('#large-hold').innerText(), /Sending in 10 s[\s\S]*1500 NOID to o1abcde…z0123[\s\S]*Cancel payment[\s\S]*Nothing has been signed yet/);
    await shot(page, 'large-hold');
    await page.locator('#large-hold-cancel').click();
    assert.equal(await page.evaluate(() => window.testHoldCancelled), 1);
    await page.evaluate(() => window.parano1dLargeHold(0));
    assert.equal(await page.locator('#large-hold').count(), 0);
    checks.push('large-payment pause (iOS 230): off by default, 1000 NOID, invalid amount flagged, hold with Cancel');

    // iOS 230 items 2, 5 and 6: Home wording, the cross-check note, Speed and health with failure reasons.
    assert.match(await page.locator('#verified-block').innerText(), /^Verified on this phone · block /);
    await page.evaluate(() => { const v = JSON.parse(JSON.stringify(testState)); v.source_check = { agree: false, coins: 3 }; paramo1dUpdate(v); });
    assert.match(await page.locator('#source-note').innerText(), /different coins[\s\S]*verified on this phone/);
    await page.evaluate(() => { const v = JSON.parse(JSON.stringify(testState)); v.source_check = { agree: true, coins: 3 }; paramo1dUpdate(v); });
    assert.equal(await page.locator('#source-note').count(), 0);
    await page.evaluate(() => showSpeedHealth());
    await page.waitForSelector('#speed-summary');
    assert.match(await modalText(page), /Summary · last 2 steps[\s\S]*Chain check[\s\S]*typical 5\.0 s[\s\S]*Review[\s\S]*1 failed[\s\S]*Recent[\s\S]*Receipt … for … failed/);
    await shot(page, 'speed-health');
    await page.locator('#close-modal').click();
    checks.push('Home "Verified on this phone", cross-check note, Speed and health (iOS 230/236)');
    checks.push('quick send: Standard/Quick setting, recent + contacts with avatars, Paste, 25/50/75%, same review');

    // Your wallets (iOS 41–43 #29, #32, #35): total card, a card per wallet, Add, Import / New, backup, Organize.
    await page.evaluate(() => openSettingsPage('wallet'));
    await page.locator('#accounts-row').click();
    assert.match(await modalText(page), /Main wallet · 1 wallet[\s\S]*Account 1[\s\S]*Add wallet under this key[\s\S]*Import key[\s\S]*New separate key[\s\S]*View master key backup[\s\S]*Organize and manage/i);
    // iOS 59–61: the open wallet has an unsettled payment in this fixture, so its card reads "After sending · block N".
    assert.match(await page.locator('.wallet-card.open').innerText(), /OPEN[\s\S]*NOID[\s\S]*After sending · block/);
    // Handoff 59/255 test case: w1 56.207196 @371,038, w2 50 @371,036 with 50 pending from w2 → w2 0, total 56.207196.
    const totals = await page.evaluate(() => {
      const saved = JSON.parse(JSON.stringify(state)); const w1 = state.profile.address, w2 = 'o1fixture-wallet-two';
      state.prepared_payments = [{ txid: 'cd'.repeat(32), from: w2, to: w1, amount: '50.000000', fee: '0.000000', submitted: true }];
      const a = WalletBalances.afterSending(w2, { balance: '50.000000', height: 371036 });
      const b = WalletBalances.afterSending(w1, { balance: '56.207196', height: 371038 });
      state.prepared_payments[0].indexed_height = 371036; // its block is at or below the shown height: already counted
      const c = WalletBalances.afterSending(w2, { balance: '0.000000', height: 371040 });
      state.prepared_payments[0].indexed_height = 371039; // settled above the shown height: stays deducted
      const d = WalletBalances.afterSending(w2, { balance: '50.000000', height: 371036 });
      state = saved;
      return { a, b, c, d, total: formatMicronoid(microNoid(a.balance) + microNoid(b.balance)) };
    });
    assert.equal(microNoidText(totals.a.balance), '0'); assert.equal(totals.a.after_sending, true);
    assert.equal(totals.b.balance, '56.207196'); assert.equal(totals.b.after_sending, undefined);
    assert.equal(totals.c.after_sending, undefined);
    assert.equal(microNoidText(totals.d.balance), '0');
    assert.equal(microNoidText(totals.total), '56.207196');
    assert.equal(await page.locator('.wallet-card.open .wallet-card-address .icon-button').count(), 3, 'copy, share and QR');
    await shot(page, 'accounts');
    await page.locator('#accounts-add').click();
    await page.waitForFunction(() => state.profile.address === 'o1fixtureaccount2xxxxxxxxxxxxxxxxx');
    await page.locator('.wallet-card.open[data-index="1"]').waitFor();
    await page.locator('.wallet-card[data-index="0"] .wallet-card-body').click();
    await page.waitForFunction(() => state.profile.address === 'o1fixture-alice');
    await page.locator('#accounts-manage').click();
    await page.locator('#accounts-scan').click();
    await page.waitForFunction(() => /Scan wallets 21–40/.test(document.querySelector('#accounts-scan')?.textContent || ''));
    await shot(page, 'accounts-two');
    await page.locator('.settings-back').click();
    await page.locator('#accounts-import').click();
    assert.equal(await page.locator('#onboarding').isHidden(), false);
    assert.match(await page.locator('#onboarding').innerText(), /Cancel and return to Settings/);
    await shot(page, 'accounts-import');
    await page.locator('#onboarding .setup-cancel').click();
    assert.equal(await page.locator('#onboarding').isHidden(), true);
    checks.push('your wallets (iOS 41–43): total, wallet cards with copy/share/QR, add (opens it), switch by tapping a card, Organize › scan next 20, separate import with Cancel back');

    // Watch-only: change the watched address.
    await page.evaluate(() => { testState.watch_only = true; testState.watch_address = 'o1watched0000000000000000000000000000'; testState.accounts = undefined; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); openSettingsPage('wallet'); });
    await page.locator('#watch-address-input').fill('o1watchednew000000000000000000000000');
    await page.locator('#watch-address-save').click();
    await page.waitForFunction(() => state.watch_address === 'o1watchednew000000000000000000000000');
    assert.match(await modalText(page), /Watch-only never enables sending\./);
    await shot(page, 'watch-address');
    await page.evaluate(() => { testState.watch_only = false; delete testState.watch_address; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.locator('#close-modal').click().catch(() => {});
    checks.push('watch-only: change watched address');

    // Update 1625: phone control off.
    await page.evaluate(() => { MiningUI.setTab(true); selectTab('mining'); });
    const card = page.locator('.mining-card[data-rig="r1"]');
    await card.locator('.mining-control-off').waitFor();
    assert.equal((await card.locator('.mining-pill').innerText()).trim(), 'Phone control off');
    assert.match(await card.locator('.mining-pill').getAttribute('class'), /orange/);
    assert.equal(await card.locator('.mining-control-off').innerText(), 'Phone control is turned off on this computer. To use it from here, open its mining dashboard on that computer and turn on Allow control from a phone. Mining (if running) carries on by itself.');
    assert.equal(await card.locator('.mining-control-off strong').innerText(), 'Allow control from a phone');
    assert.deepEqual(await card.locator(':scope > button').allInnerTexts(), ['Try again', 'Unpair']);
    assert.equal(await card.locator('.mining-stats, .mining-go').count(), 0, 'no tiles, no Start/Stop');
    assert.ok(!/Offline/.test(await card.innerText()), 'not shown as offline');
    assert.equal((await calls(page, 'mining_remove')).length, 0, 'never unpaired');
    await shot(page, 'phone-control-off');
    // The 10 s refresh skips a computer in this state for 60 s.
    const before = (await calls(page, 'mining_status')).length;
    await page.waitForTimeout(10600);
    assert.equal((await calls(page, 'mining_status')).length, before, 'no refresh within 60 s');
    // Owner turns it on: Try again brings the card back.
    await page.evaluate(() => { window.testRigState = 'on'; });
    await card.locator('button', { hasText: 'Try again' }).click();
    await card.locator('.mining-stats').waitFor();
    assert.match(await card.locator('.mining-pill').innerText(), /Mining/);
    // Pairing a computer with phone control off.
    await page.evaluate(() => window.parano1dOpenMiningPair('ABCDEFGHJKLM'));
    await page.locator('#modal-content .primary-button', { hasText: 'Pair this computer' }).click();
    await page.locator('#modal-content p.danger:not([hidden])').waitFor();
    assert.equal(await page.locator('#modal-content p.danger').innerText(), 'Phone control is off on that computer. Turn on Allow control from a phone in its mining dashboard, then show a new pairing QR.');
    assert.equal(await page.locator('#modal-content p.danger strong').innerText(), 'Allow control from a phone');
    await shot(page, 'pairing-control-off');
    checks.push('phone control off: orange pill, doc text, Try again + Unpair only, not offline, no unpair, 60 s refresh, pairing message');

    // Address book, favourites, NFT gallery, a contact's NFTs, master key and backup (iOS, owner 25 Nov).
    await page.evaluate((root) => { testState.accounts = { selected_root: root, default_root: root, wallets: [{ root, name: 'Main wallet', origin: true, selected: 0, scan_next: 0, accounts: [{ index: 0, name: 'Account 1', address: root }] }] };
      paramo1dUpdate(JSON.parse(JSON.stringify(testState))); $('modal').open && $('modal').close(); MiningUI.setTab(false); selectTab('wallet'); showHomeMore(); }, ROOT);
    for (const id of ['more-wallets', 'more-address-book', 'more-gallery', 'more-contact-nfts']) assert.equal(await page.locator('#' + id).count(), 1, id);
    assert.equal(await page.locator('#more-contacts').count(), 0, 'iOS 229: Connected contacts left More');
    await shot(page, 'more');
    await page.locator('#more-address-book').click();
    await page.locator('#book-add-address').waitFor();
    assert.match(await modalText(page), /CONNECTED CONTACTS[\s\S]*Bob[\s\S]*SAVED ADDRESSES[\s\S]*Save an address from history or paste one below\./i);
    await page.locator('#book-add-address').fill(RECENT);
    await page.locator('#book-add').click();
    await page.locator('#book-name').fill('Mining pool');
    await page.locator('#book-favorite').check();
    await page.locator('#book-icon').selectOption('cpu.fill');
    assert.match(await modalText(page), /Saved locally for this wallet\. A saved name does not verify ownership/);
    await shot(page, 'save-address');
    await page.locator('#book-save').click();
    await page.locator(`.book-row[data-address="${RECENT}"]`).waitFor();
    assert.match(await page.locator(`.book-row[data-address="${RECENT}"]`).innerText(), /Mining pool/);
    assert.equal(await page.locator(`.book-row[data-address="${RECENT}"] .favorite-mark`).count(), 1);
    await shot(page, 'address-book');
    // Quick Send uses the saved name and lists Saved addresses.
    await page.evaluate(() => { localStorage.setItem('send.layout.v2', 'quick'); showSend(); });
    await page.locator('#quick-address-book').waitFor();
    assert.match(await modalText(page), /Saved addresses/);
    assert.ok((await page.locator('.quick-person small').allTextContents()).includes('Mining pool'));
    await page.locator(`.quick-person[data-address="${RECENT}"]`).first().click();
    assert.match(await page.locator('#quick-chosen').innerText(), /Mining pool/);
    await shot(page, 'quick-send-saved');
    await page.evaluate(() => localStorage.setItem('send.layout.v2', 'standard'));
    // Standard Send: Address book → Use fills the recipient.
    await page.evaluate(() => showSend());
    await page.locator('#send-address-book').click();
    await page.locator(`.book-row[data-address="${RECENT}"] .use`).click();
    await page.waitForFunction((a) => [...document.querySelectorAll('#modal-content input')].some(i => i.value === a), RECENT);
    // Favourites in Connected contacts.
    await page.evaluate(() => showConnectedContacts());
    await page.locator('.contact-line').first().waitFor();
    await page.locator('.contact-line .favorite-star').first().click();
    assert.equal(await page.locator('.contact-line .favorite-star.on').count(), 1);
    await page.locator('.contacts-filter button', { hasText: 'Favorites' }).click();
    assert.equal(await page.locator('.contact-line').count(), 1);
    await shot(page, 'contacts-favorites');
    // NFT gallery: collections, search, open one.
    await page.evaluate(() => { assetState.data = null; showNftGallery(); });
    await page.locator('.gallery-card').first().waitFor();
    assert.equal(await page.locator('.gallery-card').count(), 2);
    await page.waitForFunction(() => /Ocean Cats/.test(document.querySelector('#modal-content').innerText));
    await page.locator('#gallery-search').fill('ocean');
    assert.equal(await page.locator('.gallery-card').count(), 1);
    await page.locator('#gallery-search').fill('');
    await shot(page, 'nft-gallery');
    await page.locator('.gallery-card', { hasText: 'Pixel Guards' }).click();
    assert.equal(await page.locator('#modal-content .nft-tile').count(), 2);
    await page.locator('#gallery-search').fill('7');
    assert.equal(await page.locator('#modal-content .nft-tile').count(), 1);
    await shot(page, 'nft-gallery-collection');
    // A contact's NFTs.
    await page.evaluate(() => showContactNfts());
    await page.locator('#contact-nfts-choose').click();
    await page.locator('.contact-line .contact-open').first().click();
    await page.locator('.contact-nft-row').waitFor();
    assert.match(await modalText(page), /Holdings snapshot · block 1,995[\s\S]*NFT #42[\s\S]*Holding/);
    assert.match(await modalText(page), /This is not proof that the contact controls the address\./);
    await shot(page, 'contact-nfts');
    // Master key and backup: reveal after the screen lock, write down, verify.
    await page.evaluate(() => openSettingsPage('security'));
    await page.locator('#master-key-row').click();
    await page.locator('#onboarding:not([hidden])').waitFor();
    assert.match(await page.locator('#onboarding').innerText(), /Your recovery backup\./);
    await page.locator('#onboarding .setup-check').check();
    await page.locator('#setup-create').click();
    await page.locator('#onboarding', { hasText: 'Write down your key.' }).waitFor();
    await page.locator('#onboarding button', { hasText: 'Reveal master key' }).click();
    await page.locator('#onboarding', { hasText: 'Hide key now' }).waitFor();
    assert.equal((await calls(page, 'wallet_key_reveal')).length, 1);
    await shot(page, 'master-key');
    await page.locator('#onboarding button', { hasText: 'Hide key now' }).click();
    await page.locator('#onboarding button', { hasText: 'Reveal master key' }).click();
    await page.locator('#onboarding', { hasText: 'Hide key now' }).waitFor();
    assert.equal((await calls(page, 'wallet_key_reveal')).length, 2, 'hidden key is fetched again after the screen lock');
    await page.locator('#onboarding .setup-check').check();
    await page.locator('#onboarding button', { hasText: 'Next · verify backup' }).click();
    await page.locator('#onboarding input').first().fill('ab12'.repeat(16));
    await page.locator('#onboarding button', { hasText: 'Verify backup' }).click();
    await page.locator('#onboarding', { hasText: 'Your wallet is ready.' }).waitFor();
    assert.equal((await calls(page, 'wallet_create_begin')).length, 0);
    await page.locator('#onboarding button', { hasText: 'Open wallet' }).click();
    assert.equal(await page.locator('#onboarding').isHidden(), true);
    checks.push('address book (save with name, favourite, icon; Quick Send and Send use it), favourites, NFT gallery with search, a contact\'s NFTs, master key and backup');

    // iOS 200 / App Store 1.0.0 (24): mining computers, wallets and accounts reorder by drag; computers can be deleted (unpaired).
    const p2 = await open(browser, 'store', errors, () => { window.testRigs = [{ id: 'ra', label: 'Garage rig' }, { id: 'rb', label: 'Office rig' }, { id: 'rc', label: 'Cabin rig' }]; window.testRigState = 'mining'; });
    const drag = async (from, to) => {
      const a = await p2.locator(`.reorder-row[data-id="${from}"] .reorder-handle`).boundingBox(), b = await p2.locator(`.reorder-row[data-id="${to}"]`).boundingBox();
      await p2.mouse.move(a.x + a.width / 2, a.y + a.height / 2); await p2.mouse.down();
      for (let i = 1; i <= 8; i++) await p2.mouse.move(a.x + a.width / 2, a.y + a.height / 2 + (b.y + b.height / 2 - a.y - a.height / 2) * i / 8);
      await p2.mouse.up(); await p2.waitForTimeout(150);
    };
    const order = () => p2.locator('.reorder-row').evaluateAll(rows => rows.map(r => r.dataset.id));
    await p2.evaluate(() => { MiningUI.setTab(true); selectTab('mining'); });
    await p2.locator('#mining-reorder').click();
    assert.equal(await p2.locator('#modal-title').innerText(), 'Reorder computers');
    assert.deepEqual(await order(), ['ra', 'rb', 'rc']);
    await drag('rc', 'ra');
    assert.deepEqual(await order(), ['rc', 'ra', 'rb'], 'dragged to the top');
    assert.deepEqual((await p2.evaluate(() => testCalls.filter(c => c.op === 'mining_order').pop().ids)), ['rc', 'ra', 'rb'], 'saved at once');
    await p2.locator('.reorder-row[data-id="ra"] .reorder-handle').focus(); await p2.keyboard.press('ArrowDown');
    assert.deepEqual(await order(), ['rc', 'rb', 'ra'], 'arrow keys move too');
    await shot(p2, 'reorder-computers');
    await p2.locator('.reorder-row[data-id="rb"] .reorder-delete').click();
    assert.match(await p2.locator('#modal-title').innerText(), /Unpair Office rig\?/);
    await p2.locator('#modal-content .outline-button', { hasText: 'Cancel' }).click();
    assert.equal(await p2.locator('#modal-title').innerText(), 'Reorder computers', 'Cancel returns to the list');
    assert.equal((await calls(p2, 'mining_remove')).length, 0);
    await p2.locator('.reorder-row[data-id="rb"] .reorder-delete').click();
    await p2.locator('#modal-content .danger-fill').click();
    await p2.locator('#modal-title', { hasText: 'Reorder computers' }).waitFor();
    assert.deepEqual(await order(), ['rc', 'ra'], 'deleted computer unpaired and removed');
    assert.deepEqual((await calls(p2, 'mining_remove')).map(c => c.id), ['rb']);
    await p2.locator('#reorder-done').click();
    assert.deepEqual(await p2.locator('.mining-pager-dot, .mining-card').evaluateAll(n => n.length > 0), true);
    // Wallets: Save / Cancel; nothing changes until Save.
    await p2.evaluate(([root, other]) => { $('modal').open && $('modal').close(); MiningUI.setTab(false);
      testState.accounts.wallets.push({ root: other, name: 'Savings', origin: false, selected: 0, scan_next: 0, accounts: [{ index: 0, name: 'Account 1', address: other }] });
      const w = testState.accounts.wallets[0]; w.accounts.push({ index: 1, name: 'Account 2', address: 'o1' + 'd'.repeat(40) }, { index: 2, name: 'Account 3', address: 'o1' + 'e'.repeat(40) });
      paramo1dUpdate(JSON.parse(JSON.stringify(testState))); selectTab('wallet'); openSettingsPage('accountsmanage'); }, [ROOT, OTHER]);
    await p2.locator('#accounts-reorder-wallets').click();
    assert.deepEqual(await order(), [ROOT, OTHER]);
    await drag(OTHER, ROOT);
    assert.deepEqual(await order(), [OTHER, ROOT]);
    assert.equal((await calls(p2, 'accounts_order')).length, 0, 'not saved before Save');
    await p2.locator('#reorder-cancel').click();
    assert.equal((await calls(p2, 'accounts_order')).length, 0, 'Cancel saves nothing');
    await p2.locator('#accounts-reorder-wallets').click();
    await drag(OTHER, ROOT); await shot(p2, 'reorder-wallets');
    await p2.locator('#reorder-save').click();
    await p2.locator('.account-root').first().waitFor();
    assert.deepEqual((await calls(p2, 'accounts_order')).pop().roots, [OTHER, ROOT]);
    assert.deepEqual(await p2.locator('.account-root').evaluateAll(n => n.map(x => x.dataset.root)), [OTHER, ROOT], 'page shows the new order');
    // Accounts: saved on this phone at each move; the page lists them in that order.
    await p2.locator('#accounts-reorder').click();
    assert.deepEqual(await order(), ['0', '1', '2']);
    await drag('2', '0');
    assert.deepEqual(await order(), ['2', '0', '1']);
    await shot(p2, 'reorder-accounts');
    await p2.locator('#reorder-done').click();
    await p2.locator('.account-row').first().waitFor();
    assert.deepEqual(await p2.locator('.account-row').evaluateAll(n => n.map(x => x.dataset.index)), ['2', '0', '1']);
    assert.equal(await p2.evaluate((r) => localStorage.getItem(`accounts-order:${r}`), ROOT), '[2,0,1]');
    // Light look titles (iOS 200 fix): after Cyber and World, Light's page and modal titles use Light's ink, not the old look's.
    const ink = async () => p2.evaluate(() => [getComputedStyle(document.querySelector('.settings-hero h2, .settings-hero strong, #settings-panel h1, .page-heading h1') || document.body).color, getComputedStyle(document.documentElement).getPropertyValue('--ink').trim()]);
    for (const from of ['cyber', 'world']) {
      await p2.evaluate((look) => { testState.settings.theme = look; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); openSettingsPage('accounts'); }, from);
      await p2.evaluate(() => { testState.settings.theme = 'light'; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
      await p2.waitForTimeout(100);
      const [color] = await ink();
      const rgb = color.match(/\d+/g).map(Number); const lum = (0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]) / 255;
      assert.ok(lum < 0.35, `Light title is dark ink after ${from} (got ${color})`);
    }
    await shot(p2, 'light-titles');
    await p2.close();
    checks.push('iOS (24): reorder computers by drag (saved at once, arrow keys, delete = unpair with confirmation), reorder wallets (Save/Cancel), reorder accounts (saved on this phone), Light titles after Cyber/World');

    // iOS 201: once, right after the first app code is saved, offer the phone's own unlock (fingerprint or screen lock).
    for (const answer of ['yes', 'no']) {
      const p3 = await open(browser, 'store', errors);
      await p3.evaluate(() => { localStorage.removeItem('biometricOfferPending.v1'); testState.security = { available: true, enabled: false };
        testState.app_code = { set: false, kind: '', erase_on_ten: false, attempts: 0 }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
      await p3.locator('#app-code-setup:not([hidden])').waitFor();
      for (let i = 0; i < 2; i++) { await p3.locator('#app-code-input').fill('583920'); await p3.locator('#app-code-continue').click(); }
      await p3.locator('#modal-title', { hasText: 'Unlock with fingerprint or screen lock?' }).waitFor();
      assert.match(await modalText(p3), /instead of typing your app code\. You can change this anytime in Settings → Wallet\./);
      if (answer === 'yes') await shot(p3, 'unlock-offer');
      await p3.locator(answer === 'yes' ? '#unlock-offer-yes' : '#unlock-offer-no').click();
      await p3.waitForFunction(() => !$('modal').open);
      assert.deepEqual([...new Set((await calls(p3, 'app_lock')).map(c => c.enabled))], answer === 'yes' ? [true] : []);
      await p3.evaluate(() => { paramo1dUpdate(JSON.parse(JSON.stringify(testState))); render(); });
      assert.equal(await p3.evaluate(() => $('modal').open), false, 'offered only once');
      // Changing the code later never offers it again.
      await p3.evaluate(() => { testState.security.enabled = false; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); AppCodeSetup.open(false); });
      for (let i = 0; i < 2; i++) { await p3.locator('#app-code-input').fill('583921'); await p3.locator('#app-code-continue').click(); }
      await p3.waitForTimeout(200);
      assert.equal(await p3.evaluate(() => $('modal').open), false, 'not offered when changing the code');
      await p3.close();
    }
    checks.push('iOS (25): one-time "Unlock with fingerprint or screen lock?" after the first app code (Use / Not now), never again');

    // 26 Nov hand-off: the improved Mining view (iOS 202), mining alerts (iOS 203), the rig graphic, the guide link and the shield icon.
    {
      const gpuStatus = (id) => id === 'cpu' ? { running: true, preferredMode: 'cpu', launched: { mode: 'cpu' }, telemetry: { hashrateHs: 18400, accepted: 40, rejected: 0 },
          tuning: { cpuThreads: 8, maxThreads: 16, cpuThreadsAuto: 'on' } }
        : { running: window.testRunning !== false, launched: { mode: 'gpu-pool', pool: 'pool.parano1dworld.com' }, settings: { worker: 'garage' },
          telemetry: { hashrateHs: 401464247, accepted: 57, rejected: 15 },
          stats: { at: new Date().toISOString(), gpus: [
            { index: 0, tempC: 64, powerW: 268, powerLimitW: 272, defaultLimitW: 320, minLimitW: 150, maxLimitW: 360, utilPct: 99, fanPct: 58 },
            { index: 1, tempC: 79, powerW: 171, powerLimitW: 170, defaultLimitW: 200, minLimitW: 100, maxLimitW: 220, utilPct: 97, fanPct: null }] },
          hardwareSummary: { gpus: [{ index: 0, name: 'RTX 4080' }, { index: 1, name: 'RTX 4070' }] },
          tuning: { gpuPowerPct: 85, gpuMaxC: 85, safetyOn: 'on' }, safetyEvent: window.testSafety ? { reason: 'GPU 1 reached 86 °C; mining stopped to cool down', at: '2026-11-26T20:00:00Z' } : undefined };
      const pm = await open(browser, 'store', errors, () => { window.testRigs = [{ id: 'r1', label: 'Garage rig' }, { id: 'cpu', label: 'Office PC' }]; });
      await pm.evaluate((fn) => { window.testRigStatus = eval('(' + fn + ')'); }, gpuStatus.toString());
      await pm.evaluate(() => { MiningUI.setTab(true); selectTab('mining'); });
      await pm.locator('.mining-card[data-rig="r1"] .mining-gpus').waitFor();
      const card = pm.locator('.mining-card[data-rig="r1"]');
      const text = await card.innerText();
      assert.match(text, /401\.46 MH\/s/, 'hashrate in units');
      assert.doesNotMatch(text, /401464247/, 'never the raw H/s');
      assert.match(text, /15 rejected \(20\.8%\)/);
      assert.match(text, /Rejects are high\. Common causes: two miners on the same GPUs, a GPU overclock that’s too high, or a weak connection to the pool\./);
      assert.match(text, /GPU 0 · RTX 4080/); assert.match(text, /268 W of 272 W/); assert.match(text, /Load 99%/);
      assert.equal(await card.locator('.mining-reading.cool').first().innerText(), '64 °C');
      assert.equal(await card.locator('.mining-reading.warm').first().innerText(), '79 °C', 'amber within 10 °C of the limit');
      assert.ok((await card.locator('.mining-gpu').nth(1).innerText()).includes('—'), 'unknown fan shows a dash, never 0');
      assert.match(text, /GPU 0 ≈ 272 W · GPU 1 ≈ 170 W/, 'watts per card at 85%');
      assert.equal(await card.locator('.mining-apply').count(), 0, 'Apply only after a change');
      await shot(pm, 'mining-gpus');
      // Controls: change power and temperature, then Apply sends only those fields, as strings.
      await card.locator('.mining-slider').evaluate((el) => { el.value = '80'; el.dispatchEvent(new Event('input')); el.dispatchEvent(new Event('change')); });
      await card.locator('button[aria-label="Raise temperature limit"]').click();
      await pm.locator('.mining-card[data-rig="r1"] .mining-apply').waitFor();
      assert.match(await card.innerText(), /A new power level restarts the miner briefly\./);
      await shot(pm, 'mining-controls');
      await pm.evaluate(() => { window.testApplied = 'miner restarting to apply'; });
      await card.locator('.mining-apply').click();
      await pm.locator('.mining-tune-result').waitFor();
      assert.deepEqual(await pm.evaluate(() => window.testTuned), { gpuPowerPct: '80', gpuMaxC: '86' });
      assert.equal(await card.locator('.mining-tune-result').innerText(), 'Miner restarting to apply.');
      // Safety stop: turning it off asks first; Cancel keeps it on.
      await card.locator('.mining-controls .connection-toggle').click();
      assert.equal(await pm.locator('#modal-title').innerText(), 'Turn off the safety stop?');
      assert.match(await modalText(pm), /Mining will keep going even if a GPU passes 85 °C\./);
      await pm.locator('#modal-content .outline-button', { hasText: 'Cancel' }).click();
      assert.equal(await card.locator('.mining-apply').count(), 0);
      // Safety stop banner and the Start note.
      await pm.evaluate(() => { window.testSafety = true; window.testRunning = false; });
      // force a refresh through the Options menu
      await card.locator('button[aria-label="Options for Garage rig"]').click();
      await pm.locator('#modal-content button', { hasText: 'Refresh' }).click();
      await pm.locator('.mining-card[data-rig="r1"] .mining-safety-banner').waitFor();
      assert.equal(await card.locator('.mining-safety-banner').innerText(), 'Safety stop: GPU 1 reached 86 °C; mining stopped to cool down');
      assert.match(await card.innerText(), /Only start this if nothing else is mining on this computer’s GPUs\./);
      await shot(pm, 'mining-safety');
      // CPU computer: threads stepper with (auto), no GPU card.
      const cpuCard = pm.locator('.mining-card[data-rig="cpu"]');
      await pm.locator('.mining-chip', { hasText: 'Office PC' }).click();
      await cpuCard.locator('.mining-controls').waitFor();
      assert.match(await cpuCard.innerText(), /18\.40 kH\/s/); assert.match(await cpuCard.innerText(), /8 \(auto\)/);
      assert.equal(await cpuCard.locator('.mining-gpus').count(), 0);
      // Guide link and the Mining alerts row.
      assert.equal(await pm.locator('#mining-guide').innerText(), 'First time mining? Guides for a PC or laptop');
      await pm.locator('#mining-guide').click();
      assert.deepEqual([...new Set((await calls(pm, 'open_link')).map(c => c.url))], ['https://parano1dworld.com/#Mining']);
      assert.equal(await pm.locator('#mining-alerts-row .mining-alerts-state').innerText(), 'Set up');
      await pm.locator('#mining-alerts-row').click();
      await pm.locator('#mining-alert-offline').waitFor();
      const page = await modalText(pm);
      for (const line of ['When a computer needs you. No addresses or amounts.', 'A computer goes offline', 'A safety stop or cooldown happens', 'A GPU runs hot', 'Mining stops by itself', 'Rejected shares go above 5%', 'Open Android notification settings'])
        assert.ok(page.includes(line), line);
      for (const k of ['offline', 'safety', 'hot', 'stopped', 'rejects']) assert.equal(await pm.locator(`#mining-alert-${k} .connection-toggle`).getAttribute('aria-checked'), 'false', `${k} off by default`);
      assert.equal(await pm.locator('#mining-alert-margin').count(), 0);
      await pm.locator('#mining-alert-hot .connection-toggle').click();
      await pm.locator('#mining-alert-margin').waitFor();
      assert.match(await pm.locator('#mining-alert-margin').innerText(), /Warn me\s*5 °C before the limit/);
      await pm.locator('#mining-alert-margin button[aria-label="Warn further from the limit"]').click();
      await pm.waitForFunction(() => window.testMiningAlerts.margin === 6);
      await pm.locator('#mining-alerts-how summary').click();
      assert.match(await modalText(pm), /about every 15 minutes or longer\. Battery saver can delay checks\./);
      await shot(pm, 'mining-alerts');
      // Refused notification permission: the switch stays off and the message shows.
      await pm.evaluate(() => { window.testNotificationsRefused = true; });
      await pm.locator('#mining-alert-offline .connection-toggle').click();
      await pm.locator('#mining-alerts-error').waitFor();
      assert.equal(await pm.locator('#mining-alerts-error').innerText(), 'Allow notifications in Android settings to receive mining alerts.');
      assert.equal(await pm.locator('#mining-alert-offline .connection-toggle').getAttribute('aria-checked'), 'false');
      await pm.locator('#modal-content .settings-back').click();
      await pm.waitForFunction(() => !$('modal').open);
      assert.equal(await pm.locator('#mining-alerts-row .mining-alerts-state').innerText(), 'On');
      // Settings → Notifications → Mining → Mining alerts.
      await pm.evaluate(() => { showSettings(); openSettingsPage('notifications'); });
      await pm.locator('#notifications-mining-alerts').click();
      await pm.locator('#mining-alert-hot').waitFor();
      await pm.close();
      // Before pairing: the rig graphic.
      const pe = await open(browser, 'store', errors, () => { window.testRigs = []; });
      await pe.evaluate(() => { MiningUI.setTab(true); selectTab('mining'); });
      await pe.locator('.mining-hero img').waitFor();
      assert.equal(await pe.locator('.mining-hero-title').innerText(), 'Your rig, in your pocket');
      assert.ok(await pe.locator('.mining-hero img').evaluate(i => i.complete && i.naturalWidth > 100), 'rig graphic loads');
      assert.equal(await pe.locator('#mining-alerts-row').count(), 0, 'no alerts row before pairing');
      await shot(pe, 'mining-hero');
      // Shield icon for Parano1d mode: outline when off, filled with a tick when on, top bar and Settings, every look.
      for (const look of ['dark', 'light', 'cyber', 'world']) {
        await pe.evaluate((l) => { testState.settings.theme = l; testState.paranoid_mode = false; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); selectTab('wallet'); }, look);
        assert.equal(await pe.locator('#paranoid-switch .shield-off').isVisible(), true);
        assert.equal(await pe.locator('#paranoid-switch .shield-on').isVisible(), false);
        await pe.evaluate(() => { testState.paranoid_mode = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
        assert.equal(await pe.locator('#paranoid-switch .shield-on').isVisible(), true);
        assert.equal(await pe.locator('#paranoid-switch .shield-on path').count(), 2, 'filled shield plus a tick');
        await pe.evaluate(() => { showSettings(); });
        assert.equal(await pe.locator('#modal-content .settings-line').first().locator('use').getAttribute('href'), 'icons.svg#shield-check');
        if (look === 'dark' || look === 'world') await shot(pe, `shield-on-${look}`);
        await pe.evaluate(() => { $('modal').close(); testState.paranoid_mode = false; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); showSettings(); });
        assert.equal(await pe.locator('#modal-content .settings-line').first().locator('use').getAttribute('href'), 'icons.svg#shield');
        await pe.evaluate(() => $('modal').close());
      }
      await pe.close();
      checks.push('26 Nov: Mining view (units, reject % and note, GPUs card, Controls with changed-fields-only Apply, safety confirm, red banner, start note, CPU threads), mining alerts screen (off by default, margin, refused permission), alerts row and Settings link, guide link, rig graphic, shield icon in every look');
    }

    {
      // 26 Nov (night): Settings › Voice & car. Android Auto mining switches off by default, a notice before turning one on,
      // Cancel changes nothing, Stop and Start-and-stop exclusive, turning off asks nothing, app-only section without the car screen.
      const pv = await open(browser, 'store', errors);
      await pv.evaluate(() => showSettings());
      await pv.locator('#settings-look').click(); // iOS 68: Look and device › Voice & car
      await pv.locator('#settings-voice').click();
      await pv.locator('#voice-mining_status').waitFor();
      for (const k of ['mining_status', 'mining_stop', 'mining_start_stop']) assert.equal(await pv.locator(`#voice-${k} .connection-toggle`).getAttribute('aria-checked'), 'false', `${k} off by default`);
      assert.equal(await pv.locator('#voice-confirm_start_stop .connection-toggle').getAttribute('aria-checked'), 'true', 'fingerprint for Start and Stop on by default');
      const voiceText = await modalText(pv);
      for (const line of ['Everything here is off until you turn it on.', 'Mining status in the car', 'Stop mining from the car', 'Start and stop mining from the car', 'Only one of these two can be on.',
        'Never an address, pool, payout or amount.', 'Fingerprint or screen lock for Start and Stop', 'Sending NOID, tokens or NFTs', 'aren’t available on Android yet'])
        assert.ok(voiceText.includes(line), line);
      await pv.locator('#voice-mining_stop .connection-toggle').click();
      await pv.locator('#voice-notice').waitFor();
      assert.match(await pv.locator('#voice-notice').innerText(), /could stop mining on your computers/);
      await pv.locator('#voice-notice-go').click();
      await pv.locator('#voice-mining_stop .connection-toggle[aria-checked="true"]').waitFor();
      await pv.locator('#voice-mining_start_stop .connection-toggle').click();
      await pv.locator('#voice-notice-go').click();
      await pv.locator('#voice-mining_start_stop .connection-toggle[aria-checked="true"]').waitFor();
      assert.equal(await pv.locator('#voice-mining_stop .connection-toggle').getAttribute('aria-checked'), 'false', 'only one control switch on');
      await pv.locator('#voice-mining_status .connection-toggle').click();
      await pv.locator('#voice-notice').waitFor();
      await pv.locator('#modal-content button', { hasText: 'Cancel' }).click();
      await pv.locator('#voice-mining_status').waitFor();
      assert.equal(await pv.locator('#voice-mining_status .connection-toggle').getAttribute('aria-checked'), 'false', 'Cancel leaves it off');
      assert.equal((await calls(pv, 'mining_voice_set')).filter(c => 'mining_status' in c).length, 0, 'nothing sent after Cancel');
      await pv.locator('#voice-mining_start_stop .connection-toggle').click();
      await pv.waitForFunction(() => window.testVoice.mining_start_stop === false);
      await pv.locator('#voice-mining_start_stop').waitFor();
      assert.equal(await pv.locator('#voice-notice').count(), 0, 'turning off shows no notice');
      await shot(pv, 'voice-car');
      // Android Auto messages: off by default, a notice before on, and off (no switches) in Parano1d mode.
      for (const k of ['chat_read', 'chat_send']) assert.equal(await pv.locator(`#voice-${k} .connection-toggle`).getAttribute('aria-checked'), 'false', `${k} off by default`);
      await pv.locator('#voice-chat_read .connection-toggle').click();
      assert.match(await pv.locator('#voice-notice').innerText(), /Google’s Android Auto handles the text/);
      await pv.locator('#voice-notice-go').click();
      await pv.locator('#voice-chat_read .connection-toggle[aria-checked="true"]').waitFor();
      await pv.evaluate(() => { testState.paranoid_mode = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); voiceState = null; openSettingsPage('voice'); });
      await pv.locator('#voice-chat-paranoid').waitFor();
      assert.equal(await pv.locator('#voice-chat_read .connection-toggle').count(), 0, 'no message switches in Parano1d mode');
      await shot(pv, 'voice-car-paranoid');
      await pv.evaluate(() => { testState.paranoid_mode = false; window.testVoice.chat_read = false; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); voiceState = null; openSettingsPage('voice'); });
      await pv.locator('#voice-chat_read .connection-toggle').waitFor();
      await pv.evaluate(() => { window.testVoice.car_available = false; voiceState = null; openSettingsPage('voice'); });
      await pv.waitForFunction(() => voiceState && voiceState.car_available === false);
      await pv.evaluate(() => openSettingsPage('voice'));
      assert.equal(await pv.locator('#voice-mining_status').count(), 0, 'no car switches without the car screen');
      assert.equal(await pv.locator('#voice-confirm_start_stop').count(), 1);
      await pv.close();
      checks.push('26 Nov: Voice & car page (car switches off by default, notice before on, Cancel sends nothing, Stop / Start-and-stop exclusive, off asks nothing, app section without the car screen)');
    }

    {
      // 27 Nov (iOS update 1127): Appearance order, Terminal look (internal only), status wording, unreadable avatar, Parano1d mode wording.
      const pt = await open(browser, 'internal', errors);
      await pt.evaluate(() => { showSettings(); openSettingsPage('appearance'); });
      assert.deepEqual(await pt.evaluate(() => [...document.querySelectorAll('[id^=look-]')].map(e => e.id.slice(5))), ['system', 'light', 'dark', 'terminal', 'world', 'cyber']);
      await pt.locator('#look-terminal').click();
      await pt.waitForFunction(() => document.documentElement.dataset.look === 'terminal' && document.documentElement.dataset.theme === 'dark');
      await pt.evaluate(() => { $('modal').close(); selectTab('wallet'); });
      assert.equal(await pt.evaluate(() => getComputedStyle(document.body).backgroundColor), 'rgb(12, 19, 17)');
      assert.equal(await pt.locator('#terminal-status-text').innerText(), 'Block 2,000');
      assert.match(await pt.locator('#terminal-usd').innerText(), /^NOID · /);
      assert.equal(await pt.locator('#verified-block').isVisible(), false, 'Terminal never repeats the dollar line');
      for (const b of await pt.locator('.round-actions button').all()) assert.ok((await b.boundingBox()).height >= 70, 'tiles at least 70 px');
      await pt.evaluate(() => { testState.offline = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
      assert.equal(await pt.locator('#terminal-status-text').innerText(), 'Offline · saved');
      await pt.evaluate(() => { testState.offline = false; testState.paranoid_mode = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
      assert.equal(await pt.evaluate(() => getComputedStyle(document.body).backgroundColor), 'rgb(19, 16, 12)', 'Terminal orange in Parano1d mode');
      await shot(pt, 'terminal-home-orange');
      await pt.evaluate(() => { showSettings(); });
      assert.match(await modalText(pt), /On: blockchain peers only/);
      await pt.evaluate(() => { $('modal').close(); testState.paranoid_mode = false; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
      await shot(pt, 'terminal-home');
      assert.equal(await pt.evaluate(() => Avatars.displayText(Avatars.PREFIX + '{"version":9,"kind":"future"}')), 'Shared an avatar this version can’t show.');
      await pt.close();
      const ps = await open(browser, 'store', errors);
      await ps.evaluate(() => { showSettings(); openSettingsPage('appearance'); });
      assert.deepEqual(await ps.evaluate(() => [...document.querySelectorAll('[id^=look-]')].map(e => e.id.slice(5))), ['system', 'light', 'dark', 'terminal', 'world', 'cyber'], 'Play edition: Terminal too (owner, 27 Nov)');
      await ps.evaluate(() => { testState.settings.theme = 'terminal'; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
      assert.equal(await ps.evaluate(() => document.documentElement.dataset.look), 'terminal');
      await ps.close();
      checks.push('27 Nov: Appearance order, Terminal (palette, orange, status row, 70 px tiles, no repeated dollar line; both editions), Parano1d mode wording, unreadable shared avatar');
    }

    {
      // iOS 221: Available and Pending under the balance (only the shown wallet's sends), and back to Home after a send.
      const ph = await open(browser, 'internal', errors);
      await ph.evaluate(([other]) => {
        testState.prepared_payments = [{ txid: 'ef'.repeat(32), to: 'o1' + 'c'.repeat(40), amount: '1.000000', fee: '0.010000', submitted: true },
          { txid: 'ee'.repeat(32), to: 'o1' + 'd'.repeat(40), amount: '5.000000', fee: '0.010000', submitted: true, from: other }];
        paramo1dUpdate(JSON.parse(JSON.stringify(testState))); selectTab('wallet');
      }, [OTHER]);
      await ph.locator('#pending-row').waitFor();
      assert.match(await ph.locator('#available-row').innerText(), /Available\s+11\.490000 NOID/);
      assert.match(await ph.locator('#pending-row').innerText(), /Pending\s+1 transfer sending\s+−1\.010000 NOID/, 'another wallet\'s send is not counted');
      assert.match(await ph.locator('#reserved-line').innerText(), /Pending includes network fees and is released when each transfer confirms\./);
      await shot(ph, 'home-pending');
      // iOS 226/31: tied to the balance's block. The owner's case: balance 74.460296 at 357,367 already includes the sends at
      // 357,342 (indexed), 357,353 (verified receipt) and 357,360 (indexed): none subtracted again. One indexed above the
      // balance's block, and one not indexed yet, still are.
      const shown = await ph.evaluate(() => {
        const t = JSON.parse(JSON.stringify(testState));
        t.chain = { ...t.chain, balance: '74.460296', height: 357367, balance_height: 357367 };
        t.receipts = [...(t.receipts || []), { txid: '22'.repeat(32), verified: true, height: 357353, amount: '2.000000' }];
        t.prepared_payments = [
          { txid: '11'.repeat(32), to: 'o1' + 'c'.repeat(40), amount: '5.000000', fee: '0.009000', submitted: true, indexed_height: 357342 },
          { txid: '22'.repeat(32), to: 'o1' + 'c'.repeat(40), amount: '2.000000', fee: '0.009000', submitted: true },
          { txid: '33'.repeat(32), to: 'o1' + 'c'.repeat(40), amount: '2.000000', fee: '0.009000', submitted: true, indexed_height: 357360 },
          { txid: '44'.repeat(32), to: 'o1' + 'c'.repeat(40), amount: '1.000000', fee: '0.009000', submitted: true, indexed_height: 357370 },
          { txid: '55'.repeat(32), to: 'o1' + 'c'.repeat(40), amount: '0.500000', fee: '0.009000', submitted: true }];
        paramo1dUpdate(t); return true;
      });
      assert(shown);
      await ph.waitForFunction(() => /2 transfers sending/.test(document.querySelector('#pending-row')?.innerText || ''));
      assert.match(await ph.locator('#pending-row').innerText(), /−1\.518000 NOID/, 'each send comes off exactly once');
      assert.match(await ph.locator('#available-row').innerText(), /Available\s+72\.942296 NOID/);
      // iOS 54/250: the big number is the balance after sending, and returns when nothing is pending.
      assert.equal(await ph.locator('#balance').innerText(), '72.942296');
      assert.match(await ph.locator('#balance-eyebrow').innerText(), /AFTER SENDING/i);
      await ph.evaluate(() => { testState.prepared_payments = []; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
      assert.equal(await ph.locator('#reserved-line').isVisible(), false, 'nothing pending: Home as before');
      assert.doesNotMatch(await ph.locator('#balance-eyebrow').innerText(), /AFTER SENDING/i, 'nothing pending: the plain verified balance');
      // A payment to this wallet that arrived over Bluetooth: shown as incoming, never added to the balance.
      const before = await ph.locator('#balance').innerText();
      await ph.evaluate(() => {
        const me = testState.profile.address;
        testState.messages = (testState.messages || []).concat([{ id: 'b'.repeat(64), chat: 'd:' + 'c'.repeat(64), status: 'received', via_nearby: true, created_ms: Date.now(),
          sender: { id: 'c'.repeat(64), name: 'Riley' }, message: { type: 'transaction', intent_hex: '00' },
          payment: { txid: 'd'.repeat(64), outputs: [{ address: me, amount_micronoid: '2000000' }, { address: 'o1' + 'q'.repeat(58), amount_micronoid: '5000000' }] } }]);
        paramo1dUpdate(JSON.parse(JSON.stringify(testState)));
      });
      const incoming = await ph.locator('#incoming-line').innerText();
      assert.match(incoming, /Incoming by Bluetooth/); assert.match(incoming, /Not confirmed/);
      assert.match(incoming, /\+2(\.0+)? NOID/, 'only the part paid to this wallet');
      assert.equal(await ph.locator('#balance').innerText(), before, 'an unconfirmed incoming payment never changes the balance');
      await ph.evaluate(() => { testState.receipts = (testState.receipts || []).concat([{ txid: 'd'.repeat(64), verified: true, height: 1 }]); paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
      assert.equal(await ph.locator('#incoming-line').isVisible(), false, 'confirmed: no longer incoming');
      await ph.evaluate(() => { testState.messages = testState.messages.filter(m => m.id !== 'b'.repeat(64)); testState.receipts = testState.receipts.filter(r => r.txid !== 'd'.repeat(64)); paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
      await ph.evaluate(() => Payments.showSheet({ review_id: 'r9', to: 'o1' + 'c'.repeat(40), amount: '2.000000', fee: '0.010000', total: '2.010000' },
        { home: true, send: async () => ({ state: JSON.parse(JSON.stringify(testState)), txid: 'ab'.repeat(32), submitted: true }) }));
      await ph.click('#sheet-approve'); await ph.click('#sheet-approve');
      await ph.locator('#sent-banner').waitFor();
      assert.equal(await ph.locator('#sent-banner').innerText(), 'Sent 2.000000 NOID · confirming');
      assert.equal(await ph.evaluate(() => $('modal').open), false, 'the send screen closes');
      assert.equal(await ph.evaluate(() => tab), 'wallet');
      await shot(ph, 'sent-banner');
      await ph.close();
      checks.push('iOS 226/31: pending follows the shown balance height (each send subtracted once); iOS 221: Available / Pending rows (shown wallet only, hidden when nothing pends), Home with "Sent … · confirming" after a send');
    }

    {
      // iOS 227–229: history order and tags, three end states, background receipt checks, Device node, Connection.
      const pg = await open(browser, 'internal', errors);
      const now = await pg.evaluate(() => Date.now());
      await pg.evaluate((now) => {
        const t = testState; // the bridge answers later calls with testState, so change it in place
        t.chain = { ...t.chain, height: 300100, balance_height: 300100, checked_at_ms: now - 60000, balance: '12.500000' };
        t.connection = { ...(t.connection || {}), online: true };
        t.prepared_payments = [
          { txid: '61'.repeat(32), to: 'o1' + 'c'.repeat(40), amount: '1.000000', fee: '0.009000', submitted: true, created_ms: now - 3 * 3600000 },
          { txid: '62'.repeat(32), to: 'o1' + 'd'.repeat(40), amount: '2.000000', fee: '0.009000', submitted: true, created_ms: now - 2 * 3600000, outcome: 'unspent', outcome_height: 300050 },
          { txid: '63'.repeat(32), to: 'o1' + 'e'.repeat(40), amount: '3.000000', fee: '0.009000', submitted: true, created_ms: now - 3600000, outcome: 'spent', outcome_height: 300060 },
          { txid: 'ab'.repeat(32), to: 'o1' + 'f'.repeat(40), amount: '0.500000', fee: '0.009000', submitted: true, created_ms: now - 120000 }];
        t.observations = [...(t.observations || []), { id: 'obs-ab', chat: 'wallet', created_ms: now, sender: t.profile, message: { type: 'relay_update', txid: 'ab'.repeat(32), stage: 'included', receipt_hex: '00' } }];
        t.receipts = (t.receipts || []).filter(r => r.txid !== 'ab'.repeat(32));
        paramo1dUpdate(JSON.parse(JSON.stringify(t)));
      }, now);
      // Background receipt check: no screen open, the found receipt is checked on this phone.
      await pg.waitForFunction(() => testCalls.some(c => c.op === 'receipt_verify' && c.expected_txid === 'ab'.repeat(32)));
      checks.push('iOS 229: a found receipt of a sent payment is verified in the background, no screen open');
      await pg.evaluate(() => showHistory());
      await pg.locator('#history-list .send-row').first().waitFor();
      // 14 Dec (as iOS 99): compact rows (title, time, amount, a pill only when pending or failed) in day groups; the
      // full outcome is in the row's summary.
      const rowsOf = () => pg.locator('#history-list .receipt-row').evaluateAll(n => n.map(x => ({ txid: x.dataset.txid, text: x.innerText.replace(/\s+/g, ' ') })));
      const rows = await rowsOf();
      const old = rows.findIndex(r => r.txid === '61'.repeat(32)), failedAt = rows.findIndex(r => r.txid === '62'.repeat(32)), doneAt = rows.findIndex(r => r.txid === '63'.repeat(32));
      const failed = rows[failedAt].text, done = rows[doneAt].text;
      assert.match(rows[old].text, /Sending.*−1\.000000 NOID.*Pending/i);
      assert(rows.slice(0, old + 1).every(r => /Pending/i.test(r.text)) && old < failedAt && old < doneAt, 'a pending transfer stays pinned at the top, however old');
      assert.equal(await pg.locator('#history-list .history-day').first().innerText(), 'PENDING');
      assert.match(failed, /Didn’t go through.*−2\.000000 NOID.*Failed/i);
      assert.match(done, /Sent.*−3\.000000 NOID/); assert.doesNotMatch(done, /Pending|Failed/i);
      assert(doneAt < failedAt, 'one sort key per row: newer block first');
      await pg.locator(`#history-list .receipt-row[data-txid="${'62'.repeat(32)}"]`).click();
      assert.match(await pg.locator('#payment-status-text').innerText(), /Didn’t go through · the coins are back in your balance \(block 300,050\)/);
      assert.equal(await pg.locator('#payment-details').getAttribute('open'), null, 'the ID is folded under Details');
      const sentCard = await pg.locator('#modal').innerText();
      assert.match(sentCard, /You sent[\s\S]*2\.000000 NOID[\s\S]*Amount sent[\s\S]*Network fee[\s\S]*0\.009000 NOID[\s\S]*Total[\s\S]*2\.009000 NOID/, 'iOS 101: the tile, then amount, fee and total');
      await pg.evaluate(() => showHistory()); await pg.locator('#history-list .send-row').first().waitFor();
      await pg.locator(`#history-list .receipt-row[data-txid="${'63'.repeat(32)}"]`).click();
      assert.match(await pg.locator('#payment-status-text').innerText(), /Completed · its coins are spent in your verified balance \(block 300,060\)/);
      await pg.evaluate(() => showHistory()); await pg.locator('#history-list .send-row').first().waitFor();
      await pg.click('#history-filter-received');
      assert.equal(await pg.locator('#history-list .send-row').count(), 0, 'Received leaves out what this phone sent');
      await pg.click('#history-filter-all');
      await shot(pg, 'history-tags');
      // The settled ones are no longer Pending on Home.
      await pg.evaluate(() => $('modal').close());
      assert.doesNotMatch(await pg.locator('#reserved-line').innerText(), /3 transfers/);
      checks.push('iOS 229: history pins Pending, tags Failed; Completed / Didn’t go through from the coin check; settled payments leave Pending');
      // Device node card and the Connection choice.
      await pg.evaluate(() => openSettingsPage('network'));
      await pg.locator('#device-node-card').waitFor();
      const card = await pg.locator('#device-node-card').innerText();
      assert.match(card, /Status\s+Synced[\s\S]*Verified block\s+300,100[\s\S]*Last verified\s+1 min ago[\s\S]*NFT and token data/);
      assert.equal(await pg.locator('#node-diagnostics').getAttribute('open'), null, 'Diagnostics start folded');
      assert.equal(await pg.locator('#connection-mode [data-mode="fast"]').getAttribute('aria-pressed'), 'true');
      assert.match(await pg.locator("#modal-content").innerText(), /Connection[\s\S]*Internet[\s\S]*Offline mode[\s\S]*Live USD estimates[\s\S]*Verification[\s\S]*On-device node[\s\S]*Network check[\s\S]*Advanced/i);
      await shot(pg, 'network-settings');
      await pg.locator('#connection-mode [data-mode="paranoid"]').click();
      await pg.waitForFunction(() => testCalls.some(c => c.op === 'paranoid_mode' && c.enabled === true));
      checks.push('iOS 229 Settings › Network: Connection Fast/Parano1d, Internet, Verification (Device node card with Diagnostics folded), Advanced');
      // iOS 227 Combine coins: Max to this wallet's own address, with the usual review.
      await pg.evaluate(() => { $('modal').close(); showCombineCoins(); });
      await pg.click('#combine-review');
      await pg.waitForFunction(() => /Check your payment/.test(document.querySelector('#modal')?.innerText || ''));
      const combine = (await calls(pg, 'payment_preview')).at(-1);
      assert.equal(combine.address, await pg.evaluate(() => state.profile.address)); assert.equal(combine.send_max, true);
      checks.push('iOS 227 Combine coins: a reviewed Max payment to the same wallet');
      // Receive notes.
      await pg.evaluate(() => { $('modal').close(); $('receive-button').click(); });
      assert.match(await pg.locator('#modal-content').innerText(), /Check the full address before sharing it\.[\s\S]*Only your public address is shared\. Your key stays on this phone\./);
      await pg.close();
    }

    {
      // iOS 59–61 on Android: hidden assets, unread counts on the switch, cold wallet screens, own-post menu, low memory.
      const pg = await open(browser, 'internal', errors, () => { try { localStorage.clear(); } catch { } });
      await pg.evaluate(() => selectTab('nfts'));
      await pg.waitForFunction(() => document.querySelectorAll('#nft-view .nft-tile').length === 3);
      await pg.locator('#nft-view .nft-tile').first().dispatchEvent('contextmenu');
      await pg.locator('#hide-asset').click();
      await pg.waitForFunction(() => document.querySelectorAll('#nft-view .nft-tile').length === 2);
      await pg.evaluate(() => { openSettingsPage('nfts'); });
      assert.match(await modalText(pg), /Hidden assets[\s\S]*1 hidden/);
      await pg.locator('#hidden-assets-row').click();
      assert.match(await modalText(pg), /Show[\s\S]*still count as held[\s\S]*chosen in Send/);
      await pg.locator('#hidden-show-all').click();
      await pg.waitForFunction(() => document.querySelectorAll('#nft-view .nft-tile').length === 3);
      // A hidden collection also hides NFTs from it that arrive later.
      await pg.evaluate(() => { HiddenAssets.hide('collection', 'a'.repeat(64), 'Pixel Guards'); testAssets.holdings.items.push({ type: 'nft', collection_id: 'a'.repeat(64), serial: '9', owner: state.profile.address, metadata_hash: 'm9' }); assetState.data = null; $('modal').close(); loadAssets(); });
      await pg.waitForFunction(() => document.querySelectorAll('#nft-view .nft-tile').length === 1);
      assert.equal(await pg.evaluate(() => assetView().nfts.length), 4, 'hidden NFTs still count as held');
      await pg.evaluate(() => HiddenAssets.showAll());
      checks.push('iOS 59 hide tokens/NFTs/collections: long-press Hide, Settings › NFTs › Hidden assets with Show all, later NFTs of a hidden collection stay hidden, still held');

      await pg.evaluate(() => {
        localStorage.setItem('public-seen-ms', String(Date.now() - 60000));
        const v = JSON.parse(JSON.stringify(state)); const other = { id: '33'.repeat(32), name: 'Riley', box_key: 'cc'.repeat(32) };
        for (let i = 0; i < 3; i++) v.messages.push({ id: `new-${i}`, chat: 'g:parano1d', sender: other, message: { type: 'text', text: `post ${i}` }, created_ms: Date.now() - i, status: 'received' });
        paramo1dUpdate(v); selectTab('direct');
      });
      assert.equal(await pg.locator('.chat-switch [data-chat="groups"] .tab-unread').first().innerText(), '3');
      await pg.evaluate(() => selectTab('groups'));
      assert.equal(await pg.locator('.chat-switch [data-chat="groups"] .tab-unread').count(), 0, 'opening the room resets it');
      await pg.evaluate(() => selectTab('direct'));
      assert.equal(await pg.locator('.chat-switch [data-chat="groups"] .tab-unread').count(), 0);
      checks.push('iOS 60 unread counts: new #parano1d posts on the switch and Chat tab, reset when the room is opened');

      // Own posts: no Report, Hide or Block; the block function refuses yourself too.
      const selfBlock = await pg.evaluate(async () => { try { await ChatSafety.block(state.profile.id); return 'blocked'; } catch (e) { return e.message; } });
      assert.match(selfBlock, /can’t block yourself/);
      checks.push('iOS 61 public room: you can’t block yourself');

      await pg.evaluate(() => { window.testCold = { offline: false, network: true, bluetooth: 'on' }; ColdWalletUI.show(); });
      await pg.waitForSelector('#cold-setup-start');
      assert.match(await modalText(pg), /Airplane mode on, Wi-Fi and Bluetooth off/);
      // iOS 68 setup steps: an online phone can't pass "Go fully offline", so it can't become the signer.
      await pg.locator('#cold-setup-start').click();
      await pg.locator('#cold-understood').check(); await pg.locator('#cold-setup-next').click();
      await pg.waitForFunction(() => document.querySelector('#cold-setup-step')?.textContent === 'STEP 2 OF 6');
      assert.equal(await pg.locator('#cold-setup-next').isDisabled(), true, 'an online phone can’t pass the offline step');
      await pg.locator('#cold-setup-back').click(); await pg.locator('#cold-setup-back').click();
      await pg.locator('#cold-be-watcher').click();
      await pg.waitForSelector('#cold-scan-address');
      await pg.evaluate(() => { const v = JSON.parse(JSON.stringify(state)); window.testState.cold = v.cold = { role: 'watch', watched: 'o1coldfixture', balance: { amount: '12.5', height: 371040 },
        pending: { frames: ['P1C1/0a1b2c3d/0/2/AAAA', 'P1C1/0a1b2c3d/1/2/BBBB'], to: 'o1recipientfixture', amount: '1000000', fee: '1000', through: 371100 } }; paramo1dUpdate(v); });
      await pg.waitForSelector('#cold-scan-signed');
      assert.match(await modalText(pg), /12\.5 NOID[\s\S]*Scan this with the cold phone[\s\S]*Scan the cold phone’s answer/i);
      assert.ok(await pg.locator('#modal-content svg').count() >= 1, 'the request code is drawn');
      // iOS 66: brightness up while a code shows, a position bar, Slower, highlighted address.
      await pg.waitForFunction(() => testCalls.some(c => c.op === 'screen_bright' && c.on === true));
      assert.equal(await pg.locator('.cold-qr-position-fill').count(), 1);
      await pg.locator('#cold-qr-slower').click(); assert.equal(await pg.locator('#cold-qr-slower').innerText(), 'Faster');
      assert.equal(await pg.locator('#modal-content .cold-address mark').count(), 2, 'first 7 and last 5 highlighted');
      // Send everything (iOS 65): no amount, the whole balance minus the fee.
      await pg.evaluate(() => { const v = JSON.parse(JSON.stringify(state)); window.testState.cold = v.cold = { role: 'watch', watched: 'o1coldfixture', balance: { amount: '12.5', height: 371040 } }; paramo1dUpdate(v); });
      await pg.waitForSelector('#cold-send-all');
      await pg.locator('#cold-send-all').check();
      await pg.getByText('Moves the whole balance, minus the network fee.').waitFor();
      await pg.locator('#modal-content input[placeholder="o1…"]').fill('o1recipientfixture');
      await pg.locator('#cold-prepare').click();
      await pg.waitForFunction(() => testCalls.some(c => c.op === 'cold_prepare' && c.all === true && !('amount' in c)));
      // Cold mode (iOS 65): the signer's whole app is the signer screen with a COLD banner; a full-screen warning
      // covers it while any network or Bluetooth is on; Approve stays off until the phone is offline.
      await pg.evaluate(() => { const v = JSON.parse(JSON.stringify(state)); window.testState.cold = v.cold = { role: 'signer', offline: false, network: true, bluetooth: 'on', backed_up: true, sealed: true, already_signed_ms: Date.UTC(2026, 11, 6, 15), review: { to: 'o1recipientfixture', amount_micronoid: '1000000', fee_micronoid: '1000' } }; paramo1dUpdate(v); });
      await pg.waitForSelector('#cold-home #cold-approve');
      assert.equal(await pg.locator('#modal').evaluate(n => n.open), false, 'cold mode replaces the app, not a dialog');
      assert.equal(await pg.locator('#cold-banner').innerText(), 'COLD · NOT OFFLINE');
      assert.match(await pg.locator('#cold-exposed').innerText(), /This cold phone is not offline[\s\S]*Send everything[\s\S]*Internet: On · Bluetooth: On/);
      assert.equal(await pg.locator('#cold-approve').isDisabled(), true, 'never signs while online');
      assert.match(await pg.locator('#cold-already-signed').innerText(), /You already signed this exact payment on/);
      assert.match(await pg.locator('#cold-review-total').innerText(), /Total leaving this wallet: 1\.001/);
      assert.equal(await pg.locator('#cold-home .cold-address mark').count(), 2);
      await pg.evaluate(() => { const v = JSON.parse(JSON.stringify(state)); v.cold.offline = true; v.cold.network = false; v.cold.bluetooth = 'off'; window.testState.cold = JSON.parse(JSON.stringify(v.cold)); paramo1dUpdate(v); });
      await pg.waitForFunction(() => document.querySelector('#cold-approve') && !document.querySelector('#cold-approve').disabled);
      assert.equal(await pg.locator('#cold-sign-passphrase').count(), 1, 'the key passphrase is typed before signing');
      await pg.evaluate(() => { const v = JSON.parse(JSON.stringify(state)); v.cold.sealed = false; window.testState.cold.sealed = false; paramo1dUpdate(v); });
      await pg.waitForFunction(() => document.querySelector('#cold-approve') && document.querySelector('#cold-approve').disabled);
      await pg.evaluate(() => { const v = JSON.parse(JSON.stringify(state)); v.cold.sealed = true; window.testState.cold.sealed = true; paramo1dUpdate(v); });
      await pg.waitForFunction(() => document.querySelector('#cold-approve') && !document.querySelector('#cold-approve').disabled);
      assert.equal(await pg.locator('#cold-banner').innerText(), 'COLD · offline');
      assert.equal(await pg.locator('#cold-exposed').count(), 0);
      await shot(pg, 'cold-signer');
      await pg.locator('#cold-stop').click();
      await pg.waitForFunction(() => testCalls.some(c => c.op === 'cold_role' && c.role === ''));
      await pg.waitForFunction(() => !document.getElementById('cold-home'));
      if (await pg.locator('#modal').evaluate(n => n.open)) await pg.evaluate(() => $('modal').close());
      checks.push('iOS 61/65 cold wallet: signer only offline, watcher shows balance and the looping request code, Send everything, cold mode (banner, full-screen warning, Stop), already-signed warning');
      // iOS 65 review fixes 1 and 2: recent sends pruned when read; joined emoji kept unmarked.
      const fixes = await pg.evaluate(() => {
        state.recent_sends = [{ to: 'old', amount: '1', at: Date.now() - 11 * 60000 }];
        const read = DuplicateSend.entries(); const left = localStorage.getItem('send.recent.v1'); // iOS 67: never kept in web storage
        return { read: read.length, left, family: TokenSafety.displayName('Fam 👨\u200D👩\u200D👧'), cook: TokenSafety.displayName('Cook 👩🏽\u200D🍳'), sneaky: TokenSafety.displayName('Moon\u200DDog') };
      });
      assert.deepEqual(fixes, { read: 0, left: null, family: 'Fam 👨\u200D👩\u200D👧', cook: 'Cook 👩🏽\u200D🍳', sneaky: 'MoonDog · hidden characters removed' });
      checks.push('iOS 65 review: recent sends removed when read, joined emoji kept unmarked, a hidden joiner between letters still removed');

      // iOS 63/259: fake-token marking (same cases as testFakeNOIDTokensAreMarkedAndHiddenCharactersShown).
      const tokens = await pg.evaluate(() => ({
        fakes: ['NOID', 'N0ID', 'n o i d', 'ＮＯＩＤ', 'NОID', 'Noid Coin', 'wNOID', 'Parano1d', 'PARANOID', 'N\u200BOID'].map(n => [n, TokenSafety.imitatesNOID(n), TokenSafety.displayName(n)]),
        reals: ['Noidcat', 'Moon Dog', 'NOID Gang Pass', 'Void'].map(n => [n, TokenSafety.imitatesNOID(n)]),
        hidden: TokenSafety.displayName('Moon\u202EDog'), plain: TokenSafety.displayName('Moon Dog'),
        media: safeMedia({ name: 'N0ID', symbol: 'NOID' }),
      }));
      for (const [n, fake, shown] of tokens.fakes) { assert.equal(fake, true, n); assert.match(shown, /· Not NOID$/, n); }
      for (const [n, fake] of tokens.reals) assert.equal(fake, false, n);
      assert.equal(tokens.hidden, 'MoonDog · hidden characters removed'); assert.equal(tokens.plain, 'Moon Dog');
      assert.equal(tokens.media.name, 'N0ID · Not NOID'); assert.equal(tokens.media.symbol, 'NOID · Not NOID');
      checks.push('iOS 63 fake-token marking: names and symbols that read like NOID are marked, hidden characters removed and noted');
      // iOS 63/259: duplicate-send guard (same cases as testDuplicateSendAsksOnlyWithinTenMinutes), then the real flow.
      const dup = await pg.evaluate(() => {
        const now = Date.now(); state.recent_sends = [{ to: 'addr1', amount: '1500000', at: now - 120000 }]; const list = DuplicateSend.entries(now);
        return [DuplicateSend.match('addr1', '1500000', now, list)?.minutes, DuplicateSend.match('addr1', '1500001', now, list), DuplicateSend.match('addr2', '1500000', now, list),
          DuplicateSend.match('addr1', null, now, list), DuplicateSend.match('addr1', '1500000', now + 601000 - 120000 + 120000, list)];
      });
      assert.deepEqual(dup, [2, null, null, null, null]);
      await pg.evaluate(() => { const v = JSON.parse(JSON.stringify(state)); v.recent_sends = [{ to: 'o1' + 'd'.repeat(40), amount: '2000000', at: Date.now() - 5000 }]; paramo1dUpdate(v); $('modal').close?.(); reviewPayment('o1' + 'd'.repeat(40), '2', '', null, true); });
      await pg.waitForSelector('#duplicate-send-again');
      assert.match(await modalText(pg), /approved this exact amount to this address 1 min ago/);
      const before = (await calls(pg, 'payment_preview')).length;
      await pg.locator('#duplicate-send-again').click();
      await pg.waitForFunction((n) => testCalls.filter(c => c.op === 'payment_preview').length > n, before);
      await pg.evaluate(() => $('modal').close());
      checks.push('iOS 63 duplicate-send guard: same amount to the same address within 10 minutes asks once, Send again continues to review');

      await pg.evaluate(() => { assetState.media.set('x', { thumbnail: 'data:,' }); const v = JSON.parse(JSON.stringify(state)); v.low_memory_first_sync = true; paramo1dUpdate(v); });
      assert.equal(await pg.evaluate(() => assetState.media.size), 0);
      checks.push('iOS 61 low-memory first sync: artwork let go while the first chain check runs');
      await pg.close();
    }

    assert.deepEqual(errors, []);
    console.log(JSON.stringify({ ok: true, checks }, null, 1));
  } finally { await browser.close(); server.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
