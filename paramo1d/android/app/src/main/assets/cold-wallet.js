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
  /** iOS 66: full brightness and no screen timeout while a code shows; restored when none is on screen. */
  let bright = false, brightWatch = null;
  function setBright(on) {
    if (on === bright) return; bright = on; native('screen_bright', { on }).catch(() => { });
    clearInterval(brightWatch);
    if (on) brightWatch = setInterval(() => { if (!document.querySelector('.cold-qr') || document.hidden) setBright(false); }, 1000);
  }
  let slow = false;
  /** One QR code, or a loop at 0.18 s per frame when there are several (as on the iPhone); "Slower" uses 0.36 s.
   *  Frames are drawn at error-correction level L; a thin bar under the code shows the position in the loop. */
  function qrLoop(frames) {
    const box = element('div', { class: 'cold-qr', role: 'img', 'aria-label': 'QR code' });
    const parts = Array.isArray(frames) ? frames : [];
    if (!parts.length) { box.textContent = 'This is too large to show as a QR code.'; return box; }
    let index = 0; box.innerHTML = qrSvg(parts[0]);
    clearInterval(loop); setBright(true);
    const fill = element('span', { class: 'cold-qr-position-fill' }), bar = element('div', { class: 'cold-qr-position', 'aria-hidden': 'true' }, fill);
    const paint = () => { fill.style.width = `${((index + 1) / parts.length) * 100}%`; };
    const start = () => { clearInterval(loop); loop = setInterval(() => { if (!box.isConnected) { clearInterval(loop); return; } index = (index + 1) % parts.length; box.innerHTML = qrSvg(parts[index]); paint(); }, slow ? 360 : 180); };
    const wrap = element('div', { class: 'cold-qr-wrap' }, box);
    if (parts.length > 1) {
      paint(); start();
      const speed = element('button', { class: 'text-button', id: 'cold-qr-slower', text: slow ? 'Faster' : 'Slower', onclick: () => { slow = !slow; speed.textContent = slow ? 'Faster' : 'Slower'; start(); } });
      wrap.append(bar, element('p', { class: 'card-note', text: `Moving code · ${parts.length} parts. Hold the other phone steady until it finishes.` }), speed);
    }
    return wrap;
  }
  /** First 7 and last 5 characters highlighted, so a swapped address is easy to spot (signer and watcher). */
  function highlighted(address) {
    const a = String(address || '');
    if (a.length <= 12) return element('code', { class: 'cold-address', text: a });
    return element('code', { class: 'cold-address' }, element('mark', { class: 'addr-mark', text: a.slice(0, 7) }), a.slice(7, -5), element('mark', { class: 'addr-mark', text: a.slice(-5) }));
  }
  // element() sets every attribute as given, so `disabled: false` would still disable: set the property instead.
  const coldButton = ({ disabled, ...attributes }) => { const b = element('button', attributes); b.disabled = !!disabled; return b; };
  const noid = raw => { try { return `${formatMicronoid(BigInt(raw))} NOID`; } catch { return '—'; } };
  const steps = (title, items) => settingsSection(title, element('ol', { class: 'cold-steps' }, ...items.map(t => element('li', { text: t }))));
  const message = () => [problem ? element('p', { class: 'cold-problem', text: problem }) : '', note ? element('p', { class: 'cold-note', text: note }) : ''];
  /** iOS 68 key passphrase: required on a cold phone. Typed into a password field, sent once, then cleared. */
  const passphraseField = (id, placeholder = 'Key passphrase') => element('input', { type: 'password', id, class: 'cold-passphrase', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', placeholder, 'aria-label': placeholder });
  const takePassphrase = id => { const f = document.getElementById(id); const v = f ? f.value : ''; if (f) f.value = ''; return v; };
  function sealSetup() {
    const first = passphraseField('cold-seal-first', 'New key passphrase'), second = passphraseField('cold-seal-second', 'Type it again');
    const set = coldButton({ class: 'primary-button', id: 'cold-seal-set', text: 'Set key passphrase', disabled: busy, onclick: e => {
      if ([...first.value].length < 8) { problem = 'At least 8 characters. A few random words is strongest.'; draw(); return; }
      if (first.value !== second.value) { problem = 'The two passphrases don’t match.'; draw(); return; }
      second.value = ''; act(e.currentTarget, 'cold_passphrase_set', { passphrase: takePassphrase('cold-seal-first') });
    } });
    return settingsSection('Key passphrase (required to sign)',
      element('p', { class: 'card-note', text: 'It seals this phone’s key a second time. You type it when the app opens and before every signature. Keep it apart from the paper backup: it can’t be recovered, only replaced by restoring from paper.' }),
      first, second, set);
  }
  function sealRemove() {
    return element('details', { id: 'cold-seal-remove' }, element('summary', { text: 'Remove key passphrase' }),
      element('p', { class: 'card-note', text: 'This phone is no longer a cold phone. Removing the passphrase leaves only the phone’s own encryption.' }),
      passphraseField('cold-seal-current', 'Current key passphrase'),
      element('button', { class: 'outline-button', text: 'Remove key passphrase', onclick: e => act(e.currentTarget, 'cold_passphrase_remove', { passphrase: takePassphrase('cold-seal-current') }) }));
  }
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

  // ---- iOS 68 ColdSetup: the cold phone's setup steps, each with live checks; the next step opens once this one is ready ----
  let setupStep = -1, understood = false;
  const check = (ok, title, detail, warn = false) => element('li', { class: `cold-check${ok ? ' ok' : warn ? ' warn' : ''}` },
    element('span', { class: 'cold-check-mark', 'aria-hidden': 'true', text: ok ? '✓' : warn ? '!' : '○' }),
    element('span', { class: 'row-text' }, element('strong', { text: title }), detail ? element('small', { text: detail }) : ''));
  function setupSteps() {
    const c = cold();
    const bt = c.bluetooth === 'off' ? 'Off' : c.bluetooth === 'off_app' ? 'Off for this app: Bluetooth access isn’t allowed, so it can’t use Bluetooth.' : c.bluetooth === 'on' ? 'On. Turn it off in Quick Settings.' : 'Can’t tell. Turn it off in Quick Settings.';
    return [
      { title: 'Recommended setup', lead: 'On Android, use a spare phone kept only for this. It needs the internet once, to install this app; the key is made later, after the phone is offline.',
        checks: [check(true, 'Reset the phone and update Android', 'Settings, System, Reset options. Install the latest update while still online.'),
          check(true, 'Install only this app', 'From Google Play, or the signed APK checked against SHA256SUMS. Add nothing else.'),
          check(true, 'Go offline before opening it', 'Turn on Airplane mode and turn off Wi-Fi and Bluetooth, then open the app and create the wallet.'),
          check(!c.used_online, c.used_online ? 'This phone has checked the chain online with this app' : 'No online use of the wallet found', c.used_online ? 'If its wallet was made while online, reset the phone and start again for a true cold wallet.' : '', !!c.used_online)],
        ready: understood,
        action: element('label', { class: 'check-option', id: 'cold-understood-row' }, (() => { const box = element('input', { type: 'checkbox', id: 'cold-understood' }); box.checked = understood; box.addEventListener('change', () => { understood = box.checked; box.blur(); draw(); }); return box; })(),
          element('span', { text: c.used_online ? 'I understand, and I accept the risk of using a phone that has been online.' : 'I understand. A phone’s radios are switched off, not removed: below a dedicated hardware wallet, but the strongest option for NOID.' })) },
      { title: 'Go fully offline', lead: 'Turn on Airplane mode, then turn off Wi-Fi and Bluetooth in Quick Settings.',
        checks: [check(!c.network, 'Internet', c.network ? 'On. Turn on Airplane mode and turn off Wi-Fi.' : 'Off'), check(c.bluetooth === 'off' || c.bluetooth === 'off_app', 'Bluetooth', bt)],
        ready: !!c.offline },
      { title: 'Screen lock', lead: 'The key is kept behind this phone’s screen lock.',
        checks: [check(!!c.device_secure, 'Screen lock', c.device_secure ? 'Set' : 'Not set. Add a PIN, pattern or password in Android Settings, Security.')],
        ready: !!c.device_secure },
      { title: 'Wallet and paper backup', lead: 'Create a new wallet here while offline, or restore one from its master key, from any Parano1d World wallet. Then confirm the paper backup.',
        checks: [check(!!c.has_wallet, 'Wallet on this phone', c.has_wallet ? 'On this phone' : 'Create or restore it from the start screen while offline.'),
          check(!!c.backed_up, 'Paper backup confirmed', c.backed_up ? 'Confirmed' : 'Open the backup and confirm the key.')],
        ready: !!c.has_wallet && !!c.backed_up,
        action: c.has_wallet && !c.backed_up ? element('button', { class: 'outline-button', id: 'cold-open-backup', text: 'Open backup', onclick: () => { $('modal').close(); WalletSetup.open('backup'); } }) : '' },
      { title: 'Key passphrase', lead: 'Required on a cold phone. It seals the key a second time; you type it to unlock and before every signature.',
        checks: [check(!!c.sealed, 'Key passphrase', c.sealed ? 'On' : 'Not set yet')],
        ready: !!c.sealed, action: c.sealed ? '' : sealSetup() },
      { title: 'Ready to go cold', lead: 'This phone will show only cold signing and stay in Offline mode. You can leave cold mode later while offline.',
        checks: [check(!!c.offline, 'Offline', ''), check(!!c.device_secure, 'Screen lock', ''), check(!!c.backed_up, 'Paper backup', ''), check(!!c.sealed, 'Key passphrase', '')],
        ready: !!c.offline && !!c.device_secure && !!c.backed_up && !!c.sealed,
        action: coldButton({ class: 'primary-button', id: 'cold-be-signer', text: 'Make this the cold phone', disabled: !(c.offline && c.device_secure && c.backed_up && c.sealed) || busy, onclick: e => act(e.currentTarget, 'cold_role', { role: 'signer' }) }) },
    ];
  }
  function setup() {
    const all = setupSteps(), i = Math.max(0, Math.min(setupStep, all.length - 1)), s = all[i];
    const back = element('button', { class: 'outline-button', id: 'cold-setup-back', text: i === 0 ? 'Cancel' : 'Back', onclick: () => { setupStep = i === 0 ? -1 : i - 1; problem = ''; draw(); } });
    const next = i < all.length - 1 ? coldButton({ class: 'primary-button', id: 'cold-setup-next', text: 'Next', disabled: !s.ready, onclick: () => { setupStep = i + 1; problem = ''; draw(); } }) : '';
    return [
      element('div', { class: 'cold-setup-progress', 'aria-label': `Step ${i + 1} of ${all.length}` }, ...all.map((_, k) => element('span', { class: k < i ? 'done' : k === i ? 'current' : '' }))),
      element('p', { class: 'eyebrow', id: 'cold-setup-step', text: `STEP ${i + 1} OF ${all.length}` }),
      element('h3', { class: 'cold-setup-title', text: s.title }),
      element('p', { class: 'card-note', text: s.lead }),
      element('ul', { class: 'cold-checks', id: 'cold-setup-checks' }, ...s.checks),
      s.action || '',
      ...message(),
      element('div', { class: 'cold-setup-nav' }, back, next)];
  }

  function intro() {
    if (setupStep >= 0) return setup();
    const canSign = !!cold().offline && !state?.watch_only && !!state?.profile;
    return [
      element('p', { text: 'Keep savings on a spare phone that never goes online. It signs payments by QR code; your everyday phone sends them.' }),
      element('p', { class: 'card-note', text: 'The key never leaves the cold phone and never appears in a QR code.' }),
      steps('On the spare phone', ['Reset the phone and install this app. Don’t create a wallet yet.', 'Turn on Airplane mode. Turn off Wi-Fi and Bluetooth. Keep it that way.', 'Create the wallet now, offline, and write down its master key on paper.', 'Open More, Cold wallet and choose “This is the cold phone”, then set its key passphrase.']),
      steps('On your everyday phone', ['Open More, Cold wallet and choose “Watch a cold wallet”.', 'Scan the address code the cold phone shows.', 'To send: prepare the payment here, scan it with the cold phone, approve there, then scan its answer here.']),
      coldButton({ class: 'primary-button', id: 'cold-setup-start', text: 'This is the cold phone', disabled: !!state?.watch_only, onclick: () => { setupStep = 0; understood = false; problem = ''; draw(); } }),
      element('p', { class: 'card-note', text: canSign ? 'Next: the setup steps, each checked on this phone.' : 'Next: the setup steps. This phone must be offline before it can sign: Airplane mode on, Wi-Fi and Bluetooth off.' }),
      element('button', { class: 'outline-button', id: 'cold-be-watcher', text: 'Watch a cold wallet', onclick: e => act(e.currentTarget, 'cold_role', { role: 'watch' }) }),
      element('p', { class: 'card-note', text: 'A phone’s radios are switched off, not removed, so this is below a dedicated hardware wallet. It is the strongest option available for NOID.' }),
      cold().sealed ? sealRemove() : '', ...message()];
  }
  function signer() {
    const c = cold(), offline = !!c.offline;
    const nodes = [
      element('p', { class: offline ? 'cold-ready' : 'cold-problem', id: 'cold-status', text: offline ? 'Offline. Ready to sign.' : 'Not offline. Signing is off.' }),
      element('p', { class: 'card-note', text: `Internet: ${c.network ? 'On' : 'Off'} · Bluetooth: ${c.bluetooth === 'off' ? 'Off' : c.bluetooth === 'off_app' ? 'Off for this app' : c.bluetooth === 'on' ? 'On' : 'Can’t tell'}` }),
      offline ? '' : element('p', { class: 'cold-problem', text: 'Turn on Airplane mode and turn off Wi-Fi and Bluetooth. This phone signs only while fully offline.' }),
      c.used_online ? element('p', { class: 'cold-problem', text: 'This phone has checked the chain online before. For a true cold wallet, reset the phone and create a new wallet while offline.' }) : ''];
    if (c.answer) {
      nodes.push(settingsSection('Signed. Show this to your everyday phone', qrLoop(c.answer), element('button', { class: 'primary-button', text: 'Done', onclick: e => act(e.currentTarget, 'cold_cancel') })));
    } else if (c.review) {
      const r = c.review;
      nodes.push(settingsSection('Check this payment',
        element('p', { class: 'cold-amount', id: 'cold-review-amount', text: noid(r.amount_micronoid) }),
        element('p', {}, element('small', { text: 'To ' }), highlighted(r.to)),
        element('p', { text: `Network fee: ${noid(r.fee_micronoid)}` }),
        element('p', { id: 'cold-review-total' }, element('strong', { text: `Total leaving this wallet: ${(() => { try { return noid(String(BigInt(r.amount_micronoid) + BigInt(r.fee_micronoid))); } catch { return '—'; } })()}` })),
        element('p', { class: 'card-note', text: 'Change returns to this wallet. Compare the address with your everyday phone before you approve.' }),
        c.already_signed_ms ? element('p', { class: 'cold-problem', id: 'cold-already-signed', text: `You already signed this exact payment on ${new Date(c.already_signed_ms).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' })}. Signing it again can’t pay twice, but check your everyday phone before you do.` }) : '',
        c.sealed ? passphraseField('cold-sign-passphrase', 'Key passphrase') : element('p', { class: 'cold-problem', text: 'Set a key passphrase first. A cold phone needs one to sign.' }),
        coldButton({ class: 'primary-button', id: 'cold-approve', text: 'Approve and sign', disabled: !offline || busy || !c.sealed, onclick: e => act(e.currentTarget, 'cold_sign', { passphrase: takePassphrase('cold-sign-passphrase') }) }),
        element('button', { class: 'outline-button', text: 'Cancel', onclick: e => act(e.currentTarget, 'cold_cancel') })));
    } else {
      nodes.push(coldButton({ class: 'primary-button', id: 'cold-scan-request', text: 'Sign a payment', disabled: !offline || !c.backed_up || !c.sealed, onclick: () => scan('request', 'Point the camera at the code on your everyday phone.') }));
      if (!c.backed_up) nodes.push(element('p', { class: 'cold-problem', text: 'Confirm your paper backup first.' }));
      if (!c.sealed) nodes.push(sealSetup());
      if (c.address_frames) nodes.push(settingsSection('This cold wallet’s address', qrLoop(c.address_frames), element('code', { class: 'cold-address', text: c.address || '' }),
        element('p', { class: 'card-note', text: 'Scan this once with your everyday phone (More, Cold wallet, Watch a cold wallet).' })));
    }
    nodes.push(...message());
    if ((c.signed || []).length) nodes.push(settingsSection('Signed on this phone', ...c.signed.map(s => element('p', {}, element('strong', { text: noid(s.amount) }), element('small', { text: ` ${short(s.to)} · ${new Date(s.date_ms).toLocaleString((window.P1WI18N?.lang || 'en'))}` }))),
      element('p', { class: 'card-note', text: 'Signing isn’t sending. Your everyday phone shows whether a payment confirmed.' })));
    nodes.push(element('button', { class: 'text-button', id: 'cold-stop', text: 'Stop cold mode', onclick: e => act(e.currentTarget, 'cold_role', { role: '' }) }),
      element('p', { class: 'card-note', text: 'Stopping returns the full app; Offline mode stays on until you turn it off in Settings. Go offline first.' }),
      element('p', { class: 'card-note', text: 'Update only for a security fix. Before any app or Android update: check your paper backup, tap Stop above, remove the wallet from this phone, update, go offline again, then restore from paper.' }));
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
      const to = field('Recipient address', { placeholder: 'o1…' });
      // iOS 75: the Send-style amount; "available" is the cold wallet's checked balance, never this phone's wallet's.
      let coldMicro = null; try { if (c.balance?.amount != null) coldMicro = microNoid(String(c.balance.amount).replace(/,/g, '')).toString(); } catch { }
      const entry = AmountEntry.create({ mode: 'pay', label: 'Amount to send from the cold wallet', id: 'cold-amount', otherWallet: true, balanceMicro: coldMicro });
      const amount = { label: entry.node, input: entry.input };
      // iOS 65: Send everything moves the whole balance minus the fee (to move savings to a new cold wallet).
      const all = element('input', { type: 'checkbox', id: 'cold-send-all' });
      const allNote = element('p', { class: 'card-note', hidden: true, text: 'Moves the whole balance, minus the network fee. Use this to move savings to a new cold wallet.' });
      all.addEventListener('change', () => { amount.label.hidden = all.checked; allNote.hidden = !all.checked; });
      nodes.push(settingsSection('Send from the cold wallet', to.label, element('label', { class: 'cold-check' }, all, ' Send everything'), allNote, amount.label,
        coldButton({ class: 'primary-button', id: 'cold-prepare', text: 'Prepare payment', disabled: !!state?.offline, onclick: e => act(e.currentTarget, 'cold_prepare', all.checked ? { to: to.input.value.trim(), all: true } : { to: to.input.value.trim(), amount: amount.input.value.trim() }) }),
        state?.offline ? element('p', { class: 'cold-problem', text: 'This phone is in Offline mode. Go online to prepare and send.' }) : ''));
    } else {
      const tip = Number(state?.chain?.height || 0), left = p.through && tip ? Math.max(0, Math.floor((Number(p.through) - tip) * 30 / 60)) : null;
      nodes.push(settingsSection('1. Scan this with the cold phone', qrLoop(p.frames),
        element('p', {}, element('small', { text: 'To ' }), highlighted(p.to)),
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
  /** Cold mode (iOS 65, design §7): on the cold signer the whole app is the signer screen, under a constant
   *  "COLD · offline" banner, and a full-screen warning covers everything while any network or Bluetooth is on. */
  let homePoll = null, homeKey = '';
  function home() {
    const c = cold(), signerMode = c.role === 'signer' && !!state?.profile;
    let root = document.getElementById('cold-home');
    if (!signerMode) { if (root) { root.remove(); clearInterval(homePoll); homePoll = null; homeKey = ''; document.body.classList.remove('cold-mode'); } return; }
    if (!root) {
      root = element('div', { id: 'cold-home', class: 'cold-home', role: 'main' }); document.body.append(root); document.body.classList.add('cold-mode');
      if ($('modal').open) $('modal').close();
      homePoll = setInterval(() => { if (document.hidden) return; native('cold_state').then(v => { state = v; home(); }).catch(() => { }); }, 2000);
    }
    const typing = document.activeElement && root.contains(document.activeElement) && document.activeElement.tagName === 'INPUT';
    const key = JSON.stringify([c, problem, note]);
    if (typing || key === homeKey) return; homeKey = key;
    const exposed = !!c.network || c.bluetooth === 'on';
    const banner = element('div', { class: `cold-banner ${exposed ? 'exposed' : ''}`, id: 'cold-banner', role: 'status' }, exposed ? 'COLD · NOT OFFLINE' : 'COLD · offline');
    const body = element('div', { class: 'cold-home-body' }, element('h2', { text: 'Cold signer' }), ...signer());
    root.replaceChildren(banner, body);
    if (exposed) root.append(element('div', { class: 'cold-exposed', id: 'cold-exposed', role: 'alertdialog', 'aria-modal': 'true' },
      element('strong', { text: 'This cold phone is not offline' }),
      element('p', { text: 'Signing is off. Turn on Airplane mode and turn off Wi-Fi and Bluetooth now. Signing works again as soon as this phone is offline.' }),
      element('p', { class: 'card-note', text: 'If this phone was online with the key on it, move your funds: make a new cold wallet on another phone while it is offline, then go offline here and, on your everyday phone, use Send everything to the new cold wallet.' }),
      element('p', { class: 'card-note', text: 'To leave cold mode, go offline first, then tap Stop at the bottom of the screen.' }),
      element('p', { text: `Internet: ${c.network ? 'On' : 'Off'} · Bluetooth: ${c.bluetooth === 'off' ? 'Off' : c.bluetooth === 'off_app' ? 'Off for this app' : c.bluetooth === 'on' ? 'On' : 'Can’t tell'}` })));
  }
  function draw() {
    home();
    if (cold().role === 'signer' && state?.profile) return; // the cold home is the whole app
    if (!open) return;
    const role = cold().role;
    const nodes = role === 'signer' ? signer() : role === 'watch' ? watcher() : intro();
    // Keep what someone is typing when the state refreshes.
    const typing = document.activeElement && $('modal').contains(document.activeElement) && document.activeElement.tagName === 'INPUT';
    if (typing) return;
    const key = JSON.stringify([cold(), problem, note, !!state?.offline, state?.chain?.height || 0, setupStep, understood]);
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
  return Object.freeze({ show, draw, qrLoop, home });
})();
