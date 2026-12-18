'use strict';
// Social (13 Dec 2026; both editions). The website's own cached, curated
// $NOID feed (/api/explorer/social), shown natively: totals, tracked accounts, top voices with posting days, history.
// Store rules for posts written by other people: offensive words are masked on the phone too, every post has
// Report post (email to support) and Hide this account (on this phone, at once), the contact line is on the screen,
// "Community activity. Not advice.", no price and nothing that links to buying.
// Also the optional extra tab (Settings → Look and device → Appearance → Main tabs): Social, Receipts, Explorer,
// Contacts, Wallet Link, Send or Receive.
const SocialUI = (() => {
  // 17 Dec (owner: "24,7,30,90,all"; handoff-all-1217-social-90-day-range): the same picker as iOS. The phone asks for
  // all when the website refuses 90d (history began 10 Dec 2026, so they're the same until it serves 90d).
  const WINDOWS = [['1d', '24H'], ['7d', '7D'], ['30d', '30D'], ['90d', '90D'], ['all', 'All']];
  const SUPPORT = 'support@koajent.com';
  let feed = null, loading = false, error = '', windowKey = '7d', loadedFor = '';

  // ---- hidden accounts (this phone only) ----
  function hidden() { try { return new Set(JSON.parse(localStorage.getItem('social-hidden') || '[]')); } catch { return new Set(); } }
  function hide(handle) {
    const set = hidden(); set.add(String(handle).toLowerCase());
    try { localStorage.setItem('social-hidden', JSON.stringify([...set].slice(-500))); } catch { }
  }
  function unhideAll() { try { localStorage.removeItem('social-hidden'); } catch { } }
  const isHidden = (handle) => hidden().has(String(handle || '').toLowerCase());

  // ---- word filter (the gateway filters too; this is the phone's own pass) ----
  // Whole words only, case-insensitive; each is replaced by bullets of the same length. Kept short and conservative:
  // slurs and the strongest profanity, so ordinary words are never touched.
  const BLOCKED = ['fuck', 'fucking', 'fucker', 'motherfucker', 'shit', 'bullshit', 'cunt', 'bitch', 'bastard', 'asshole', 'dick', 'cock', 'pussy',
    'whore', 'slut', 'retard', 'retarded', 'nigger', 'nigga', 'faggot', 'fag', 'kike', 'spic', 'chink', 'tranny', 'wetback', 'gook', 'raghead'];
  const FILTER = new RegExp(`\\b(${BLOCKED.join('|')})(s|es|ed|ing)?\\b`, 'gi');
  function clean(text) { return String(text || '').replace(FILTER, (w) => '•'.repeat(w.length)); }
  // The Play edition never names the other wallet site, so posts that do are left out there.
  const OTHER_SITE = /n[o]idium/i;
  const allowed = (post) => !(window.PARANO1D_EDITION === 'store' && OTHER_SITE.test(String(post?.text || '')));

  // ---- data ----
  async function load(force) {
    if (loading || (!force && feed && loadedFor === windowKey)) return;
    loading = true; error = ''; draw();
    try { feed = await native('social_feed', { window: windowKey }); loadedFor = windowKey; }
    catch (e) { error = explainError(e.message); }
    finally { loading = false; draw(); }
  }

  // ---- panel ----
  function setup() {
    if ($('social-panel')) return;
    const panel = element('section', { id: 'social-panel', class: 'page-panel', hidden: true });
    ($('giftcards-panel') || $('mining-panel')).after(panel);
    ExtraTab.setup();
  }
  function render(active) {
    ExtraTab.count();
    const panel = $('social-panel'); if (!panel) return;
    if (!active) { panel.hidden = true; document.querySelectorAll('[data-tab="extra"]').forEach(b => b.classList.remove('active')); return; }
    const first = panel.hidden; panel.hidden = false;
    document.querySelectorAll('[data-tab="extra"]').forEach(b => b.classList.toggle('active', ExtraTab.choice() === 'social'));
    if (first) { draw(); load(false); }
  }
  const num = (n) => Number(n || 0).toLocaleString((window.P1WI18N?.lang || 'en'));
  const counted = { likes: ['1 like', (n) => `${n} likes`], reposts: ['1 repost', (n) => `${n} reposts`], replies: ['1 reply', (n) => `${n} replies`], posts: ['1 post', (n) => `${n} posts`] };
  const count = (key, n) => Number(n) === 1 ? counted[key][0] : counted[key][1](num(n));
  function delta(now, before) {
    const a = Number(now || 0), b = Number(before || 0);
    if (!b) return a ? 'new' : '';
    const pct = Math.round((a - b) * 100 / b);
    return `${pct >= 0 ? '+' : ''}${pct}%`;
  }
  const xLink = (handle, id) => id ? `https://x.com/${encodeURIComponent(handle)}/status/${encodeURIComponent(id)}` : `https://x.com/${encodeURIComponent(handle)}`;
  const openLink = (url) => run(null, () => native('open_link', { url }));
  function when(at) {
    const t = Date.parse(at); if (isNaN(t)) return '';
    return new Date(t).toLocaleString((window.P1WI18N?.lang || 'en'), { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
  }
  function report(handle, id) {
    const link = xLink(handle, id);
    const body = `Please review this post shown in the Parano1d World Wallet Social screen.\n\nPost: ${link}\nAccount: @${handle}\n\nReason: `;
    return run(null, async () => { await native('report_email', { subject: 'Report post (Social)', body }); toast('Your email app is open. The report is sent only if you send it there.'); });
  }
  function postCard(handle, name, post) {
    return element('article', { class: 'card social-post' },
      element('div', { class: 'social-post-head' },
        element('strong', { text: clean(name || handle) }), element('span', { class: 'muted', text: `@${handle}` }), element('span', { class: 'muted social-when', text: when(post.at) })),
      element('p', { class: 'social-text', translate: 'no', text: clean(post.text) }),
      element('div', { class: 'social-counts muted' },
        element('span', { text: count('likes', post.likes) }), element('span', { text: count('reposts', post.reposts) }), element('span', { text: count('replies', post.replies) })),
      element('div', { class: 'social-actions' },
        element('button', { class: 'text-button', text: 'View on X ↗', onclick: () => openLink(xLink(handle, post.id)) }),
        element('button', { class: 'text-button', text: 'Report post', onclick: () => report(handle, post.id) }),
        element('button', { class: 'text-button', text: 'Hide this account', onclick: () => { hide(handle); toast(`@${handle} is hidden on this phone.`); draw(); } })));
  }
  function heat(days) {
    const row = element('div', { class: 'social-heat', 'aria-hidden': 'true' });
    const max = Math.max(1, ...days.map(Number));
    for (const d of days) { const v = Number(d) || 0; row.append(element('i', { class: v ? 'on' : '', style: v ? `opacity:${(0.35 + 0.65 * v / max).toFixed(2)}` : '' })); }
    return row;
  }
  // 17 Dec (owner: "hover is fine no need to click"; handoff-all-1217-social-day-values-and-layout): phones can't hover,
  // so touching a bar shows its UTC date and number above the chart and highlights it; sliding along the chart follows
  // the finger; lifting it (or scrolling away) clears it. Each bar also carries its value for screen readers.
  function chart(daily, dayList) {
    const posts = (daily?.posts || []).map(Number), n = posts.length;
    if (!n) return element('p', { class: 'card-note', text: 'No history yet.' });
    const W = 320, H = 90, max = Math.max(1, ...posts), bw = W / n;
    const ns = 'http://www.w3.org/2000/svg', svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', `0 0 ${W} ${H}`); svg.setAttribute('class', 'social-chart'); svg.setAttribute('role', 'img');
    svg.setAttribute('aria-label', `Posts per day, ${dayList?.[0] || ''} to ${dayList?.[n - 1] || ''}`);
    const bars = posts.map((v, i) => { const h = Math.max(v ? 2 : 0, Math.round(v * (H - 4) / max)); const r = document.createElementNS(ns, 'rect');
      r.setAttribute('x', (i * bw + 0.5).toFixed(1)); r.setAttribute('y', String(H - h)); r.setAttribute('width', Math.max(1, bw - 1).toFixed(1)); r.setAttribute('height', String(h));
      // A full-height, invisible target behind each bar so a short bar is as easy to touch as a tall one.
      const hit = document.createElementNS(ns, 'rect'); hit.setAttribute('class', 'social-chart-hit'); hit.setAttribute('x', (i * bw).toFixed(1)); hit.setAttribute('y', '0'); hit.setAttribute('width', bw.toFixed(1)); hit.setAttribute('height', String(H));
      const title = document.createElementNS(ns, 'title'); title.textContent = `${dayList?.[i] || ''} · ${count('posts', v)}`; r.append(title);
      svg.append(hit, r); return r; });
    const value = element('p', { class: 'card-note social-day-value', id: 'social-day-value', 'aria-live': 'polite' });
    const hint = () => { value.replaceChildren(document.createTextNode('Touch and slide along the bars to see each day’s number.')); value.classList.remove('on'); };
    let shown = -1;
    const show = (i) => {
      if (i === shown) return; shown = i; bars.forEach((b, k) => b.classList.toggle('on', k === i));
      if (i < 0) return hint();
      value.replaceChildren(element('span', { class: 'social-day-date', text: dayList?.[i] || '' }), document.createTextNode(' · '), element('strong', { class: 'social-day-count', text: count('posts', posts[i]) }));
      value.classList.add('on');
    };
    const at = (e) => { const box = svg.getBoundingClientRect(); if (!box.width) return -1; return Math.min(n - 1, Math.max(0, Math.floor((e.clientX - box.left) / box.width * n))); };
    svg.addEventListener('pointerdown', (e) => { try { svg.setPointerCapture(e.pointerId); } catch { } show(at(e)); });
    svg.addEventListener('pointermove', (e) => { if (e.buttons || e.pointerType === 'touch' || e.pointerType === 'mouse') show(at(e)); });
    for (const end of ['pointerup', 'pointercancel', 'pointerleave']) svg.addEventListener(end, () => show(-1));
    hint();
    return element('div', { class: 'social-chart-wrap' }, value, svg,
      element('div', { class: 'social-chart-axis muted' }, element('span', { text: dayList?.[0] || '' }), element('span', { text: dayList?.[n - 1] || '' })));
  }
  function draw() {
    const panel = $('social-panel'); if (!panel || panel.hidden) return;
    const f = feed, hiddenSet = hidden();
    const chips = element('div', { class: 'social-windows', role: 'group', 'aria-label': 'Window' }, ...WINDOWS.map(([key, label]) =>
      element('button', { class: key === windowKey ? 'active' : '', 'aria-pressed': String(key === windowKey), 'data-window': key, text: label,
        onclick: () => { if (windowKey === key) return; windowKey = key; feed = null; load(true); } })));
    const head = element('div', { class: 'social-head' },
      element('span', { class: 'eyebrow', text: 'SOCIAL' }),
      element('h2', { text: '$NOID on X' }),
      element('p', { class: 'card-note', id: 'social-not-advice', text: 'Community activity. Not advice.' }),
      f?.sample ? element('span', { class: 'social-sample', id: 'social-sample', text: 'Sample data' }) : '', chips);
    const parts = [head];
    if (loading && !f) parts.push(element('p', { class: 'card-note', text: 'Loading…' }));
    if (error) parts.push(element('div', { class: 'card' }, element('p', { class: 'card-note orange', id: 'social-error', text: error }),
      element('button', { class: 'outline-button', text: 'Try again', onclick: () => load(true) })));
    if (f) {
      const t = f.totals || {}, p = f.previous || {};
      const stat = (key, label) => element('div', { class: 'social-stat' }, element('strong', { text: num(t[key]) }), element('span', { text: label }),
        element('small', { class: 'muted', text: delta(t[key], p[key]) }));
      parts.push(element('div', { class: 'card social-totals', id: 'social-totals' }, stat('posts', 'Posts'), stat('likes', 'Likes'), stat('reposts', 'Reposts'), stat('voices', 'Voices')));
      const featured = (Array.isArray(f.featured) ? f.featured : []).filter(a => a?.handle && !isHidden(a.handle));
      if (featured.length) {
        parts.push(element('span', { class: 'eyebrow', text: 'TRACKED ACCOUNTS' }));
        for (const a of featured) {
          const posts = (Array.isArray(a.posts) ? a.posts : []).filter(allowed).slice(0, 6);
          parts.push(element('div', { class: 'social-account' }, element('strong', { text: clean(a.name || a.handle) }), element('span', { class: 'muted', text: ` @${a.handle}` })));
          if (!posts.length) parts.push(element('p', { class: 'card-note', text: 'No recent posts.' }));
          posts.forEach(post => parts.push(postCard(a.handle, a.name, post)));
        }
      }
      const top = (Array.isArray(f.topPosts) ? f.topPosts : []).filter(x => x?.handle && !isHidden(x.handle) && allowed(x));
      if (top.length) { parts.push(element('span', { class: 'eyebrow', text: 'MOST REPOSTED' })); top.slice(0, 3).forEach(post => parts.push(postCard(post.handle, post.name, post))); }
      const voices = (Array.isArray(f.voices) ? f.voices : []).filter(v => v?.handle && !isHidden(v.handle)).slice(0, 20);
      if (voices.length) {
        parts.push(element('span', { class: 'eyebrow', text: 'TOP VOICES' }));
        parts.push(element('div', { class: 'card social-voices', id: 'social-voices' }, ...voices.map((v, i) => element('div', { class: 'social-voice' },
          element('div', { class: 'social-voice-head' }, element('span', { class: 'social-rank', text: String(i + 1) }),
            element('span', { class: 'social-voice-name' }, element('strong', { text: clean(v.name || v.handle) }), element('span', { class: 'muted', text: ` @${v.handle}` })),
            element('button', { class: 'icon-button', 'aria-label': `Hide @${v.handle}`, title: 'Hide this account', onclick: () => { hide(v.handle); toast(`@${v.handle} is hidden on this phone.`); draw(); } }, icon('eye-off'))),
          element('div', { class: 'social-counts muted' }, element('span', { text: count('posts', v.posts) }), element('span', { text: count('likes', v.likes) }), element('span', { text: count('reposts', v.reposts) })),
          Array.isArray(v.days) ? heat(v.days) : ''))));
      }
      parts.push(element('span', { class: 'eyebrow', text: 'HISTORY' }));
      parts.push(element('div', { class: 'card' }, element('p', { class: 'card-note', text: 'Posts per day' }), chart(f.daily, f.dayList || f.days)));
      if (hiddenSet.size) parts.push(element('button', { class: 'text-button', id: 'social-unhide', text: `Show hidden accounts (${hiddenSet.size})`, onclick: () => { unhideAll(); draw(); } }));
      const updated = Date.parse(f.updatedAt);
      parts.push(element('p', { class: 'card-note muted', text: `${f.dataSource ? 'Public posts from X, collected by the Parano1d World gateway.' : ''}${isNaN(updated) ? '' : ` Updated ${when(f.updatedAt)}.`}` }));
    }
    parts.push(element('p', { class: 'card-note', id: 'social-contact' }, 'Questions, removal requests or a post to report: ',
      element('button', { class: 'text-button inline', text: SUPPORT, onclick: () => run(null, () => native('report_email', { subject: 'Social', body: '' })) })));
    panel.replaceChildren(element('div', { class: 'social-page' }, ...parts));
  }

  return { setup, render, load, clean, isHidden, hide, draw };
})();

// ---- the optional extra tab ----
const ExtraTab = (() => {
  // Grouped for Settings (Everyday, Wallet tools, Community), as on iOS.
  const CHOICES = [
    ['Everyday', [['send', 'Send', 'outgoing'], ['receive', 'Receive', 'receive'], ['contacts', 'Contacts', 'users']]],
    ['Wallet tools', [['receipts', 'Receipts', 'receipt'], ['explorer', 'Explorer', 'search'], ['walletlink', 'Wallet Link', 'globe']]],
    ['Community', [['social', 'Social', 'community']]]];
  const ALL = new Map(CHOICES.flatMap(([, items]) => items.map(([k, label, ic]) => [k, { label, icon: ic }])));
  function choice() { try { const v = localStorage.getItem('extra-tab') || ''; return ALL.has(v) ? v : ''; } catch { return ''; } }
  function set(value) { try { if (value) localStorage.setItem('extra-tab', value); else localStorage.removeItem('extra-tab'); } catch { } apply(); }
  function svg(name) {
    const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); s.setAttribute('class', 'icon'); s.setAttribute('aria-hidden', 'true');
    const use = document.createElementNS('http://www.w3.org/2000/svg', 'use'); use.setAttribute('href', `icons.svg#${name}`); s.append(use); return s;
  }
  function setup() {
    if (document.querySelector('[data-tab="extra"]')) return;
    const mobile = element('button', { 'data-tab': 'extra', hidden: true, id: 'extra-tab' });
    const desktop = element('button', { 'data-tab': 'extra', hidden: true, id: 'extra-tab-desktop' });
    document.querySelector('.mobile-tabs')?.append(mobile);
    document.querySelector('.desktop-tabs')?.append(desktop);
    // Made after app.js wires the [data-tab] buttons, so only this handler sees "extra".
    [mobile, desktop].forEach(b => b.addEventListener('click', open));
    apply();
  }
  function apply() {
    const v = choice(), c = ALL.get(v);
    document.querySelectorAll('[data-tab="extra"]').forEach(b => {
      b.hidden = !c;
      if (!c) return;
      if (b.id === 'extra-tab') b.replaceChildren(element('span', {}, svg(c.icon)), c.label); else b.textContent = c.label;
      b.setAttribute('aria-label', c.label);
    });
    count();
    if (v !== 'social' && typeof tab !== 'undefined' && tab === 'social') selectTab('wallet');
  }
  /** How many tabs the phone's bar shows, so the CSS can shrink the labels. */
  function count() {
    const nav = document.querySelector('.mobile-tabs');
    if (nav) nav.dataset.count = String([...nav.querySelectorAll('button')].filter(b => !b.hidden).length);
  }
  function open() {
    const v = choice();
    if (v === 'social') { selectTab('social'); return; }
    if (v === 'send') { $('send-button')?.click(); return; }
    if (v === 'receive') { $('receive-button')?.click(); return; }
    if (v === 'contacts') { if (typeof showConnectedContacts === 'function' && !state?.watch_only) showConnectedContacts(); else AddressBook.show(); return; }
    if (v === 'receipts') { if (typeof showHistory === 'function') showHistory(); return; }
    if (v === 'walletlink') { if (window.WalletLinkUI && !state?.watch_only) openSettingsPage('walletlink'); else toast('Wallet Link needs a wallet on this phone.'); return; }
    if (v === 'explorer') { lookUp(); return; }
  }
  /** Explorer: look up a transaction by its id (opens the Parano1d World explorer). */
  function lookUp() {
    const field = element('input', { type: 'text', id: 'explorer-txid', placeholder: '64-character transaction id', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false' });
    const go = element('button', { class: 'primary-button', id: 'explorer-go', text: 'Look up', onclick: () => run(go, async () => {
      const txid = field.value.trim().toLowerCase();
      if (!/^[0-9a-f]{64}$/.test(txid)) throw new Error('Paste a 64-character transaction id.');
      await native('explorer_tx', { txid });
    }) });
    // 17 Dec (iOS 115): "Explain this transaction" for any pasted id (display only).
    const explain = element('button', { class: 'outline-button', id: 'explorer-explain', text: 'Explain this transaction', onclick: () => run(explain, async () => {
      const txid = field.value.trim().toLowerCase();
      if (!/^[0-9a-f]{64}$/.test(txid)) throw new Error('Paste a 64-character transaction id.');
      await window.showExplain(txid, lookUp);
    }) });
    const explainAllowed = !state?.paranoid_mode && state?.privacy?.effective?.server_lookups !== false && typeof window.showExplain === 'function';
    modal('Explorer', [element('label', { class: 'review-row column', for: 'explorer-txid' }, element('span', { text: 'Transaction' }), field), go, explainAllowed ? explain : '',
      element('p', { class: 'card-note', text: 'Opens the transaction in the Parano1d World explorer. The explorer sees which transaction you looked up.' })], 'EXPLORER');
  }
  /** Settings → Appearance → Main tabs: one row that opens the choices. */
  function settingsRow() {
    const c = ALL.get(choice());
    return window.settingsRow({ icon: 'plus', title: 'Extra tab', id: 'extra-tab-row', detail: c ? c.label : 'None', onclick: () => openSettingsPage('extratab') });
  }
  /** The choices page: None, then Everyday / Wallet tools / Community. */
  function page() {
    const current = choice();
    const row = (key, label, ic, detail) => window.settingsRow({ icon: ic, title: label, detail, check: current === key, id: `extra-tab-${key || 'none'}`,
      onclick: () => { set(key); openSettingsPage('extratab'); } });
    return ['Extra tab', [settingsBack('Appearance', () => openSettingsPage('appearance')),
      settingsHero('plus', 'Extra tab', 'An extra tab in the bar, after the others. Empty unless you pick one.'),
      settingsSection('', row('', 'None', 'close', '')),
      ...CHOICES.map(([group, items]) => settingsSection(group, ...items.map(([key, label, ic]) => row(key, label, ic, key === 'social' ? 'Community activity on X. Not advice.' : ''))))]];
  }
  return { setup, apply, choice, set, settingsRow, page, open, count };
})();
