/* Browser checks exercise the Android view contract. Native cryptography is tested in Rust. */
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const http = require('node:http');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');

const assets = path.resolve(__dirname, '../app/src/main/assets');
const output = path.resolve(__dirname, '../../target/courier-preview');
const server = http.createServer(async (request, response) => {
  try {
    const filename = path.join(assets, request.url === '/' ? 'index.html' : request.url.split('?')[0]);
    if (!filename.startsWith(assets + path.sep)) throw new Error('Invalid path');
    const type = { '.html': 'text/html', '.css': 'text/css', '.js': 'application/javascript', '.svg': 'image/svg+xml', '.woff2': 'font/woff2' }[path.extname(filename)];
    response.setHeader('Content-Type', type || 'application/octet-stream'); response.end(await fs.readFile(filename));
  } catch { response.writeHead(404); response.end(); }
});

async function bridge(page) {
  await page.addInitScript(() => {
    const now = Date.now();
    const alice = { id: '11'.repeat(32), box_key: 'aa'.repeat(32), name: 'Alice', address: 'o1fixture-alice' };
    const bob = { id: '22'.repeat(32), box_key: 'bb'.repeat(32), name: 'Bob', address: 'o1fixture-bob' };
    const txid = 'ab'.repeat(32);
    const state = { profile: alice, invite: 'paramo1d://contact/test-view-fixture', contacts: [bob], rooms: ['parano1d'], settings: { relays: ['https://relay.example'], rpc: 'https://node.example/rpc' }, chain: {}, security: { available: true, enabled: true }, paranoid_mode:false,background_delivery:true,delivery_running:true,backup_saved: false, connection: { online: true }, chat_safety: { blocked: [], order: [], rules_accepted: true }, receipts: [], observations: [], messages: [] };
    state.messages.push({ id: 'hello', chat: 'g:parano1d', sender: bob, message: { type: 'text', text: 'Good morning, everyone. Who is building today?' }, created_ms: now - 180000, status: 'received' });
    state.messages.push({ id: 'payment', chat: 'g:parano1d', sender: alice, message: { type: 'transaction', intent_hex: '00' }, payment: { txid }, created_ms: now - 120000, status: 'sent' });
    state.observations.push({ id: 'status', chat: 'g:parano1d', sender: bob, message: { type: 'relay_update', txid, stage: 'included', receipt_hex: '00' }, created_ms: now - 60000 });
    state.messages.push({ id: 'invoice', chat: 'd:' + bob.id, sender: bob, message: { type: 'invoice', invoice_id: '01'.repeat(16), address: bob.address, amount: '2.500000', memo: 'Coffee and a good conversation.' }, created_ms: now - 50000, status: 'received' });
    window.testState = state; window.testCalls = [];
    // The app opens on Home; these checks start in the community chat, as the app did when they were written.
    window.addEventListener('load', () => { if (!window.testKeepHome) try { selectTab('groups'); } catch { } });
    window.Paramo1d = { request(id, encoded) {
      const request = JSON.parse(encoded); window.testCalls.push(request);
      if (request.op === 'send' && window.testSendStorageFull) { queueMicrotask(() => window.paramo1dReply(id, { ok: false, error: 'App storage is full. Open Settings to clear local chat history.' })); return; }
      let result = state;
      // The real app answers these with their own shapes (AssetSend.pending, AssetIndex.usd_quote).
      if (request.op === 'asset_pending') result = { entries: [] };
      if (request.op === 'sync' && window.testDeferSync) { window.testSyncRequest = id; return; }
      if (request.op === 'theme') state.settings.theme = request.value;
      if (request.op === 'create_identity') state.profile = { ...alice, name: request.name };
      if (request.op === 'app_lock') state.security.enabled = request.enabled;
      if (request.op === 'allow_screenshots') state.allow_screenshots = request.enabled;
      if (request.op === 'scan_qr') {
        result = { opening: true };
        if (window.testScanResult) queueMicrotask(() => window.paramo1dScanResult({ ...window.testScanResult, scan_id: request.scan_id }));
      }
      if (request.op === 'paranoid_mode') state.paranoid_mode=request.enabled;
      if (request.op === 'mark_read') { state.unread = state.unread || {}; state.unread[request.chat] = 0; }
      if (request.op === 'chat_storage') {
        if (window.testStorageError) { queueMicrotask(() => window.paramo1dReply(id, { ok: false, error: 'Storage unavailable' })); return; }
        const scopes = new Map([['g:parano1d', { id: 'g:parano1d', name: 'Community', messages: 0, clearable: 0, queued: 0, bytes: 0, clearable_bytes: 0 }]]);
        for (const message of state.messages) {
          if (!scopes.has(message.chat)) scopes.set(message.chat, { id: message.chat, name: state.contacts.find(c => 'd:' + c.id === message.chat)?.name || message.sender.name, messages: 0, clearable: 0, queued: 0, bytes: 0, clearable_bytes: 0 });
          const row = scopes.get(message.chat); row.messages++; row.bytes += 1024;
          if (message.status === 'queued') row.queued++; else { row.clearable++; row.clearable_bytes += 1024; }
        }
        result = { messages: state.messages.length, message_limit: 5000, used_bytes: state.messages.length * 1024, byte_limit: 24 * 1024 * 1024, full: !!state.storage_full, chats: [...scopes.values()] };
      }
      if (request.op === 'clear_history') {
        state.messages = state.messages.filter(message => !request.chats.includes(message.chat) || message.status === 'queued');
        for (const scope of request.chats) if (state.unread) delete state.unread[scope];
        state.storage_full = false;
      }
      if (request.op === 'delete_conversation') {
        if (window.testDeleteError) { queueMicrotask(() => window.paramo1dReply(id, { ok: false, error: 'Chat could not be deleted. Try again.' })); return; }
        state.messages = state.messages.filter(message => message.chat !== request.chat);
        state.contacts = state.contacts.filter(contact => 'd:' + contact.id !== request.chat);
        if (state.drafts) delete state.drafts[request.chat];
        if (state.unread) delete state.unread[request.chat];
        state.storage_full = false;
      }
      if (request.op === 'vpn_import') { if (!/\[Interface\]/.test(request.text)) { queueMicrotask(() => window.paramo1dReply(id, { ok: false, error: 'This isn’t a VPN configuration file.' })); return; } state.my_vpn = { saved: true, summary: { server: 'vpn.example.net' }, block_when_down: false }; }
      if (request.op === 'vpn_remove') { state.my_vpn = { saved: false }; state.protection = { enabled: false }; }
      if (request.op === 'vpn_block_when_down') state.my_vpn.block_when_down = request.enabled;
      if (request.op === 'protection_enable') { if (!state.my_vpn?.saved) { queueMicrotask(() => window.paramo1dReply(id, { ok: false, error: 'Import your VPN configuration first.' })); return; } state.protection = { enabled: true, connected: true }; state.background_delivery = true; }
      if (request.op === 'protection_disable') state.protection = { enabled: false };
      if (request.op === 'nearby_start') state.nearby = { enabled: true, peers: [], devices: [] };
      if (request.op === 'nearby_stop') state.nearby = { enabled: false, peers: [] };
      if (request.op === 'background_enable') state.background_delivery = true;
      if (request.op === 'background_disable') state.background_delivery = false;
      if (request.op === 'send') state.messages.push({ id: 'sent-' + window.testCalls.length, chat: request.chat, sender: alice, message: request.message, created_ms: Date.now(), status: 'queued' });
      if (request.op === 'save_draft') {
        if (request.chat.startsWith('d:') && !state.contacts.some(contact => 'd:' + contact.id === request.chat)) { queueMicrotask(() => window.paramo1dReply(id, { ok: false, error: 'Add this contact first' })); return; }
        state.drafts ||= {};
        if (request.text || request.reply_to) state.drafts[request.chat] = { text: request.text, reply_to: request.reply_to };
        else delete state.drafts[request.chat];
        result = { saved: true };
      }
      if (request.op === 'preview_contact') {
        const contact = window.testContactLinks?.[request.uri];
        if (!contact) { queueMicrotask(() => window.paramo1dReply(id, { ok: false, error: 'Invalid contact signature' })); return; }
        result = { contact };
      }
      if (request.op === 'import_contact') {
        const contact = window.testContactLinks?.[request.uri];
        if (contact && !state.contacts.some(c => c.id === contact.id)) state.contacts.push(contact);
      }
      if (request.op === 'broadcast_preview') result = { txid: request.txid || window.testBroadcastTxid || txid, outputs: [{ address: bob.address, amount_micronoid: '10000' }], fee: '0.009000' };
      if (request.op === 'broadcast_send' && window.testBroadcastError) {
        const message = state.messages.find(m => m.id === request.message_id);
        if (message) message.broadcast_error = window.testBroadcastError;
        queueMicrotask(() => { window.paramo1dUpdate(JSON.parse(JSON.stringify(state))); window.paramo1dReply(id, { ok: false, error: window.testBroadcastError }); }); return;
      }
      if (request.op === 'receipt_verify') {
        const receipt = { verified: true, txid, height: 300000, confirmations: 4, finalized: false, message_id: request.message_id };
        state.receipts.push(receipt); result = { state, receipt };
      }
      if (request.op === 'payment_preview') result = { review_id: 'review-fixture', to: request.address, amount: request.amount, fee: '0.010000', total: '2.510000', height: 300000, valid_through_height: 300096, using_saved_state: request.use_cached };
      if (request.op === 'payment_send') result = { state, txid, submitted: false };
      queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
    } };
  });
}

