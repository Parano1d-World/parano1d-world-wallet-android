'use strict';
// Wallet Link (both editions since 9 Dec; the Play edition checks only Parano1d World and never accepts swaps). A website's "Connect wallet" shows a QR code or an "Open the app" link; this wallet shows the site
// and the 6-digit code, and nothing is sent until the person taps Link. Same rules as iOS: the site sees only the
// address the person approves and the verified balance; the key never leaves the phone. The native side
// (WalletLink / WalletLinkHub) does the sealing, the relay and the checks; this file only draws the screens.
(() => {
  let scanId = null, hooked = false, shownOffer = '', shownAsk = '', shownBack = '', shownRequest = '';
  const wl = () => state?.wallet_link || {};
  // 11 Dec: the site's name comes from the link and can't be proven, so no site is ever shown as checked (rule 1).
  const CLAIMED = 'Only link if you pressed Connect on this site yourself, just now. A link someone sent you can show any site’s name.';
  // A prompt can appear while the person is tapping something else. Its approving button stays off for a moment
  // after it appears, so a tap already on its way can never link a site or show it the address (11 Dec review).
  const GUARD_MS = 900;
  const guard = button => { button.disabled = true; button.dataset.guarded = '1'; setTimeout(() => { if (button.dataset.guarded) { delete button.dataset.guarded; button.disabled = false; } }, GUARD_MS); return button; };

  function hookScan() {
    if (hooked) return; hooked = true;
    const original = window.paramo1dScanResult;
    window.paramo1dScanResult = result => {
      if (!scanId || result?.scan_id !== scanId) return original?.(result);
      scanId = null;
      if (result.cancelled) return;
      if (result.error) { toast(explainError(result.error)); return; }
      if (result.kind === 'walletlink' && typeof result.text === 'string') open(result.text);
    };
  }
  function scan() {
    if (scanId) return; hookScan(); scanId = String(Date.now() % 1e12);
    native('scan_qr', { kind: 'walletlink', scan_id: scanId }).catch(error => { scanId = null; toast(explainError(error.message)); });
  }
  /** Returns '' when the link opened, otherwise the reason (13 Dec, iOS A2: a pasted link is kept until it opens). */
  async function open(text, quiet) {
    try {
      const v = await native('wallet_link_open', { text });
      if (state) state.wallet_link = v;
      if (v.reopened) { if (!v.ask && !v.request) toast(`Already linked with ${v.reopened}. Nothing is waiting from it.`); draw(); return ''; } // a waiting ask or request is already on screen, or draw() shows it now; never a second copy
      shownOffer = ''; draw(); return '';
    }
    catch (error) { const why = explainError(error.message); if (!quiet) toast(why); return why; }
  }

  /** Screen 1: who is asking, the code to match, what linking allows. Nothing is sent until Link. */
  function showOffer(o) {
    shownOffer = o.sid;
    const trades = element('input', { type: 'checkbox', id: 'wl-allow-transfers' });
    const payments = element('input', { type: 'checkbox', id: 'wl-allow-payments' });
    const link = element('button', { class: 'primary-button', id: 'wl-link', text: 'Link', onclick: () => run(link, async () => {
      const v = await native('wallet_link_accept', { sid: o.sid, allow_trades: trades.checked, allow_payments: payments.checked }); if (state) state.wallet_link = v; shownOffer = '';
      $('modal').close(); toast(`Linked with ${o.host}. Check the site shows ${o.code}.`); draw();
    }) });
    const cancel = element('button', { class: 'text-button', id: 'wl-cancel', text: 'Cancel', onclick: () => run(null, async () => { await native('wallet_link_cancel'); if (state?.wallet_link) delete state.wallet_link.offer; $('modal').close(); }) });
    const isApp = /^app:/.test(o.origin || '');
    modal(isApp ? 'Link this desktop app?' : 'Link this website?', [
      element('section', { class: 'quick-panel wl-site' },
        isApp ? element('span', { class: 'wl-app-icon', 'aria-hidden': 'true' }, icon('computer')) : '',
        element('strong', { class: 'wl-host', id: 'wl-host', text: o.host }),
        element('p', { class: 'card-note danger', id: 'wl-claimed', text: CLAIMED }),
        ...(o.warnings || []).map(w => element('p', { class: 'card-note danger wl-warning', text: w }))),
      element('section', { class: 'quick-panel' },
        element('span', { class: 'eyebrow', text: 'CHECK THE CODE' }),
        element('div', { class: 'wl-code', id: 'wl-code', text: o.code }),
        element('p', { class: 'card-note', text: 'After you tap Link, the site shows this same code. If it ever shows a different one, disconnect.' })),
      element('section', { class: 'quick-panel' },
        element('span', { class: 'eyebrow', text: 'LINKING LETS THIS SITE' }),
        element('p', { text: '✓ Ask to see the address you approve' }),
        element('p', { text: '✓ See this wallet’s verified balance after you approve' }),
        element('p', { text: '✕ Never gets your key, PIN or anything you don’t approve' }),
        (o.warnings || []).length ? '' : element('label', { class: 'confirm-row', for: 'wl-allow-transfers' }, trades, element('span', { text: 'Allow token and NFT transfer requests from this site. Each one opens this wallet’s own review and needs your fingerprint, screen lock or app code.' })),
        // 17 Dec (§2): plain NOID payment requests, off unless ticked; each opens the wallet's own Send review.
        element('label', { class: 'confirm-row', for: 'wl-allow-payments' }, payments, element('span', { text: 'Allow payment requests from this site. Each one opens this wallet’s Send review with the recipient and amount locked, and needs your fingerprint, screen lock or app code.' })),
        element('p', { class: 'card-note', text: 'Swaps from websites aren’t in the Android wallet yet. Locking the wallet pauses the link; it resumes after you unlock.' })),
      link, cancel], 'WALLET LINK');
    guard(link);
    $('modal').addEventListener('close', () => { if (shownOffer === o.sid && wl().offer?.sid === o.sid) native('wallet_link_cancel').catch(() => { }); shownOffer = ''; }, { once: true });
  }

  /** A linked site asks to see the address (p1w_requestAccounts). */
  function showAsk(a) {
    shownAsk = a.id;
    const answer = (approve, button) => run(button, async () => { state = await native('wallet_link_answer', { id: a.id, approve }); shownAsk = ''; $('modal').close(); render(); });
    const yes = element('button', { class: 'primary-button', id: 'wl-ask-yes', text: 'Connect', onclick: () => answer(true, yes) });
    const no = element('button', { class: 'text-button', id: 'wl-ask-no', text: 'Don’t connect', onclick: () => answer(false, no) });
    const address = state?.profile?.address || '';
    modal(`Connect ${a.host}?`, [
      element('p', { class: 'card-note danger', id: 'wl-ask-claimed', text: CLAIMED }),
      element('p', { text: 'The site will see this wallet’s address:' }),
      element('p', { class: 'mono card-note', id: 'wl-ask-address', text: address ? `${address.slice(0, 10)}…${address.slice(-6)}` : '' }),
      element('p', { class: 'card-note', text: 'It never gets your key. Connecting approves nothing else.' }), yes, no], 'WALLET LINK');
    guard(yes);
  }

  function showBack(b) {
    shownBack = b.sid;
    const back = element('button', { class: 'primary-button', id: 'wl-back', text: `Back to ${b.host}`, onclick: () => run(back, async () => { state = await native('wallet_link_back', { sid: b.sid }); $('modal').close(); render(); }) });
    const done = element('button', { class: 'text-button', text: 'Done', onclick: () => run(null, async () => { state = await native('wallet_link_notice_clear'); $('modal').close(); render(); }) });
    modal(`Linked with ${b.host}`, [element('p', { text: 'Go back to the site to carry on. It shows the same code you checked.' }), back, done], 'WALLET LINK');
  }

  /** A linked site asked for a token or NFT transfer: the wallet's own review, then the site gets the txid (or a no). */
  const requestKey = r => `${r.id}${r.ask_payments ? ':ask' : ''}`;
  /** 19 Dec (owner: "Ask in the moment", as iOS 119): with payment requests off for this site, ask before the review.
   *  Allow and review turns the switch on (the review follows on the next update); Not now, or closing, answers no. */
  function showPaymentsAsk(r) {
    const amount = /^[0-9]{1,20}$/.test(String(r.request?.amount_micronoid || '')) ? formatMicronoid(BigInt(r.request.amount_micronoid)) : '';
    let answered = false;
    const answer = (allow, button) => run(button, async () => {
      answered = true;
      $('modal').close(); // first, so the Send review that follows an Allow isn't closed by this sheet
      state = await native('wallet_link_payments_ask', { id: r.id, allow });
      render(); draw(); // after Allow, the same request comes back without the question: the Send review opens
    });
    const allow = element('button', { class: 'primary-button', id: 'wl-pay-allow', text: 'Allow and review', onclick: () => answer(true, allow) });
    const no = element('button', { class: 'outline-button', id: 'wl-pay-not-now', text: 'Not now', onclick: () => answer(false, no) });
    modal(`Allow payment requests from ${r.host}?`, [
      element('p', { id: 'wl-pay-ask-note', text: 'This site asked this wallet for a NOID payment, and payment requests from it are off. Allow them to see the payment in your Send review. Nothing is sent until you approve it there.' }),
      element('div', { class: 'review-row', id: 'wl-pay-amount' }, element('span', { text: 'Amount' }), element('strong', { text: hideBalances || !amount ? (amount ? '••••' : '—') : `${amount} NOID` })),
      element('div', { class: 'review-row column', id: 'wl-pay-to' }, element('span', { text: 'To' }), element('span', { class: 'addr' }, highlightedAddress(String(r.request?.recipient || '')))),
      r.app ? element('p', { class: 'card-note orange', id: 'wl-pay-app', text: 'A desktop app names itself; this wallet can’t check that name.' }) : '',
      allow, no,
      element('p', { class: 'card-note', text: 'You can turn payment requests off again in Settings › Website sessions.' })], 'WALLET LINK');
    const onClose = () => { if ($('modal').open) { $('modal').addEventListener('close', onClose, { once: true }); return; } if (!answered) native('wallet_link_payments_ask', { id: r.id, allow: false }).catch(() => { }); };
    $('modal').addEventListener('close', onClose, { once: true });
  }

  function showRequest(r) {
    shownRequest = requestKey(r);
    if (r.ask_payments) { showPaymentsAsk(r); return; }
    // 17 Dec (§2): a plain NOID payment goes through the wallet's own Send review.
    if (r.request?.action === 'transfer_noid' && typeof siteNoidReview === 'function') {
      siteNoidReview(r.request, { host: r.host, origin: r.origin }, txid => { native('wallet_link_request_done', { id: r.id, ...(txid ? { txid } : {}) }).catch(() => { }); });
      return;
    }
    if (typeof AssetSendUI === 'undefined' || !AssetSendUI.siteReview) { native('wallet_link_request_done', { id: r.id }).catch(() => { }); return; }
    AssetSendUI.siteReview(r.request, { host: r.host, origin: r.origin }, (txid, extra) => {
      native('wallet_link_request_done', { id: r.id, ...(txid ? { txid } : {}), ...(txid && extra?.burn_name ? { burn_name: extra.burn_name } : {}) }).catch(() => { });
    });
  }

  /** Called after every update: offers, address requests, notices and "Back to <site>". */
  function draw() {
    const v = wl();
    if (v.notice) { toast(v.notice); native('wallet_link_notice_clear').catch(() => { }); delete v.notice; }
    if (v.offer && shownOffer !== v.offer.sid) { showOffer(v.offer); return; }
    if (v.ask && shownAsk !== v.ask.id) { showAsk(v.ask); return; }
    if (v.request && shownRequest !== requestKey(v.request)) { showRequest(v.request); return; }
    if (!v.request) shownRequest = '';
    if (!v.ask && shownAsk && $('modal').open && $('modal-eyebrow').textContent === 'WALLET LINK') { shownAsk = ''; $('modal').close(); }
    if (v.back && shownBack !== v.back.sid && !(v.offer || v.ask)) { showBack(v.back); return; }
    if ($('modal').open && $('modal').dataset.page === 'walletlink') openSettingsPage('walletlink');
  }

  /** Settings › Website sessions: link a site and see or end links. */
  const LOCK_TIMES = [[0, 'Right away'], [120, 'After 2 minutes'], [900, 'After 15 minutes'], [3600, 'After 1 hour'], [-1, 'Never']];
  function page() {
    const v = wl();
    const pasted = element('input', { type: 'text', id: 'wl-paste', placeholder: 'Or paste the link', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', enterkeyhint: 'go' });
    // 13 Dec (iOS A2): Link is on only with text; Go submits; spaces around a pasted link are ignored; the text stays
    // (with the reason under it) unless the link opens.
    const pasteNote = element('p', { class: 'card-note orange', id: 'wl-paste-note', hidden: true });
    const pasteLink = element('button', { class: 'outline-button', id: 'wl-paste-link', text: 'Link', disabled: true, onclick: () => submitPaste() });
    const submitPaste = () => run(pasteLink, async () => {
      const t = pasted.value.trim(); if (!t) return;
      pasteNote.hidden = true;
      if (!/^(https:\/\/|p1wc1\.)/i.test(t) || /\s/.test(t)) { pasteNote.textContent = 'That isn’t a Wallet Link. Copy the whole link from the site, then paste it here.'; pasteNote.hidden = false; return; }
      const why = await open(t, true);
      if (why) { pasteNote.textContent = why; pasteNote.hidden = false; } else pasted.value = '';
      pasteLink.disabled = !pasted.value.trim();
    });
    pasted.addEventListener('input', () => { pasteLink.disabled = !pasted.value.trim(); pasteNote.hidden = true; });
    pasted.addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); submitPaste(); } });
    const rows = (v.links || []).map(l => element('div', { class: 'settings-line wl-row' },
      l.app ? element('span', { class: 'wl-app-icon', 'aria-hidden': 'true' }, icon('computer')) : '',
      element('span', { class: 'row-text' }, element('strong', { text: l.host }),
        element('small', { text: `${l.reconnecting ? 'Reconnecting…' : l.connected ? 'Connected' : 'Linked'} · code ${l.code}` }),
        element('label', { class: 'confirm-row wl-transfers' }, element('input', { type: 'checkbox', class: 'wl-transfers-toggle', ...(l.trades ? { checked: '' } : {}), onchange: e => run(null, async () => {
          try { state = await native('wallet_link_trades', { origin: l.origin, enabled: e.target.checked }); } catch (error) { e.target.checked = !e.target.checked; throw error; }
          render(); openSettingsPage('walletlink'); }) }), element('span', { text: 'Transfer requests' })),
        // 17 Dec (§2): plain NOID payment requests, off until turned on for this site or app.
        element('label', { class: 'confirm-row wl-payments' }, element('input', { type: 'checkbox', class: 'wl-payments-toggle', ...(l.payments ? { checked: '' } : {}), onchange: e => run(null, async () => {
          try { state = await native('wallet_link_payments', { origin: l.origin, enabled: e.target.checked }); } catch (error) { e.target.checked = !e.target.checked; throw error; }
          render(); openSettingsPage('walletlink'); }) }), element('span', { text: 'Allow payment requests from this site' }))),
      element('button', { class: 'outline-button danger', text: 'Disconnect', onclick: () => run(null, async () => { state = await native('wallet_link_disconnect', { sid: l.sid }); render(); openSettingsPage('walletlink'); }) })));
    return ['Website sessions', [settingsBack('Privacy and network', () => openSettingsPage('privacynet')),
      settingsSection('Wallet Link',
        settingsRow({ icon: 'scan', id: 'wl-scan', title: 'Scan a site’s code', detail: 'From the website’s Connect wallet', onclick: () => scan() }),
        element('div', { class: 'settings-line' }, pasted, pasteLink), pasteNote,
        ...rows),
      // 14 Dec (owner, as iOS 98/295): what happens to links when the wallet locks. The site is told it's paused, and
      // told again when the wallet unlocks or the link ends, so it never looks connected when it isn't.
      settingsSection('Disconnect sites when locked', ...LOCK_TIMES.map(([seconds, title]) => settingsRow({ icon: 'clock', title, check: seconds === (v.lock_seconds ?? 900), id: `wl-lock-${seconds < 0 ? 'never' : seconds}`,
        onclick: () => run(null, async () => { state = await native('wallet_link_lock_time', { seconds }); render(); openSettingsPage('walletlink'); }) }))),
      element('p', { class: 'card-note', id: 'wl-lock-note', text: 'When the wallet locks, linked sites see “Wallet locked”. After this time they’re disconnected on both ends, and you link again with a new code. Never still ends a link after a day without use.' }),
      element('p', { class: 'card-note', text: 'Connect this wallet to a website such as the Parano1d World DEX: choose the Android app in the site’s Connect wallet, then scan its code here. The site sees only the address you approve; your key never leaves the phone. Links end after a day without use, when you disconnect, or when the site ends them.' })]];
  }

  window.WalletLinkUI = { page, draw, open };
  window.parano1dOpenWalletLink = text => open(text);
  document.addEventListener('DOMContentLoaded', () => {
    const update = window.paramo1dUpdate;
    window.paramo1dUpdate = updated => { update(updated); try { draw(); } catch { } };
  });
})();
