'use strict';
// Gift Cards tab, an optional tab in both editions (the iOS app has it too).
// Sections: Gift card · Paper wallet · Claim. Same formats as parano1dworld.com:
//  - gift cards: a key per card made from this wallet, so an unclaimed card can be taken back; Two-step links are
//    sealed with a separate claim code (giftcard-v2.js), One-step links carry the key;
//  - paper wallets: a new key, optionally locked with a password as p1wenc1.<salt>.<iv>.<ciphertext+tag>
//    (PBKDF2-SHA-256, 600,000 rounds, NFKC password, AES-256-GCM, no additional data);
//  - merch cards (internal edition only): balance only, under Claim (buying and spending stay on the website).
// Keys, codes and passwords live only in this screen's memory and are cleared on leave, lock and Done.
const PaperWallet = (() => {
  const ROUNDS = 600000;
  const b64u = bytes => btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  const unb64u = text => Uint8Array.from(atob(text.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - text.length % 4) % 4)), c => c.charCodeAt(0));
  const hexBytes = hex => Uint8Array.from(hex.match(/../g), h => parseInt(h, 16));
  const toHex = bytes => Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('');
  async function aesKey(password, salt, usage) {
    const base = await crypto.subtle.importKey('raw', new TextEncoder().encode(String(password).normalize('NFKC')), 'PBKDF2', false, ['deriveKey']);
    return crypto.subtle.deriveKey({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: ROUNDS }, base, { name: 'AES-GCM', length: 256 }, false, [usage]);
  }
  const isEncrypted = text => /^p1wenc1\.[A-Za-z0-9_-]{22}\.[A-Za-z0-9_-]{16}\.[A-Za-z0-9_-]{64}$/.test(String(text || '').replace(/\s/g, ''));
  /** A plain 64-hex key typed or scanned from paper (spaces and dashes ignored). */
  const rawKey = text => { const hex = String(text || '').toLowerCase().replace(/[\s-]/g, ''); return /^[0-9a-f]{64}$/.test(hex) ? hex : null; };
  async function encrypt(keyHex, password) {
    if (String(password).length < 10) throw new Error('Use a password of at least 10 characters.');
    const salt = crypto.getRandomValues(new Uint8Array(16)), iv = crypto.getRandomValues(new Uint8Array(12)), plain = hexBytes(keyHex);
    const sealed = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv, tagLength: 128 }, await aesKey(password, salt, 'encrypt'), plain));
    plain.fill(0);
    return ['p1wenc1', b64u(salt), b64u(iv), b64u(sealed)].join('.');
  }
  /** The key as hex, or "Wrong password…". Any changed character fails the GCM check instead of giving another key. */
  async function decrypt(text, password) {
    const t = String(text || '').replace(/\s/g, '');
    if (!isEncrypted(t)) throw new Error('That isn’t a protected paper-wallet key.');
    const [, salt, iv, sealed] = t.split('.').map((part, i) => i ? unb64u(part) : part);
    if (salt.length !== 16 || iv.length !== 12 || sealed.length !== 48) throw new Error('That isn’t a protected paper-wallet key.');
    try {
      const plain = new Uint8Array(await crypto.subtle.decrypt({ name: 'AES-GCM', iv, tagLength: 128 }, await aesKey(password, salt, 'decrypt'), sealed));
      if (plain.length !== 32) throw new Error('length');
      const hex = toHex(plain); plain.fill(0); return hex;
    } catch { throw new Error('Wrong password, or the key text has a typo.'); }
  }
  const grouped = hex => hex.match(/.{4}/g).join(' ');
  return Object.freeze({ isEncrypted, rawKey, encrypt, decrypt, grouped });
})();
window.PaperWallet = PaperWallet;

