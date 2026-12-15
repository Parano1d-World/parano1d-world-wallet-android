'use strict';
/**
 * Move or sync devices (P1WMV1, the design notes; named in the design notes).
 * A one-time copy of wallets, contacts, chats, picture and settings, straight from one device to the other: the same
 * Wi-Fi, QR codes, or an encrypted file. No server. The first device keeps everything unless the person erases it.
 * The new device shows an offer; the old device scans it; both show the same 6-digit code; nothing is sent until the
 * person confirms on both, and nothing is saved until they tap Import. All checks run in the app (DeviceMoveFlow,
 * DeviceMoveBundle); this screen only shows the steps.
 */
const DeviceMoveUI = (() => {
  let open = false, origin = 'settings', s = null, problem = '', busy = false, chats = true, scanId = null, scanPurpose = '';
  let saving = false, timer = null, loop = null, shownFrames = '', imported = false;
  const root = () => $('move-view');
  // element() writes every attribute it gets; a missing id or a false 'disabled' must not be written at all.
  const el = (tag, attributes = {}, ...children) => element(tag, Object.fromEntries(Object.entries(attributes).filter(([, v]) => v != null && v !== false)), ...children);
  const qrCache = new Map();
  function qrSvg(text) {
    if (qrCache.has(text)) return qrCache.get(text);
    const code = qrcode(0, 'L'); code.addData(text); code.make();
    const svg = code.createSvgTag({ cellSize: 4, margin: 4, scalable: true });
    if (qrCache.size > 1000) qrCache.clear();
    qrCache.set(text, svg); return svg;
  }
  let bright = false;
  function setBright(on) { if (on === bright) return; bright = on; native('move_screen_bright', { on }).catch(() => { }); }
  const PLATFORM = { ios: 'iPhone', android: 'Android', desktop: 'Desktop Wallet', web: 'web wallet' };

  function show(from = 'settings') {
    origin = from; open = true; problem = ''; saving = false; imported = false; chats = true;
    if ($('modal').open) $('modal').close();
    root().hidden = false; root().scrollTo?.(0, 0);
    clearInterval(timer); timer = setInterval(refresh, 1000);
    s = null; draw(); refresh();
  }
  async function close() {
    clearInterval(timer); timer = null; stopLoop(); setBright(false);
    const stage = s?.stage;
    open = false; root().hidden = true; root().replaceChildren();
    if (stage && stage !== 'idle') native('move_cancel').catch(() => { });
    // After an import the page needs the new wallet's state before it redraws; then the welcome screen closes by itself.
    // A phone that had no wallet loads its new state the way the app does at start (poll() needs a wallet first).
    if (imported) { imported = false; tab = 'wallet'; try { if (state?.profile) await poll(); else state = await native('boot'); } catch { } render(); }
  }
  async function refresh() {
    if (!open || busy) return;
    try { const next = await native('move_state'); if (!open) return; const same = JSON.stringify(next) === JSON.stringify(s); s = next; if (!same) draw(); }
    catch (error) { problem = explainError(error.message); draw(); }
  }
  async function act(op, args = {}) {
    if (busy) return;
    busy = true; problem = ''; draw();
    try { const next = await native(op, args); if (next && next.stage) s = next; }
    catch (error) { problem = explainError(error.message); }
    busy = false; if (open) draw();
  }
  function scan(purpose) {
    if (scanId) return;
    scanId = String(Date.now() % 1e12); scanPurpose = purpose; problem = '';
    const call = purpose === 'frames' ? native('move_scan_frames', { scan_id: scanId }) : native('scan_qr', { kind: 'move', scan_id: scanId });
    call.catch(error => { scanId = null; problem = explainError(error.message); draw(); });
  }
  const original = window.paramo1dScanResult;
  window.paramo1dScanResult = result => {
    if (!scanId || result?.scan_id !== scanId) { if (original) original(result); return; }
    const purpose = scanPurpose; scanId = null; scanPurpose = '';
    if (result.cancelled) return;
    if (result.error) { problem = explainError(result.error); draw(); return; }
    if (purpose === 'offer' && result.text) act('move_send_start', { offer: result.text });
    // A computer can't scan, so it shows its own code (P1WMV1:S): the phone reads it and connects (the design notes).
    else if (purpose === 'hello' && result.text?.startsWith('P1WMV1:S:')) act('move_receive_from_sender', { offer: result.text });
    else if (purpose === 'hello' && result.text) act('move_hello', { text: result.text });
    else if (purpose === 'frames' && result.cold_body) act('move_frames', { body: result.cold_body });
  };
  // Back: one step out of the move (cancelling it), before anything else.
  const back = window.paramo1dBack;
  window.paramo1dBack = () => { if (open) { if (saving) { saving = false; draw(); } else close(); return true; } return back ? back() : false; };

  function stopLoop() { clearInterval(loop); loop = null; shownFrames = ''; }
  function qrBox(text) { const box = el('div', { class: 'qr move-qr', role: 'img', 'aria-label': 'Code for your other device' }); box.innerHTML = qrSvg(text); setBright(true); return box; }
  function frameLoop(frames) {
    const box = el('div', { class: 'qr move-qr', role: 'img', 'aria-label': `Animated code, ${frames.length} parts` });
    const bar = el('div', { class: 'move-frame-bar' });
    let index = 0;
    const paint = () => { box.innerHTML = qrSvg(frames[index]); bar.style.width = `${((index + 1) / frames.length) * 100}%`; };
    paint(); setBright(true);
    stopLoop(); shownFrames = frames.join('');
    if (frames.length > 1) loop = setInterval(() => { if (!box.isConnected) { stopLoop(); return; } index = (index + 1) % frames.length; paint(); }, 220);
    return [box, el('div', { class: 'move-frame-track' }, bar)];
  }
  const heading = (title, lead) => [el('h1', { class: 'setup-title', text: title }), lead ? el('p', { class: 'setup-subtitle', text: lead }) : ''];
  const primary = (text, onclick, id) => el('button', { class: 'primary-button setup-primary', text, onclick, id, disabled: busy ? 'disabled' : null });
  const secondary = (text, onclick, id) => el('button', { class: 'setup-secondary', text, onclick, id, disabled: busy ? 'disabled' : null });
  const link = (text, onclick, id) => el('button', { class: 'text-button', text, onclick, id });
  const note = text => el('small', { class: 'move-note', text });
  const hint = text => el('small', { class: 'move-hint', text });
  const codeView = code => el('div', { class: 'move-code', 'aria-label': `Code ${code.split('').join(' ')}`, text: code });
  const chatsToggle = () => {
    const box = el('input', { type: 'checkbox', id: 'move-chats' }); box.checked = chats; box.onchange = () => { chats = box.checked; };
    return el('label', { class: 'check-option move-check' }, box, el('span', { text: 'Include chat history' }));
  };
  const cancel = () => link('Cancel', () => act('move_cancel'), 'move-cancel');
  const passField = (id, label) => el('label', { for: id, text: label }, el('input', { id, type: 'password', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', minlength: '12' }));
  const twoDevices = () => note('Both devices now hold the same wallets and chats. New messages arrive on whichever device checks first. Run it again any time to sync anything new, in either direction.');

  function menu() {
    const fresh = !s?.has_wallet && !s?.watch_only;
    // Owner, 12 Dec 22:10 CT: one name everywhere, "Move or sync devices" (the design notes).
    const nodes = [...heading(origin === 'welcome' ? 'Move from my other device.' : 'Move or sync devices.',
      'Keep the same wallets, contacts, chats, picture and settings on your phone, desktop and browser. Use it once to move to a new device, or any time to keep two or more devices the same. Each run adds what the other device has that this one doesn\'t; nothing is ever replaced or deleted. Nothing syncs on its own: run it again whenever you want the devices to match. It goes straight from one device to the other: on the same Wi-Fi, by QR codes on screen, or in an encrypted file you keep. No server is involved.'),
      el('div', { class: 'setup-actions' },
        primary('Get wallets from my other device', () => act('move_receive_start'), 'move-receive'), hint('Use this on the device that should get them'),
        fresh ? '' : secondary('Send my wallets', () => scan('offer'), 'move-send'), fresh ? '' : hint('Use this on the device that has your wallets'),
        fresh ? '' : secondary('Save an encrypted backup file', () => { saving = true; draw(); }, 'move-save'),
        secondary('Restore from a backup file', () => native('move_file_choose').catch(error => { problem = explainError(error.message); draw(); }), 'move-open')),
      note('Wallet Link site connections and paired mining computers aren\'t copied. Link them again on the other device.')];
    if (s && s.has_wallet) nodes.push(note('This device already has wallets. Only wallets, contacts, messages and addresses it doesn\'t have yet are added. Nothing here is replaced.'));
    return nodes;
  }
  function saveFile() {
    return [...heading('Save an encrypted backup file.', 'An encrypted file you carry to your other device yourself. Choose a passphrase of at least 12 characters and keep it separately; without it the file can’t be opened.'),
      passField('move-pass', 'Passphrase'), passField('move-pass-again', 'Type it again'), chatsToggle(),
      primary('Save backup file', () => {
        const a = $('move-pass'), b = $('move-pass-again'); const pass = a.value, again = b.value;
        if ([...pass].length < 12) { problem = 'Use at least 12 characters.'; draw(); return; }
        if (pass !== again) { problem = 'The two passphrases don’t match.'; draw(); return; }
        a.value = ''; b.value = '';
        busy = true; problem = ''; draw();
        native('move_file_save', { passphrase: pass, again, chats }).then(() => { saving = false; toast('Choose where to save the file.'); })
          .catch(error => { problem = explainError(error.message); }).finally(() => { busy = false; draw(); });
      }, 'move-save-file'),
      link('Cancel', () => { saving = false; draw(); }, 'move-save-cancel')];
  }
  function offer() {
    const wifi = /:qt:/.test(s.offer || '');
    const minutes = Math.max(0, Math.ceil((s.expires_ms - Date.now()) / 60000));
    return [...heading('Scan this with your other device.', 'On your other device, open Settings › Move or sync devices › Send my wallets, and scan this code.'),
      qrBox(s.offer),
      note(wifi ? 'Keep both devices on the same Wi-Fi.' : 'This device isn’t on Wi-Fi, so the copy goes by QR codes.'),
      note(`This code works once and expires in ${minutes} minute${minutes === 1 ? '' : 's'}.`),
      secondary('Scan the code on my other device', () => scan('hello'), 'move-scan-hello'),
      note('From a computer: choose Send my wallets there and scan the code it shows.'), cancel()];
  }
  // Two typed codes (spec §1.3): the new device shows R, typed on the old device; only then does the old device show
  // S, typed on the new device. Typing makes sure the codes were really compared; five wrong tries end the move.
  const codeField = (id, label) => el('label', { for: id, text: label }, el('input', { id, class: 'move-code-input', type: 'text', inputmode: 'numeric', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', placeholder: '000 000', 'aria-label': label }));
  const typed = id => { const f = $(id); const v = f ? f.value : ''; if (f) f.value = ''; return v; };
  const triesNote = () => s.tries_left < 5 ? note(`${s.tries_left} ${s.tries_left === 1 ? 'try' : 'tries'} left.`) : '';
  function code() {
    if (s.role === 'receive') return [...heading('Step 1: type this code on your other device.', 'Step 2: your other device then shows its own code. Type it here.'), codeView(s.code),
      codeField('move-sender-code', 'Code from your other device'), triesNote(),
      primary('Continue', () => act('move_confirm', { code: typed('move-sender-code') }), 'move-codes-match'), cancel()];
    const nodes = [];
    if (s.transport === 'qr') nodes.push(...heading('Scan this with your other device.', 'Not on the same Wi-Fi: on the new device, tap Scan the code on my other device and scan this first.'), qrBox(s.hello),
      el('p', { class: 'setup-subtitle', text: 'Step 1: type the 6-digit code shown on your other device.' }));
    else nodes.push(...heading('Step 1: type the 6-digit code shown on your other device.', 'Nothing leaves this device until it matches.'));
    nodes.push(note('Your keys are copied too. Only continue if the other device is yours and in front of you.'), codeField('move-receiver-code', 'Code from your other device'), triesNote(), chatsToggle(),
      primary('Continue', () => act('move_confirm', { code: typed('move-receiver-code'), chats }), 'move-send-now'),
      note('You’ll approve on this device next. If you use a key passphrase, you’ll type it too; it isn’t sent.'), cancel());
    return nodes;
  }
  const senderCode = () => [codeView(s.code), el('p', { class: 'setup-subtitle', text: 'Step 2: type this code on your new device.' })];
  function preview() {
    const p = s.preview || {};
    const row = (label, value) => el('div', { class: 'review-row' }, el('span', { text: label }), el('span', { text: String(value) }));
    return [...heading('Ready to import.', `From ${PLATFORM[p.platform] || 'your other device'}. Every key and contact card was checked on this device.`),
      el('div', { class: 'move-summary' },
        p.watch_only ? row('Watched address', `${String(p.watch_only).slice(0, 10)}…${String(p.watch_only).slice(-6)}`) : row('Wallets', p.wallets || 0),
        row('Contacts', p.contacts || 0), row('Chats', `${p.messages || 0} message${p.messages === 1 ? '' : 's'} in ${p.conversations || 0} conversation${p.conversations === 1 ? '' : 's'}`),
        row('Saved addresses', p.addresses || 0)),
      s.has_wallet ? note('Only what this device doesn’t have yet is added. Nothing here is replaced.') : '',
      primary('Import', () => act('move_import').then(() => { if (s?.stage === 'done') imported = true; }), 'move-import'), cancel()];
  }
  function done() {
    const r = s.summary || {};
    const lines = [r.wallets ? `${r.wallets} wallet${r.wallets === 1 ? '' : 's'}` : '', r.contacts ? `${r.contacts} contact${r.contacts === 1 ? '' : 's'}` : '',
      r.messages ? `${r.messages} message${r.messages === 1 ? '' : 's'}` : '', r.addresses ? `${r.addresses} saved address${r.addresses === 1 ? '' : 'es'}` : ''].filter(Boolean);
    const nodes = [...heading('Your wallets are on this device now.', lines.length ? `Added ${lines.join(', ')}.` : 'This device already had everything in that copy.')];
    for (const line of r.notes || []) nodes.push(note(line));
    if (r.key_passphrase) nodes.push(el('section', { class: 'wallet-reminder', id: 'move-passphrase-reminder' }, el('strong', { text: 'Set a key passphrase here' }),
      el('p', { text: 'Your old device used a key passphrase. You\'ll set it on this device too.' }),
      el('button', { class: 'outline-button', text: 'Set key passphrase', onclick: () => { close(); openSettingsPage('passphrase'); } })));
    nodes.push(twoDevices(), primary('Done', close, 'move-done'));
    return nodes;
  }
  function sent() {
    return [...heading('Your wallets are now on both devices.', 'This device keeps working as before.'), s.note ? note(s.note) : '', twoDevices(),
      primary('Keep them on this device', close, 'move-done'),
      // "Move" only where the person chooses to erase: the existing Delete everything, with its own confirmation.
      link('Erase this device', () => { close(); confirmEraseEverything(); }, 'move-erase')];
  }
  function frames() {
    const list = s.frames || [];
    return [...heading('Show these to your other device.', `First type the code below on your other device. Then it scans ${list.length} animated code${list.length === 1 ? '' : 's'}, in about ${Math.max(1, Math.ceil(list.length * 0.22 * 2))} seconds. Keep this screen steady.`),
      ...senderCode(), ...frameLoop(list), primary('The other device has everything', () => act('move_frames_shown'), 'move-frames-done'), cancel()];
  }
  function fileOpen() {
    return [...heading('Restore from a backup file.', 'Type the passphrase the file was saved with.'), passField('move-file-pass', 'Passphrase'),
      primary('Open', () => { const f = $('move-file-pass'); const pass = f.value; f.value = ''; act('move_file_unlock', { passphrase: pass }); }, 'move-file-open'), cancel()];
  }
  function waiting(title, lead) { return [...heading(title, lead), el('div', { class: 'move-wait busy', 'aria-hidden': 'true', text: '⋯' }), cancel()]; }
  function failed() { return [...heading('The copy stopped.', s.error || 'Nothing was imported.'), primary('Start again', () => act('move_cancel'), 'move-restart'), link('Close', close)]; }

  function draw() {
    const view = root(); if (!view || !open) return;
    // Keep typed passphrases and a running code loop: redraw only when the screen itself changes.
    const stage = saving && (!s || s.stage === 'idle') ? 'save' : (s?.stage || 'loading');
    const key = `${stage}|${s?.role}|${s?.transport}|${s?.code}|${s?.offer}|${s?.ready}|${s?.note}|${s?.tries_left}|${problem}|${busy}|${(s?.frames || []).length}|${JSON.stringify(s?.preview || s?.summary || '')}`;
    if (view.dataset.key === key) return;
    if (view.dataset.stage === stage && (stage === 'save' || stage === 'file' || (stage === 'code' && view.dataset.code === String(s?.code))) && !problem && view.dataset.problem === '' && view.dataset.tries === String(s?.tries_left)) { view.dataset.key = key; for (const b of view.querySelectorAll('button')) b.disabled = busy; return; }
    view.dataset.key = key; view.dataset.stage = stage; view.dataset.problem = problem; view.dataset.code = String(s?.code); view.dataset.tries = String(s?.tries_left);
    if (stage !== 'frames') stopLoop();
    if (!['offer', 'frames'].includes(stage) && !(stage === 'code' && s?.transport === 'qr' && s?.role === 'send')) setBright(false);
    const build = {
      loading: () => waiting('Move or sync devices.', ''), idle: menu, save: saveFile, offer, code,
      connecting: () => waiting('Connecting…', 'Reaching your other device on this Wi-Fi.'),
      receiving: () => waiting('Receiving…', 'Keep both devices open and nearby.'),
      sending: () => s.ready ? waiting('Copying…', 'Keep both devices open and nearby.') : [...heading('Now on your other device.', ''), ...senderCode(), note('It starts as soon as your other device has this code. Keep both devices open and nearby.'), cancel()],
      scan: () => [...heading('Scan the animated codes.', 'Your other device now shows animated codes. Hold this device’s camera over them until every part is in.'), primary('Scan the codes', () => scan('frames'), 'move-scan-frames'), cancel()],
      frames, preview, done, sent, file: fileOpen, error: failed,
    }[stage] || menu;
    // A problem shows right above the screen's main button, where the person is looking.
    const nodes = build().filter(Boolean);
    if (problem) {
      const at = nodes.findIndex(n => n.classList?.contains('primary-button'));
      nodes.splice(at < 0 ? nodes.length : at, 0, el('p', { class: 'move-problem danger', role: 'alert', text: problem }));
    }
    const inner = el('div', { class: 'onboarding-inner move-inner' },
      el('button', { class: 'text-button move-close', text: origin === 'welcome' ? 'Back to wallet choices' : 'Close', onclick: close }),
      el('div', { class: 'setup-view', 'aria-live': 'polite' }, ...nodes));
    view.replaceChildren(inner);
  }
  return { open: show, changed: refresh, isOpen: () => open };
})();
window.DeviceMoveUI = DeviceMoveUI;
