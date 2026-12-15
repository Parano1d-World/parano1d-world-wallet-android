// iOS 68 / 264 on Android (6 Dec): Settings layout (Parano1d switch, Privacy level, five groups), privacy levels
// (Private, Fast, Parano1d) with the Fast confirmation and the "Use a VPN" guide, the key passphrase on every wallet,
// and mesh chain refresh (Refresh through a nearby phone; Help nearby phones refresh). The native side owns every rule;
// this mock keeps only what the screens draw. Screenshots go to the courier-preview folder (ios68-*.png).
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const PRESET = { private: { wallet_via_nodes: false, server_lookups: false, live_prices: true, external_media: false }, fast: { wallet_via_nodes: true, server_lookups: true, live_prices: true, external_media: true } };

async function extras(page, level = 'private') {
  await page.addInitScript(([level, PRESET]) => {
    window.testKeepHome = true;
    const base = window.Paramo1d.request.bind(window.Paramo1d);
    const s = window.testState;
    s.chain = { height: 2000, balance: '12.500000' };
    s.prefs = { live_prices: true, privacy_level: level, ...PRESET[level] };
    const privacy = () => {
      const p = s.prefs, locked = !!s.paranoid_mode, current = locked ? 'parano1d' : p.privacy_level, preset = PRESET[locked ? 'fast' : current];
      const switches = {}, effective = {}; let custom = false;
      for (const k of Object.keys(preset)) { switches[k] = p[k] !== false; effective[k] = locked && k !== 'live_prices' ? false : switches[k]; if (!locked && switches[k] !== preset[k]) custom = true; }
      return { level: current, saved_level: p.privacy_level, custom, locked, switches, effective };
    };
    s.privacy = privacy(); s.key_passphrase = false; s.mesh_help = false; s.mesh = {};
    window.Paramo1d.request = (id, encoded) => {
      const request = JSON.parse(encoded); window.testCalls?.push(request);
      const reply = result => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
      const fail = error => queueMicrotask(() => window.paramo1dReply(id, { ok: false, error }));
      const view = () => { s.privacy = privacy(); reply(s); };
      if (request.op === 'prefs_set') {
        if (request.privacy_level) { if (s.paranoid_mode) return fail('Turn off Parano1d mode first.'); Object.assign(s.prefs, { privacy_level: request.privacy_level }, PRESET[request.privacy_level]); }
        for (const k of Object.keys(request)) if (k !== 'op' && k !== 'privacy_level') s.prefs[k] = request[k];
        return view();
      }
      if (request.op === 'paranoid_mode') { s.paranoid_mode = request.enabled; return view(); }
      if (request.op === 'key_passphrase_set') { if ((request.passphrase || '').length < 8) return fail('At least 8 characters. A few random words is strongest.'); if (request.passphrase !== request.confirm) return fail('The two passphrases don’t match.'); s.key_passphrase = true; return view(); }
      if (request.op === 'key_passphrase_change') { if (request.old_passphrase !== window.testPhrase) return fail('Wrong key passphrase.'); return view(); }
      if (request.op === 'key_passphrase_remove') { if (s.cold?.role === 'signer') return fail('A cold phone keeps its key passphrase. Stop cold mode first.'); if (request.passphrase !== window.testPhrase) return fail('Wrong key passphrase.'); s.key_passphrase = false; delete s.prefs.passphrase_every_approval; return view(); }
      if (request.op === 'erase_everything') { if (request.confirm !== 'DELETE') return fail('Type DELETE to confirm.'); return reply({ erased: true }); }
      if (request.op === 'mesh_help') { s.mesh_help = request.enabled; return view(); }
      if (request.op === 'mesh_request_start') { if (s.paranoid_mode) return fail('Refresh through a nearby phone is off in Parano1d mode.'); s.mesh = { requesting: true, state: 'Waiting for a nearby phone that helps with refreshes…', progress: 0 }; return view(); }
      if (request.op === 'mesh_request_stop') { s.mesh = { requesting: false, state: '', progress: 0 }; return view(); }
      if (request.op === 'payment_preview') return reply({ review_id: 'r1', to: request.address, amount: request.amount, fee: '0.010000', total: '1.010000' });
      if (request.op === 'payment_send') return fail("This phone's last chain check is too old for an offline payment: it would run out of time before it could confirm. Nothing was signed. Connect to the internet for a moment so the wallet can update, or refresh through a nearby phone, then send again.");
      if (request.op === 'asset_media' || request.op === 'explorer_balance') { window.testLookups = (window.testLookups || 0) + 1; return fail('blocked'); }
      return base(id, encoded);
    };
  }, [level, PRESET]);
}
async function open(browser, errors, level) {
  const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
  page.on('pageerror', error => errors.push(error.stack || error.message));
  await bridge(page); await extras(page, level);
  await page.goto(`http://127.0.0.1:${server.address().port}/`);
  await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
  await page.evaluate(() => { testState.settings.theme = 'dark'; testState.privacy = testState.privacy; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); selectTab('wallet'); });
  return page;
}
const shot = async (page, name) => { await page.waitForTimeout(250); await page.screenshot({ path: path.join(output, `ios68-${name}.png`) }); };
const text = page => page.locator('#modal-content').innerText();
const calls = (page, op) => page.evaluate(o => testCalls.filter(c => c.op === o), op);

