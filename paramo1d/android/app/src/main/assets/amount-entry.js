/** iOS 75 (owner, 7 Dec: "more like the normal send screen with a note field below", "needs to match theme color",
 *  "always show available amt when sending"). One amount entry for every screen that asks for a NOID amount other
 *  than Send, laid out like Send's Quick layout: the amount large with its unit badge and the ≈ USD estimate; when
 *  paying, "X NOID available", 25% / 50% / 75% / Max (Max = available minus the estimated fee) and "Network fee ≈ X";
 *  below it, where the screen has one, a "Note (optional)" field in a soft tinted box. Colours follow the look
 *  (var(--mint): orange in Parano1d mode). */
const AmountEntry = (() => {
  const FEE_KEY = 'send.lastFee.noid';
  /** The fee of the last reviewed payment, in micronoid, kept as the Max estimate (Review always shows the exact fee). */
  function rememberFee(fee) {
    try { const m = microNoid(String(fee || '')); if (m > 0n && m <= 100000n) localStorage.setItem(FEE_KEY, m.toString()); } catch { }
  }
  function feeMicro() {
    try { const v = BigInt(localStorage.getItem(FEE_KEY) || '0'); return v > 0n && v <= 100000n ? v : null; } catch { return null; }
  }
  /** This wallet's spendable verified NOID (coins no pending payment uses), or the balance given for another wallet. */
  function availableMicro(opts = {}) {
    if (opts.otherWallet || opts.balanceMicro != null) { try { return opts.balanceMicro != null ? BigInt(opts.balanceMicro) : null; } catch { return null; } }
    if (!state?.chain?.height || state.chain.balance == null || state.watch_only) return null;
    try {
      const pending = pendingForBalance(), spendable = spendableCoins(pending);
      if (spendable != null && pending.length) return spendable;
      if (pending.length) { const after = afterSendingBalance(); if (after != null) return microNoid(after.replace(/,/g, '')); }
      return microNoid(String(state.chain.balance).replace(/,/g, ''));
    } catch { return null; }
  }
  /** Whole-unit text for an input (no thousands separators). */
  const plain = (m) => formatMicronoid(m).replace(/,/g, '').replace(/\.?0+$/, '') || '0';
  function availableLine(opts = {}) {
    const m = availableMicro(opts);
    if (m == null) return opts.otherWallet ? 'Check the balance to see what’s available' : 'Waiting for your verified balance';
    return `${plain(m)} NOID available`;
  }
  /**
   * opts: { mode: 'pay'|'receive', unit: 'NOID'|'USD', value, placeholder, label, id, note: true|{ placeholder, limit, id, value },
   *         balanceMicro, otherWallet, showsAvailable }
   * Returns { node, input, note, setUnit(unit), refresh() }.
   */
  function create(opts = {}) {
    const mode = opts.mode === 'receive' ? 'receive' : 'pay';
    let unit = opts.unit === 'USD' ? 'USD' : 'NOID';
    const input = element('input', { type: 'text', class: 'amount-entry-input', inputmode: 'decimal', autocomplete: 'off', placeholder: opts.placeholder || '0', 'aria-label': opts.label || 'Amount', ...(opts.id ? { id: opts.id } : {}) });
    input.inputMode = 'decimal'; if (opts.value) input.value = opts.value;
    const dollar = element('span', { class: 'amount-entry-dollar', text: '$', 'aria-hidden': 'true' });
    const badge = element('span', { class: 'amount-entry-unit', text: 'NOID' });
    const usd = element('small', { class: 'amount-entry-usd' });
    const available = element('small', { class: 'amount-entry-available' });
    const fee = element('div', { class: 'amount-entry-fee' }, element('span', { text: 'Network fee' }), element('span', { class: 'amount-entry-fee-value' }));
    const percents = mode === 'pay' ? [25, 50, 75, 100].map(p => element('button', { class: 'outline-button', type: 'button', 'data-percent': String(p), text: p === 100 ? 'Max' : `${p}%`, onclick: () => setPercent(p) })) : [];
    const row = mode === 'pay' ? element('div', { class: 'quick-percent amount-entry-percent' }, ...percents) : '';
    let note = null, noteBox = '';
    if (opts.note) {
      const n = typeof opts.note === 'object' ? opts.note : {};
      const limit = n.limit || 60;
      note = element('textarea', { class: 'amount-entry-note', rows: '1', maxlength: String(limit), placeholder: n.placeholder || 'Note (optional)', 'aria-label': n.placeholder || 'Note (optional)', ...(n.id ? { id: n.id } : {}) });
      note.value = n.value || '';
      note.addEventListener('input', () => { if (note.value.length > limit) note.value = note.value.slice(0, limit); });
      noteBox = note;
    }
    function setPercent(p) {
      const a = availableMicro(opts); if (a == null) return;
      let m = a * BigInt(p) / 100n;
      if (p === 100) { const f = feeMicro() || 0n; m = a > f ? a - f : 0n; }
      if (unit !== 'NOID') return;
      input.value = plain(m); input.dispatchEvent(new Event('input', { bubbles: true }));
    }
    function refresh() {
      dollar.hidden = unit !== 'USD'; badge.hidden = unit === 'USD';
      let estimate = null;
      if (unit === 'NOID' && input.value.trim() && typeof usdValue === 'function') { try { estimate = usdValue(paymentAmount(input.value)); } catch { } }
      usd.textContent = estimate ? `≈ ${estimate}` : ''; usd.hidden = !estimate;
      const showAvailable = mode === 'pay' || opts.showsAvailable;
      available.hidden = !showAvailable; if (showAvailable) available.textContent = availableLine(opts);
      const a = availableMicro(opts);
      for (const b of percents) b.disabled = a == null || unit !== 'NOID';
      if (row) row.hidden = unit !== 'NOID';
      const f = feeMicro();
      fee.hidden = mode !== 'pay' || !f; if (f) fee.lastChild.textContent = `≈ ${plain(f)} NOID`;
    }
    input.addEventListener('input', refresh);
    const node = element('div', { class: 'amount-entry', 'data-mode': mode },
      element('div', { class: 'amount-entry-line' }, dollar, input, badge), usd, available, row, fee, noteBox);
    refresh();
    return { node, input, note, refresh, setUnit(u) { unit = u === 'USD' ? 'USD' : 'NOID'; refresh(); } };
  }
  return { create, rememberFee, availableMicro, availableLine };
})();
