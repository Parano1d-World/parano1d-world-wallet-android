'use strict';
/**
 * iOS 61 Cold wallet (More → Cold wallet): air-gapped signing by QR code, compatible with the iPhone.
 * Cold signer: a spare phone that signs only while it has no network and Bluetooth is off.
 * Everyday phone ("watch"): holds only the cold wallet's address, prepares payments and sends what the cold phone signs.
 * The key never leaves the cold phone and never appears in a QR code.
 */
const ColdWalletUI = (() => {
  let lastKey = '', open = false, loop = null, scanId = null, scanPurpose = '', busy = false, note = '', problem = '';
  const qrCache = new Map();
  const cold = () => state?.cold || {};
  function qrSvg(text) {
    if (qrCache.has(text)) return qrCache.get(text);
    const code = qrcode(0, 'L'); code.addData(text); code.make();
    const svg = code.createSvgTag({ cellSize: 4, margin: 4, scalable: true });
    if (qrCache.size > 1000) qrCache.clear();
    qrCache.set(text, svg); return svg;
  }
  /** One QR code, or a loop at 0.18 s per frame when there are several (as on the iPhone). */
  function qrLoop(frames) {
    const box = element('div', { class: 'cold-qr', role: 'img', 'aria-label': 'QR code' });
    const parts = Array.isArray(frames) ? frames : [];
    if (!parts.length) { box.textContent = 'This is too large to show as a QR code.'; return box; }
    let index = 0; box.innerHTML = qrSvg(parts[0]);
    clearInterval(loop);
    if (parts.length > 1) loop = setInterval(() => { if (!box.isConnected) { clearInterval(loop); return; } index = (index + 1) % parts.length; box.innerHTML = qrSvg(parts[index]); }, 180);
    const wrap = element('div', { class: 'cold-qr-wrap' }, box);
    if (parts.length > 1) wrap.append(element('p', { class: 'card-note', text: `Moving code · ${parts.length} parts. Hold the other phone steady until it finishes.` }));
    return wrap;
  }
  // element() sets every attribute as given, so `disabled: false` would still disable: set the property instead.
  const coldButton = ({ disabled, ...attributes }) => { const b = element('button', attributes); b.disabled = !!disabled; return b; };
  const noid = raw => { try { return `${formatMicronoid(BigInt(raw))} NOID`; } catch { return '—'; } };
  const steps = (title, items) => settingsSection(title, element('ol', { class: 'cold-steps' }, ...items.map(t => element('li', { text: t }))));
  const message = () => [problem ? element('p', { class: 'cold-problem', text: problem }) : '', note ? element('p', { class: 'cold-note', text: note }) : ''];
  async function act(button, op, args = {}) {
    problem = ''; note = '';
    await run(button, async () => {
      try { const result = await native(op, args); if (result && result.profile) state = result; render(); }
      catch (error) { problem = explainError(String(error.message || error)); }
      draw();
    });
  }
  function scan(purpose, prompt) {
    if (scanId) return;
    scanId = String(Date.now() % 1e12); scanPurpose = purpose; problem = ''; note = '';
    native('cold_scan', { scan_id: scanId, prompt }).catch(error => { scanId = null; problem = explainError(String(error.message || error)); draw(); });
  }
  const original = window.paramo1dScanResult;
  window.paramo1dScanResult = result => {
    if (!scanId || result?.scan_id !== scanId) { if (original) original(result); return; }
    const purpose = scanPurpose; scanId = null; scanPurpose = '';
    if (result.cancelled) return;
    if (result.error || !result.cold_body) { problem = result.error || 'Scan again.'; draw(); return; }
    const op = purpose === 'address' ? 'cold_watch_add' : purpose === 'request' ? 'cold_review' : 'cold_send';
    act(null, op, { body: result.cold_body }).then(() => {
      if (purpose === 'address' && cold().watched) note = 'Cold wallet added. This phone only watches it.';
      if (purpose === 'signed' && !problem) note = 'Sent to the network. It confirms in a few minutes; check the balance here.';
      draw();
    });
  };

  function intro() {
    const canSign = !!cold().offline && !state?.watch_only && !!state?.profile;
    return [
      element('p', { text: 'Keep savings on a spare phone that never goes online. It signs payments by QR code; your everyday phone sends them.' }),
      element('p', { class: 'card-note', text: 'The key never leaves the cold phone and never appears in a QR code.' }),
      steps('On the spare phone', ['Reset the phone and install this app. Don’t create a wallet yet.', 'Turn on Airplane mode. Turn off Wi-Fi and Bluetooth. Keep it that way.', 'Create the wallet now, offline, and write down its master key on paper.', 'Open More, Cold wallet and choose “This is the cold signer”.']),
      steps('On your everyday phone', ['Open More, Cold wallet and choose “Watch a cold wallet”.', 'Scan the address code the cold phone shows.', 'To send: prepare the payment here, scan it with the cold phone, approve there, then scan its answer here.']),
      coldButton({ class: 'primary-button', id: 'cold-be-signer', text: 'This is the cold signer', disabled: !canSign, onclick: e => act(e.currentTarget, 'cold_role', { role: 'signer' }) }),
      canSign ? '' : element('p', { class: 'cold-problem', text: 'To choose this, the phone must be offline: Airplane mode on, Wi-Fi and Bluetooth off.' }),
      element('button', { class: 'outline-button', id: 'cold-be-watcher', text: 'Watch a cold wallet', onclick: e => act(e.currentTarget, 'cold_role', { role: 'watch' }) }),
      element('p', { class: 'card-note', text: 'A phone’s radios are switched off, not removed, so this is below a dedicated hardware wallet. It is the strongest option available for NOID.' })];
  }
  function signer() {
    const c = cold(), offline = !!c.offline;
    const nodes = [
      element('p', { class: offline ? 'cold-ready' : 'cold-problem', id: 'cold-status', text: offline ? 'Offline. Ready to sign.' : 'Not offline. Signing is off.' }),
      element('p', { class: 'card-note', text: `Internet: ${c.network ? 'On' : 'Off'} · Bluetooth: ${c.bluetooth === 'off' ? 'Off' : c.bluetooth === 'on' ? 'On' : 'Can’t tell'}` }),
      offline ? '' : element('p', { class: 'cold-problem', text: 'Turn on Airplane mode and turn off Wi-Fi and Bluetooth. This phone signs only while fully offline.' }),
      c.used_online ? element('p', { class: 'cold-problem', text: 'This phone has checked the chain online before. For a true cold wallet, reset the phone and create a new wallet while offline.' }) : ''];
    if (c.answer) {
      nodes.push(settingsSection('Signed. Show this to your everyday phone', qrLoop(c.answer), element('button', { class: 'primary-button', text: 'Done', onclick: e => act(e.currentTarget, 'cold_cancel') })));
    } else if (c.review) {
      const r = c.review;
      nodes.push(settingsSection('Check this payment',
        element('p', {}, element('small', { text: 'To' }), element('code', { class: 'cold-address', text: r.to })),
        element('p', { text: `Amount: ${noid(r.amount_micronoid)}` }), element('p', { text: `Network fee: ${noid(r.fee_micronoid)}` }),
        element('p', { class: 'card-note', text: 'Change returns to this wallet. Compare the address with your everyday phone before you approve.' }),
        coldButton({ class: 'primary-button', id: 'cold-approve', text: 'Approve and sign', disabled: !offline || busy, onclick: e => act(e.currentTarget, 'cold_sign') }),
        element('button', { class: 'outline-button', text: 'Cancel', onclick: e => act(e.currentTarget, 'cold_cancel') })));
    } else {
      nodes.push(coldButton({ class: 'primary-button', id: 'cold-scan-request', text: 'Sign a payment', disabled: !offline || !c.backed_up, onclick: () => scan('request', 'Point the camera at the code on your everyday phone.') }));
      if (!c.backed_up) nodes.push(element('p', { class: 'cold-problem', text: 'Confirm your paper backup first.' }));
      if (c.address_frames) nodes.push(settingsSection('This cold wallet’s address', qrLoop(c.address_frames), element('code', { class: 'cold-address', text: c.address || '' }),
        element('p', { class: 'card-note', text: 'Scan this once with your everyday phone (More, Cold wallet, Watch a cold wallet).' })));
    }
    nodes.push(...message());
    if ((c.signed || []).length) nodes.push(settingsSection('Signed on this phone', ...c.signed.map(s => element('p', {}, element('strong', { text: noid(s.amount) }), element('small', { text: ` ${short(s.to)} · ${new Date(s.date_ms).toLocaleString('en')}` }))),
      element('p', { class: 'card-note', text: 'Signing isn’t sending. Your everyday phone shows whether a payment confirmed.' })));
    nodes.push(element('button', { class: 'text-button', text: 'Stop using this phone as a cold signer', onclick: e => act(e.currentTarget, 'cold_role', { role: '' }) }),
      element('p', { class: 'card-note', text: 'Before any app or Android update: check your paper backup, remove the wallet from this phone, update, go offline again, then restore from paper.' }));
    return nodes;
  }
  function watcher() {
    const c = cold();
    if (!c.watched) return [element('p', { text: 'Scan the address code shown on the cold phone (More, Cold wallet).' }),
      element('button', { class: 'primary-button', id: 'cold-scan-address', text: 'Scan cold wallet address', onclick: () => scan('address', 'Point the camera at the code on the cold phone.') }),
      ...message(), element('button', { class: 'outline-button', text: 'Back', onclick: e => act(e.currentTarget, 'cold_role', { role: '' }) })];
    const nodes = [settingsSection('Cold wallet',
      c.balance ? element('p', { class: 'cold-balance' }, element('strong', { text: hideBalances ? '••••••' : `${c.balance.amount} NOID` }), element('small', { text: ` Verified · block ${Number(c.balance.height || 0).toLocaleString('en')}` })) : '',
      element('code', { class: 'cold-address', text: c.watched }),
      coldButton({ class: 'outline-button', id: 'cold-balance', text: 'Check balance', disabled: busy, onclick: e => act(e.currentTarget, 'cold_balance') }),
      element('details', {}, element('summary', { text: 'Receive to the cold wallet' }), qrLoop([c.watched])))];
    const p = c.pending;
    if (!p) {
      const to = field('Recipient address', { placeholder: 'o1…' }), amount = field('Amount in NOID', { placeholder: '0.00' }); amount.input.inputMode = 'decimal';
      nodes.push(settingsSection('Send from the cold wallet', to.label, amount.label,
        coldButton({ class: 'primary-button', id: 'cold-prepare', text: 'Prepare payment', disabled: !!state?.offline, onclick: e => act(e.currentTarget, 'cold_prepare', { to: to.input.value.trim(), amount: amount.input.value.trim() }) }),
        state?.offline ? element('p', { class: 'cold-problem', text: 'This phone is in Offline mode. Go online to prepare and send.' }) : ''));
    } else {
      const tip = Number(state?.chain?.height || 0), left = p.through && tip ? Math.max(0, Math.floor((Number(p.through) - tip) * 30 / 60)) : null;
      nodes.push(settingsSection('1. Scan this with the cold phone', qrLoop(p.frames),
        element('p', {}, element('small', { text: 'To ' }), element('code', { class: 'cold-address', text: p.to })),
        element('p', { text: `Amount: ${noid(p.amount)} · Network fee: ${noid(p.fee)}` }),
        left == null ? '' : element('p', { class: left < 10 ? 'cold-problem' : 'card-note', text: `Finish within about ${left} minutes, or prepare it again.` })),
        settingsSection('2. Then scan the cold phone’s answer',
          coldButton({ class: 'primary-button', id: 'cold-scan-signed', text: 'Scan signed payment', disabled: busy, onclick: () => scan('signed', 'Point the camera at the code on the cold phone.') }),
          element('button', { class: 'outline-button', text: 'Cancel this payment', onclick: e => act(e.currentTarget, 'cold_cancel') })));
    }
    nodes.push(...message(), element('button', { class: 'text-button', text: 'Stop watching this cold wallet', onclick: e => act(e.currentTarget, 'cold_forget') }),
      element('p', { class: 'card-note', text: 'This phone holds no key for the cold wallet. It can’t spend from it; it prepares payments and sends what the cold phone signs.' }));
    return nodes;
  }
  function draw() {
    if (!open) return;
    const role = cold().role;
    const nodes = role === 'signer' ? signer() : role === 'watch' ? watcher() : intro();
    // Keep what someone is typing when the state refreshes.
    const typing = document.activeElement && $('modal').contains(document.activeElement) && document.activeElement.tagName === 'INPUT';
    if (typing) return;
    const key = JSON.stringify([cold(), problem, note, !!state?.offline, state?.chain?.height || 0]);
    if (key === lastKey && $('modal').open && $('modal').dataset.kind === 'COLD WALLET') return; // nothing changed: keep the moving code running
    lastKey = key;
    modal('Cold wallet', nodes, 'WALLET'); $('modal').dataset.kind = 'COLD WALLET';
    $('modal').addEventListener('close', () => { open = false; clearInterval(loop); }, { once: true });
  }
  async function show() {
    open = true; lastKey = ''; problem = ''; note = '';
    try { state = await native('cold_state'); render(); } catch (error) { problem = explainError(String(error.message || error)); }
    draw();
  }
  return Object.freeze({ show, draw, qrLoop });
})();
