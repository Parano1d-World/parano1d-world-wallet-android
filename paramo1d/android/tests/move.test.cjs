// Move to another device (12 Dec, the design notes): the screens on both sides. The protocol,
// the bundle checks and two devices moving to each other are DeviceMoveTest, DeviceMoveBundleTest and DeviceMoveFlowTest.
// Here: Settings and the welcome screen open it; nothing is sent before the code is confirmed; the preview and Import;
// the passphrase reminder; the move file's passphrase rules; the sender's chat-history choice; Back cancels.
const assert = require('node:assert/strict');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server } = require('./ui.test.cjs');
const OFFER = 'P1WMV1:O:AAECAwQFBgcICQoLDA0ODw:BGv4XV_oRZixDKYZnsCczX013NcZX90dx3N6DGcAbvJRuVLyXuwd7tH8oZGDiZBGY1fTFK37fpdguNmvyPOala0:qt:android:192.168.1.20:40123';
const HELLO = 'P1WMV1:H:AAECAwQFBgcICQoLDA0ODw:BGv4XV_oRZixDKYZnsCczX013NcZX90dx3N6DGcAbvJRuVLyXuwd7tH8oZGDiZBGY1fTFK37fpdguNmvyPOala0';

async function extras(page, fresh) {
  await page.addInitScript(fresh => {
    window.testKeepHome = true;
    if (fresh) { window.testState.profile = null; }
    const m = window.testMove = { stage: 'idle', role: '', transport: '', code: '', error: '', has_wallet: !fresh, watch_only: false, wifi: true };
    const base = window.Paramo1d.request.bind(window.Paramo1d);
    const reply = (id, r) => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(r)) }));
    const fail = (id, e) => queueMicrotask(() => window.paramo1dReply(id, { ok: false, error: e }));
    window.Paramo1d.request = (id, encoded) => {
      const r = JSON.parse(encoded); window.testCalls.push(r);
      if (r.op === 'move_state') return reply(id, m);
      if (r.op === 'move_receive_start') { Object.assign(m, { role: 'receive', stage: 'offer', offer: window.testOffer, expires_ms: Date.now() + 600000 }); return reply(id, m); }
      if (r.op === 'move_receive_from_sender') { Object.assign(m, { role: 'receive', stage: 'connecting', transport: 'wifi', peer_platform: 'desktop' }); delete m.offer; return reply(id, m); }
      if (r.op === 'move_hello') { Object.assign(m, { stage: 'code', transport: 'qr', code: '062 699', tries_left: 5 }); delete m.offer; return reply(id, m); }
      if (r.op === 'move_send_start') { Object.assign(m, { role: 'send', stage: 'code', transport: window.testSendQr ? 'qr' : 'wifi', code: undefined, tries_left: 5, hello: window.testSendQr ? window.testHello : undefined, ready: false, peer_platform: 'ios' }); return reply(id, m); }
      if (r.op === 'move_confirm') {
        // The app checks the typed code: R (062699) on the old device, S (831829) on the new one.
        const want = m.role === 'receive' ? '831829' : '062699';
        if (String(r.code || '').replace(/\s/g, '') !== want) { m.tries_left -= 1; return fail(id, `That code doesn't match. Check the code on the other device and type it again (${m.tries_left} tries left).`); }
        if (m.role === 'send') m.code = '831 829';
        if (m.role === 'receive') Object.assign(m, m.transport === 'qr' ? { stage: 'scan', session: '000102030405060708090a0b0c0d0e0f' } : { stage: 'receiving' });
        else if (m.transport === 'qr') Object.assign(m, { stage: 'frames', frames: ['P1M1/00010203/1/2/AAAA', 'P1M1/00010203/2/2/BBBB'] });
        else Object.assign(m, { stage: 'sending', ready: false }); // "ready" comes only after S is typed on the new device
        return reply(id, m);
      }
      if (r.op === 'move_frames_shown') { Object.assign(m, { stage: 'sent', frames: undefined }); return reply(id, m); }
      if (r.op === 'move_import') { if (!window.testState.profile) window.testState.profile = { id: '33'.repeat(32), box_key: 'cc'.repeat(32), name: 'Moved', address: 'o1fixture-moved' }; m.has_wallet = true; Object.assign(m, { stage: 'done', summary: { wallets: 2, contacts: 3, messages: 40, addresses: 1, key_passphrase: true, notes: ['Chats that belong to another wallet’s chat identity stay on the old device.'] } }); delete m.preview; return reply(id, m); }
      if (r.op === 'move_cancel') { Object.assign(m, { stage: 'idle', role: '', transport: '', code: '', error: '' }); return reply(id, m); }
      if (r.op === 'move_file_save') return [r.passphrase, r.again].some(p => p.length < 12) ? fail(id, 'Use at least 12 characters.') : reply(id, { saving: true });
      if (r.op === 'move_file_choose') { Object.assign(m, { role: 'receive', stage: 'file', transport: 'file', file_chosen: true }); return reply(id, { choosing: true }); }
      if (r.op === 'move_file_unlock') return r.passphrase === 'correct horse battery' ? (Object.assign(m, { stage: 'preview', preview: { wallets: 1, contacts: 0, messages: 0, conversations: 0, addresses: 0, platform: 'web' } }), reply(id, m)) : fail(id, 'Wrong passphrase, or the file was changed. Nothing was imported.');
      if (r.op === 'scan_qr' && r.kind === 'move') { reply(id, { opening: true }); if (window.testScanText) queueMicrotask(() => window.paramo1dScanResult({ scan_id: r.scan_id, kind: 'move', text: window.testScanText })); return; }
      if (r.op === 'move_scan_frames') { reply(id, { opening: true }); queueMicrotask(() => window.paramo1dScanResult({ scan_id: r.scan_id, cold_body: 'AAAA' })); return; }
      if (r.op === 'move_frames') { Object.assign(m, { stage: 'preview', preview: { wallets: 1, contacts: 2, messages: 5, conversations: 2, addresses: 0, platform: 'ios' } }); return reply(id, m); }
      if (r.op === 'move_screen_bright') return reply(id, {});
      return base(id, encoded);
    };
  }, fresh);
}
(async () => {
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking'] });
  const errors = [], checks = [];
  const calls = (page, op) => page.evaluate(o => testCalls.filter(c => c.op === o), op);
  const setMove = (page, patch) => page.evaluate(p => { Object.assign(window.testMove, p); DeviceMoveUI.changed(); }, patch);
  const text = page => page.locator('#move-view').innerText();
  const open = async (fresh) => {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.message));
    await bridge(page); await extras(page, fresh);
    await page.addInitScript(([o, h]) => { window.testOffer = o; window.testHello = h; }, [OFFER, HELLO]);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => !!window.DeviceMoveUI && typeof state === 'object');
    return page;
  };
  try {
    // ---- New device, from Settings, over Wi-Fi
    let page = await open(false);
    await page.waitForFunction(() => !!state?.profile);
    await page.evaluate(() => openSettingsPage('home'));
    await page.locator('#settings-move').click();
    await page.locator('#move-receive').waitFor();
    for (const id of ['#move-receive', '#move-send', '#move-save', '#move-open']) {
      assert.equal(await page.locator(id).isDisabled(), false, `${id} is usable`);
      assert.equal(await page.locator(id).getAttribute('id'), id.slice(1));
    }
    assert.equal(await page.locator('#move-view [id="undefined"]').count(), 0);
    assert.match(await text(page), /No server is involved/);
    assert.match(await text(page), /Wallet Link site connections and paired mining computers aren't copied/);
    // One name everywhere (the design notes): the exact title, header and explainer lines.
    for (const exact of ['Move or sync devices.', 'Nothing syncs on its own: run it again whenever you want the devices to match.', 'No server is involved.',
      'Get wallets from my other device', 'Send my wallets', 'Save an encrypted backup file', 'Restore from a backup file']) assert.ok((await text(page)).includes(exact), exact);
    assert.match(await text(page), /Nothing here is replaced/);
    assert.equal(await page.locator('#modal').evaluate(d => d.open), false, 'Settings closes under the move screen');
    checks.push('Settings › Move or sync devices: the exact name, header and explainer lines; get, send, save and restore a backup file; says what is never copied and that nothing is replaced');

    await page.click('#move-receive');
    await page.locator('.move-qr svg').waitFor();
    assert.ok((await text(page)).includes('On your other device, open Settings › Move or sync devices › Send my wallets, and scan this code.'));
    assert.match(await text(page), /Keep both devices on the same Wi-Fi/);
    assert.match(await text(page), /expires in 10 minutes/);
    assert.ok((await calls(page, 'move_screen_bright')).some(c => c.on), 'full brightness while the code shows');
    await setMove(page, { stage: 'code', transport: 'wifi', code: '062 699', offer: undefined, tries_left: 5 });
    await page.locator('.move-code').waitFor();
    assert.equal(await page.locator('.move-code').innerText(), '062 699');
    assert.match(await text(page), /Step 1: type this code on your other device/);
    assert.equal((await calls(page, 'move_confirm')).length, 0, 'nothing is accepted before the codes are confirmed');
    await page.fill('#move-sender-code', '111 111'); await page.click('#move-codes-match');
    await page.waitForFunction(() => /doesn’t match|doesn't match/.test(document.getElementById('move-view').innerText));
    assert.match(await text(page), /4 tries left/);
    assert.equal(await page.inputValue('#move-sender-code'), '', 'a wrong code is cleared');
    assert.doesNotMatch(await text(page), /Receiving/);
    await page.fill('#move-sender-code', '831 829'); await page.click('#move-codes-match');
    assert.equal((await calls(page, 'move_confirm')).at(-1).code, '831 829');
    await page.waitForFunction(() => /Receiving/.test(document.getElementById('move-view').innerText));
    await setMove(page, { stage: 'preview', preview: { wallets: 2, contacts: 3, messages: 40, conversations: 4, addresses: 1, platform: 'ios' } });
    await page.locator('#move-import').waitFor();
    const preview = await text(page);
    assert.match(preview, /From iPhone/); assert.match(preview, /40 messages in 4 conversations/); assert.match(preview, /Every key and contact card was checked/);
    assert.equal((await calls(page, 'move_import')).length, 0, 'nothing is saved before Import');
    await page.click('#move-import');
    await page.locator('#move-passphrase-reminder').waitFor();
    assert.match(await text(page), /Added 2 wallets, 3 contacts, 40 messages, 1 saved address/);
    assert.match(await text(page), /stay on the old device/); // the fake's own note text
    assert.match(await text(page), /Your wallets are on this device now\./);
    assert.match(await text(page), /arrive on whichever device checks first/);
    await page.click('#move-done');
    assert.equal(await page.locator('#move-view').isHidden(), true);
    checks.push('Receive: offer QR at full brightness with its 10-minute expiry, code R shown, the old device’s code S typed (a wrong one refused, tries counted), nothing saved until Import, preview from the other device, then the key passphrase reminder and the two-device note');

    // ---- Back cancels a move in progress
    await page.evaluate(() => DeviceMoveUI.open('settings'));
    await page.click('#move-receive'); await page.locator('.move-qr svg').waitFor();
    const before = (await calls(page, 'move_cancel')).length;
    assert.equal(await page.evaluate(() => window.paramo1dBack()), true);
    assert.equal(await page.locator('#move-view').isHidden(), true);
    await page.waitForFunction(n => testCalls.filter(c => c.op === 'move_cancel').length > n, before);
    checks.push('Back closes the move screen and cancels the move');

    // A computer has no camera: it shows its own code (P1WMV1:S) and this phone scans it from the receive screen.
    const DESKTOP = 'P1WMV1:S:OrkNJcpWF4PTj-0f-e8HgA:BAVs3cGoKQNRJK3BXxj3NJIjDR2plU5nYdUqbna4L_Lom9SAFNv4u7U5tuhxpaznvdU16eXMkfqFTLOzEics690:t:desktop:192.168.1.30:50200';
    await page.evaluate(d => { window.testScanText = d; DeviceMoveUI.open('settings'); }, DESKTOP);
    await page.click('#move-receive'); await page.locator('#move-scan-hello').waitFor();
    assert.match(await text(page), /From a computer: choose Send my wallets there and scan the code it shows/);
    await page.click('#move-scan-hello');
    await page.waitForFunction(() => /Connecting…/.test(document.getElementById('move-view').innerText));
    assert.equal((await calls(page, 'move_receive_from_sender')).at(-1).offer, DESKTOP);
    assert.equal((await calls(page, 'move_hello')).length, 0, 'a computer code is not a hello');
    await page.evaluate(() => { window.testScanText = null; window.paramo1dBack(); });
    checks.push('A computer’s own code (P1WMV1:S) scanned on the receive screen connects to the computer');

    // ---- Old device: scan, check the code, choose chat history; nothing is sent before the code is confirmed
    await page.evaluate(() => { window.testScanText = window.testOffer; DeviceMoveUI.open('settings'); });
    await page.locator('#move-send').click();
    await page.locator('#move-send-now').waitFor();
    assert.equal((await calls(page, 'move_send_start')).at(-1).offer, OFFER);
    assert.equal((await calls(page, 'move_confirm')).filter(c => 'chats' in c).length, 0);
    assert.ok((await text(page)).includes('Step 1: type the 6-digit code shown on your other device.'));
    assert.ok((await text(page)).includes('Your keys are copied too. Only continue if the other device is yours and in front of you.'));
    assert.equal(await page.locator('.move-code').count(), 0, 'the old device shows no code before R is typed');
    assert.match(await text(page), /You’ll approve on this device next/);
    await page.uncheck('#move-chats');
    await page.fill('#move-receiver-code', '062699');
    await page.click('#move-send-now');
    await page.waitForFunction(() => /Step 2: type this code on your new device/.test(document.getElementById('move-view').innerText));
    assert.equal(await page.locator('.move-code').innerText(), '831 829', 'S appears only after R matched');
    const sent = (await calls(page, 'move_confirm')).at(-1);
    assert.equal(sent.chats, false, 'the chat-history choice is sent'); assert.equal(sent.code, '062699');
    await setMove(page, { ready: true });
    await page.waitForFunction(() => /Copying…/.test(document.getElementById('move-view').innerText));
    await setMove(page, { stage: 'sent', note: '3 older messages stayed on this phone: they were saved before this version kept the signed copies another kind of device needs.' });
    await page.locator('#move-done').waitFor();
    assert.match(await text(page), /Your wallets are now on both devices\./);
    assert.equal(await page.locator('#move-done').innerText(), 'Keep them on this device');
    assert.equal(await page.locator('#move-erase').innerText(), 'Erase this device');
    assert.match(await text(page), /3 older messages stayed on this phone/);
    await page.click('#move-done');
    checks.push('Send: scans the offer, asks for code R (no code shown before it), then shows code S; “Include chat history” can be turned off; says what stayed behind');

    // ---- Old device by QR: hello QR above the code, then the moving codes
    await page.evaluate(() => { window.testSendQr = true; DeviceMoveUI.open('settings'); });
    await page.locator('#move-send').click();
    await page.locator('.move-qr svg').waitFor();
    assert.match(await text(page), /Scan this with your other device/); assert.ok((await text(page)).includes('Step 1: type the 6-digit code shown on your other device.'));
    await page.fill('#move-receiver-code', '062 699'); await page.click('#move-send-now');
    await page.locator('#move-frames-done').waitFor();
    assert.equal(await page.locator('.move-code').innerText(), '831 829');
    assert.match(await text(page), /First type the code below on your other device/);
    assert.equal(await page.locator('#move-frames-done').innerText(), 'The other device has everything');
    assert.equal(await page.locator('.move-frame-bar').count(), 1);
    const first = await page.locator('.move-qr').innerHTML();
    await page.waitForFunction(f => document.querySelector('.move-qr')?.innerHTML !== f, first, { timeout: 3000 });
    await page.click('#move-frames-done');
    await page.locator('#move-done').waitFor(); await page.click('#move-done');
    checks.push('QR: the hello code and the field for R, then code S above the moving codes in a loop with a progress bar');

    // ---- The move file: passphrase rules on the page, typed fields cleared
    await page.evaluate(() => DeviceMoveUI.open('settings'));
    await page.click('#move-save');
    await page.fill('#move-pass', 'short'); await page.fill('#move-pass-again', 'short'); await page.click('#move-save-file');
    assert.match(await text(page), /at least 12 characters/);
    await page.fill('#move-pass', 'correct horse battery'); await page.fill('#move-pass-again', 'correct horse batterx'); await page.click('#move-save-file');
    assert.match(await text(page), /don’t match/);
    assert.equal((await calls(page, 'move_file_save')).length, 0);
    await page.fill('#move-pass', 'correct horse battery'); await page.fill('#move-pass-again', 'correct horse battery'); await page.click('#move-save-file');
    await page.waitForFunction(() => testCalls.some(c => c.op === 'move_file_save'));
    const save = (await calls(page, 'move_file_save')).at(-1);
    assert.equal(save.passphrase, 'correct horse battery'); assert.equal(save.again, 'correct horse battery'); assert.equal(save.chats, true);
    assert.equal(await page.evaluate(() => [...document.querySelectorAll('#move-view input[type=password]')].map(i => i.value).join('')), '');
    await page.evaluate(() => window.paramo1dBack()); await page.evaluate(() => window.paramo1dBack());
    checks.push('Move file: at least 12 characters, typed twice; the fields are cleared once sent');

    // ---- Open a move file: a wrong passphrase stays on the screen
    await page.evaluate(() => DeviceMoveUI.open('settings'));
    await page.click('#move-open');
    await page.locator('#move-file-pass').waitFor();
    await page.fill('#move-file-pass', 'not the passphrase'); await page.click('#move-file-open');
    await page.waitForFunction(() => /Wrong passphrase/.test(document.getElementById('move-view').innerText));
    await page.fill('#move-file-pass', 'correct horse battery'); await page.click('#move-file-open');
    await page.locator('#move-import').waitFor();
    assert.match(await text(page), /From web wallet/);
    await page.evaluate(() => window.paramo1dBack());
    checks.push('Open a move file: a wrong passphrase can be typed again; then the preview');
    await page.close();

    // ---- A new phone: the welcome screen offers it; only receiving makes sense here
    page = await open(true);
    await page.locator('#setup-move').waitFor();
    await page.click('#setup-move');
    await page.locator('#move-receive').waitFor();
    assert.equal(await page.locator('#move-send').count(), 0); assert.equal(await page.locator('#move-save').count(), 0);
    assert.match(await text(page), /Move from my other device\./);
    assert.match(await page.locator('#move-receive').innerText(), /Get wallets from my other device/);
    // By QR: the new phone scans the old device's code, then the moving codes.
    await page.evaluate(() => { window.testOffer = window.testOffer.replace(':qt:android:192.168.1.20:40123', ':q:android:'); window.testScanText = window.testHello; });
    await page.click('#move-receive'); await page.locator('.move-qr svg').waitFor();
    assert.match(await text(page), /isn’t on Wi-Fi, so the copy goes by QR codes/);
    await page.click('#move-scan-hello');
    await page.locator('#move-codes-match').waitFor();
    assert.equal((await calls(page, 'move_hello')).at(-1).text, HELLO);
    assert.equal(await page.locator('.move-code').innerText(), '062 699');
    await page.fill('#move-sender-code', '831829'); await page.click('#move-codes-match');
    await page.click('#move-scan-frames');
    await page.locator('#move-import').waitFor();
    assert.equal((await calls(page, 'move_frames')).at(-1).body, 'AAAA');
    await page.click('#move-import');
    await page.locator('#move-done').waitFor(); await page.click('#move-done');
    await page.waitForFunction(() => document.getElementById('onboarding').hidden, null, { timeout: 5000 });
    assert.ok((await calls(page, 'boot')).length >= 2, 'a phone that had no wallet loads its new state');
    checks.push('Welcome screen: “Move from my other device” (unchanged) receives only; QR both ways (hello, then the moving codes); closes setup after Import');
    await page.close();

    assert.deepEqual(errors, []);
    for (const c of checks) console.log('ok -', c);
    console.log(`move: ${checks.length} checks passed`);
  } catch (error) { console.error(error); for (const c of checks) console.log('ok -', c); process.exitCode = 1; }
  finally { await browser.close(); server.close(); }
})();
