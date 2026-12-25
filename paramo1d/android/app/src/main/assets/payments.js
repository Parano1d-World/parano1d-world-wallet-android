'use strict';
// Get paid, gift card claim and the step-by-step payment sheet (27 Nov, the design notes and the website's
// formats). Nothing here signs: Get paid only shows a request and reads this phone's own verified wallet view; a gift
// claim goes through the normal payment review and the usual fingerprint, screen lock or app code.
const Payments = (() => {
  const HOLD_MS = 10 * 60 * 1000, FINAL = 18;
  const CHECKOUT = 'https://parano1dworld.com/#Checkout';
  const BUTTON_IMG = 'https://parano1dworld.com/brand/pay-with-noid.svg';
  let timer = 0;

  const payLink = c => `paramo1d://pay?to=${c.address}&amount=${c.amount}`;
  const checkoutLink = c => `${CHECKOUT}?to=${c.address}&amount=${c.amount_micronoid}${c.label ? `&label=${encodeURIComponent(c.label)}` : ''}`;
  const buttonHtml = c => `<a href="${checkoutLink(c).replace(/&/g, '&amp;').replace(/"/g, '&quot;')}"><img src="${BUTTON_IMG}" alt="Pay ${c.amount} NOID" width="220" height="48"></a>`;
  const qrBox = text => {
    const box = element('div', { class: 'qr', id: 'charge-qr' });
    if (window.qrcode) { const code = qrcode(0, 'M'); code.addData(text); code.make(); box.innerHTML = code.createSvgTag({ cellSize: 3, margin: 3, scalable: true }); }
    return box;
  };
  /** The amount with its 3 unique last digits in the accent colour. */
  function amountView(c) {
    const text = String(c.amount), dot = text.indexOf('.');
    const padded = dot < 0 ? `${text}.000000` : (text + '000000').slice(0, dot + 7);
    return element('div', { class: 'charge-amount', id: 'charge-amount' }, element('span', { text: padded.slice(0, -3) }), element('span', { class: 'charge-digits', text: padded.slice(-3) }), element('small', { text: ' NOID' }));
  }
  const noidToMicro = (text) => { const v = String(text || '').trim().replace(/,/g, ''); if (!/^\d+(\.\d{1,6})?$/.test(v)) return null; const [w, f = ''] = v.split('.'); return (BigInt(w) * 1000000n + BigInt((f + '000000').slice(0, 6))).toString(); };

  // ---- Get paid ----
  async function open() {
    clearInterval(timer);
    let status = null;
    try { status = (await native('charge_status')).charge; } catch { }
    if (status) showCharge(status); else showForm();
  }
  function rulesNote() {
    return element('p', { class: 'card-note', id: 'charge-rules', text: 'No fee: the buyer pays this wallet directly. A dollar price is only a guide; the NOID amount is held for 10 minutes and price swings are your risk. Paid shows only when this phone verifies the payment in a block. There are no refunds or chargebacks built in: a refund is a new payment from you.' });
  }
  function showForm(error = '') {
    clearInterval(timer);
    let unit = 'NOID';
    // iOS 75: the Send-style amount (receive: no percent row) with "Note (optional)" below, after the USD/NOID switch.
    const entry = AmountEntry.create({ mode: 'receive', label: 'Amount', id: 'charge-amount-input', placeholder: '0.00', note: { limit: 60, id: 'charge-label-input', placeholder: 'Note (optional)' } });
    const amount = { label: entry.node, input: entry.input }, label = { input: entry.note };
    const usdOk = typeof priceFresh === 'function' && priceFresh();
    const hint = element('p', { class: 'card-note', id: 'charge-convert' });
    const seg = (value) => element('button', { 'data-unit': value, text: value, onclick: () => { unit = value; paint(); } });
    const picker = element('div', { class: 'segmented', id: 'charge-unit', role: 'group', 'aria-label': 'Amount in' }, seg('NOID'), seg('USD'));
    function micro() {
      if (unit === 'NOID') return noidToMicro(amount.input.value);
      const usd = Number(String(amount.input.value).replace(/[$,\s]/g, ''));
      if (!(usd > 0) || !usdOk) return null;
      return BigInt(Math.round(usd / Number(usdQuote.usd) * 1e6)).toString();
    }
    function paint() {
      for (const b of picker.children) { const on = b.dataset.unit === unit; b.classList.toggle('active', on); b.setAttribute('aria-pressed', String(on)); b.disabled = b.dataset.unit === 'USD' && !usdOk; }
      entry.setUnit(unit); entry.input.setAttribute('aria-label', unit === 'NOID' ? 'Amount · NOID' : 'Amount · USD');
      const m = micro();
      hint.textContent = unit === 'USD' ? (m ? `≈ ${formatMicronoid(m)} NOID at $${String(usdQuote.usd).slice(0, 7)}, held for 10 minutes` : 'Enter a dollar amount.') : (usdOk ? 'Or switch to USD to charge a dollar price.' : 'Dollar prices need a current NOID price.');
    }
    amount.input.addEventListener('input', paint);
    const create = element('button', { class: 'primary-button', id: 'charge-create', text: 'Create charge ↗', onclick: () => run(create, async () => {
      const m = micro(); if (!m || BigInt(m) < 1000n) throw new Error('Enter at least 0.001 NOID.');
      const usd = unit === 'USD' ? String(Number(String(amount.input.value).replace(/[$,\s]/g, '')).toFixed(2)) : '';
      const result = await native('charge_create', { amount_micronoid: m, label: label.input.value.trim(), usd });
      showCharge(result.charge);
    }) });
    paint();
    modal('Get paid', [element('p', { text: 'Show a QR for an exact amount. The buyer pays from any Parano1d wallet; this phone tells you when it’s in a block.' }),
      picker, element('section', { class: 'quick-panel tap-panel' }, amount.label), hint, error ? element('p', { class: 'mining-note orange', text: error }) : '', create, rulesNote()], 'RECEIVE');
  }
  function showCharge(c) {
    clearInterval(timer);
    const statusLine = element('div', { class: 'charge-status', id: 'charge-status', role: 'status' });
    const hold = element('p', { class: 'card-note mono', id: 'charge-hold' });
    const copyBtn = (id, text, value) => element('button', { class: 'outline-button', id, text, onclick: () => run(null, async () => { await native('copy', { text: value() }); toast('Copied. It clears from the clipboard after 2 minutes.'); }) });
    const end = element('button', { class: 'text-button', id: 'charge-end', text: c.paid ? 'New charge' : 'End charge', onclick: () => run(null, async () => { await native('charge_end'); showForm(); }) });
    function paintStatus(s) {
      if (s.other_account) { statusLine.replaceChildren(element('strong', { class: 'orange', text: 'Switch back to the account this charge is for to keep watching.' })); return; }
      if (s.paid) {
        statusLine.classList.add('paid');
        statusLine.replaceChildren(drawnCheck(), element('span', {}, element('strong', { text: s.final ? 'Paid ✓ · Final' : `Paid ✓ · ${s.confirmations} of ${FINAL} confirmations` }),
          element('small', { text: `Verified by this phone in block ${Number(s.paid_height).toLocaleString()}.` })),
          // Stores handoff (3 Dec) #8: never matched to a sale; the seller decides.
          s.second_payment ? element('small', { class: 'orange', id: 'charge-second-payment', text: 'A second payment of this amount arrived. It isn’t matched to a sale; refund it if it isn’t yours to keep.' }) : '');
        end.textContent = 'New charge';
      } else {
        statusLine.classList.remove('paid');
        statusLine.replaceChildren(element('span', { class: 'mining-dot muted', 'aria-hidden': 'true' }), element('span', {}, element('strong', { text: 'Waiting for the payment' }),
          element('small', { text: s.status || 'Checking about every 15 seconds. Paid shows only after this phone verifies the payment in a block.' })));
      }
      const left = (s.hold_until_ms || 0) - Date.now();
      hold.textContent = s.paid ? '' : left > 0 ? `Price held for ${Math.floor(left / 60000)}:${String(Math.floor(left / 1000) % 60).padStart(2, '0')}` : 'The price hold ended. Still watching for this exact amount.';
    }
    modal(c.label || 'Get paid', [
      element('p', { class: 'card-note', text: c.label ? 'Ask the buyer to scan this or open your link, and pay exactly:' : 'Ask the buyer to scan this and pay exactly:' }),
      amountView(c), c.usd ? element('p', { class: 'card-note', text: `≈ $${c.usd} when the charge was made` }) : '',
      qrBox(payLink(c)), hold, statusLine,
      element('p', { class: 'card-note', text: 'To' }), highlightedAddress(c.address),
      element('div', { class: 'charge-actions' }, copyBtn('charge-copy-link', 'Copy checkout link', () => checkoutLink(c)), copyBtn('charge-copy-button', 'Copy website button', () => buttonHtml(c)),
        element('button', { class: 'outline-button', id: 'charge-share', text: 'Share', onclick: () => run(null, () => native('share', { text: checkoutLink(c) })) })),
      end, rulesNote()], 'GET PAID');
    paintStatus(c);
    let seconds = 14, last = c, checking = false; // the first check runs after a second
    timer = setInterval(async () => {
      if (!$('modal').open || !$('charge-status')) { clearInterval(timer); return; }
      // After Paid · Final, keep looking once a minute for a second payment of the same amount (stores handoff #8).
      if (++seconds % (last.final ? 60 : 15) === 0 && !checking) { checking = true; try { const s = (await native('charge_check')).charge; if (s && $('charge-status')) { last = s; paintStatus(s); } } catch (error) { if ($('charge-status') && !last.paid) paintStatus({ ...last, status: explainError(error.message) }); } finally { checking = false; } }
      else if (!last.paid) { const left = (last.hold_until_ms || 0) - Date.now(); $('charge-hold').textContent = left > 0 ? `Price held for ${Math.floor(left / 60000)}:${String(Math.floor(left / 1000) % 60).padStart(2, '0')}` : 'The price hold ended. Still watching for this exact amount.'; }
    }, 1000);
  }

  // ---- Gift card claim: v2 links (encrypted key plus a separate claim code; giftcard-v2.js) and old v1 links ----
  /** The card key from a v1 link or a bare 64-hex key; v2 links need their claim code (GiftCardV2.open). */
  function giftKeyFrom(text) {
    const parsed = window.GiftCardV2 ? GiftCardV2.parseLink(text) : null;
    if (parsed?.version === 1) return parsed.key;
    const m = String(text || '').trim().match(/^([0-9a-fA-F]{64})$/);
    return m ? m[1].toLowerCase() : null;
  }
  let wrongCodes = 0, waitUntil = 0;
  /** The claim screen. With { key, takeBack: true } (Gift Cards tab, iOS 214) it moves an unclaimed card made from this
   *  wallet back home: the key was just made again from the wallet in memory and is checked like any card. */
  function showGift(options = {}) {
    if (state?.watch_only) { toast('Gift cards are claimed into a wallet with its master key.'); return; }
    const takeBack = !!options.takeBack && /^[0-9a-f]{64}$/.test(options.key || '');
    let key = null;
    const forget = () => { key = null; code.input.value = ''; if (typeof pass !== 'undefined') pass.input.value = ''; };
    const link = field('Gift card link', { multiline: true, placeholder: 'https://parano1dworld.com/gift/…' });
    link.input.autocapitalize = 'off'; link.input.spellcheck = false; link.input.id = 'gift-link';
    const code = field('Claim code', { placeholder: 'XXXX-XXXX-XXXX' });
    code.input.id = 'gift-code'; code.input.autocapitalize = 'characters'; code.input.spellcheck = false; code.input.autocomplete = 'off'; code.input.maxLength = 16;
    code.input.maxLength = 400; // a whole pasted code message is accepted; the code is picked out of it (iOS 225)
    const tidyCode = () => { const raw = window.GiftThemes ? GiftThemes.codeFrom(code.input.value) : code.input.value.toUpperCase().replace(/[^0-9A-Z]/g, '').slice(0, 12); code.input.value = raw.match(/.{1,4}/g)?.join('-') || ''; };
    code.input.addEventListener('input', tidyCode);
    const pasteCode = element('button', { type: 'button', class: 'text-button', id: 'gift-code-paste', text: 'Paste', onclick: () => run(null, async () => {
      const { text } = await native('paste_text'); code.input.value = String(text || ''); tidyCode();
      if (!GiftCardV2.normalizeCode(code.input.value)) toast('No claim code found in what you copied.');
    }) });
    code.label.append(pasteCode);
    const codeNote = element('p', { class: 'card-note', id: 'gift-code-note', text: 'The person who sent the card gives you this code separately from the link.' });
    const v1Note = element('p', { class: 'mining-note orange', id: 'gift-v1-warning', hidden: true, text: 'One-step card: no code needed. Anyone with this link can claim it, so claim it now.' });
    // Paper wallets (Gift Cards tab, internal edition): a plain key, or a p1wenc1 key plus its password.
    const paperOn = !!window.PaperWallet;
    const pass = field('Paper wallet password'); pass.input.type = 'password'; pass.input.id = 'gift-password'; pass.input.autocomplete = 'off'; pass.label.hidden = true;
    const syncKind = () => {
      const text = link.input.value;
      const parsed = window.GiftCardV2 ? GiftCardV2.parseLink(text) : null;
      const protectedPaper = paperOn && PaperWallet.isEncrypted(text);
      const plainKey = parsed?.version === 1 || (paperOn ? !!PaperWallet.rawKey(text) : /^\s*[0-9a-fA-F]{64}\s*$/.test(text));
      v1Note.hidden = !plainKey; code.label.hidden = plainKey || protectedPaper; codeNote.hidden = plainKey || protectedPaper; pass.label.hidden = !protectedPaper;
      v1Note.textContent = parsed?.version === 1 ? 'One-step card: no code needed. Anyone with this link can claim it, so claim it now.' : 'This is a plain key: anyone who sees it can take the NOID. Claim it now.';
    };
    // Newer links carry the card's design, names and message (d, t, f, m): drawn as the sender wrote them. The amount
    // always comes from this phone's node, after the check.
    const preview = element('div', { class: 'gc-claim-face', id: 'gift-face', hidden: true });
    let shown = null;
    const drawFace = (amount) => {
      if (!shown || !window.GiftThemes) { preview.hidden = true; preview.replaceChildren(); return; }
      preview.replaceChildren(GiftThemes.face({ ...shown, amount }),
        element('p', { class: 'card-note', id: 'gift-sender-note', text: 'The names and message were written by the sender. The amount is checked by this phone’s node.' }));
      preview.hidden = false;
    };
    const codeHint = element('p', { class: 'card-note mint', id: 'gift-code-hint', hidden: true });
    link.input.addEventListener('input', () => {
      // iOS 226: a claim code pasted into the link box moves to the code box, with what to do next, instead of an error.
      const raw = link.input.value;
      const asCode = !/https?:|paramo1d:|p1wenc1/i.test(raw) && raw.length <= 200 && !(paperOn && PaperWallet.rawKey(raw)) && !/^\s*[0-9a-fA-F]{64}\s*$/.test(raw)
        && window.GiftThemes && GiftCardV2.normalizeCode(GiftThemes.codeFrom(raw));
      if (asCode) {
        code.input.value = GiftThemes.codeFrom(raw).match(/.{1,4}/g).join('-'); link.input.value = '';
        codeHint.textContent = 'That’s the claim code, so it’s now in the Claim code box. Paste the gift card link above too.'; codeHint.hidden = false;
      } else if (raw) codeHint.hidden = true;
      syncKind();
      const parsed = window.GiftCardV2 ? GiftCardV2.parseLink(link.input.value) : null;
      shown = parsed && window.GiftThemes ? GiftThemes.parseDisplay(link.input.value) : null;
      drawFace(null);
    });
    const result = element('div', { id: 'gift-result' });
    const check = element('button', { class: 'primary-button', id: 'gift-check', text: 'Check gift card ↗', onclick: () => run(check, async () => {
      const parsed = window.GiftCardV2 ? GiftCardV2.parseLink(link.input.value) : null;
      if (paperOn && PaperWallet.isEncrypted(link.input.value)) {
        if (Date.now() < waitUntil) throw new Error(`Too many wrong tries. Try again in ${Math.ceil((waitUntil - Date.now()) / 1000)} seconds.`);
        try { key = await PaperWallet.decrypt(link.input.value, pass.input.value); wrongCodes = 0; }
        catch (error) { if (++wrongCodes >= 5) { wrongCodes = 0; waitUntil = Date.now() + 60000; } pass.input.value = ''; throw error; }
        pass.input.value = '';
      } else if (parsed?.version === 2) {
        if (Date.now() < waitUntil) throw new Error(`Too many wrong codes. Try again in ${Math.ceil((waitUntil - Date.now()) / 1000)} seconds.`);
        if (!GiftCardV2.normalizeCode(code.input.value)) throw new Error('Enter the 12-character claim code.');
        try { key = await GiftCardV2.open(parsed.blob, code.input.value); wrongCodes = 0; }
        catch (error) {
          if (++wrongCodes >= 5) { wrongCodes = 0; waitUntil = Date.now() + 60000; }
          code.input.value = ''; throw error;
        }
      } else {
        key = giftKeyFrom(link.input.value) || (paperOn ? PaperWallet.rawKey(link.input.value) : null);
        if (!key) throw new Error(paperOn ? 'Paste the whole gift card link, or a paper wallet key.' : 'Paste the whole gift card link from parano1dworld.com.');
      }
      link.input.value = ''; code.input.value = ''; // the key stays only in memory for this screen
      await checkKey();
    }) });
    async function checkKey() {
      result.replaceChildren(element('p', { class: 'card-note', text: 'Checking the gift card against this phone’s verified chain…' }));
      let card;
      try { card = await native('gift_check', { gift_key: key }); }
      catch (error) { result.replaceChildren(element('p', { class: 'mining-note orange', id: 'gift-error', text: explainError(error.message) })); return; }
      // 24 Dec (GiftCardGuard): this app moves only a card's NOID. A card that also holds a name or another NFT is left
      // alone, so the NFT is never stranded on it.
      if (card.holds_nft) {
        key = null;
        const holds = card.nft_name ? `This card holds the Parano1d name @${card.nft_name}.` : Number(card.nft_count) > 1 ? `This card holds ${card.nft_count} NFTs.` : 'This card holds an NFT.';
        result.replaceChildren(element('p', { class: 'mining-note orange', id: 'gift-holds-nft', text: holds }),
          element('p', { class: 'card-note', id: 'gift-holds-nft-note', text: takeBack ? 'This app can’t move a card’s NFT yet. Take the card back on parano1dworld.com, so the NFT comes back with the NOID. Nothing was moved.'
            : 'This app can’t move a card’s NFT yet. Claim the card on parano1dworld.com, so the NFT moves into your wallet with the NOID. Nothing was moved.' }));
        return;
      }
      const micro = BigInt(card.balance_micronoid || '0');
      if (micro === 0n) { key = null; result.replaceChildren(element('p', { id: 'gift-empty', text: takeBack ? `This card is empty (checked at verified block ${Number(card.height).toLocaleString()}). It may already have been claimed, or not funded yet.` : `This gift card is empty (checked at verified block ${Number(card.height).toLocaleString()}). It may have been claimed already.` })); return; }
      drawFace(window.GiftThemes ? GiftThemes.plain(micro.toString()) : card.balance);
      const claim = element('button', { class: 'primary-button', id: 'gift-claim', text: `${takeBack ? 'Take back' : 'Claim'} ${card.balance} NOID ↗`, onclick: () => claimGift(key, card, claim, takeBack).finally(forget) });
      result.replaceChildren(element('div', { class: 'gift-card-found' }, element('strong', { text: `${card.balance} NOID` }), element('small', { text: `On the gift card, verified at block ${Number(card.height).toLocaleString()}` })),
        takeBack ? '' : element('p', { class: 'card-note', id: 'gift-holds', text: `This card holds ${window.GiftThemes ? GiftThemes.plain(micro.toString()) : card.balance} NOID. Ignore any other amount you were shown.` }),
        element('p', { class: 'card-note', text: takeBack ? 'Taking it back moves all of it into this wallet, minus the network fee. Anyone who later opens the card finds it empty. You review and approve it like any payment.'
          : 'Claiming moves all of it into this wallet, minus the network fee. You review and approve it like any payment.' }), claim);
    }
    if (takeBack) {
      key = options.key;
      modal('Take back', [element('p', { text: 'This card was made from this wallet and isn’t claimed yet. Its NOID can come back here, minus the network fee. The card’s key was made again on this phone and is never saved.' }), result], 'GIFT CARD');
      $('modal').addEventListener('close', forget, { once: true });
      checkKey();
      return;
    }
    const opened = typeof options.link === 'string' && window.GiftCardV2 && GiftCardV2.parseLink(options.link);
    if (opened) {
      // A tapped gift link (the design notes): the card front shows at once; Claim turns it over to the code.
      link.input.value = options.link; link.input.dispatchEvent(new Event('input'));
      if (!shown && window.GiftThemes) { shown = { design: 'shield', to: '', from: '', message: '' }; drawFace(null); }
      const back = [code.label, codeNote, check];
      const turn = element('button', { class: 'primary-button', id: 'gift-turn', text: 'Claim ↗', onclick: () => {
        turn.hidden = true; link.label.hidden = true;
        if (opened.version === 1) { check.click(); return; }
        back.forEach(n => { n.hidden = false; }); code.input.focus();
      } });
      code.label.hidden = true; codeNote.hidden = true; check.hidden = true; link.label.hidden = true;
      modal('Claim a gift card', [element('p', { text: 'Someone sent you a NOID gift card. The card’s key is used once to move its NOID into your wallet and is never saved.' }),
        link.label, preview, v1Note, turn, code.label, codeNote, check, result], 'GIFT CARD');
      $('modal').addEventListener('close', forget, { once: true });
      return;
    }
    modal('Claim a gift card', [element('p', { text: 'Paste a NOID gift card link from parano1dworld.com and enter its claim code. The card’s key is used once to move its NOID into this wallet and is never saved.' }),
      paperOn ? scannedField('gift', link) : link.label, codeHint, preview, v1Note, code.label, codeNote, pass.label, check, result], 'GIFT CARD');
    $('modal').addEventListener('close', forget, { once: true }); // closing the screen (or the app locking) drops the key and code
  }
  /** This phone's wallets and accounts the card can go into (iOS 225 "Into"), the open one first. */
  function claimTargets() {
    const me = state?.profile?.address, out = me ? [{ address: me, name: state.wallet_name || 'This wallet' }] : [];
    for (const w of state?.accounts?.wallets || []) {
      if (w.hidden) continue;
      for (const a of w.accounts || []) if (a.address && !out.some(o => o.address === a.address))
        out.push({ address: a.address, name: (w.accounts.length > 1 ? `${w.name} · ${a.name || 'Account ' + (a.index + 1)}` : w.name) || 'Wallet' });
    }
    return out;
  }
  async function claimGift(key, card, button, takeBack = false, into = state.profile.address) {
    await run(button, async () => {
      // One plan moves everything the card holds (up to 504 pieces) minus the fee (iOS 225 send max).
      const review = await native('payment_preview', { address: into, send_max: true, gift_key: key, use_cached: false });
      const targets = takeBack ? [] : claimTargets();
      const intoRow = targets.length > 1 ? element('label', { class: 'field', id: 'gift-into' }, element('span', { text: 'Into' }),
        (() => { const pick = element('select', { id: 'gift-into-select', onchange: () => { $('modal').close(); claimGift(key, card, null, takeBack, pick.value); } },
          ...targets.map(t => element('option', { value: t.address, text: `${t.name} · ${t.address.slice(0, 8)}…${t.address.slice(-4)}`, ...(t.address === into ? { selected: '' } : {}) }))); return pick; })())
        : element('p', { class: 'card-note', id: 'gift-into', text: `Into: ${targets[0]?.name || 'this wallet'}` });
      const more = Number(review.left_pieces || 0) > 0 ? element('p', { class: 'mining-note orange', id: 'gift-left-pieces', text: `This card holds its NOID in many pieces. This claim moves the largest 504; the rest (${review.left_pieces} pieces) moves in a second claim once this one confirms.` }) : '';
      showSheet(review, { title: takeBack ? 'Take back gift card' : 'Claim gift card', verb: takeBack ? 'Take back' : 'Claim', sentTitle: takeBack ? 'Gift card taken back' : 'Gift card claimed', note: takeBack ? 'From the gift card back to this wallet.' : 'From the gift card to your wallet.', extra: [intoRow, more], send: () => native('payment_send', { review_id: review.review_id, gift_key: key }),
        done: () => [element('p', { text: 'The NOID is on its way to your wallet. It shows in the balance after the next verified block.' }), element('button', { class: 'primary-button', text: 'View in wallet', onclick: () => { $('modal').close(); selectTab('wallet'); } })] });
    });
  }

  // ---- The transaction sheet: one sheet through review, confirm and sent (website / Desktop Wallet design) ----
  function drawnCheck() {
    const ns = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(ns, 'svg'); svg.setAttribute('viewBox', '0 0 52 52'); svg.setAttribute('class', 'drawn-check'); svg.setAttribute('aria-hidden', 'true');
    const circle = document.createElementNS(ns, 'circle'); circle.setAttribute('cx', '26'); circle.setAttribute('cy', '26'); circle.setAttribute('r', '24');
    const path = document.createElementNS(ns, 'path'); path.setAttribute('d', 'M15 27l7 7 15-16');
    svg.append(circle, path); return svg;
  }
  function steps(active) {
    return element('div', { class: 'sheet-steps', 'aria-label': `Step ${active} of 3` }, ...[1, 2, 3].map(n => element('span', { class: n < active ? 'done' : n === active ? 'on' : '' })));
  }
  function hero(amount, badge) {
    const usd = typeof usdValue === 'function' ? usdValue(amount) : null;
    return element('div', { class: 'sheet-hero' }, badge ? element('span', { class: 'sheet-badge' }, icon(badge)) : '',
      element('div', { class: 'sheet-amount' }, element('img', { src: 'brand.png', alt: '' }), element('strong', { id: 'sheet-amount', text: amount }), element('span', { text: 'NOID' })),
      usd ? element('small', { text: `≈ ${usd}` }) : '');
  }
  /**
   * review: the payment_preview answer. opts: { title, verb, note, extra: [nodes], send(): Promise<sent>, done(sent): [nodes] }
   * Same steps and wording as before (Check your payment. → Confirm → Payment sent), now as one sheet: step dots, an
   * icon badge, the amount as the hero with the NOID coin, a details card with the total, and "Signed on this device".
   */
  function showSheet(review, opts = {}) {
    const verb = opts.verb || 'Send';
    const withUsd = v => { const usd = typeof usdValue === 'function' ? usdValue(v) : null; return usd ? `${v} NOID · ≈ ${usd}` : `${v} NOID`; };
    const rows = [['To', highlightedAddress(review.to)], ['Amount', withUsd(review.amount)], ['Network fee', withUsd(review.fee)]]
      .map(([k, v]) => element('div', { class: 'review-row' }, element('span', { text: k }), typeof v === 'string' ? element('span', { text: v }) : v));
    const total = element('div', { class: 'review-row sheet-total' }, element('span', { text: 'Total' }), element('strong', { text: withUsd(review.total) }));
    const approve = element('button', { class: 'primary-button sheet-action', id: 'sheet-approve', text: verb === 'Send' ? 'Send payment ↗' : `${verb} ${review.amount} NOID ↗`, onclick: () => {
      if (!approve.dataset.confirm) {
        approve.dataset.confirm = '1'; approve.textContent = `Confirm: ${verb.toLowerCase()} ${review.amount} + fee ${review.fee} = ${review.total} NOID`;
        $('modal-content').querySelector('.sheet-steps')?.replaceWith(steps(2)); return;
      }
      return run(approve, async () => {
        const sent = await opts.send(); state = sent.state; render();
        // iOS 221: back to Home with a banner. A payment only saved on this phone is never called sent.
        if (opts.home) { $('modal').close(); selectTab('wallet'); sentBanner(`${review.amount} NOID`, sent.submitted ? 'sent' : sent.delivery_queued ? 'sending' : 'saved'); return; }
        // Owner, 5 Dec: a payment made in a chat goes back to that chat, not a separate screen.
        if (opts.chat) { $('modal').close(); render(); toast(sent.submitted ? `${review.amount} NOID sent` : sent.delivery_queued ? `${review.amount} NOID sending` : `${review.amount} NOID saved · sends when you're online or over Bluetooth`); return; }
        if (opts.tap) {
          modal(sent.tap_error ? 'Payment saved on this phone' : 'Handing it over', [steps(3), element('div', { class: 'sheet-done' }, drawnCheck()), hero(review.amount, null),
            element('p', { class: 'tap-status', id: 'tap-status' }, icon('nearby'), document.createTextNode(sent.tap_error || state?.tap?.status || 'Handing the payment to their phone…')),
            element('p', { class: 'incoming-note', text: 'Not confirmed until it reaches the network. Your phone sends it when online.' }),
            element('button', { class: 'primary-button', text: 'Done', onclick: () => { $('modal').close(); selectTab('wallet'); native('tap_stop').catch(() => { }); } })], 'PAYMENT');
          return;
        }
        const title = sent.submitted ? (opts.sentTitle || 'Payment sent') : sent.delivery_queued ? 'Sending your payment' : 'Payment saved on this phone';
        modal(title, [steps(3), element('div', { class: 'sheet-done' }, drawnCheck()), hero(review.amount, null),
          ...(opts.done ? opts.done(sent) : []), element('p', { class: 'card-note mono', text: 'Signed on this device.' })], 'PAYMENT');
      }, 'Sending…');
    } });
    const busy = review.busy_fee ? element('p', { class: 'card-note', text: 'The network is busy, so this fee is above the usual minimum. Peers would not relay a lower fee.' }) : '';
    modal(opts.title || 'Check your payment.', [steps(1), hero(review.amount, 'outgoing'), opts.note ? element('p', { class: 'card-note', text: opts.note }) : '',
      element('div', { class: 'sheet-details' }, ...rows, total), busy,
      element('p', { text: review.using_saved_state ? 'Using the balance last checked on this phone.' : 'Check the recipient, amount and fee before sending.' }),
      ...(opts.extra || []), element('p', { class: 'card-note mono', text: 'Signed on this device after your fingerprint, screen lock or app code.' }), approve], 'AUTHORIZE');
  }

  window.parano1dOpenGetPaid = open;
  window.parano1dOpenClaim = text => { if (window.GiftCardV2?.parseLink(text) && !state?.watch_only) { if ($('modal').open) $('modal').close(); showGift({ link: String(text) }); } };
  return Object.freeze({ open, showForm, showGift, giftKeyFrom, showSheet, drawnCheck, steps, payLink, checkoutLink, buttonHtml });
})();