(async () => {
  await fs.mkdir(output, { recursive: true });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking'] });
  const errors = [], checks = [];
  try {
    const page = await open(browser, errors, 'private');

    // §2 Settings layout.
    await page.evaluate(() => showSettings());
    assert.equal(await page.locator('.parano1d-mode #privacy-level-row').count(), 1, 'Privacy level under the Parano1d switch');
    assert.match(await page.locator('#privacy-level-row').innerText(), /Privacy level[\s\S]*Private · Recommended/);
    assert.deepEqual(await page.locator('#modal-content .settings-group:not(.parano1d-mode) .settings-row strong').evaluateAll(n => n.map(x => x.textContent).filter(t => t !== 'Move or sync devices').slice(0, 5)), // 12 Dec: Move or sync devices sits beside them
      ['Security', 'Privacy and network', 'Wallet', 'Chat', 'Look and device']);
    assert.equal(await page.locator('#modal-content .settings-row:not(:has(.row-icon))').count(), 0, 'every row has an icon');
    await shot(page, 'settings-home');
    await page.locator('#settings-security').click();
    for (const id of ['#app-code-row', '#master-key-row', '#key-passphrase-row', '#auto-lock-row']) assert.equal(await page.locator(id).count(), 1, `${id} under Security`);
    await page.locator('.settings-back').click();
    checks.push('Settings: Parano1d switch, Privacy level, wallet card, then Security, Privacy and network, Wallet, Chat, Look and device');

    // §1 Privacy levels.
    await page.locator('#privacy-level-row').click();
    const level = await text(page);
    assert.match(level, /Private · Recommended[\s\S]*Wallet data comes from blockchain peers only/);
    assert.match(level, /Fast[\s\S]*Parano1d World nodes: your IP address and the addresses you look up/);
    assert.match(level, /A VPN is recommended in Fast\. It hides your IP address from our Parano1d World nodes as well as from blockchain peers/);
    assert.match(level, /Parano1d[\s\S]*switches are locked/);
    assert.equal(await page.locator('#privacy-private').getAttribute('aria-checked'), 'true');
    for (const [k, on] of Object.entries(PRESET.private)) assert.equal(await page.locator(`#privacy-switch-${k} [role="switch"]`).getAttribute('aria-checked'), String(on), `Private: ${k}`);
    await shot(page, 'privacy-private');
    // Fast is opt-in: the confirmation names what our nodes see; Cancel changes nothing.
    await page.locator('#privacy-fast').click();
    await page.locator('#fast-confirm').waitFor();
    assert.match(await page.locator('#fast-confirm-text').innerText(), /Parano1d World nodes will see your IP address and the addresses you look up/);
    assert.match(await text(page), /A VPN is recommended: it hides your IP address from our Parano1d World nodes as well as from blockchain peers/);
    await shot(page, 'privacy-fast-confirm');
    await page.locator('#fast-cancel').click();
    await page.locator('#privacy-private').waitFor();
    assert.equal((await calls(page, 'prefs_set')).length, 0, 'Cancel: nothing changed');
    await page.locator('#privacy-fast').click(); await page.locator('#fast-confirm').click();
    await page.waitForFunction(() => state.privacy?.level === 'fast');
    await page.locator('#privacy-fast[aria-checked="true"]').waitFor();
    // A switch that differs from the preset shows Custom; Reset to defaults puts back only these switches.
    await page.locator('#privacy-switch-external_media [role="switch"]').click();
    await page.waitForFunction(() => state.privacy?.custom === true);
    await page.locator('#privacy-reset').waitFor();
    assert.match(await text(page), /Switches · Custom/i);
    assert.match(await text(page), /never touches keys, wallets, contacts or payments/);
    await page.locator('#privacy-reset').click();
    await page.waitForFunction(() => state.privacy?.custom === false && state.prefs.external_media === true);
    // Parano1d: switches locked and off.
    await page.locator('#privacy-parano1d').click();
    await page.waitForFunction(() => state.paranoid_mode === true);
    await page.locator('#privacy-parano1d[aria-checked="true"]').waitFor();
    for (const k of ['wallet_via_nodes', 'server_lookups', 'external_media']) {
      const sw = page.locator(`#privacy-switch-${k} [role="switch"]`);
      assert.equal(await sw.getAttribute('aria-checked'), 'false', `Parano1d: ${k} off`); assert.equal(await sw.isDisabled(), true, `Parano1d: ${k} locked`);
    }
    await shot(page, 'privacy-parano1d');
    // Leaving Parano1d for the level you had keeps your switches.
    await page.locator('#privacy-fast').click(); await page.locator('#fast-confirm').click();
    await page.waitForFunction(() => state.paranoid_mode === false && state.privacy?.level === 'fast');
    assert.equal((await calls(page, 'prefs_set')).filter(c => c.privacy_level === 'fast').length, 2, 'back to the same level: no reset of the switches');
    checks.push('privacy levels: Private default with its switches, Fast opt-in naming what our nodes see (VPN recommended), Custom + Reset, Parano1d locked, leaving Parano1d keeps the switches');

    // iOS 70: live VPN on/off line on Privacy level and the guide (read from the phone, never sent).
    assert.match(await page.locator('#vpn-status').innerText(), /VPN off/);
    // iOS 71: off is always red, the VPN row shows the live state, Tap payments notices listed.
    assert.equal(await page.locator('#vpn-status').evaluate(n => getComputedStyle(n).color), 'rgb(239, 68, 68)', 'VPN off is red');
    await page.evaluate(() => openSettingsPage('privacynet'));
    assert.match(await page.locator('#privacynet-vpn-guide').innerText(), /VPN off: your IP address is visible/);
    await page.evaluate(() => openSettingsPage('notifications'));
    const notes = await text(page);
    assert.match(notes, /Tap payments[\s\S]*Not accepted[\s\S]*Always on[\s\S]*Confirmed late[\s\S]*Always on[\s\S]*Confirmed[\s\S]*Follows NOID received/i);
    await page.evaluate(() => openSettingsPage('privacy'));
    // VPN guide.
    await page.locator('#privacy-vpn-guide').click();
    const guide = await text(page);
    assert.match(guide, /VPN off · peers and our nodes see your IP address/);
    await page.evaluate(() => { state.my_vpn = { ...(state.my_vpn || {}), system_vpn: true }; });
    assert.match(await page.evaluate(() => vpnStatusLine().innerText || vpnStatusLine().textContent), /VPN on · your phone’s VPN/);
    await page.evaluate(() => { state.my_vpn.system_vpn = false; state.protection = { ...(state.protection || {}), connected: true }; });
    assert.match(await page.evaluate(() => vpnStatusLine().textContent), /VPN on · My VPN/);
    await page.evaluate(() => { state.protection.connected = false; });
    assert.match(guide, /What a VPN hides[\s\S]*Your IP address/i);
    assert.match(guide, /What it doesn’t hide[\s\S]*addresses you look up in Fast[\s\S]*Bluetooth/i);
    assert.match(guide, /Parano1d never runs a VPN server of its own/);
    assert.equal(await page.locator('#vpn-guide-open').innerText(), 'Open My VPN');
    await shot(page, 'vpn-guide');
    await page.locator('#close-modal').click();
    checks.push('iOS 71: VPN off is red, VPN row shows the state, Tap payments notices section; Use a VPN guide: live VPN on/off line (My VPN or the phone’s VPN); what it hides, what it doesn’t (lookups in Fast, Bluetooth), how to turn one on, links My VPN');

    // Private: no token/NFT names or pictures requested, no explorer estimate.
    const priv = await open(browser, errors, 'private');
    await priv.evaluate(() => { selectTab('nfts'); });
    await priv.waitForTimeout(600);
    assert.equal(await priv.evaluate(() => window.testLookups || 0), 0, 'Private: no asset or explorer lookups from the page');
    assert.equal(await priv.evaluate(() => externalMedia()), false);
    await priv.evaluate(() => { state.privacy.effective.external_media = true; state.privacy.effective.server_lookups = true; });
    assert.equal(await priv.evaluate(() => externalMedia()), true, 'Fast: pictures on');
    await priv.close();
    checks.push('Private: the page asks for no token or NFT details or pictures and no explorer estimate');

    // Build 170 key storage (owner decision A): Security says how the key opens.
    await page.evaluate(() => { testState.vault = { in_use: true, screen_lock: true, app_code: true }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); openSettingsPage('security'); });
    assert.match(await page.locator('#key-storage-row').innerText(), /Opens only with your screen lock or your app code\. Locked away while the wallet is locked\./);
    await page.evaluate(() => { testState.vault = { in_use: false }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    // §3 Key passphrase on every wallet.
    await page.evaluate(() => openSettingsPage('security'));
    assert.match(await page.locator('#key-passphrase-row').innerText(), /Off: optional second seal on your key/);
    await page.locator('#key-passphrase-row').click();
    const pp = await text(page);
    assert.match(pp, /asked every time the wallet unlocks/);
    assert.match(pp, /new messages, balance checks and nearby helping wait until you open it again/);
    assert.match(pp, /No one can recover a forgotten passphrase/);
    await page.locator('#passphrase-new').fill('blue river candle'); await page.locator('#passphrase-again').fill('blue river candles');
    await page.locator('#passphrase-set').click();
    await page.getByText('The two passphrases don’t match.').waitFor();
    assert.equal(await page.locator('#passphrase-new').inputValue(), '', 'fields cleared after sending');
    await page.locator('#passphrase-new').fill('blue river candle'); await page.locator('#passphrase-again').fill('blue river candle');
    await page.locator('#passphrase-set').click();
    await page.waitForFunction(() => state.key_passphrase === true);
    await page.locator('#passphrase-change').waitFor();
    assert.equal(await page.locator('#passphrase-remove').count(), 1);
    // iOS 69: optional "Ask before every approval", off by default, under Key passphrase.
    assert.equal(await page.locator('#passphrase-every-approval').count(), 1);
    assert.match(await text(page), /Ask before every approval/i);
    assert.equal(await page.evaluate(() => !!state.prefs?.passphrase_every_approval), false, 'off by default');
    await page.locator('#passphrase-every-approval [role="switch"], #passphrase-every-approval button, #passphrase-every-approval input').first().click();
    await page.waitForFunction(() => state.prefs?.passphrase_every_approval === true);
    await shot(page, 'passphrase-on');
    await page.evaluate(() => { window.testPhrase = 'blue river candle'; });
    await page.locator('#passphrase-current').fill('blue river candle'); await page.locator('#passphrase-remove').click();
    await page.waitForFunction(() => state.key_passphrase === false);
    assert.equal(await page.evaluate(() => !!state.prefs?.passphrase_every_approval), false, 'turned off with the passphrase');
    await page.evaluate(() => { testState.key_passphrase = true; testState.cold = { role: 'signer' }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); openSettingsPage('passphrase'); });
    assert.equal(await page.locator('#passphrase-remove').count(), 0, 'a cold phone can’t remove it');
    assert.equal(await page.locator('#passphrase-every-approval').count(), 0, 'hidden on a cold signer');
    assert.match(await text(page), /A cold phone keeps its key passphrase/);
    await page.evaluate(() => { testState.cold = {}; testState.key_passphrase = false; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    const sets = await calls(page, 'key_passphrase_set');
    assert.equal(sets.at(-1).passphrase, 'blue river candle'); assert.equal(sets.at(-1).confirm, 'blue river candle');
    checks.push('key passphrase on every wallet: set (typed twice), change, remove; Ask before every approval switch (off by default, hidden on a cold signer, off with the passphrase); not removable on a cold phone; wording says it is asked at every unlock and what waits');

    // iOS 69 tap to pay follow-through: recent tap payments listed with where each stands; finished ones leave "incoming".
    const tap = await page.evaluate(() => {
      testState.tap_received = [
        { txid: 'aa'.repeat(32), amount_micronoid: '1500000', received_ms: Date.now(), status: 'waiting' },
        { txid: 'bb'.repeat(32), amount_micronoid: '2000000', received_ms: Date.now(), submitted: true },
        { txid: 'cc'.repeat(32), amount_micronoid: '3000000', received_ms: Date.now(), status: 'confirmed' },
        { txid: 'dd'.repeat(32), amount_micronoid: '4000000', received_ms: Date.now(), status: 'failed' }];
      paramo1dUpdate(JSON.parse(JSON.stringify(testState)));
      const list = tapHistory(); const rows = [...list.querySelectorAll('.tap-history-row')].map(r => [r.dataset.status, r.innerText]);
      const incoming = incomingUnconfirmed().map(i => i.txid.slice(0, 2));
      state.connection = { online: true }; const onlineLabel = tapLabel(testState.tap_received[0]);
      state.connection = { online: false }; const offlineLabel = tapLabel(testState.tap_received[0]);
      const late = tapLabel({ status: 'confirmed', note: 'Confirmed after it was reported as not accepted. If the payer paid again, refund one payment.' });
      testState.tap_received = []; paramo1dUpdate(JSON.parse(JSON.stringify(testState)));
      return { rows, incoming, empty: tapHistory(), onlineLabel, offlineLabel, late };
    });
    assert.deepEqual(tap.rows.map(r => r[0]), ['failed', 'confirmed', 'sent', 'waiting']);
    assert.match(tap.rows[0][1], /Not accepted\. Ask the payer to pay again\./);
    assert.match(tap.rows[1][1], /3\.000000 NOID[\s\S]*Confirmed/);
    assert.match(tap.rows[2][1], /Sent to the network · not confirmed yet/);
    assert.deepEqual(tap.incoming.sort(), ['aa', 'bb'], 'finished tap payments leave the incoming line');
    assert.equal(tap.empty, '', 'nothing listed with no tap payments');
    assert.match(tap.onlineLabel, /about a minute at most/);
    assert.match(tap.offlineLabel, /Offline: not sent yet[\s\S]*Don’t hand over goods/);
    assert.match(tap.late, /refund one payment/);
    checks.push('tap to pay follow-through: recent tap payments listed as waiting / sent / confirmed / not accepted (ask the payer to pay again); finished ones leave incoming; online it says up to 1 minute, offline it says not sent yet; a late confirmation says to refund a second payment');

    // Owner 7 Dec: Delete everything from this phone (typed DELETE, then the native fresh approval).
    await page.evaluate(() => { showSettings?.(); openSettingsPage('security'); });
    await page.locator('#erase-everything-row').waitFor();
    assert.match(await text(page), /Delete everything from this phone/);
    await page.locator('#erase-everything-row').click();
    const er = await text(page);
    assert.match(er, /only your recovery key brings them back/);
    assert.match(er, /Also ask to hide my public #parano1d posts/);
    assert.match(er, /Sends one signed request to parano1dworld\.com before anything is deleted\. It also removes this phone from instant alerts\./);
    assert.equal(await page.locator('#erase-forget-toggle').getAttribute('aria-checked'), 'true', 'hide-posts request on by default');
    await page.locator('#erase-everything-confirm').fill('delete me');
    await page.locator('#erase-everything-go').click();
    await page.getByText('Type DELETE to confirm.').first().waitFor();
    assert.equal((await calls(page, 'erase_everything')).length, 0, 'nothing sent without DELETE');
    await page.locator('#erase-everything-confirm').fill('delete');
    await page.locator('#erase-everything-go').click();
    await page.waitForFunction(() => window.testCalls.some(c => c.op === 'erase_everything'));
    assert.equal((await calls(page, 'erase_everything')).at(-1).confirm, 'DELETE');
    assert.equal((await calls(page, 'erase_everything')).at(-1).forget, true, 'asks to hide posts by default');
    // Switched off: the erase is sent without the request.
    await page.evaluate(() => { openSettingsPage('security'); });
    await page.locator('#erase-everything-row').click();
    await page.locator('#erase-forget-toggle').click();
    assert.equal(await page.locator('#erase-forget-toggle').getAttribute('aria-checked'), 'false');
    await page.locator('#erase-everything-confirm').fill('DELETE');
    await page.locator('#erase-everything-go').click();
    await page.waitForFunction(() => window.testCalls.filter(c => c.op === 'erase_everything').length === 2);
    assert.equal((await calls(page, 'erase_everything')).at(-1).forget, false, 'switch off sends no hide request');
    checks.push('delete everything from this phone: typed DELETE required, recovery-key warning, "Also ask to hide my public #parano1d posts" on by default (iOS 73) and can be switched off, then the native erase');

    // §5 Mesh refresh.
    await page.evaluate(() => openSettingsPage('privacynet'));
    await page.locator('#privacynet-mesh').click();
    const mesh = await text(page);
    assert.match(mesh, /Help nearby phones refresh[\s\S]*Off by default[\s\S]*at most 3 times in 10 minutes/);
    assert.match(mesh, /this phone and that node learn one public address/);
    assert.equal(await page.locator('#mesh-help-row [role="switch"]').getAttribute('aria-checked'), 'false');
    await page.locator('#mesh-help-row [role="switch"]').click();
    await page.waitForFunction(() => state.mesh_help === true);
    await shot(page, 'mesh-settings');
    await page.locator('#mesh-refresh-open').click();
    assert.match(await text(page), /Checked on this phone[\s\S]*What the nearby phone learns[\s\S]*No keys leave this phone/);
    await page.locator('#mesh-ask').click();
    await page.waitForFunction(() => state.mesh?.requesting === true);
    await page.locator('#mesh-status').waitFor();
    await page.evaluate(() => { testState.mesh = { requesting: true, state: 'Receiving the chain update… 40%', progress: 40 }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.locator('.mesh-progress[aria-valuenow="40"]').waitFor();
    await shot(page, 'mesh-receiving');
    await page.evaluate(() => { testState.mesh = { requesting: false, state: 'Refreshed through a nearby phone', refreshed_height: 2144, progress: 100 }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.locator('#mesh-done').waitFor();
    assert.match(await page.locator('#mesh-done').innerText(), /Verified block 2,144\. You can send offline again\./);
    await page.locator('#mesh-stop').click();
    await page.waitForFunction(() => testCalls.some(c => c.op === 'mesh_request_stop'));
    // Parano1d: refresh and helping are off.
    await page.evaluate(() => { testState.paranoid_mode = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); openSettingsPage('meshrefresh'); });
    assert.equal(await page.locator('#mesh-help-row [role="switch"]').isDisabled(), true);
    assert.match(await text(page), /Off in Parano1d mode/);
    await page.evaluate(() => { testState.paranoid_mode = false; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    // The Send error for a saved balance from an earlier payment period offers the refresh.
    assert.equal(await page.evaluate(() => MeshUI.offers("This phone's last chain check is too old for an offline payment")), true);
    assert.equal(await page.evaluate(() => MeshUI.offers('Insufficient available NOID')), false);
    checks.push('mesh refresh: help off by default with the one-address disclosure, ask screen with what is checked and what the other phone learns, progress, verified block, Stop; off in Parano1d; offered for an old saved balance');

    // Cold setup steps (iOS 68 ColdSetup): live checks; Next opens only when the step is ready; the passphrase is set
    // inside the steps; the last step makes this the cold phone.
    const cs = await open(browser, errors, 'private');
    await cs.evaluate(() => {
      const base = window.Paramo1d.request;
      window.coldSet = (c) => { testState.cold = { ...(testState.cold || {}), ...c }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); };
      window.Paramo1d.request = (id, encoded) => { const r = JSON.parse(encoded);
        if (r.op === 'cold_passphrase_set') { testCalls.push(r); window.coldSet({ sealed: true }); return queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(testState)) })); }
        if (r.op === 'cold_role') { testCalls.push(r); window.coldSet({ role: r.role }); return queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(testState)) })); }
        return base(id, encoded); };
      testState.cold = { network: true, bluetooth: 'on', offline: false, device_secure: false, has_wallet: true, backed_up: false, sealed: false, used_online: true };
      paramo1dUpdate(JSON.parse(JSON.stringify(testState))); ColdWalletUI.show();
    });
    await cs.locator('#cold-setup-start').click();
    assert.match(await text(cs), /Recommended setup[\s\S]*Reset the phone and update Android[\s\S]*Install only this app[\s\S]*This phone has checked the chain online with this app/);
    assert.equal(await cs.locator('#cold-setup-next').isDisabled(), true, 'step 1 needs “I understand”');
    await cs.locator('#cold-understood').check(); await cs.locator('#cold-setup-next').click();
    await cs.waitForFunction(() => document.querySelector('#cold-setup-step')?.textContent === 'STEP 2 OF 6');
    assert.equal(await cs.locator('#cold-setup-next').isDisabled(), true);
    await shot(cs, 'cold-setup-offline');
    // 13 Dec (iOS 92/290): Bluetooth this app isn't allowed to use counts as off for this app.
    await cs.evaluate(() => coldSet({ network: false, bluetooth: 'off_app', offline: true }));
    await cs.waitForFunction(() => !document.querySelector('#cold-setup-next')?.disabled);
    assert.match(await cs.locator('#cold-setup-checks').innerText(), /Off for this app: Bluetooth access isn’t allowed, so it can’t use Bluetooth\./);
    await cs.evaluate(() => coldSet({ network: false, bluetooth: 'unknown', offline: false }));
    await cs.waitForFunction(() => document.querySelector('#cold-setup-next')?.disabled);
    await cs.evaluate(() => coldSet({ network: false, bluetooth: 'off', offline: true }));
    await cs.waitForFunction(() => !document.querySelector('#cold-setup-next')?.disabled);
    assert.equal(await cs.locator('#cold-setup-checks .cold-check.ok').count(), 2, 'live checks turn green');
    await cs.locator('#cold-setup-next').click();
    assert.match(await text(cs), /Screen lock[\s\S]*Not set/);
    await cs.evaluate(() => coldSet({ device_secure: true })); await cs.waitForFunction(() => !document.querySelector('#cold-setup-next')?.disabled);
    await cs.locator('#cold-setup-next').click();
    assert.equal(await cs.locator('#cold-open-backup').count(), 1, 'Open backup until the paper backup is confirmed');
    await cs.evaluate(() => coldSet({ backed_up: true })); await cs.waitForFunction(() => !document.querySelector('#cold-setup-next')?.disabled);
    await cs.locator('#cold-setup-next').click();
    await cs.locator('#cold-seal-first').fill('cold words here'); await cs.locator('#cold-seal-second').fill('cold words here');
    await cs.locator('#cold-seal-set').click();
    await cs.waitForFunction(() => !document.querySelector('#cold-setup-next')?.disabled);
    await cs.locator('#cold-setup-next').click();
    await cs.waitForFunction(() => document.querySelector('#cold-setup-step')?.textContent === 'STEP 6 OF 6');
    await shot(cs, 'cold-setup-ready');
    assert.equal(await cs.locator('#cold-be-signer').isDisabled(), false);
    await cs.locator('#cold-be-signer').click();
    await cs.waitForFunction(() => testCalls.some(c => c.op === 'cold_role' && c.role === 'signer'));
    await cs.close();
    checks.push('cold setup steps: recommended setup with the online-use warning, live offline / screen lock / backup / passphrase checks, Next only when ready, then Make this the cold phone');

    assert.deepEqual(errors, []);
    console.log(JSON.stringify({ ok: true, checks }, null, 1));
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; server.close(); });