const GiftCardsUI = (() => {
  const SITE = 'https://parano1dworld.com';
  const TAB_KEY = 'parano1d.giftcards.tab';
  let section = 'gift', secret = false;
  let made = null, paper = null; // the only places a key, code or paper secret lives
  const tabOn = () => { try { return localStorage.getItem(TAB_KEY) === 'on'; } catch { return false; } };
  function setTab(on) { try { localStorage.setItem(TAB_KEY, on ? 'on' : 'off'); } catch { } applyTab(); }
  function applyTab() { document.querySelectorAll('[data-tab="giftcards"]').forEach(b => { b.hidden = !tabOn(); }); }
  const balanceLink = address => `${SITE}/#Claim?a=${address}`;
  const escapeHtml = text => String(text).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const qrSvg = (text, cell = 4) => { const code = qrcode(0, 'M'); code.addData(text); code.make(); return code.createSvgTag({ cellSize: cell, margin: 2, scalable: true }); };

  async function secure(on) { if (secret === on) return; secret = on; try { await native('secure_screen', { on }); } catch { } }
  /** Leaving the tab, locking the app or Done: every key, code and paper secret is dropped. */
  function forget() { if (made) clearTimeout(made.timer); made = null; paper = null; secure(false); }

  function setup() {
    if ($('giftcards-panel')) return;
    const panel = element('section', { id: 'giftcards-panel', class: 'page-panel', hidden: true });
    $('mining-panel').after(panel);
    const icon = () => { const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); svg.setAttribute('class', 'icon'); svg.setAttribute('aria-hidden', 'true');
      const use = document.createElementNS('http://www.w3.org/2000/svg', 'use'); use.setAttribute('href', 'icons.svg#gift'); svg.append(use); return svg; };
    const mobile = element('button', { 'data-tab': 'giftcards', hidden: true }, element('span', {}, icon()), 'Gift Cards');
    document.querySelector('.mobile-tabs [data-tab="mining"]')?.after(mobile);
    const desktop = element('button', { 'data-tab': 'giftcards', hidden: true, text: 'Gift Cards' });
    document.querySelector('.desktop-tabs [data-tab="mining"]')?.after(desktop) || document.querySelector('.desktop-tabs')?.append(desktop);
    [mobile, desktop].forEach(b => b.addEventListener('click', () => selectTab('giftcards')));
    applyTab();
    // iOS 225: the card's link and code stay while you send it from Messages or Email and approve the funding; they're
    // wiped when the app locks (parano1dLocked) or after 5 minutes away. Not funded yet? Your cards keeps a Fund button.
    let hiddenAt = 0;
    document.addEventListener('visibilitychange', () => {
      if (document.hidden) { hiddenAt = Date.now(); return; }
      if ((made || paper) && Date.now() - hiddenAt > 300000) { forget(); if (tab === 'giftcards') draw(); }
    });
    const locked = window.parano1dLocked;
    window.parano1dLocked = () => { try { locked?.(); } catch { } if (made || paper) { forget(); if (tab === 'giftcards') draw(); } };
  }
  /** Called by render(): shows or hides the panel. */
  function render(active) {
    const panel = $('giftcards-panel'); if (!panel) return;
    if (!active) { if (!panel.hidden) { panel.hidden = true; forget(); } return; }
    if (panel.hidden) { panel.hidden = false; draw(); }
    document.querySelectorAll('[data-tab]').forEach(b => b.classList.toggle('active', b.dataset.tab === 'giftcards'));
  }
  const HEADLINES = { gift: 'Give NOID as a gift card.', paper: 'A paper wallet for the safe.', claim: 'Claim a card into this wallet.' };
  function draw() {
    const panel = $('giftcards-panel'); if (!panel) return;
    const seg = (value, label) => element('button', { 'data-section': value, text: label, class: section === value ? 'active' : '', 'aria-pressed': String(section === value),
      onclick: () => { if (section !== value) { forget(); section = value; draw(); } } });
    if (!HEADLINES[section]) section = 'gift';
    const body = section === 'gift' ? giftSection() : section === 'paper' ? paperSection() : claimSection();
    panel.replaceChildren(element('div', { class: 'gc-page' },
      element('span', { class: 'eyebrow', text: 'WALLET / GIFT CARDS' }), element('h1', { class: 'page-title', text: HEADLINES[section] }),
      element('div', { class: 'segmented gc-sections', role: 'group', 'aria-label': 'Gift cards' }, seg('gift', 'Gift card'), seg('paper', 'Paper wallet'), seg('claim', 'Claim')),
      body));
  }
  const steps = (title, items) => element('div', { class: 'gc-steps card' }, element('span', { class: 'eyebrow', text: title }),
    ...items.map(([bold, rest], i) => element('p', {}, element('b', { class: 'gc-step-n', text: String(i + 1) }), element('b', { text: bold }), ' ' + rest)));

  // ---- Gift card (the website's 18 designs, dollar amounts, For / From / Message, sent from this phone's own apps).
  // Keys come from this wallet (card numbers, iOS 214), so an unclaimed card can be taken back. Two-step (link plus a
  // separate claim code) or One-step (the key in the link). ----
  let quote = null, appStore = null; // the price from the app's own feed; the App Store page once it's live
  async function price() {
    const shared = typeof usdQuote !== 'undefined' && usdQuote && Number(usdQuote.usd) > 0 && Date.now() - (usdQuote.fetched || 0) < 600000 ? Number(usdQuote.usd) : null;
    if (shared) return shared;
    if (quote && Date.now() - quote.at < 600000) return quote.usd;
    if (state?.offline) return null;
    try { const q = await native('usd_quote'); const usd = Number(q.usd); if (usd > 0) { quote = { usd, at: Date.now() }; return usd; } } catch { }
    return null;
  }
  async function refreshAppStore() { if (appStore || state?.offline) return; try { appStore = (await native('app_store_link')).url || null; } catch { } }
  function giftSection() {
    if (made) return madeCard();
    let design = GiftThemes.DEFAULT, usd = 25, otherNoid = false, twoStep = true, usdPerNoid = null, priceLoaded = false, messageEdited = false;
    const preview = element('div', { class: 'gc-preview', id: 'gc-sample' });
    // iOS 75: the Send-style amount under Other (NOID: pay style with what's available; USD: dollars, still showing
    // what's available). For / From / Message stay, since they print on the card, in the soft note style.
    const amountEntry = AmountEntry.create({ mode: 'pay', label: 'Amount (NOID)', id: 'gc-amount', placeholder: '25' });
    const otherEntry = AmountEntry.create({ mode: 'receive', unit: 'USD', label: 'Amount (dollars)', id: 'gc-other-usd', placeholder: '40', showsAvailable: true });
    const amount = { label: amountEntry.node, input: amountEntry.input }, other = { label: otherEntry.node, input: otherEntry.input };
    const chipAvailable = element('small', { class: 'amount-entry-available', id: 'gc-available', text: AmountEntry.availableLine() });
    const to = field('For (optional)', { placeholder: 'Their name' }); to.input.maxLength = 30; to.input.id = 'gc-to';
    const from = field('From (optional)', { placeholder: 'Your name' }); from.input.maxLength = 30; from.input.id = 'gc-from';
    const message = field('Message (optional)', { placeholder: 'Happy birthday!', value: GiftThemes.theme(design).message }); message.input.maxLength = 80; message.input.id = 'gc-message';
    const conversion = element('p', { class: 'card-note', id: 'gc-conversion' });
    const error = element('p', { class: 'mining-note orange', id: 'gc-error', hidden: true });
    const exact = () => usd == null && otherNoid;
    const dollars = () => {
      if (usd != null) return usd;
      const v = other.input.value.trim().replace(/[$,]/g, ''); const d = Number(v);
      return /^\d+(\.\d{1,2})?$/.test(v) && d >= 1 && d <= 10000 ? d : null;
    };
    const micro = () => exact() ? microNoidSafe(amount.input.value) : (usdPerNoid && dollars() ? GiftThemes.microForUSD(dollars(), usdPerNoid) : null);
    const paint = () => {
      const m = micro();
      preview.replaceChildren(GiftThemes.face({ design, amount: m ? GiftThemes.plain(m) : '0', to: to.input.value.trim(), from: from.input.value.trim(), message: message.input.value.trim() }));
      if (exact()) conversion.textContent = usdPerNoid && m ? `≈ $${(Number(m) / 1e6 * usdPerNoid).toFixed(2)} at today’s price` : 'Exact NOID amount.';
      else if (!priceLoaded) conversion.textContent = 'Checking today’s NOID price…';
      else if (!usdPerNoid) conversion.textContent = 'No NOID price right now: choose Other, then NOID.';
      else conversion.textContent = m ? `$${dollars()} ≈ ${GiftThemes.plain(m)} NOID at today’s price ($${usdPerNoid.toFixed(4)} per NOID). The card holds NOID, so its dollar value can change.` : 'Choose an amount.';
    };
    const chips = element('div', { class: 'gc-amounts', id: 'gc-amounts', role: 'group', 'aria-label': 'Amount' },
      ...[...GiftThemes.USD.map(a => [a, `$${a}`]), [null, 'Other']].map(([a, label]) => element('button', { type: 'button', class: 'gc-chip', 'data-usd': a == null ? 'other' : String(a), text: label })));
    // Under Other: dollars or NOID (iOS 214).
    const unitButton = (noid, label) => element('button', { type: 'button', 'data-unit': noid ? 'noid' : 'usd', text: label, onclick: () => { otherNoid = noid; showOther(); error.hidden = true; paint(); } });
    const unit = element('div', { class: 'segmented gc-unit', id: 'gc-unit', role: 'group', 'aria-label': 'Unit' }, unitButton(false, 'USD'), unitButton(true, 'NOID'));
    const otherRow = element('div', { class: 'gc-unit-row', id: 'gc-other' }, other.label, amount.label, unit);
    for (const f of [to, from, message]) f.label.classList.add('soft-field');
    function showOther() {
      chipAvailable.hidden = usd == null; chipAvailable.textContent = AmountEntry.availableLine();
      otherRow.hidden = usd != null; other.label.hidden = otherNoid; amount.label.hidden = !otherNoid;
      unit.querySelectorAll('button').forEach(b => { const on = (b.dataset.unit === 'noid') === otherNoid; b.classList.toggle('active', on); b.setAttribute('aria-pressed', String(on)); });
    }
    const markChips = () => chips.querySelectorAll('button').forEach(b => { const on = b.dataset.usd === (usd == null ? 'other' : String(usd)); b.classList.toggle('active', on); b.setAttribute('aria-pressed', String(on)); });
    chips.querySelectorAll('button').forEach(b => b.addEventListener('click', () => { usd = b.dataset.usd === 'other' ? null : Number(b.dataset.usd); error.hidden = true; markChips(); showOther(); paint(); }));
    const picker = GiftThemes.picker(design, key => { design = key; if (!messageEdited) message.input.value = GiftThemes.theme(key).message; paint(); });
    message.input.addEventListener('input', () => { messageEdited = true; });
    [amount, other, to, from, message].forEach(f => f.input.addEventListener('input', () => { error.hidden = true; paint(); }));
    // How it opens: Two-step (safest) or One-step.
    const modeNote = element('p', { class: 'card-note gc-mode-note', id: 'gc-mode-note' });
    const modeButton = (two, label) => element('button', { type: 'button', 'data-mode': two ? 'two' : 'one', text: label, onclick: () => { twoStep = two; showMode(); } });
    const mode = element('div', { class: 'segmented gc-mode', id: 'gc-mode', role: 'group', 'aria-label': 'How it opens' }, modeButton(true, 'Two-step'), modeButton(false, 'One-step'));
    function showMode() {
      mode.querySelectorAll('button').forEach(b => { const on = (b.dataset.mode === 'two') === twoStep; b.classList.toggle('active', on); b.setAttribute('aria-pressed', String(on)); });
      modeNote.textContent = twoStep ? 'Link plus a claim code you send separately. A lost or forwarded link can’t be claimed on its own. Safest.'
        : 'Just the link, no code. Quicker, but anyone who sees the link or its QR can claim it first.';
      modeNote.classList.toggle('orange', !twoStep);
    }
    const make = element('button', { class: 'primary-button', id: 'gc-make', text: 'Make the card ↗', onclick: () => run(make, async () => {
      error.hidden = true;
      const fail = text => { error.textContent = text; error.hidden = false; };
      if (!exact() && !usdPerNoid) return fail('There is no NOID price right now. Choose Other, then NOID.');
      if (!exact() && !dollars()) return fail('Choose an amount from $1 to $10,000.');
      const m = micro();
      if (!m) return fail(exact() ? 'Enter an amount like 25 or 2.5.' : 'Choose an amount.');
      if (BigInt(m) < 10000n) return fail('A gift card needs at least 0.01 NOID (the claim pays a small network fee).');
      if (state?.offline) return fail('Offline mode is on. Turn it off to make a card (its address is checked as new first).');
      const usdCents = !exact() && dollars() ? Math.round(dollars() * 100) : 0;
      // This wallet's next unused card number (approved once; the explorer confirms the address is new).
      const fresh = await native('gift_card_next');
      let key = fresh.key;
      try {
        const card = { address: fresh.address, micro: m, design, to: GiftThemes.clean(to.input.value, 30), from: GiftThemes.clean(from.input.value, 30),
          message: GiftThemes.clean(message.input.value, 80), usd_cents: usdCents, index: fresh.index, root: fresh.root, ...(twoStep ? {} : { one_step: true }) };
        let code = '', base;
        if (twoStep) {
          code = GiftCardV2.newCode();
          base = await GiftCardV2.seal(key, code);
        } else base = GiftThemes.oneStepLink(key);
        const link = GiftThemes.tapLink(base, design) + GiftThemes.displayParams(card); // tap-to-open link (website kit 1645)
        // Self-check: the full link must open (with the code, for Two-step) to exactly this card before anything is shown.
        const parsed = GiftCardV2.parseLink(link);
        const back = twoStep ? (parsed?.version === 2 ? await GiftCardV2.open(parsed.blob, code) : null) : (parsed?.version === 1 ? parsed.key : null);
        if (back !== key || !/^[A-Za-z0-9_=&%.#:/?-]+$/.test(link)) throw new Error('Self-check failed. Nothing was made; try again.');
        await native('gift_card_save', { ...card, unfunded: true });
        made = { card, link, code, saved: !twoStep, sent: false, funded: false }; // One-step: no tick (iOS 215, owner: "as simple as possible")
      } finally { key = null; fresh.key = null; }
      await secure(true); draw();
      // iOS 225: funding is part of making. The payment review opens straight away; backing out leaves Fund on the card.
      fundCard(made.card).catch(error => toast(explainError(error.message)));
    }, 'Making…') });
    markChips(); showOther(); showMode(); paint();
    price().then(p => { usdPerNoid = p; priceLoaded = true; paint(); refreshAppStore(); });
    // iOS 225: a card made here but not funded (for example the app locked first) waits at the top with its Fund button.
    const waiting = element('div', { id: 'gc-unfunded-callout', hidden: true });
    native('gift_cards').then(({ cards }) => {
      const open = (cards || []).filter(c => c.unfunded && !fundingSent(c));
      if (!open.length) return;
      waiting.replaceChildren(...open.slice(0, 3).map(c => element('div', { class: 'card gc-fund-state' }, element('span', { class: 'eyebrow orange', text: 'NOT FUNDED YET' }),
        element('p', { class: 'card-note', text: `${GiftThemes.plain(c.micro)} NOID card${c.to ? ` for ${c.to}` : ''}. Nothing was sent from your wallet yet.` }),
        element('button', { class: 'primary-button gc-fund-waiting', text: `Fund ${GiftThemes.plain(c.micro)} NOID ↗`, onclick: () => run(null, () => fundCard(c)) }))));
      waiting.hidden = false;
    }).catch(() => { });
    return element('div', { class: 'gc-section' }, waiting, preview, picker,
      element('span', { class: 'eyebrow', text: 'AMOUNT' }), chips, chipAvailable, otherRow, conversion,
      to.label, from.label, message.label,
      element('span', { class: 'eyebrow', text: 'HOW IT OPENS' }), mode, modeNote, error, make,
      steps('HOW IT WORKS', [['Make it.', 'Pick an amount and a design. This phone makes the card’s key from your wallet, so you can take an unclaimed card back. It is never sent anywhere.'],
        ['Fund it.', 'The payment review opens right away: one approval sends the NOID from your wallet to the card.'],
        ['Send or print it.', 'Email or text it from your own apps, or print it with the claim QR inside the fold. A Two-step card’s claim code goes a different way.'],
        ['They claim it.', 'They open the link (and type the code, for Two-step). The amount minus the network fee moves to their own wallet.']]),
      element('div', { class: 'gc-which card' }, element('span', { class: 'eyebrow', text: 'WHICH GIFT CARD IS WHICH?' }),
        element('p', { class: 'card-note' }, element('b', { text: 'NOID gift card' }), ' (this screen): real NOID coins, claimed into the recipient’s own wallet. Its dollar value moves with the NOID price.'),
        typeof STORE_EDITION !== 'undefined' && STORE_EDITION ? '' : element('p', { class: 'card-note' }, element('b', { text: 'Merch gift card' }), ': dollar credit for Parano1d merch only, bought and spent on parano1dworld.com.')),
      element('p', { class: 'card-note', text: 'Treat it like cash. Whoever can open the card can take the NOID. Not claimed yet? Take it back under Your cards. Parano1d World holds nothing and takes no fee.' }),
      cardList());
  }
  function microNoidSafe(text) { const v = String(text || '').trim().replace(/,/g, ''); if (!/^\d+(\.\d{1,6})?$/.test(v)) return null; const [w, f = ''] = v.split('.'); const m = BigInt(w) * 1000000n + BigInt((f + '000000').slice(0, 6)); return m > 0n ? m.toString() : null; }
  /** A payment to this card was already sent from this phone (iOS 225: never fund twice). */
  const fundingSent = card => !!card.fund_txid || (state?.prepared_payments || []).some(p => p.to === card.address && !p.replaced_by);
  /** The funding payment: the usual review and approval, from the open wallet to the card. */
  async function fundCard(card, extraMicro) {
    if (!extraMicro && fundingSent(card)) throw new Error('Funding for this card was already sent from this phone. It shows once it confirms.');
    const micro = extraMicro || card.micro, amount = GiftThemes.plain(micro).replace(/,/g, '');
    const useCached = !!state?.chain?.height || !state?.connection?.online;
    toast(useCached ? 'Preparing from your saved balance…' : 'Updating your wallet and preparing the payment…');
    const review = await native('payment_preview', { address: card.address, amount, use_cached: useCached });
    Payments.showSheet(review, { title: extraMicro ? 'Add NOID to the card' : 'Fund the gift card', verb: extraMicro ? 'Add' : 'Fund', note: 'From your wallet to the gift card’s address.',
      send: async () => {
        const sent = await native('payment_send', { review_id: review.review_id });
        const total = extraMicro ? (BigInt(card.micro || '0') + BigInt(extraMicro)).toString() : undefined;
        try { await native('gift_card_funded', { address: card.address, txid: sent.txid, ...(total ? { micro: total } : {}) }); } catch { }
        if (made && made.card.address === card.address) { made.funded = true; if (total) made.card.micro = total; }
        return sent;
      },
      done: sent => [element('p', { id: 'gc-funded-note', text: sent.submitted ? 'Funded · confirming. You can send the card now.' : 'Funding saved on this phone · it sends when you’re online.' }),
        element('button', { class: 'primary-button', id: 'gc-funded-continue', text: made ? 'Send the card ↗' : 'Done', onclick: () => { $('modal').close(); if (tab === 'giftcards') draw(); } })] });
    $('modal').addEventListener('close', () => { if (tab === 'giftcards') draw(); }, { once: true });
  }
  /** iOS 44/243 #45: Share again. One-step: the same link. Two-step: a new claim code (the old one still works). The key
   *  comes from this wallet's card number after one approval and is never saved. */
  async function shareAgain(card) {
    const { key } = await native('gift_card_reclaim', { index: card.index, root: card.root, address: card.address, purpose: 'share' });
    let cardKey = key;
    try {
      const twoStep = !card.one_step;
      let code = '', base;
      if (twoStep) { code = GiftCardV2.newCode(); base = await GiftCardV2.seal(cardKey, code); } else base = GiftThemes.oneStepLink(cardKey);
      const link = GiftThemes.tapLink(base, card.design) + GiftThemes.displayParams(card);
      const parsed = GiftCardV2.parseLink(link);
      const back = twoStep ? (parsed?.version === 2 ? await GiftCardV2.open(parsed.blob, code) : null) : (parsed?.version === 1 ? parsed.key : null);
      if (back !== cardKey) throw new Error('Self-check failed. Nothing was shared; try again.');
      made = { card, link, code, saved: !twoStep, sent: false, funded: true, again: true };
    } finally { cardKey = null; }
    await secure(true); draw();
  }
  /** 13 Dec (owner): no card picture until the card is loaded, and the picture shows what the card holds, never the
   *  amount typed. Checks the card's own address every 10 s while this screen is open. */
  async function checkHeld(m) {
    if (made !== m || m.checking) return;
    m.checking = true;
    try {
      const r = await native('gift_card_held', { address: m.card.address });
      m.held = /^\d{1,20}$/.test(r.micro || '') ? r.micro : null; m.heldError = '';
    } catch (error) { m.heldError = explainError(error.message); }
    finally { m.checking = false; }
    if (made === m && tab === 'giftcards') draw();
  }
  function watchHeld(m) {
    clearTimeout(m.timer);
    if (made !== m || tab !== 'giftcards' || !(m.funded || m.again) || (m.held && BigInt(m.held) > 0n) || m.heldError) return;
    m.timer = setTimeout(() => { checkHeld(m).finally(() => watchHeld(m)); }, m.held === undefined ? 0 : (window.testHeldPoll || 10000));
  }
  /** Parano1d mode and the other no-explorer settings: check the card on this phone's own verified chain instead. */
  async function checkHeldHere(m) {
    const { key } = await native('gift_card_reclaim', { index: m.card.index, root: m.card.root, address: m.card.address, purpose: 'share' });
    let cardKey = key;
    try { const checked = await native('gift_check', { gift_key: cardKey }); m.held = String(checked.balance_micronoid || '0'); m.heldError = ''; }
    finally { cardKey = null; }
    if (made === m) draw();
  }
  function madeCard() {
    const m = made, oneStep = !!m.card.one_step, typed = GiftThemes.plain(m.card.micro);
    const heldMicro = m.held && BigInt(m.held) > 0n ? m.held : null;
    // What the picture, messages and print use: the held amount, and no dollar estimate unless it is exactly what was typed.
    const shown = heldMicro ? { ...m.card, micro: heldMicro, usd_cents: heldMicro === m.card.micro ? m.card.usd_cents : 0 } : null;
    const amount = heldMicro ? GiftThemes.plain(heldMicro) : typed;
    watchHeld(m);
    const grouped = oneStep ? '' : GiftCardV2.formatCode(GiftCardV2.normalizeCode(m.code));
    const lockables = [];
    const ready = () => m.saved && !!shown;
    const lockable = (node) => { node.disabled = !ready(); lockables.push(node); return node; };
    const saved = element('input', { type: 'checkbox', id: 'gc-saved' }); saved.checked = m.saved;
    saved.addEventListener('change', () => { m.saved = saved.checked; lockables.forEach(n => { n.disabled = !ready(); }); });
    const note = element('p', { class: 'card-note', id: 'gc-copied' });
    const email = field('Their email (optional)', { placeholder: 'name@example.com' }); email.input.type = 'email'; email.input.id = 'gc-email'; email.input.autocapitalize = 'off'; email.input.spellcheck = false;
    const phone = field('Their mobile number (optional)', { placeholder: '+1 555 010 0000' }); phone.input.type = 'tel'; phone.input.id = 'gc-phone';
    email.input.value = m.email || ''; phone.input.value = m.phone || ''; // kept while the screen redraws for the balance check
    email.input.addEventListener('input', () => { m.email = email.input.value; }); phone.input.addEventListener('input', () => { m.phone = phone.input.value; });
    const codeBox = oneStep ? '' : element('div', { class: 'card gc-code-send', id: 'gc-code-send', hidden: !m.sent },
      element('p', { class: 'card-note', text: 'Now send the claim code a different way, or tell them in person.' }),
      element('div', { class: 'charge-actions' },
        element('button', { class: 'outline-button', id: 'gc-text-code', text: 'Text the claim code', onclick: () => run(null, () => native('gift_compose', { kind: 'sms', to: GiftThemes.phone(phone.input.value), body: GiftThemes.codeText(shown || m.card, grouped) })) }),
        element('button', { class: 'outline-button', id: 'gc-copy-code', text: 'Copy code', onclick: () => run(null, async () => { await native('copy', { text: grouped }); note.textContent = 'Claim code copied for 2 minutes. Send it a different way from the card.'; }) })));
    const sent = () => { m.sent = true; if (codeBox) codeBox.hidden = false; note.textContent = oneStep ? '' : 'After sending the card, send the claim code a different way.'; };
    const actions = element('div', { class: 'charge-actions' },
      lockable(element('button', { class: 'outline-button', id: 'gc-email-send', text: 'Email', onclick: () => run(null, async () => {
        await native('gift_compose', { kind: 'email', to: GiftThemes.validEmail(email.input.value) ? email.input.value.trim() : '', subject: GiftThemes.subject(shown), body: GiftThemes.email(shown, m.link, appStore) }); sent(); }) })),
      lockable(element('button', { class: 'outline-button', id: 'gc-text', text: 'Text', onclick: () => run(null, async () => {
        await native('gift_compose', { kind: 'sms', to: GiftThemes.phone(phone.input.value), body: GiftThemes.text(shown, m.link, appStore) }); sent(); }) })),
      lockable(element('button', { class: 'outline-button', id: 'gc-share', text: 'Share…', onclick: () => run(null, async () => {
        // iOS 226: the card front picture plus the message. Falls back to the message alone if the picture can't be made.
        let png = ''; try { png = await facePng({ ...m, card: shown }); } catch { }
        const msg = { text: GiftThemes.text(shown, m.link, appStore), subject: GiftThemes.subject(shown) };
        if (/^data:image\/png;base64,[A-Za-z0-9+/=]+$/.test(png)) await native('gift_share_image', { ...msg, png_base64: png.slice(22) }); else await native('share', msg);
        sent(); }) })),
      lockable(element('button', { class: 'outline-button', id: 'gc-print', text: 'Print card', onclick: () => run(null, async () => { await native('print_html', { html: await cardPrintHtml({ ...m, card: shown }), name: 'Parano1d gift card' }); sent(); }) })));
    const funding = heldMicro
      ? element('div', { class: 'card gc-fund-state', id: 'gc-fund-state' }, element('span', { class: 'eyebrow mint', text: 'LOADED' }),
          element('p', { class: 'card-note', id: 'gc-held-note', text: `The card holds ${amount} NOID.` }),
          heldMicro !== m.card.micro ? element('p', { class: 'card-note orange', id: 'gc-held-differs', text: `This card holds ${amount} NOID, not the ${typed} NOID you entered. The card shows ${amount} NOID.` }) : '')
      : m.funded || m.again
      ? element('div', { class: 'card gc-fund-state', id: 'gc-fund-state' }, element('span', { class: 'eyebrow mint', text: m.again ? 'CHECKING THE CARD' : 'FUNDED · CONFIRMING' }),
          element('p', { class: 'card-note', text: m.again ? 'Checking what the card holds…' : 'Waiting for the funding to confirm…' }),
          m.held === '0' ? element('p', { class: 'card-note orange', id: 'gc-held-empty', text: m.again ? 'No NOID on this card.' : 'No NOID on this card yet.' }) : '',
          m.heldError ? element('p', { class: 'card-note orange', id: 'gc-held-error', text: m.heldError }) : '',
          m.heldError ? element('button', { class: 'outline-button', id: 'gc-check-here', text: 'Check the card on this phone', onclick: () => run(null, () => checkHeldHere(m)) }) : '')
      : element('div', { class: 'card gc-fund-state', id: 'gc-fund-state' }, element('span', { class: 'eyebrow orange', text: 'NOT FUNDED YET' }),
          element('p', { class: 'card-note', text: 'Nothing was sent from your wallet. Fund the card before you send it.' }),
          element('button', { class: 'primary-button', id: 'gc-fund', text: `Fund ${amount} NOID ↗`, onclick: () => run(null, () => fundCard(m.card)) }));
    const face = shown
      ? element('div', { class: 'gc-preview' }, GiftThemes.face({ design: m.card.design, amount, to: m.card.to, from: m.card.from, message: m.card.message, address: m.card.address }))
      : element('div', { class: 'gc-preview gc-pending-wrap' },
          element('div', { class: 'gc-face gc-face-blank', id: 'gc-face-pending', role: 'img', 'aria-label': 'Blank gift card' }, element('span', { class: 'gc-blank-spinner', 'aria-hidden': 'true' })),
          element('p', { class: 'card-note', id: 'gc-pending-note', text: 'Waiting for the NOID to reach the card. The card, and the options to send or print it, appear once it’s loaded.' }));
    const first = oneStep
      ? element('div', { class: 'card gc-code-box' },
          element('p', { class: 'mining-note orange', id: 'gc-one-step-note', text: 'One-step: the link opens the card, no code. Anyone who sees the link or its QR can claim it first. Not claimed? Take it back under Your cards.' }))
      : element('div', { class: 'card gc-code-box' }, element('span', { class: 'eyebrow', text: 'CLAIM CODE · SHOWN ONLY NOW' }),
          element('strong', { class: 'gc-code mono', id: 'gc-code', text: grouped }),
          element('p', { class: 'card-note', text: 'The card link only opens with this code. The code isn’t saved on this phone, so they need it from you.' }),
          element('label', { class: 'gc-check' }, saved, element('span', { text: 'I saved the claim code' })),
          element('p', { class: 'card-note', text: 'Not claimed? Take it back any time under Your cards.' }));
    return element('div', { class: 'gc-section' },
      face, funding, first,
      // 13 Dec (owner): the send and print options appear only once the card is loaded (hidden, not just turned off).
      shown ? element('div', { class: 'gc-send', id: 'gc-send' },
        element('span', { class: 'eyebrow', text: 'SEND OR PRINT' }), email.label, phone.label,
        element('p', { class: 'card-note', text: 'Used only to fill in your own email or messages app. Not saved and not sent to Parano1d World.' }),
        actions, codeBox, note,
        element('button', { class: 'text-button', id: 'gc-balance-link', text: 'Share the balance-only link', onclick: () => run(null, () => native('share', { text: balanceLink(m.card.address) })) })) : '',
      element('p', { class: 'card-note', text: oneStep ? 'Send the link only to the person it’s for. Sending unlocks once the NOID is on the card.' : 'Send and print unlock once the NOID is on the card and you confirm you saved the code. Never put the link and the code in the same message.' }),
      element('div', { class: 'card' }, element('span', { class: 'eyebrow', text: 'CARD ADDRESS' }), highlightedAddress(m.card.address)),
      element('button', { class: 'text-button', id: 'gc-another', text: 'Make another card', onclick: () => { forget(); draw(); } }));
  }
  /** Add NOID (iOS 225): only while the card is unclaimed. The phone's node checks the card first; nothing is signed. */
  async function addNoid(card) {
    const { key } = await native('gift_card_reclaim', { index: card.index, root: card.root, address: card.address });
    let held = 0n;
    try {
      const checked = await native('gift_check', { gift_key: key });
      held = BigInt(checked.balance_micronoid || '0');
      if (held === 0n) throw new Error('This card is empty: it was claimed or taken back. Make a new card instead.');
      // Plans a move of everything on the card (no signing): fails if a claim is already taking it.
      // 24 Dec: a card that holds an NFT is never planned for a sweep (GiftCardGuard); adding NOID to it is still fine.
      if (!checked.holds_nft) await native('payment_preview', { address: state.profile.address, send_max: true, gift_key: key, use_cached: false });
    } catch (error) {
      const text = String(error?.message || '');
      if (/already in a transfer|confirming/i.test(text)) throw new Error('This card is being claimed right now. Make a new card instead.');
      if (/empty|No NOID/i.test(text)) throw new Error('This card is empty: it was claimed or taken back. Make a new card instead.');
      throw new Error('This phone’s node couldn’t confirm the card right now. Nothing was opened. Try again.');
    }
    const amount = field('NOID to add', { placeholder: '5' }); amount.input.inputMode = 'decimal'; amount.input.id = 'gc-add-amount';
    modal('Add NOID', [element('p', { text: `The card holds ${GiftThemes.plain(held.toString())} NOID and isn’t claimed yet. Add more with the usual review and approval.` }), amount.label,
      element('button', { class: 'primary-button', id: 'gc-add-review', text: 'Review ↗', onclick: () => run(null, async () => {
        const extra = microNoidSafe(amount.input.value); if (!extra || BigInt(extra) < 10000n) throw new Error('Enter at least 0.01 NOID.');
        await fundCard({ ...card, micro: held.toString() }, extra);
      }) })], 'GIFT CARD');
  }
  function cardList() {
    const note = element('p', { class: 'card-note', id: 'gc-list-note', hidden: true });
    const box = element('div', { class: 'gc-list', id: 'gc-list' }, element('span', { class: 'eyebrow', text: 'YOUR CARDS ON THIS PHONE' }), element('p', { class: 'card-note', text: 'Loading…' }));
    const show = text => { note.textContent = text; note.hidden = !text; };
    const find = element('button', { class: 'text-button', id: 'gc-find', text: 'Find unclaimed cards from this wallet', ...(state?.offline ? { disabled: true } : {}), onclick: () => run(find, async () => {
      show('');
      const r = await native('gift_card_find');
      const { cards } = await native('gift_cards');
      const known = new Set((cards || []).map(c => c.address));
      for (const f of r.cards || []) if (!known.has(f.address)) await native('gift_card_save', { address: f.address, micro: f.balance_micronoid, design: 'shield', index: f.index, root: r.root });
      await fill();
      const n = (r.cards || []).length;
      show(n ? `${n} unclaimed card${n === 1 ? '' : 's'} from this wallet. Tap Take back to move the NOID home.` : 'No unclaimed cards found for this wallet.');
    }, 'Searching…') });
    async function fill() {
      const { cards, root } = await native('gift_cards');
      const rows = (cards || []).map(card => element('div', { class: 'gc-row card' }, element('span', { class: `gc-mini gc-t gc-t-${GiftThemes.theme(card.design).key}`, 'aria-hidden': 'true' }),
        element('span', { class: 'gc-row-text' }, element('strong', { text: `${GiftThemes.plain(card.micro)} NOID${card.to ? ` · for ${card.to}` : ''}` }), element('small', { class: 'mono', text: `${card.address.slice(0, 10)}…${card.address.slice(-6)}` })),
        card.unfunded && !fundingSent(card) ? element('span', { class: 'gc-unfunded' }, element('small', { class: 'orange', text: 'NOT FUNDED YET' }),
          element('button', { class: 'text-button gc-fund-row', 'data-address': card.address, text: `Fund ${GiftThemes.plain(card.micro)} NOID`, onclick: () => run(null, () => fundCard(card)) })) : '',
        card.unfunded && fundingSent(card) && !card.fund_txid ? element('small', { class: 'mint', text: 'Funding sent · confirming' }) : '',
        !card.unfunded && card.index != null && root && card.root === root ? element('button', { class: 'text-button gc-add', 'data-address': card.address, text: 'Add NOID', onclick: () => run(null, async () => { show(''); try { await addNoid(card); } catch (error) { show(error.message); } }) }) : '',
        !card.unfunded && card.index != null && root && card.root === root ? element('button', { class: 'text-button gc-take-back', 'data-address': card.address, text: 'Take back', onclick: () => run(null, async () => {
          show('');
          const { key } = await native('gift_card_reclaim', { index: card.index, root: card.root, address: card.address });
          Payments.showGift({ key, takeBack: true });
        }) }) : '',
        !card.unfunded && card.index != null && root && card.root === root ? element('button', { class: 'text-button gc-share-again', 'data-address': card.address, text: 'Share again', onclick: () => run(null, async () => { show(''); try { await shareAgain(card); } catch (error) { show(error.message); } }) }) : '',
        element('button', { class: 'text-button', text: 'Balance', onclick: () => run(null, () => native('open_link', { url: balanceLink(card.address) })) }),
        element('button', { class: 'text-button', 'aria-label': 'Remove from this list', text: '×', onclick: () => run(null, async () => { await native('gift_card_remove', { address: card.address }); draw(); }) })));
      box.replaceChildren(element('span', { class: 'eyebrow', text: 'YOUR CARDS ON THIS PHONE' }), ...(rows.length ? rows : [element('p', { class: 'card-note', text: 'None yet.' })]), find, note,
        element('p', { class: 'card-note', text: 'Only public facts are kept here: amount, design, names and the card’s address. Balances open on parano1dworld.com.' }));
    }
    fill().catch(() => { box.lastChild.textContent = 'Couldn’t load the list.'; });
    return box;
  }
  /** iOS 226: the card front as a full-size PNG (2400 px) for Share, so it shows large in Messages. Public facts only:
   *  design, amount, names, message. Never the link, code or key. */
  function facePng(m) {
    const t = GiftThemes.theme(m.card.design), W = 2400, H = 1518, u = W / 400;
    const load = src => new Promise(resolve => { const img = new Image(); img.onload = () => resolve(img); img.onerror = () => resolve(null); img.src = src; });
    return Promise.all([load(GiftThemes.image(t.key)), load('brand.png')]).then(([art, brand]) => {
      const c = document.createElement('canvas'); c.width = W; c.height = H; const g = c.getContext('2d');
      const r = 18 * u; g.beginPath(); g.moveTo(r, 0); g.arcTo(W, 0, W, H, r); g.arcTo(W, H, 0, H, r); g.arcTo(0, H, 0, 0, r); g.arcTo(0, 0, W, 0, r); g.closePath(); g.clip();
      g.fillStyle = '#10161a'; g.fillRect(0, 0, W, H); if (art) g.drawImage(art, 0, 0, W, H);
      const ink = t.dark ? '#1d1406' : '#ffffff';
      g.fillStyle = ink; g.textBaseline = 'top'; if (!t.dark) { g.shadowColor = 'rgba(0,0,0,.45)'; g.shadowBlur = 3 * u; g.shadowOffsetY = 1 * u; }
      const left = 22 * u, maxW = W * 0.6 - left;
      const fit = (text, size, weight) => { let s = size; do { g.font = `${weight} ${s}px sans-serif`; s -= u; } while (g.measureText(text).width > maxW && s > 8 * u); };
      if (brand) g.drawImage(brand, left, 20 * u, 22 * u, 22 * u);
      g.font = `800 ${11 * u}px sans-serif`; g.fillText('PARANO1D', left + 28 * u, 21 * u);
      g.font = `600 ${7 * u}px sans-serif`; g.fillText('GIFT CARD', left + 28 * u, 34 * u);
      if (t.heading) { const h = t.key === 'arcade' ? t.heading.toUpperCase() : t.heading; fit(h, 20 * u, 900); g.fillText(h, left, 58 * u); }
      const lines = [m.card.to ? [`For ${m.card.to}`, 800, 10] : null, m.card.message ? [m.card.message, 500, 9] : null, m.card.from ? [`From ${m.card.from}`, 800, 10] : null].filter(Boolean);
      let y = H - 22 * u - lines.length * 13 * u;
      const amount = `${GiftThemes.plain(m.card.micro)} NOID`; fit(amount, 34 * u, 900); g.fillText(amount, left, y - 42 * u);
      for (const [text, weight, size] of lines) { fit(text, size * u, weight); g.fillText(text, left, y); y += 13 * u; }
      g.font = `500 ${7 * u}px sans-serif`; g.textAlign = 'right'; g.fillText('parano1dworld.com', W - 16 * u, H - 16 * u);
      return c.toDataURL('image/png');
    });
  }
  /** The design's picture as a data URL for the print page (the print view loads nothing). Drawn from the app's own image. */
  function themeDataUrl(design) {
    return new Promise(resolve => {
      const img = new Image();
      img.onload = () => { try { const c = document.createElement('canvas'); c.width = 600; c.height = 379; c.getContext('2d').drawImage(img, 0, 0, 600, 379); resolve(c.toDataURL('image/jpeg', 0.85)); } catch { resolve(''); } };
      img.onerror = () => resolve('');
      img.src = GiftThemes.image(design);
    });
  }
  // iOS 50/246 #58: the printed card has a fixed width and height (about 5.4 × 3.4 in), so the page can't shrink it.
  const PRINT_STYLE = 'body{margin:0;font-family:sans-serif;color:#000}.sheet{width:7.5in;height:10in;display:flex;flex-direction:column;margin:.5in auto}.half{flex:1;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;text-align:center}.inside{transform:rotate(180deg)}.fold{border-top:1px dashed #555;font-size:8pt;text-align:center;padding:3px}.qr svg{width:130px;height:130px}.qr.small svg{width:70px;height:70px}.code{font:bold 18pt monospace;border:2px solid #000;border-radius:8px;padding:8px 14px}.key{font:600 10pt monospace;border:2px solid #000;border-radius:8px;padding:8px;max-width:5in;word-break:break-all}.face{position:relative;flex:none;width:5.4in;height:3.4in;min-width:5.4in;min-height:3.4in;border-radius:18px;overflow:hidden;box-sizing:border-box;text-align:left;border:1.5px solid #999;-webkit-print-color-adjust:exact;print-color-adjust:exact}.face img{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}.face .txt{position:relative;height:100%;box-sizing:border-box;padding:18px 22px;display:flex;flex-direction:column;justify-content:space-between;max-width:62%;color:#fff;text-shadow:0 1px 2px rgba(0,0,0,.5)}.face.dark .txt{color:#1d1406;text-shadow:none}.head{font:900 16pt sans-serif}.amt{font:900 34pt sans-serif}.amt.long{font-size:26pt}.amt.xlong{font-size:18pt}.small{font-size:9pt}.tiny{font-size:7.5pt}';
  async function cardPrintHtml(m) {
    const t = GiftThemes.theme(m.card.design), amount = escapeHtml(GiftThemes.plain(m.card.micro)), art = await themeDataUrl(t.key);
    return `<!doctype html><html><head><meta charset="utf-8"><style>${PRINT_STYLE}</style></head><body><div class="sheet">
      <div class="half"><div class="face${t.dark ? ' dark' : ''}">${/^data:image\/jpeg;base64,[A-Za-z0-9+/=]+$/.test(art) ? `<img src="${art}" alt="">` : ''}<div class="txt"><div><b>PARANO1D</b> · GIFT CARD</div>
        ${t.heading ? `<div class="head">${escapeHtml(t.heading)}</div>` : ''}<div class="amt${amount.length > 13 ? ' xlong' : amount.length > 9 ? ' long' : ''}">${amount} <span class="small">NOID</span></div>
        <div>${m.card.to ? `<div><b>For ${escapeHtml(m.card.to)}</b></div>` : ''}${m.card.message ? `<div class="small">${escapeHtml(m.card.message)}</div>` : ''}${m.card.from ? `<div class="small"><b>From ${escapeHtml(m.card.from)}</b></div>` : ''}</div><div class="tiny">parano1dworld.com</div></div></div>
        <div style="display:flex;gap:10px;align-items:center"><div class="qr small">${qrSvg(balanceLink(m.card.address), 3)}</div><div class="small">Scan to check the balance</div></div></div>
      <div class="fold">fold here · claim QR inside</div>
      <div class="half inside"><div class="qr">${qrSvg(m.link, 3)}</div>${m.card.one_step ? `
        <div class="small" style="max-width:5in">To claim: scan the QR with your phone camera or the Parano1d app. The NOID moves into your own wallet.</div>
        <div class="tiny">Treat this like cash: anyone who scans this QR can claim it. Claim it right away.</div>` : `<b class="small">Claim code (under the scratch-off)</b><div class="code">${escapeHtml(GiftCardV2.formatCode(GiftCardV2.normalizeCode(m.code)))}</div>
        <div class="small" style="max-width:5in">To claim: scan the QR with your phone camera or the Parano1d app, then type the claim code. The NOID moves into your own wallet.</div>
        <div class="tiny">Treat this like cash. If the fold was opened before it reached you, claim it right away.</div>`}
        <div class="tiny">${appStore ? 'No wallet yet? Get Parano1d World Wallet on the App Store, or make one free at parano1dworld.com.' : 'No wallet yet? Make one free at parano1dworld.com.'}</div></div></div></body></html>`;
  }

  // ---- Paper wallet ----
  function paperSection() {
    if (paper) return paperMade();
    const banner = element('p', { class: 'gc-network', id: 'gc-network' });
    const paintNetwork = () => { const online = navigator.onLine; banner.classList.toggle('online', online);
      banner.textContent = online ? 'This phone is online. For a true cold wallet, turn on Airplane Mode now; this screen keeps working.' : 'Offline ✓ Nothing can leave this phone while you make the wallet.'; };
    window.addEventListener('online', paintNetwork); window.addEventListener('offline', paintNetwork); paintNetwork();
    const label = field('Label (optional, printed on the public side)', { placeholder: 'Safe · 2026' }); label.input.maxLength = 30;
    const protect = element('input', { type: 'checkbox', id: 'pw-protect' }); protect.checked = true;
    const password = field('Password (10+ characters)'); password.input.type = 'password'; password.input.id = 'pw-password'; password.input.autocomplete = 'new-password';
    const again = field('Type it again'); again.input.type = 'password'; again.input.id = 'pw-again'; again.input.autocomplete = 'new-password';
    const warning = element('p', { class: 'mining-note orange', text: 'There is no reset: without this password the paper wallet can’t be opened, by you or anyone.' });
    const passBox = element('div', {}, password.label, again.label, warning);
    protect.addEventListener('change', () => { passBox.hidden = !protect.checked; });
    const error = element('p', { class: 'mining-note orange', id: 'pw-error', hidden: true });
    const make = element('button', { class: 'primary-button', id: 'pw-make', text: 'Make the paper wallet ↗', onclick: () => run(make, async () => {
      error.hidden = true;
      const pass = password.input.value, pass2 = again.input.value;
      if (protect.checked && pass.length < 10) { error.textContent = 'Use a password of at least 10 characters.'; error.hidden = false; return; }
      if (protect.checked && pass !== pass2) { error.textContent = 'The two passwords don’t match.'; error.hidden = false; return; }
      const fresh = await native('gift_new_key');
      let key = fresh.key, secretText;
      try {
        if (protect.checked) {
          secretText = await PaperWallet.encrypt(key, pass);
          if (await PaperWallet.decrypt(secretText, pass) !== key) throw new Error('Self-check failed. Nothing was made; try again.');
        } else secretText = PaperWallet.grouped(key);
      } finally { key = null; fresh.key = null; password.input.value = ''; again.input.value = ''; }
      paper = { address: fresh.address, secret: secretText, protected: protect.checked, label: label.input.value.trim().slice(0, 30) };
      await secure(true); draw();
    }, 'Locking with your password…') });
    return element('div', { class: 'gc-section' }, banner, label.label, element('label', { class: 'gc-check' }, protect, element('span', { text: 'Protect with a password (recommended)' })), passBox, error, make,
      steps('FOR A TRUE COLD WALLET', [['Go offline first.', 'Turn on Airplane Mode before you press Make. This screen keeps working.'],
        ['Use a password.', 'If someone finds the paper, they still need the password. Keep it somewhere else, not in the safe.'],
        ['Print on a printer you trust,', 'or write the code by hand. Printing sends the page to the printer.'],
        ['Check the printout', 'below before you load any NOID.'],
        ['Load it', 'by sending NOID to the address. Check the balance any time with the address.'],
        ['Spend it', 'with Claim (code, plus password if set): everything moves into your wallet. Then treat the paper as used.']]));
  }
  function paperMade() {
    const w = paper;
    const qr = text => { const box = element('div', { class: 'qr' }); box.innerHTML = qrSvg(text, 3); return box; };
    const test = field('Key from the paper', { multiline: true }); test.input.id = 'pw-test'; test.input.autocapitalize = 'off'; test.input.spellcheck = false;
    const testPass = field('Password'); testPass.input.type = 'password'; testPass.label.hidden = !w.protected;
    const result = element('p', { id: 'pw-test-result', class: 'gc-test-result' });
    const check = element('button', { class: 'outline-button', id: 'pw-check', text: 'Check', onclick: () => run(check, async () => {
      result.textContent = 'Checking…';
      const typed = test.input.value, pass = testPass.input.value; testPass.input.value = '';
      let key = PaperWallet.rawKey(typed);
      try {
        if (!key && PaperWallet.isEncrypted(typed)) key = await PaperWallet.decrypt(typed, pass);
        if (!key) throw new Error('That isn’t a 64-character key or a protected key.');
        const { address } = await native('gift_address', { key });
        result.textContent = address === w.address ? '✓ Matches this paper wallet. Safe to load.' : '✗ Doesn’t match. Check the paper for a typo before loading anything.';
      } catch (error) { result.textContent = error.message; } finally { key = null; }
    }) });
    return element('div', { class: 'gc-section' }, element('span', { class: 'eyebrow mint', text: 'YOUR PAPER WALLET · SHOWN ONLY NOW' }),
      element('div', { class: 'pw-sides' },
        element('div', { class: 'card pw-public' }, element('span', { class: 'eyebrow', text: 'PUBLIC · LOAD AND CHECK' }), qr(w.address), highlightedAddress(w.address)),
        element('div', { class: 'card pw-private' }, element('span', { class: 'eyebrow orange', text: w.protected ? 'PRIVATE · PASSWORD-PROTECTED KEY' : 'PRIVATE · KEY (ANYONE WITH IT CAN SPEND)' }), qr(w.secret), element('code', { class: 'pw-secret', id: 'pw-secret', text: w.secret }))),
      element('div', { class: 'charge-actions' },
        element('button', { class: 'outline-button', id: 'pw-print', text: 'Print', onclick: () => run(null, () => native('print_html', { html: paperPrintHtml(w), name: 'Parano1d paper wallet' })) }),
        element('button', { class: 'outline-button', id: 'pw-done', text: 'Done · erase', onclick: () => { forget(); draw(); } })),
      element('div', { class: 'card' }, element('span', { class: 'eyebrow', text: 'CHECK THE PRINTOUT' }),
        element('p', { class: 'card-note', text: `Type the key from the paper${w.protected ? ' and your password' : ''}. It must open this wallet before you load any NOID.` }), test.label, testPass.label, check, result));
  }
  function paperPrintHtml(w) {
    return `<!doctype html><html><head><meta charset="utf-8"><style>${PRINT_STYLE}</style></head><body><div class="sheet">
      <div class="half"><div><b>PARANO1D PAPER WALLET</b>${w.label ? ` · <span class="small">${escapeHtml(w.label)}</span>` : ''}</div><div class="qr">${qrSvg(w.address, 3)}</div>
        <div class="tiny" style="font-family:monospace">${escapeHtml(w.address)}</div>
        <div class="small" style="max-width:5in">PUBLIC: load and check. Send NOID to this address any time. Check the balance at parano1dworld.com or any NOID explorer.</div></div>
      <div class="fold">fold here · keep the private half hidden</div>
      <div class="half inside"><div class="qr">${qrSvg(w.secret, 3)}</div><div class="key">${escapeHtml(w.secret)}</div>
        <div class="small" style="max-width:5in">${w.protected ? 'PRIVATE · PASSWORD-PROTECTED. You need this code and your password to spend.' : 'PRIVATE. Anyone with this code can spend everything.'} Use Claim in the Parano1d app or on parano1dworld.com to move the NOID into your wallet.</div></div></div></body></html>`;
  }

  // ---- Merch card (balance only) ----
  function merchSection() {
    const code = field('Merch card code', { placeholder: 'NOID-XXXX-XXXX-XXXX-XXXX' }); code.input.id = 'merch-code'; code.input.autocapitalize = 'characters'; code.input.spellcheck = false;
    const result = element('p', { class: 'gc-merch-result', id: 'merch-result' });
    code.input.addEventListener('input', () => { result.textContent = ''; });
    const offline = !!state?.offline;
    const check = element('button', { class: 'primary-button', id: 'merch-check', text: 'Check balance', ...(offline ? { disabled: true } : {}), onclick: () => run(check, async () => {
      const r = await native('merch_balance', { code: code.input.value });
      const dollars = c => `$${(Number(c) / 100).toFixed(2)}`;
      result.textContent = `${dollars(r.left_cents)} left of ${dollars(r.issued_cents)}`;
    }, 'Checking…') });
    return element('div', { class: 'gc-section' },
      element('p', { class: 'card-note', text: 'Store credit for the Parano1d World shop. Never expires.' }),
      code.label, check, result, offline ? element('p', { class: 'mining-note orange', text: 'Offline mode is on. Turn it off in Settings to check a merch card.' }) : '',
      element('button', { class: 'text-button', text: 'Spend it in the shop on parano1dworld.com ↗', onclick: () => run(null, () => native('open_link', { url: `${SITE}/#Shop` })) }),
      element('p', { class: 'card-note', text: 'Checking a balance sends only the card code to parano1dworld.com.' }));
  }

  // ---- Claim (gift cards, paper wallets) ----
  function claimSection() {
    // The merch balance check lives here too (iOS 215): a fold-out under the claim button.
    const merchBox = element('div', { class: 'gc-merch-body', id: 'gc-merch-body', hidden: true });
    const merchToggle = element('button', { type: 'button', class: 'gc-fold', id: 'gc-merch-toggle', 'aria-expanded': 'false', text: 'Check a merch card balance', onclick: () => {
      const open = merchBox.hidden; merchBox.hidden = !open; merchToggle.setAttribute('aria-expanded', String(open)); merchHint.hidden = open;
      if (open && !merchBox.firstChild) merchBox.append(merchSection());
    } });
    const merchHint = element('p', { class: 'card-note', text: 'Merch cards are dollar credit for the shop on parano1dworld.com.' });
    return element('div', { class: 'gc-section' },
      element('p', { class: 'card-note', text: 'Claim a NOID gift card or paper wallet into this wallet. You review and approve it like any payment.' }),
      element('button', { class: 'primary-button', id: 'gc-claim-open', text: 'Claim a gift card or paper wallet ↗', onclick: () => Payments.showGift() }),
      element('p', { class: 'card-note', text: 'Enter only a gift card or paper wallet code, never your own wallet key. It stays on this phone.' }),
      // No merch card in the Play edition (owner, 30 Nov: none in the official app).
      typeof STORE_EDITION !== 'undefined' && STORE_EDITION ? '' : element('div', { class: 'card gc-merch' }, merchToggle, merchHint, merchBox));
  }

  return Object.freeze({ setup, render, tabOn, setTab, forget, face: GiftThemes.face });
})();
window.GiftCardsUI = GiftCardsUI;