async function main() {
  await fs.mkdir(output, { recursive: true });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] }); // no calls to Google during tests
  const errors = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 1 });
    page.on('pageerror', (error) => errors.push(error.message)); await bridge(page);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.getByText('Payment found · ready to check', { exact: true }).waitFor();
    assert.equal(await page.locator('.brand-emblem').first().evaluate((img) => img.complete && img.naturalWidth > 0), true, 'The brand mark must load');
    assert(await page.locator('#settings-button use').evaluate((use) => use.getBBox().width > 0), 'Navigation SVG symbols must render');
    assert.equal(await page.locator('.transaction-card.verified').count(), 0, 'A helper report must not become local verification');
    assert.equal(await page.locator('body').evaluate((body) => body.scrollWidth <= window.innerWidth), true, 'Mobile view must fit the viewport');
    await page.screenshot({ path: path.join(output, 'community-mobile.png') });
    const mode = page.locator('#paranoid-switch');
    assert.equal(await mode.getAttribute('aria-checked'), 'false');
    await mode.click();
    await page.waitForFunction(() => document.documentElement.dataset.paranoid === 'true');
    assert.equal(await mode.getAttribute('aria-checked'), 'true');
    assert.equal((await page.locator('html').evaluate(node => getComputedStyle(node).getPropertyValue('--green').trim())).toLowerCase(), '#b35a00'); // light look; the dark look uses #ff9b36
    assert.equal(await page.locator('#connection').count(), 1, 'Paranoid wallet mode preserves the connection controls (on Home)');
    await page.waitForFunction(() => !document.body.classList.contains('mode-shift'));
    // Parano1d: public chat has its own setting and stays available in Paranoid mode (iOS build 163 decision).
    assert.notEqual(await page.locator('[data-chat="groups"]').count(),0,'Paranoid mode keeps public chat navigation');
    await page.screenshot({ path: path.join(output, 'paranoid-private-mobile.png') });
    await mode.click();
    await page.waitForFunction(() => document.documentElement.dataset.paranoid === 'false');
    assert.equal(await mode.getAttribute('aria-checked'), 'false');
    await page.waitForFunction(() => !document.body.classList.contains('mode-shift'));
    await page.evaluate(() => selectTab('groups'));

    await page.getByRole('button', { name: 'Check payment' }).click();
    await page.getByText('Payment verified.', { exact: true }).waitFor();
    assert.equal(await page.locator('.transaction-card.verified').count(), 1);
    assert.equal(await page.evaluate(() => window.testCalls.find((r) => r.op === 'receipt_verify').expected_txid), 'ab'.repeat(32));
    await page.locator('#close-modal').click();
    await page.locator('#compose').fill('A queued community message.'); await page.getByRole('button', { name: 'Send message', exact: true }).click();
    await page.locator('#messages').getByText('A queued community message.', { exact: true }).waitFor();
    await page.evaluate(() => selectTab('direct')); await page.locator('.conversation-row').filter({ hasText: 'Bob' }).click();
    await page.locator('.payment-card .amount').filter({ hasText: '2.500000' }).waitFor(); await page.screenshot({ path: path.join(output, 'direct-mobile.png') });
    await page.getByRole('button', { name: 'Review payment' }).click(); await page.getByRole('button', { name: 'Send payment' }).click(); await page.getByRole('button', { name: /^Confirm: send/ }).click(); // two-step confirmation, like iOS
    // Owner, 5 Dec: a payment made in a chat goes back to that chat (not Home, not a separate screen); a packet only
    // saved on this phone is never reported as sent.
    await page.waitForFunction(() => !$('modal').open);
    assert.match(await page.locator('#toast').innerText(), /2\.500000 NOID saved · sends when you're online or over Bluetooth/);
    assert.equal(await page.evaluate(() => chat), 'd:' + '22'.repeat(32), 'still in the chat with Bob');
    await page.evaluate(() => selectTab('wallet'));
    assert.equal(await page.locator('#balance').innerText(), '—', 'An unsynchronized balance must remain unknown');
    await page.screenshot({ path: path.join(output, 'wallet-mobile.png') });
    await page.evaluate(() => {
      const peer = window.testState.contacts[0];
      window.testState.messages.push({ id: 'wallet-unread', chat: 'd:' + peer.id, sender: peer, message: { type: 'text', text: 'A message while the wallet is open.' }, created_ms: Date.now(), status: 'received' });
      window.testState.unread = { ['d:' + peer.id]: 2 };
      window.paramo1dUpdate(JSON.parse(JSON.stringify(window.testState)));
    });
    await page.locator('.mobile-tabs [data-tab="chat"] .tab-unread').getByText('2', { exact: true }).waitFor();
    assert.equal(await page.evaluate(() => window.testCalls.filter(r => r.op === 'view_chat').at(-1).chat), '', 'A wallet screen must not suppress a private-message notification');
    assert.equal(await page.evaluate(() => window.testCalls.some(r => r.op === 'mark_read' && r.message_id === 'wallet-unread')), false);
    await page.evaluate(() => selectTab('direct'));
    await page.locator('.conversation-row').filter({ hasText: 'Bob' }).getByText('2', { exact: true }).waitFor();
    await page.locator('.conversation-row').filter({ hasText: 'Bob' }).click();
    await page.waitForFunction(() => window.testCalls.some(r => r.op === 'mark_read' && r.message_id === 'wallet-unread'));
    await page.getByRole('button', { name: 'Settings', exact: true }).click();
    await page.evaluate(() => {
      const peer = window.testState.contacts[0];
      window.testState.messages.push({ id: 'settings-unread', chat: 'd:' + peer.id, sender: peer, message: { type: 'text', text: 'A message behind settings.' }, created_ms: Date.now(), status: 'received' });
      window.testState.unread = { ['d:' + peer.id]: 1 };
      window.paramo1dUpdate(JSON.parse(JSON.stringify(window.testState)));
    });
    assert.equal(await page.evaluate(() => window.testCalls.filter(r => r.op === 'view_chat').at(-1).chat), '', 'An open dialog must not report a visible conversation');
    assert.equal(await page.evaluate(() => window.testCalls.some(r => r.op === 'mark_read' && r.message_id === 'settings-unread')), false);
    await page.locator('#close-modal').click();
    await page.waitForFunction(() => window.testCalls.some(r => r.op === 'mark_read' && r.message_id === 'settings-unread'));
    await page.locator('#back-button').click();
    await page.evaluate(async () => { window.testState.messages[0].message.text = '<img src=x onerror="window.injected=true">'; await poll(); });
    await page.evaluate(() => selectTab('groups'));
    await page.locator('#messages').getByText('<img src=x onerror="window.injected=true">', { exact: true }).waitFor();
    assert.equal(await page.evaluate(() => window.injected), undefined); assert.equal(await page.locator('#messages .message-text img').count(), 0);
    await page.evaluate(async () => { window.testState.messages[0].message.text = 'Good morning, everyone. Who is building today?'; await poll(); });
    await page.setViewportSize({ width: 1280, height: 900 }); await page.evaluate(() => selectTab('groups'));
    await page.screenshot({ path: path.join(output, 'community-desktop.png') });
    await page.setViewportSize({ width: 360, height: 780 });
    assert(await page.locator('#connection').innerText().then(s => s.includes('Connect')), 'The connection action needs a visible label');
    await page.evaluate(() => document.getElementById('connection').click()); // the Connection control lives on Home now
    await page.getByText('You are online', { exact: true }).waitFor();
    // Bring your own VPN (6 Dec): nothing to turn on until the person imports their own provider's configuration.
    await page.locator('#my-vpn-detail', { hasText: 'Not set up' }).waitFor();
    await page.locator('#modal').getByRole('switch', { name: 'Use my VPN', exact: true }).click();
    await page.locator('#vpn-paste').waitFor();
    assert.match(await page.locator('#modal-content').innerText(), /recommends none[\s\S]*can see the traffic[\s\S]*doesn’t make you anonymous[\s\S]*never in backups/);
    await page.locator('#vpn-paste').fill('not a config'); await page.locator('#vpn-import').click();
    await page.getByText('This isn’t a VPN configuration file.').first().waitFor();
    await page.locator('#vpn-paste').fill('[Interface]\nPrivateKey = fixture\n[Peer]\nEndpoint = vpn.example.net:51820');
    await page.locator('#vpn-import').click();
    await page.locator('#vpn-server', { hasText: 'vpn.example.net' }).waitFor();
    assert.equal(await page.locator('#vpn-paste').count(), 0);
    assert.doesNotMatch(await page.locator('#modal-content').innerText(), /PrivateKey|fixture/, 'the key is never shown');
    await page.locator('#modal').getByRole('switch', { name: 'Block wallet traffic when my VPN is down', exact: true }).click();
    await page.getByText('On: if your VPN drops, nothing goes out directly until it’s back.').waitFor();
    await page.evaluate(() => { $('modal').close(); document.getElementById('connection').click(); });
    await page.getByText('You are online', { exact: true }).waitFor();
    const vpn = page.locator('#modal').getByRole('switch', { name: 'Use my VPN', exact: true });
    assert.equal(await vpn.getAttribute('aria-checked'), 'false');
    await vpn.click(); await page.getByText('On · connected', { exact: true }).waitFor();
    assert.equal(await vpn.getAttribute('aria-checked'), 'true');
    assert.equal(await page.locator('#vpn-switch').getAttribute('data-status'), 'connected');
    await vpn.click(); await page.getByText('Off · using your normal connection', { exact: true }).waitFor();
    const bt = page.getByRole('switch', { name: 'Bluetooth messaging', exact: true });
    await bt.click(); await page.getByText('On · no phone connected yet', { exact: true }).waitFor();
    assert.equal(await bt.getAttribute('aria-checked'), 'true');
    await page.getByRole('button', { name: 'Find a phone', exact: true }).waitFor();
    await page.screenshot({ path: path.join(output, 'connections-mobile.png') });
    await bt.click();
    assert.equal(await page.evaluate(() => window.paramo1dBack()), true, 'Back closes the connection panel');
    await page.evaluate(() => selectTab('wallet')); // the App VPN switch is on Home now
    await page.locator('#vpn-switch').click();
    await page.waitForFunction(() => document.getElementById('vpn-switch').dataset.status === 'connected');
    await page.locator('#vpn-switch').click();
    await page.waitForFunction(() => document.getElementById('vpn-switch').getAttribute('aria-checked') === 'false');
    await page.getByRole('button', { name: 'Settings', exact: true }).click();
    await page.locator('#settings-look').click(); // iOS 68: Look and device › Appearance
    await page.locator('#modal-content .settings-row', { hasText: 'Appearance' }).click(); // the design notes: Appearance is a list
    await page.locator('#look-dark').click();
    await page.waitForFunction(() => document.documentElement.dataset.theme === 'dark');
    assert.equal(await page.locator('body').evaluate(e => getComputedStyle(e).backgroundColor), 'rgb(2, 7, 6)'); // current dark look
    await page.locator('#close-modal').click();
    await page.screenshot({ path: path.join(output, 'community-dark-mobile.png') });
    assert.equal(await page.locator('body').evaluate(e => e.scrollWidth <= innerWidth), true);
    await page.getByRole('button', { name: 'Settings', exact: true }).click();
    await page.locator('#settings-look').click();
    await page.locator('#modal-content .settings-row', { hasText: 'Appearance' }).click();
    assert.equal(await page.locator('#look-dark').getAttribute('aria-checked'), 'true');
    await page.locator('#look-light').click();
    await page.waitForFunction(() => document.documentElement.dataset.theme === 'light');
    await page.locator('#close-modal').click();

    for (const theme of ['light', 'dark']) {
      const colors = new Set();
      for (const status of ['online', 'offline', 'nearby', 'connecting']) {
        await page.evaluate(async ({ theme, status }) => {
          window.testState.settings.theme = theme;
          window.testState.connection = { online: status === 'online' };
          window.testState.nearby = { peers: status === 'nearby' ? [{ id: 'fixture' }] : [] };
          window.testState.protection = { checking: status === 'connecting' };
          await poll();
        }, { theme, status });
        assert.equal(await page.locator('#connection-status').innerText(), { online: 'Online', offline: 'Offline', nearby: 'Bluetooth only', connecting: 'Connecting…' }[status]);
        const color = await page.locator('#connection i').evaluate(e => getComputedStyle(e).backgroundColor);
        assert(!['rgb(255, 255, 255)', 'rgba(0, 0, 0, 0)'].includes(color), 'The indicator must have a visible state color');
        colors.add(color);
      }
      // The Home connection card (iOS-style row) marks Online in mint and every other state muted; the text names each state.
      assert.equal(colors.size, 2, 'Online must stand out from offline, nearby and connecting in both themes');
    }
    await page.setViewportSize({ width: 320, height: 720 });
    assert.equal(await page.locator('body').evaluate(e => e.scrollWidth <= innerWidth), true, 'The connection controls must fit a small phone');
    await page.evaluate(() => document.getElementById('connection').click()); // the Connection control lives on Home now
    await page.screenshot({ path: path.join(output, 'connections-dark-small.png') });
    await page.locator('#close-modal').click();
    await page.evaluate(() => {
      window.testState.profile = null; window.testState.contacts = []; window.testState.messages = []; window.testState.receipts = []; window.testState.observations = []; window.testState.chain = {}; window.testState.connection = { online: false }; window.testState.protection = { enabled: false }; window.testState.nearby = { enabled: false, peers: [] };
      window.paramo1dUpdate(JSON.parse(JSON.stringify(window.testState)));
    });
    // First launch is the iOS-style wallet setup: Create / Import / Watch, with the backup file as a small link on Import.
    await page.getByRole('button', { name: 'Import an existing wallet', exact: true }).click();
    await page.getByRole('button', { name: /Restore from a backup file/ }).click();
    await page.getByRole('button', { name: 'Choose a backup file' }).waitFor();
    assert.equal(await page.getByPlaceholder('Paste your encrypted backup JSON').isVisible(), false, 'Manual backup data must stay behind the advanced choice');
    await page.locator('#close-modal').click();
    await page.screenshot({ path: path.join(output, 'first-launch-small.png') });
    await page.evaluate(() => { // back to a wallet, as after an import
      window.testState.profile = { id: '11'.repeat(32), box_key: 'aa'.repeat(32), name: 'Alice', address: 'o1fixture-alice' };
      window.paramo1dUpdate(JSON.parse(JSON.stringify(window.testState)));
    });
    await page.waitForFunction(() => document.getElementById('onboarding').hidden);
    await page.evaluate(() => selectTab('groups'));
    await page.getByRole('button', { name: 'Conversation actions' }).click();
    await page.getByRole('button', { name: 'Help send a saved payment' }).click();
    await page.getByText('No payments waiting to send.', { exact: true }).waitFor();
    assert.equal(await page.getByPlaceholder('Paste exported payment data').isVisible(), false, 'Community help must start with saved payments, not hexadecimal input');
    await page.locator('#close-modal').click();
    await page.locator('.mobile-tabs [data-tab="wallet"]').click();
    await page.getByRole('button', { name: 'Receive', exact: true }).click();
    await page.getByRole('button', { name: 'Copy address', exact: true }).click();
    assert.equal(await page.evaluate(() => window.testCalls.filter(r => r.op === 'copy').at(-1).text), 'o1fixture-alice');
    await page.locator('#close-modal').click();
    await page.evaluate(() => selectTab('groups'));
    await page.getByRole('button', { name: 'Conversation actions' }).click();
    await page.getByRole('button', { name: 'Share my contact' }).click();
    await page.getByRole('button', { name: 'Copy contact link', exact: true }).click();
    assert.equal(await page.evaluate(() => window.testCalls.filter(r => r.op === 'copy').at(-1).text), 'paramo1d://contact/test-view-fixture', 'The messaging contact and payment address have separate share actions');
    await page.locator('#close-modal').click();
    await page.getByRole('button', { name: 'Settings', exact: true }).click();
    await page.screenshot({ path: path.join(output, 'settings-small.png') });
    const category = (name) => page.locator('#modal-content .settings-row', { hasText: name }).first().click(); // the design notes: category pages
    await category('Security'); // iOS 68: App lock is under Security
    await page.getByRole('switch', { name: 'App lock', exact: true }).waitFor();
    assert.equal(await page.locator('#paranoid-switch').count(),1);
    await page.locator('.settings-back').click(); await category('Privacy and network'); await page.locator('#modal-content .settings-row:has(strong:text-is("Network"))').click();
    await page.locator('#device-node-card').getByText('On-device node',{exact:true}).waitFor();
    assert.equal(await page.getByText('Delivery relays · one HTTPS address per line', { exact: true }).isVisible(), false);
    await page.evaluate(() => openSettingsPage('home')); await category('Wallet'); await page.locator('#modal-content .settings-row:has(strong:text-is("Notifications"))').click();
    assert.equal(await page.getByRole('switch',{name:'Receive with screen off',exact:true}).getAttribute('aria-checked'),'true');

    await page.locator('#close-modal').click();
    await page.locator('.mobile-tabs [data-tab="wallet"]').click();
    // iOS 229 badge: Synced (verified within 5 minutes, even during a short check), Syncing, Offline, Needs attention.
    await page.evaluate(()=>{testState.connection={...(testState.connection||{}),online:false};testState.chain={height:100,balance:'1.000000',running:true,automatic:true};testState.node={phase:'following'};paramo1dUpdate(JSON.parse(JSON.stringify(testState)));});
    assert.equal(await page.locator('#node-status').innerText(),'Offline');
    assert.equal(await page.locator('#sync-button').isDisabled(),false);
    await page.evaluate(()=>{testState.connection={...testState.connection,online:true};testState.chain={...testState.chain,checked_at_ms:Date.now()-60000};testState.node={phase:'verifying'};paramo1dUpdate(JSON.parse(JSON.stringify(testState)));});
    assert.equal(await page.locator('#node-status').innerText(),'Synced');
    await page.evaluate(()=>{testState.chain={...testState.chain,checked_at_ms:Date.now()-6*60000};paramo1dUpdate(JSON.parse(JSON.stringify(testState)));});
    assert.equal(await page.locator('#node-status').innerText(),'Syncing');
    assert.match(await page.locator('#node-status').getAttribute('aria-label'),/Syncing · Checking a balance change…/);
    await page.evaluate(()=>{testState.chain={...testState.chain,running:false,retrying:true};testState.node={phase:'error'};paramo1dUpdate(JSON.parse(JSON.stringify(testState)));});
    assert.equal(await page.locator('#node-status').innerText(),'Needs attention');
    await page.evaluate(()=>{testState.chain={...testState.chain,running:true,retrying:false};testState.node={phase:'verifying'};paramo1dUpdate(JSON.parse(JSON.stringify(testState)));});
    assert.equal(await page.locator('#balance').innerText(),'1.000000');
    await page.evaluate(()=>{testState.node={phase:'following'};testDeferSync=true;paramo1dUpdate(JSON.parse(JSON.stringify(testState)));});
    await page.locator('#sync-button').click();
    await page.waitForFunction(()=>/Checking for payments…/.test(document.querySelector('#node-status')?.getAttribute('aria-label')||'')); // the chip says Syncing; the detail is in its label
    assert.equal(await page.locator('#balance').innerText(),'1.000000','The verified balance stays visible during a refresh');
    assert.equal(await page.locator('#sync-button').isDisabled(),true);
    await page.evaluate(()=>{testState.chain.running=false;testState.chain.automatic=false;paramo1dReply(testSyncRequest,{ok:true,result:JSON.parse(JSON.stringify(testState))});});
    await page.getByText('No new payments.',{exact:true}).waitFor();
    assert.equal(await page.locator('#sync-button').isDisabled(),false);
    assert.equal(await page.locator('#balance').innerText(),'1.000000');
    assert.equal(await page.evaluate(()=>state.chain.height),100,'An unchanged refresh preserves the verified checkpoint');
    await page.locator('#sync-button').click();
    await page.waitForFunction(()=>/Checking for payments…/.test(document.querySelector('#node-status')?.getAttribute('aria-label')||'')); // the chip says Syncing; the detail is in its label
    await page.evaluate(()=>{paramo1dReply(testSyncRequest,{ok:false,error:'Network unavailable. Please try again.'});});
    await page.getByText('Network unavailable. Please try again.',{exact:true}).waitFor();
    assert.equal(await page.locator('#sync-button').isDisabled(),false,'A failed refresh releases the button');
    assert.equal(await page.locator('#balance').innerText(),'1.000000');
    await page.evaluate(()=>{testState.chain.running=true;testState.chain.automatic=true;testState.connection.online=true;testState.node={phase:'verifying',renewing_authorization:true};paramo1dUpdate(JSON.parse(JSON.stringify(testState)));});
    await page.getByText('Keeping payments ready in the background.',{exact:true}).waitFor();
    assert.equal(await page.locator('#balance').innerText(),'1.000000');
    assert.equal(await page.locator('#sync-button').isDisabled(),false,'Background epoch renewal keeps the balance controls available');
    await page.locator('#sync-button').click();
    await page.waitForFunction(()=>/Checking for payments…/.test(document.querySelector('#node-status')?.getAttribute('aria-label')||'')); // the chip says Syncing; the detail is in its label
    await page.evaluate(()=>{paramo1dReply(testSyncRequest,{ok:true,result:JSON.parse(JSON.stringify(testState))});});
    await page.getByText('Your wallet is updating in the background.',{exact:true}).waitFor();
    assert.equal(await page.locator('#sync-button').isDisabled(),false,'Refreshing the balance must not wait for the background epoch renewal');
    assert.equal(await page.locator('#balance').innerText(),'1.000000');
    await page.evaluate(()=>{testDeferSync=false;});
    await page.setViewportSize({width:1280,height:800});
    await page.evaluate(()=>{testState.settings.theme='dark';paramo1dUpdate(JSON.parse(JSON.stringify(testState)));selectTab('direct');});
    await page.locator('#new-button').hover();
    const buttonColors=await page.locator('#new-button').evaluate(e=>({background:getComputedStyle(e).backgroundColor,text:getComputedStyle(e).color}));
    const ink=await page.evaluate(()=>getComputedStyle(document.body).color);
    assert.equal(buttonColors.text,ink,'Hovered buttons keep the readable text colour');
    assert.notEqual(buttonColors.background,buttonColors.text);

    await page.evaluate(async()=>{
      const invoiceId='03'.repeat(16),peer={id:'22'.repeat(32),box_key:'bb'.repeat(32),name:'Bob',address:'o1fixture-bob'};
      testState.contacts=[peer];
      testState.messages.push({id:'outgoing-request',chat:'d:'+peer.id,sender:testState.profile,message:{type:'invoice',invoice_id:invoiceId,address:testState.profile.address,amount:'0.010000',memo:'Receipt status check'},created_ms:Date.now(),status:'sent'});
      paramo1dUpdate(JSON.parse(JSON.stringify(testState)));await openChat('d:'+peer.id);
    });
    const requestCard=page.locator('[data-invoice-id="'+ '03'.repeat(16)+'"]');
    await requestCard.getByText('Waiting for a payment receipt.',{exact:true}).waitFor();
    await page.evaluate(()=>{
      testState.messages.push({id:'incoming-receipt',chat:'d:'+testState.contacts[0].id,sender:testState.contacts[0],message:{type:'receipt',invoice_id:'03'.repeat(16),receipt_hex:'00'},created_ms:Date.now(),status:'received'});
      paramo1dUpdate(JSON.parse(JSON.stringify(testState)));
    });
    await requestCard.getByText('Receipt received. Check it below.',{exact:true}).waitFor();
    assert.equal(await requestCard.getByText('PAYMENT CHECKED',{exact:true}).count(),0);
    await page.evaluate(()=>{
      testState.receipts.push({txid:'cd'.repeat(32),message_id:'incoming-receipt',invoice_id:'03'.repeat(16),verified:true,amount:'0.010000',height:100,confirmations:4,finalized:false});
      paramo1dUpdate(JSON.parse(JSON.stringify(testState)));
    });
    await requestCard.getByText('PAYMENT CHECKED',{exact:true}).waitFor();
    assert.equal(await requestCard.getByText('Waiting for a payment receipt.',{exact:true}).count(),0);
    await requestCard.getByRole('button',{name:/View receipt/}).click();
    await page.getByRole('heading',{name:'Payment verified.',exact:true}).waitFor();

    assert.deepEqual(errors, []); console.log('PASS: mobile layout, local receipt status, queued delivery, payment review, unsent packet handling, unknown balance and safe message text.');
  } finally { await browser.close(); server.close(); }
}

module.exports = { bridge, server, output };
if (require.main === module) main().catch((error) => { console.error(error); process.exitCode = 1; server.close(); });
