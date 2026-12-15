// Gift card designs, amounts and messages, matching the website (gift-themes.js and gift.js) and the iOS app.
// Shared by both editions: the Gift Cards tab makes cards with it (internal edition) and the claim screen draws the card
// from a link's display fields (both editions). The pictures are in gift-themes/<key>.jpg (1200 × 759, no text).
const GiftThemes = (() => {
  // key, name, group, heading printed on the card, suggested message, dark text
  const LIST = [
    ['christmas', 'Christmas tree & snowman', 'Occasions', 'Merry Christmas', 'Wishing you a wonderful year ahead.'],
    ['holidays', 'Snowy holidays', 'Occasions', 'Happy Holidays', 'Warm wishes this season.'],
    ['newyear', 'New Year fireworks', 'Occasions', 'Happy New Year', 'Here’s to a great year.'],
    ['birthday', 'Birthday cake & balloons', 'Occasions', 'Happy Birthday', 'Hope it’s your best one yet.'],
    ['thanks', 'Thank-you bouquet', 'Occasions', 'Thank You', 'I really appreciate you.', true],
    ['congrats', 'Congrats confetti', 'Occasions', 'Congratulations', 'You earned it.'],
    ['love', 'Love letter', 'Occasions', 'With Love', 'Thinking of you.'],
    ['present', 'Gift box', 'Occasions', 'A Gift For You', 'A little something for you!'],
    ['halloween', 'Halloween night', 'Occasions', 'Happy Halloween', 'Treat yourself.'],
    ['graduation', 'Graduation', 'Occasions', 'Congrats, Grad', 'So proud of you, grad!'],
    ['shield', 'Classic Shield', 'Plain', null, ''],
    ['gold', 'Gold', 'Plain', null, '', true],
    ['neon', 'Cyber', 'Plain', null, ''],
    ['midnight', 'Midnight', 'Plain', null, ''],
    ['paper', 'Printer-friendly', 'Plain', null, '', true],
    ['noidblack', 'NOID Black', 'Plain', null, ''],
    ['noidglow', 'NOID Glow', 'Plain', null, ''],
    ['arcade', 'Parano1d World game', 'Game', 'Parano1d World', 'Coins for your next upgrade!'],
  ].map(([key, name, group, heading, message, dark = false]) => Object.freeze({ key, name, group, heading, message, dark }));
  const BY = Object.fromEntries(LIST.map(t => [t.key, t]));
  const GROUPS = ['Occasions', 'Plain', 'Game'];
  const DEFAULT = 'christmas';
  const KEYS = LIST.map(t => t.key);
  /** Unknown or missing keys (older links) draw as the Classic Shield, like iOS and the website. */
  const theme = key => BY[key] || BY.shield;
  const image = key => `gift-themes/${theme(key).key}.jpg`;
  const USD = [5, 10, 15, 25, 50, 75, 100, 150, 200, 250];
  /** Like the website's clean(): no control characters or angle brackets, trimmed, at most n characters. */
  const clean = (s, n) => String(s ?? '').replace(/[\u0000-\u001f\u007f<>]/g, '').trim().slice(0, n);

  /** Dollars → micro-NOID at today's price, rounded up like the website: whole NOID from 10, else 0.01. */
  function microForUSD(dollars, usdPerNoid) {
    const d = Number(dollars), p = Number(usdPerNoid);
    if (!(d > 0) || !(p > 0)) return null;
    const n = d / p;
    if (!Number.isFinite(n) || n <= 0 || n >= 1e9) return null;
    const step = n >= 10 ? 1000000n : 10000n, raw = BigInt(Math.ceil(n * 1e6));
    return ((raw + step - 1n) / step * step).toString();
  }
  const plain = micro => { const m = BigInt(micro), w = m / 1000000n, f = (m % 1000000n).toString().padStart(6, '0').replace(/0+$/, ''); return w.toLocaleString('en-US') + (f ? '.' + f : ''); };

  /** The card face: the picture, then on the left the coin and brand, the heading, the amount, For / message / From and the footer. */
  function face({ design = DEFAULT, amount = null, to = '', from = '', message = '', address = '', label = 'GIFT CARD' } = {}) {
    const t = theme(design);
    return element('div', { class: `gc-face gc-t gc-t-${t.key}${t.dark ? ' gc-dark' : ''}`, 'data-design': t.key, role: 'img', 'aria-label': `${t.name} gift card` },
      element('div', { class: 'gc-left' },
        element('div', { class: 'gc-brand' }, element('img', { src: 'brand.png', alt: '' }), element('span', {}, element('b', { text: 'PARANO1D' }), element('small', { text: label }))),
        t.heading ? element('div', { class: 'gc-heading', text: t.key === 'arcade' ? t.heading.toUpperCase() : t.heading }) : '',
        element('div', { class: 'gc-grow' }),
        amount == null ? element('div', { class: 'gc-amount gc-amount-text' }, element('strong', { text: 'A NOID gift for you' }))
          : element('div', { class: 'gc-amount' + (String(amount).length > 13 ? ' gc-amount-xlong' : String(amount).length > 9 ? ' gc-amount-long' : '') }, element('strong', { text: amount }), element('span', { text: 'NOID' })),
        element('div', { class: 'gc-lines' },
          to ? element('div', { class: 'gc-to', text: `For ${to}` }) : '',
          message ? element('div', { class: 'gc-message', text: message }) : '',
          from ? element('div', { class: 'gc-from', text: `From ${from}` }) : '')),
      element('div', { class: 'gc-foot' }, element('span', { class: 'mono', text: address.length > 14 ? `${address.slice(0, 8)}…${address.slice(-6)}` : '' }), element('span', { text: 'parano1dworld.com' })));
  }

  /** The website's picker: a named drop-down grouped Occasions / Plain / Game, then a grid of small samples to tap. */
  function picker(selected, onPick) {
    const select = element('select', { id: 'gc-design', 'aria-label': 'Card design' },
      ...GROUPS.map(g => element('optgroup', { label: g }, ...LIST.filter(t => t.group === g).map(t => element('option', { value: t.key, text: t.name })))));
    select.value = theme(selected).key;
    const grid = element('div', { class: 'gc-designs', role: 'group', 'aria-label': 'Card designs' },
      ...LIST.map(t => element('button', { type: 'button', class: `gc-swatch gc-t gc-t-${t.key}${t.dark ? ' gc-dark' : ''}`, 'data-design': t.key, 'aria-label': t.name, text: t.name })));
    const mark = key => { select.value = key; grid.querySelectorAll('button').forEach(b => { const on = b.dataset.design === key; b.classList.toggle('active', on); b.setAttribute('aria-pressed', String(on)); }); };
    const pick = key => { mark(key); onPick(key); };
    select.addEventListener('change', () => pick(select.value));
    grid.querySelectorAll('button').forEach(b => b.addEventListener('click', () => pick(b.dataset.design)));
    mark(select.value);
    return element('div', { class: 'gc-picker' },
      element('label', { class: 'gc-design-row' }, element('span', { class: 'eyebrow', text: 'DESIGN' }), select),
      element('span', { class: 'eyebrow', text: 'OR TAP A SAMPLE' }), grid);
  }

  // ---- Links: display-only fields after c= or k= (the amount always comes from the node) ----
  /** Percent-encodes everything except ASCII letters, digits and - _ . so every link passes the website's strict link
   *  check ([A-Za-z0-9_=&%.-]); "!", apostrophes and brackets included (as iOS 214). */
  const enc = s => encodeURIComponent(s).replace(/[!'()*~]/g, c => '%' + c.charCodeAt(0).toString(16).toUpperCase());
  /** One-step card: the key itself is in the link (claimed by the website and both apps as k=). */
  const oneStepLink = keyHex => 'https://parano1dworld.com/#Claim?k=' + String(keyHex).toLowerCase();
  /** Tap-to-open link (the design notes): https://parano1dworld.com/gift/<design>#<same fields>. The secret
   *  stays after the #, which is never sent to any server; only the design is in the path. */
  function tapLink(oldLink, design) {
    const m = String(oldLink).match(/^https:\/\/parano1dworld\.com\/#Claim\?(.+)$/); if (!m) return null;
    return `https://parano1dworld.com/gift/${theme(design).key}#${m[1]}`;
  }
  /** The claim code from what was typed or pasted, including the whole code message ("…from Test: K7MQ-2XWP-9HDR"). */
  function codeFrom(text) {
    const t = String(text || '').toUpperCase();
    const grouped = [...t.matchAll(/(?:^|[^0-9A-Z])([0-9A-Z]{4})[- ]([0-9A-Z]{4})[- ]([0-9A-Z]{4})(?![0-9A-Z])/g)].pop();
    if (grouped) return grouped.slice(1).join('');
    const words = t.split(/[^0-9A-Z]+/).filter(Boolean);
    const one = words.filter(w => w.length === 12).pop();
    if (one) return one;
    return t.replace(/[^0-9A-Z]/g, '').slice(0, 12);
  }
  function displayParams({ design, to = '', from = '', message = '' }) {
    const parts = ['d=' + theme(design).key];
    if (to) parts.push('t=' + enc(clean(to, 30)));
    if (from) parts.push('f=' + enc(clean(from, 30)));
    if (message) parts.push('m=' + enc(clean(message, 80)));
    return '&' + parts.join('&');
  }
  /** A claim link's display fields, or null when it has none. Names and message are the sender's words: shown as text only. */
  function parseDisplay(link) {
    const text = String(link || '');
    const m = text.match(/#Claim\?(.*)$/) || text.match(/\/gift\/[a-z]{3,12}\/?#(.*)$/) || text.match(/^paramo1d:\/\/claim\/?\?(.*)$/); if (!m) return null;
    let q; try { q = new URLSearchParams(m[1]); } catch { return null; }
    const path = text.match(/\/gift\/([a-z]{3,12})\/?#/);
    const d = q.get('d') || (path ? path[1] : null); if (!d) return null;
    return { design: /^[a-z]{3,12}$/.test(d) && BY[d] ? d : 'shield', to: clean(q.get('t'), 30), from: clean(q.get('f'), 30), message: clean(q.get('m'), 80) };
  }

  // ---- Messages the giver sends from their own apps (the website's wording) ----
  function amountText(card) {
    const cents = Number(card.usd_cents || 0);
    return `${plain(card.micro)} NOID${cents > 0 ? ` (about $${(cents / 100).toFixed(cents % 100 ? 2 : 0)} when sent)` : ''}`;
  }
  const subject = card => `${card.from || 'Someone'} sent you a Parano1d gift card`;
  const lockLine = card => card.one_step ? "No code needed: whoever opens this link first can claim it, so claim it soon and don't forward it."
    : `It's locked with a claim code. ${card.from || 'The sender'} will send you the code separately (it looks like ABCD-EFGH-JKMN).`;
  /** "Get the app" line, only once the App Store edition is live (the app asks Apple's public lookup). */
  const appLine = app => app ? `Get the Parano1d World Wallet app: ${app}` : '';
  const text = (card, link, app) => `${card.to ? `Hi ${card.to}! ` : ''}${card.message ? card.message + ' ' : ''}${card.from ? `- ${card.from} ` : ''}\nA Parano1d gift card for you: ${amountText(card)}. Claim it here: ${link}\n${lockLine(card)}${app ? '\n' + appLine(app) : ''}`;
  function email(card, link, app) {
    const lines = [card.to ? `Hi ${card.to},` : 'Hi,', ''];
    if (card.message) lines.push(card.message, '');
    if (card.from) lines.push(`- ${card.from}`, '');
    lines.push(`You've been given a Parano1d gift card: ${amountText(card)}.`, '', 'To claim it, open this link and choose your Parano1d wallet:', link, '', lockLine(card), '',
      'No wallet yet? The page shows how to make a free one first. If it says the card is waiting to be funded, check back a little later.');
    if (app) lines.push(appLine(app));
    lines.push('Parano1d World never asks for your recovery phrase or keys.');
    return lines.join('\n');
  }
  const codeText = (card, code) => `The claim code for your Parano1d gift card${card.from ? ` from ${card.from}` : ''}: ${code}`;
  const validEmail = s => /^[^\s@<>"',;]{1,64}@[^\s@<>"',;]{1,190}\.[A-Za-z]{2,24}$/.test(String(s || '').trim());
  const phone = s => { const t = String(s || '').replace(/[^0-9+]/g, ''); return /^\+?[0-9]{7,15}$/.test(t) ? t : ''; };

  return Object.freeze({ LIST, KEYS, GROUPS, DEFAULT, USD, theme, image, clean, enc, microForUSD, plain, face, picker, oneStepLink, tapLink, codeFrom, displayParams, parseDisplay,
    amountText, subject, lockLine, appLine, text, email, codeText, validEmail, phone });
})();
if (typeof module !== 'undefined' && module.exports) module.exports = GiftThemes; else window.GiftThemes = GiftThemes;
