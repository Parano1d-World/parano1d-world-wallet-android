'use strict';
// Social (13 Dec 2026; both editions). The website's own cached, curated
// $NOID feed (/api/explorer/social), shown natively.
// 18 Dec (owner: "Match it now"; handoff-all-1217-social-day-values-and-layout parts 2–3, as iOS 111+): a compact header
// with a "7D ▾" period menu, one folded notice line, section tabs pinned while scrolling (Overview, Voices, Compare,
// Posts, Analytics), and the bottom tab bar hiding while scrolling down. Plus Share (handoff-all-1218-social-share-on-x, and
// since 20 Dec handoff-all-1220-social-share-card-image): a stats card picture and the text through Android's share sheet;
// the app never posts or sends anything to X itself.
// Store rules for posts written by other people: offensive words are masked on the phone too, every post has
// Report post (email to support) and Hide this account (on this phone, at once), the contact line is on the screen,
// "Community activity. Not advice.", no price and nothing that links to buying.
// Also the optional extra tab (Settings → Look and device → Appearance → Main tabs): Social, Receipts, Explorer,
// Contacts, Wallet Link, Send or Receive.
const SocialUI = (() => {
  // 17 Dec (owner: "24,7,30,90,all"; handoff-all-1217-social-90-day-range): the same periods as iOS. The phone asks for
  // all when the website refuses 90d.
  const WINDOWS = [['1d', '24H', '24 hours', 'the last 24 hours'], ['7d', '7D', '7 days', 'the last 7 days'], ['30d', '30D', '30 days', 'the last 30 days'],
    ['90d', '90D', '90 days', 'the last 90 days'], ['all', 'All', 'All time', 'all time']];
  const SECTIONS = [['overview', 'Overview'], ['voices', 'Voices'], ['compare', 'Compare'], ['posts', 'Posts'], ['analytics', 'Analytics']];
  const RANKS = [['influence', 'Influence'], ['reposts', 'Reposts'], ['likes', 'Likes'], ['posts', 'Posts'], ['replies', 'Replies']];
  const METRICS = [['posts', 'Posts'], ['likes', 'Likes'], ['reposts', 'Reposts'], ['voices', 'Voices']];
  const DAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun']; // the feed's clock rows start on Monday (UTC)
  const SUPPORT = 'support@koajent.com';
  let feed = null, loading = false, error = '', stale = false, windowKey = '7d', loadedFor = '', asking = 0;
  const pref = (k, d, ok) => { try { const v = localStorage.getItem(`social.${k}`); return v && ok(v) ? v : d; } catch { return d; } };
  const setPref = (k, v) => { try { localStorage.setItem(`social.${k}`, v); } catch { } };
  let section = pref('section', 'overview', v => SECTIONS.some(s => s[0] === v));
  let metric = 'posts', rank = 'influence', postsMode = 'top', cmpA = '', cmpB = '', hour = null, menuOpen = false;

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
  const OFFENSIVE = new RegExp(FILTER.source, 'i');
  function clean(text) { return String(text || '').replace(FILTER, (w) => '•'.repeat(w.length)); }
  // The Play edition never names the other wallet site, so posts that do are left out there.
  const OTHER_SITE = /n[o]idium/i;
  const allowed = (post) => !(window.PARANO1D_EDITION === 'store' && OTHER_SITE.test(String(post?.text || '')));

  // ---- data ----
  // 18 Dec (iOS): a failed refresh retries twice; then the last data stays with "Couldn't refresh. Showing the last
  // update." An answer to a request that was replaced (another period chosen meanwhile) is dropped, never an error.
  async function load(force) {
    if (!force && feed && loadedFor === windowKey) return;
    const mine = ++asking, key = windowKey;
    loading = true; error = ''; draw();
    let last = null;
    for (let attempt = 0; attempt < 3; attempt++) {
      if (attempt) await new Promise(r => setTimeout(r, 500 * attempt));
      if (mine !== asking) return;
      try {
        const got = await native('social_feed', { window: key });
        if (mine !== asking) return;
        feed = got; loadedFor = key; stale = false; last = null; break;
      } catch (e) { last = e; }
    }
    if (mine !== asking) return;
    loading = false;
    if (last) { if (feed && loadedFor === key) stale = true; else { feed = null; error = explainError(last.message); } }
    draw();
  }

  // ---- panel ----
  function setup() {
    if ($('social-panel')) return;
    const panel = element('section', { id: 'social-panel', class: 'page-panel', hidden: true });
    ($('giftcards-panel') || $('mining-panel')).after(panel);
    ExtraTab.setup();
    // The bottom tab bar hides while scrolling down on Social and comes back on any scroll up, at the top, or on leaving.
    let lastY = 0;
    panel.addEventListener('scroll', () => {
      if (panel.hidden) return;
      const y = panel.scrollTop || 0;
      if (y <= 8) tabsAway(false); else if (y > lastY + 6) tabsAway(true); else if (y < lastY - 6) tabsAway(false);
      lastY = y;
    }, { passive: true });
  }
  function tabsAway(on) { document.body.classList.toggle('social-tabs-away', !!on); }
  function render(active) {
    ExtraTab.count();
    const panel = $('social-panel'); if (!panel) return;
    if (!active) { panel.hidden = true; menuOpen = false; tabsAway(false); document.querySelectorAll('[data-tab="extra"]').forEach(b => b.classList.remove('active')); return; }
    const first = panel.hidden; panel.hidden = false;
    document.querySelectorAll('[data-tab="extra"]').forEach(b => b.classList.toggle('active', ExtraTab.choice() === 'social'));
    if (first) { draw(); load(false); }
  }
  const num = (n) => Number(n || 0).toLocaleString((window.P1WI18N?.lang || 'en'));
  const counted = { likes: ['1 like', (n) => `${n} likes`], reposts: ['1 repost', (n) => `${n} reposts`], replies: ['1 reply', (n) => `${n} replies`],
    posts: ['1 post', (n) => `${n} posts`], voices: ['1 voice', (n) => `${n} voices`], influence: ['1 influence', (n) => `${n} influence`] };
  const count = (key, n) => Number(n) === 1 ? counted[key][0] : counted[key][1](num(n));
  function delta(now, before) {
    const a = Number(now || 0), b = Number(before || 0);
    if (!b) return a && before != null ? 'new' : '';
    const pct = Math.round((a - b) * 100 / b);
    return `${pct >= 0 ? '+' : ''}${pct}%`;
  }
  const HANDLE = /^[A-Za-z0-9_]{1,15}$/;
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
  // ---- Share (18 Dec text; 20 Dec card, the design notes, owner: "Attach the card
  // image"): the phone draws a 1200×628 stats card and opens Android's own share sheet with the picture and the text.
  // The person picks X (or anywhere) and presses Post there; the app never posts or sends anything to X itself.
  // Facts only, never an address or a name, never on sample data, valid handles only.
  const windowText = () => (WINDOWS.find(w => w[0] === (feed?.window || windowKey)) || WINDOWS.find(w => w[0] === windowKey))[3];
  const windowLabel = () => ((WINDOWS.find(w => w[0] === (feed?.window || windowKey)) || WINDOWS.find(w => w[0] === windowKey))[2]).toUpperCase();
  const SHARE_LINK = 'parano1dworld.com/social';
  function shareText(text) {
    const max = 280 - SHARE_LINK.length - 1;
    const fitted = text.length > max ? `${text.slice(0, max - 1)}…` : text;
    return `${fitted} ${SHARE_LINK}`;
  }
  // The old X post-box link, kept for the website's tests and as the fallback when a picture can't be made.
  function shareUrl(text) {
    const max = 280 - 24;
    const fitted = text.length > max ? `${text.slice(0, max - 1)}…` : text;
    return `https://x.com/intent/post?text=${encodeURIComponent(fitted)}&url=${encodeURIComponent('https://parano1dworld.com/social')}`;
  }
  const SC = { bg: '#080C0A', green: '#54E878', gold: '#F5B440', muted: '#96AAA0', white: '#FFFFFF',
    chips: { likes: '#B07CFF', reposts: '#5AA8FF', replies: '#FF9F43', quotes: '#54E878', posts: '#FF6FB1' } };
  const SANS = 'PlexSans, system-ui, sans-serif';
  let logo = null;
  function loadLogo() {
    if (logo) return logo;
    logo = new Promise(res => { const img = new Image(); img.onload = () => res(img); img.onerror = () => res(null); img.src = 'brand.png'; });
    return logo;
  }
  function fit(ctx, text, max) { let t = String(text); while (t.length > 1 && ctx.measureText(t).width > max) t = t.slice(0, -2) + '…'; return t; }
  function roundRect(ctx, x, y, w, h, r) { ctx.beginPath(); ctx.moveTo(x + r, y); ctx.arcTo(x + w, y, x + w, y + h, r); ctx.arcTo(x + w, y + h, x, y + h, r); ctx.arcTo(x, y + h, x, y, r); ctx.arcTo(x, y, x + w, y, r); ctx.closePath(); }
  function avatar(ctx, x, y, r, v, ring = SC.green) {
    ctx.save(); ctx.beginPath(); ctx.arc(x, y, r, 0, Math.PI * 2); ctx.fillStyle = '#123A22'; ctx.fill();
    ctx.lineWidth = 5; ctx.strokeStyle = ring; ctx.stroke();
    ctx.fillStyle = SC.green; ctx.font = `800 ${Math.round(r * 0.9)}px ${SANS}`; ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
    ctx.fillText(String(clean(v?.name || v?.handle || '?')).trim().charAt(0).toUpperCase() || '?', x, y + 2); ctx.restore();
  }
  function chipsRow(ctx, x, y, items) {
    ctx.font = `700 24px ${SANS}`; ctx.textBaseline = 'middle';
    for (const [k, label] of items) {
      const w = ctx.measureText(label).width + 36;
      roundRect(ctx, x, y, w, 46, 23); ctx.lineWidth = 2.5; ctx.strokeStyle = SC.chips[k]; ctx.stroke();
      ctx.fillStyle = SC.chips[k]; ctx.textAlign = 'left'; ctx.fillText(label, x + 18, y + 24); x += w + 14;
    }
  }
  function sparkline(ctx, x, y, w, h, values) {
    const vs = (values || []).map(Number).filter(Number.isFinite); if (vs.length < 2) return;
    const max = Math.max(1, ...vs);
    ctx.save(); ctx.beginPath();
    vs.forEach((v, i) => { const px = x + i * w / (vs.length - 1), py = y + h - v / max * h; i ? ctx.lineTo(px, py) : ctx.moveTo(px, py); });
    ctx.lineWidth = 4; ctx.strokeStyle = SC.chips.posts; ctx.lineJoin = 'round'; ctx.stroke();
    ctx.fillStyle = SC.muted; ctx.font = `500 20px ${SANS}`; ctx.textAlign = 'right'; ctx.textBaseline = 'top'; ctx.fillText('posts per day', x + w, y + h + 10);
    ctx.restore();
  }
  /** Draws one share card; `c` = { pill, kind: 'voice'|'post'|'vs'|'top3'|'trends', … }. Returns a PNG data URL. */
  async function drawCard(c) {
    const W = 1200, H = 628, canvas = document.createElement('canvas'); canvas.width = W; canvas.height = H;
    const ctx = canvas.getContext('2d');
    try { await document.fonts?.load?.(`800 64px PlexSans`); } catch { }
    ctx.fillStyle = SC.bg; ctx.fillRect(0, 0, W, H);
    for (const [gx, gy, gr, col] of [[120, 60, 520, 'rgba(84,232,120,0.22)'], [600, 330, 560, 'rgba(40,200,190,0.08)']]) {
      const g = ctx.createRadialGradient(gx, gy, 0, gx, gy, gr); g.addColorStop(0, col); g.addColorStop(1, 'rgba(0,0,0,0)'); ctx.fillStyle = g; ctx.fillRect(0, 0, W, H);
    }
    const img = await loadLogo();
    if (img) { ctx.save(); roundRect(ctx, 48, 40, 56, 56, 12); ctx.clip(); ctx.drawImage(img, 48, 40, 56, 56); ctx.restore(); }
    ctx.textAlign = 'left'; ctx.textBaseline = 'alphabetic';
    ctx.fillStyle = SC.white; ctx.font = `800 28px ${SANS}`; ctx.fillText('PARANO1D WORLD', 120, 66);
    ctx.fillStyle = SC.muted; ctx.font = `500 20px ${SANS}`; ctx.fillText('Social Pulse · $NOID on X', 120, 92);
    // Gold pill, top right.
    ctx.font = `800 22px ${SANS}`; const pw = ctx.measureText(c.pill).width + 40;
    roundRect(ctx, W - 48 - pw, 42, pw, 48, 24); ctx.lineWidth = 2.5; ctx.strokeStyle = SC.gold; ctx.stroke();
    ctx.fillStyle = SC.gold; ctx.textBaseline = 'middle'; ctx.fillText(c.pill, W - 48 - pw + 20, 67); ctx.textBaseline = 'alphabetic';
    const who = (v, x, y, maxW) => {
      ctx.fillStyle = SC.white; ctx.font = `800 64px ${SANS}`; ctx.fillText(fit(ctx, clean(v.name || v.handle), maxW), x, y);
      ctx.fillStyle = SC.muted; ctx.font = `500 30px ${SANS}`; ctx.fillText(`@${v.handle}`, x, y + 44);
    };
    const big = (n, x, y, color = SC.green, size = 96) => { ctx.fillStyle = color; ctx.font = `800 ${size}px ${SANS}`; ctx.fillText(num(n), x, y); return ctx.measureText(num(n)).width; };
    const chipItems = (v, keys) => keys.map(k => [k, `${num(+v[k] || 0)} ${k}`]);
    if (c.kind === 'voice' || c.kind === 'trends') {
      if (c.kind === 'voice') { avatar(ctx, 148, 248, 80, c.v); who(c.v, 260, 238, 560); }
      else { ctx.fillStyle = SC.white; ctx.font = `800 64px ${SANS}`; ctx.fillText('$NOID on X', 68, 238); ctx.fillStyle = SC.muted; ctx.font = `500 30px ${SANS}`; ctx.fillText(windowText(), 68, 282); }
      const bw = big(c.number, 68, 420);
      ctx.fillStyle = SC.muted; ctx.font = `500 28px ${SANS}`; ctx.fillText(c.caption, 68 + bw + 20, 420);
      chipsRow(ctx, 68, 460, chipItems(c.v, ['likes', 'reposts', 'replies', 'quotes', 'posts']));
      sparkline(ctx, W - 48 - 280, 120, 280, 90, c.days);
    } else if (c.kind === 'post') {
      avatar(ctx, 128, 200, 60, c.v); ctx.fillStyle = SC.white; ctx.font = `800 44px ${SANS}`; ctx.fillText(fit(ctx, clean(c.v.name || c.v.handle), 640), 210, 190);
      ctx.fillStyle = SC.muted; ctx.font = `500 28px ${SANS}`; ctx.fillText(`@${c.v.handle}`, 210, 228);
      const quote = String(clean(c.text || '')).replace(/\s+/g, ' ').trim(), cut = quote.length > 120 ? `${(quote.slice(0, 120).match(/^(.{60,}?)\s\S*$/)?.[1] || quote.slice(0, 119)).trimEnd()}…` : quote; // ~120 characters, cut at a word (as iOS 126)
      ctx.fillStyle = SC.white; ctx.font = `500 30px ${SANS}`;
      const words = `“${cut}”`.split(' '), lines = []; let line = '';
      for (const w of words) { const t = line ? `${line} ${w}` : w; if (ctx.measureText(t).width > 1060 && line) { lines.push(line); line = w; } else line = t; }
      if (line) lines.push(line); lines.slice(0, 3).forEach((l, i) => ctx.fillText(l, 68, 300 + i * 40));
      const bw = big(c.number, 68, 480, SC.green, 80);
      ctx.fillStyle = SC.muted; ctx.font = `500 28px ${SANS}`; ctx.fillText('interactions', 68 + bw + 20, 480);
      chipsRow(ctx, 68, 504, chipItems(c.v, ['likes', 'reposts', 'replies', 'quotes']));
    } else if (c.kind === 'vs') {
      const [a, b] = c.pair, ia = influence(a), ib = influence(b);
      [[a, 300, ia >= ib], [b, 900, ib > ia]].forEach(([v, x, lead]) => {
        avatar(ctx, x, 230, 80, v, lead ? SC.green : SC.muted);
        ctx.textAlign = 'center'; ctx.fillStyle = SC.white; ctx.font = `800 40px ${SANS}`; ctx.fillText(fit(ctx, clean(v.name || v.handle), 460), x, 365);
        ctx.fillStyle = SC.muted; ctx.font = `500 26px ${SANS}`; ctx.fillText(`@${v.handle}`, x, 400);
        ctx.fillStyle = lead ? SC.green : SC.white; ctx.font = `800 80px ${SANS}`; ctx.fillText(num(influence(v)), x, 495);
        ctx.fillStyle = SC.muted; ctx.font = `500 24px ${SANS}`; ctx.fillText('influence', x, 530); ctx.textAlign = 'left';
      });
      ctx.textAlign = 'center'; ctx.fillStyle = SC.muted; ctx.font = `800 48px ${SANS}`; ctx.fillText('vs', 600, 250); ctx.textAlign = 'left';
    } else if (c.kind === 'top3') {
      const medals = ['#F5B440', '#C9D3DC', '#CD7F32'];
      c.list.forEach((v, i) => {
        const y = 200 + i * 118;
        ctx.beginPath(); ctx.arc(96, y, 30, 0, Math.PI * 2); ctx.fillStyle = medals[i]; ctx.fill();
        ctx.fillStyle = SC.bg; ctx.font = `800 32px ${SANS}`; ctx.textAlign = 'center'; ctx.textBaseline = 'middle'; ctx.fillText(String(i + 1), 96, y + 2);
        avatar(ctx, 190, y, 44, v); ctx.textAlign = 'left'; ctx.textBaseline = 'alphabetic';
        ctx.fillStyle = SC.white; ctx.font = `800 40px ${SANS}`; ctx.fillText(fit(ctx, clean(v.name || v.handle), 560), 256, y - 4);
        ctx.fillStyle = SC.muted; ctx.font = `500 26px ${SANS}`; ctx.fillText(`@${v.handle}`, 256, y + 30);
        ctx.textAlign = 'right'; ctx.fillStyle = i ? SC.white : SC.green; ctx.font = `800 52px ${SANS}`; ctx.fillText(num(influence(v)), W - 68, y + 16); ctx.textAlign = 'left';
      });
    }
    ctx.textBaseline = 'alphabetic';
    ctx.fillStyle = SC.green; ctx.font = `700 24px ${SANS}`; ctx.textAlign = 'left'; ctx.fillText(SHARE_LINK, 48, H - 30);
    ctx.fillStyle = SC.muted; ctx.font = `500 22px ${SANS}`; ctx.textAlign = 'right'; ctx.fillText('Public X data · not financial advice', W - 48, H - 30);
    return canvas.toDataURL('image/png');
  }
  async function share(text, card) {
    const message = shareText(text);
    let png = '';
    try { png = card ? await drawCard(card) : ''; } catch { png = ''; }
    if (/^data:image\/png;base64,[A-Za-z0-9+/=]+$/.test(png)) await native('social_share_image', { text: message, png_base64: png.slice(22) });
    else await native('share', { text: message });
  }
  function shareButton(id, label, text, handles = [], card = null) {
    if (!feed || feed.sample || handles.some(h => !HANDLE.test(String(h || '')))) return '';
    const button = element('button', { class: 'text-button social-share', id, type: 'button', 'aria-label': `${label}: picture and text`, onclick: () => run(button, () => share(text, card)) }, icon('share'), label);
    return button;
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
        element('button', { class: 'text-button', text: 'Hide this account', onclick: () => { hide(handle); toast(`@${handle} is hidden on this phone.`); try { if ($('modal').open && $('modal').querySelector('.social-profile')) $('modal').close(); } catch { } draw(); } })));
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
  function chart(values, dayList, key = 'posts') {
    const series = (values || []).map(Number), n = series.length;
    if (!n) return element('p', { class: 'card-note', text: 'No history yet.' });
    const W = 320, H = 90, max = Math.max(1, ...series), bw = W / n;
    const ns = 'http://www.w3.org/2000/svg', svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', `0 0 ${W} ${H}`); svg.setAttribute('class', 'social-chart'); svg.setAttribute('role', 'img');
    svg.setAttribute('aria-label', `${(METRICS.find(m => m[0] === key) || METRICS[0])[1]} per day, ${dayList?.[0] || ''} to ${dayList?.[n - 1] || ''}`);
    const bars = series.map((v, i) => { const h = Math.max(v ? 2 : 0, Math.round(v * (H - 4) / max)); const r = document.createElementNS(ns, 'rect');
      r.setAttribute('x', (i * bw + 0.5).toFixed(1)); r.setAttribute('y', String(H - h)); r.setAttribute('width', Math.max(1, bw - 1).toFixed(1)); r.setAttribute('height', String(h));
      // A full-height, invisible target behind each bar so a short bar is as easy to touch as a tall one.
      const hit = document.createElementNS(ns, 'rect'); hit.setAttribute('class', 'social-chart-hit'); hit.setAttribute('x', (i * bw).toFixed(1)); hit.setAttribute('y', '0'); hit.setAttribute('width', bw.toFixed(1)); hit.setAttribute('height', String(H));
      const title = document.createElementNS(ns, 'title'); title.textContent = `${dayList?.[i] || ''} · ${count(key, v)}`; r.append(title);
      svg.append(hit, r); return r; });
    const value = element('p', { class: 'card-note social-day-value', id: 'social-day-value', 'aria-live': 'polite' });
    const hint = () => { value.replaceChildren(document.createTextNode('Touch and slide along the bars to see each day’s number.')); value.classList.remove('on'); };
    let shown = -1;
    const show = (i) => {
      if (i === shown) return; shown = i; bars.forEach((b, k) => b.classList.toggle('on', k === i));
      if (i < 0) return hint();
      value.replaceChildren(element('span', { class: 'social-day-date', text: dayList?.[i] || '' }), document.createTextNode(' · '), element('strong', { class: 'social-day-count', text: count(key, series[i]) }));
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

  // ---- helpers over the feed ----
  const influence = (v) => Number.isFinite(Number(v?.influence)) && v.influence != null ? Number(v.influence)
    : Math.round((+v.likes || 0) + 2 * (+v.reposts || 0) + 2 * (+v.quotes || 0) + 1.5 * (+v.replies || 0) + 3 * (+v.posts || 0));
  const valueOf = (v, k) => k === 'influence' ? influence(v) : Number(v?.[k] || 0);
  const voices = () => (Array.isArray(feed?.voices) ? feed.voices : []).filter(v => v?.handle && !isHidden(v.handle));
  const ranked = (k) => voices().slice().sort((a, b) => valueOf(b, k) - valueOf(a, k));
  const choices = (pairs, current, attr, pick) => element('div', { class: 'social-chips', role: 'group' }, ...pairs.map(([key, label]) =>
    element('button', { class: key === current ? 'active' : '', 'aria-pressed': String(key === current), [attr]: key, type: 'button', text: label, onclick: () => { if (key !== current) pick(key); } })));
  const eyebrow = (text) => element('span', { class: 'eyebrow', text });

  function showProfile(handle) {
    const list = ranked('influence'), i = list.findIndex(v => v.handle === handle), v = list[i];
    if (!v) return;
    const stat = (k, label) => element('div', { class: 'social-stat' }, element('strong', { text: num(valueOf(v, k)) }), element('span', { text: label }));
    const posts = (Array.isArray(v.top) ? v.top : []).filter(allowed).slice(0, 3);
    modal(clean(v.name || v.handle), [element('div', { class: 'social-profile', id: 'social-profile' },
      element('p', { class: 'muted', id: 'social-profile-rank', text: `@${v.handle} · #${i + 1} of ${list.length} voices · ${windowText()}` }),
      element('div', { class: 'card social-totals' }, stat('posts', 'Posts'), stat('likes', 'Likes'), stat('reposts', 'Reposts'), stat('replies', 'Replies'), stat('influence', 'Influence')),
      Array.isArray(v.days) ? heat(v.days) : '',
      ...posts.map(p => postCard(v.handle, v.name, p)),
      element('div', { class: 'social-actions' },
        element('button', { class: 'outline-button', id: 'social-profile-x', text: 'Open on X ↗', onclick: () => openLink(xLink(v.handle)) }),
        shareButton('social-share-rank', 'Share rank', `@${v.handle} is #${i + 1} of ${list.length} $NOID voices on X in ${windowText()}. Ranked on Parano1d World.`, [v.handle],
          { kind: 'voice', pill: `#${i + 1} OF ${list.length} · ${windowLabel()}`, v, number: influence(v), caption: `influence · ${(influence(v) / (list.reduce((s, x) => s + influence(x), 0) || 1) * 100).toFixed(1)}% of all $NOID talk`, days: v.days || feed?.daily?.posts }),
        element('button', { class: 'text-button', text: 'Hide this account', onclick: () => { hide(v.handle); toast(`@${v.handle} is hidden on this phone.`); $('modal').close(); draw(); } })))], 'SOCIAL');
  }
  function voiceRow(v, i, k) {
    return element('button', { class: 'social-voice', type: 'button', 'data-handle': v.handle, onclick: () => showProfile(v.handle) },
      element('div', { class: 'social-voice-head' }, element('span', { class: 'social-rank', text: String(i + 1) }),
        element('span', { class: 'social-voice-name' }, element('strong', { text: clean(v.name || v.handle) }), element('span', { class: 'muted', text: ` @${v.handle}` })),
        element('span', { class: 'social-voice-value', text: count(k, valueOf(v, k)) })),
      element('div', { class: 'social-counts muted' }, element('span', { text: count('posts', v.posts) }), element('span', { text: count('likes', v.likes) }), element('span', { text: count('reposts', v.reposts) })),
      Array.isArray(v.days) ? heat(v.days) : '');
  }

  // ---- sections ----
  function overview(f) {
    const parts = [], t = f.totals || {}, p = f.previous || {};
    const stat = (key, label) => element('div', { class: 'social-stat' }, element('strong', { text: num(t[key]) }), element('span', { text: label }),
      element('small', { class: 'muted', text: f.previous ? delta(t[key], p[key]) : '' }));
    parts.push(element('div', { class: 'card social-totals', id: 'social-totals' }, stat('posts', 'Posts'), stat('likes', 'Likes'), stat('reposts', 'Reposts'), stat('voices', 'Voices')));
    const series = f.daily?.[metric] || [];
    parts.push(element('div', { class: 'card', id: 'social-daily' }, choices(METRICS, metric, 'data-metric', (k) => { metric = k; draw(); }),
      chart(series, f.dayList || f.days, metric)));
    const list = ranked('influence'), lead = list[0];
    if (lead) {
      const all = list.reduce((s, v) => s + influence(v), 0) || 1, pct = (influence(lead) / all * 100).toFixed(1);
      parts.push(eyebrow('TOP INFLUENCER'), element('div', { class: 'card social-lead', id: 'social-top-voice' },
        element('button', { class: 'social-lead-who', type: 'button', onclick: () => showProfile(lead.handle) },
          element('strong', { text: clean(lead.name || lead.handle) }), element('span', { class: 'muted', text: ` @${lead.handle}` })),
        element('p', { class: 'social-lead-number' }, element('strong', { text: num(influence(lead)) }), element('span', { class: 'muted', text: ` influence · ${pct}% of all` })),
        element('div', { class: 'social-actions' }, element('button', { class: 'text-button', text: 'Profile', onclick: () => showProfile(lead.handle) }),
          shareButton('social-share-top-voice', 'Share', `Top $NOID influencer on X in ${windowText()}: @${lead.handle}, ${pct}% of all influence. Ranked on Parano1d World.`, [lead.handle],
            { kind: 'voice', pill: `#1 INFLUENCER · ${windowLabel()}`, v: lead, number: influence(lead), caption: `influence · ${pct}% of all $NOID talk`, days: f.daily?.posts }))));
    }
    const top = (Array.isArray(f.topPosts) ? f.topPosts : []).filter(x => x?.handle && !isHidden(x.handle) && allowed(x));
    if (top.length) {
      const first = top[0], inter = ['likes', 'reposts', 'replies', 'quotes'].reduce((s, k) => s + (+first[k] || 0), 0);
      parts.push(element('div', { class: 'social-eyebrow-row' }, eyebrow('MOST REPOSTED'),
        shareButton('social-share-top-post', 'Share', `Top $NOID post on X in ${windowText()}: by @${first.handle}, ${num(inter)} interactions. On Parano1d World Social Pulse.`, [first.handle],
          { kind: 'post', pill: `TOP POST · ${windowLabel()}`, v: first, text: first.text, number: inter })));
      top.slice(0, 3).forEach(post => parts.push(postCard(post.handle, post.name, post)));
    }
    const featured = (Array.isArray(f.featured) ? f.featured : []).filter(a => a?.handle && !isHidden(a.handle));
    if (featured.length) {
      parts.push(eyebrow('TRACKED ACCOUNTS'));
      for (const a of featured) {
        const posts = (Array.isArray(a.posts) ? a.posts : []).filter(allowed).slice(0, 3);
        parts.push(element('div', { class: 'social-account' }, element('strong', { text: clean(a.name || a.handle) }), element('span', { class: 'muted', text: ` @${a.handle}` })));
        if (!posts.length) parts.push(element('p', { class: 'card-note', text: 'No recent posts.' }));
        posts.forEach(post => parts.push(postCard(a.handle, a.name, post)));
      }
    }
    const fresh = (Array.isArray(f.newVoices) ? f.newVoices : []).filter(v => v?.handle && !isHidden(v.handle)).slice(0, 8);
    if (fresh.length) {
      parts.push(eyebrow('NEW VOICES'), element('div', { class: 'card social-new', id: 'social-new-voices' },
        Number(f.newCount) ? element('p', { class: 'card-note', text: `${num(f.newCount)} first-time voices in ${windowText()}` }) : '',
        ...fresh.map(v => element('button', { class: 'social-new-row', type: 'button', onclick: () => openLink(xLink(v.handle, v.id)) },
          element('strong', { text: clean(v.name || v.handle) }), element('span', { class: 'muted', text: ` @${v.handle}` }), element('small', { class: 'muted', text: when(v.firstAt) })))));
    }
    if (!f.sample) {
      const top3 = list.slice(0, 3).filter(v => HANDLE.test(v.handle));
      parts.push(element('div', { class: 'social-actions social-share-row' },
        shareButton('social-share-trends', 'Share these trends', `$NOID on X in ${windowText()}: ${num(t.posts)} posts, ${num(t.likes)} likes, ${num(t.reposts)} reposts. Social Pulse on Parano1d World.`, [],
          { kind: 'trends', pill: `SOCIAL PULSE · ${windowLabel()}`, v: t, number: t.posts, caption: 'posts', days: f.daily?.posts }),
        top3.length ? shareButton('social-share-top3', 'Share top influencers', `Top $NOID voices on X in ${windowText()}: ${top3.map((v, i) => `${i + 1}. @${v.handle}`).join(' ')}. Ranked on Parano1d World.`, top3.map(v => v.handle),
          { kind: 'top3', pill: `TOP ${top3.length} · ${windowLabel()}`, list: top3 }) : ''));
    }
    return parts;
  }
  function voicesSection() {
    const list = ranked(rank);
    if (!list.length) return [element('p', { class: 'card-note', text: 'No voices in this period yet.' })];
    return [choices(RANKS, rank, 'data-rank', (k) => { rank = k; draw(); }),
      element('div', { class: 'card social-voices', id: 'social-voices' }, ...list.slice(0, 50).map((v, i) => voiceRow(v, i, rank)))];
  }
  function compareSection() {
    const list = ranked('influence');
    if (list.length < 2) return [element('p', { class: 'card-note', text: 'Two voices are needed to compare.' })];
    if (!list.some(v => v.handle === cmpA)) cmpA = list[0].handle;
    if (!list.some(v => v.handle === cmpB) || cmpB === cmpA) cmpB = list.find(v => v.handle !== cmpA).handle;
    const a = list.find(v => v.handle === cmpA), b = list.find(v => v.handle === cmpB);
    const pick = (id, current, other, set) => {
      const sel = element('select', { id, 'aria-label': id.endsWith('a') ? 'First voice' : 'Second voice' }, ...list.filter(v => v.handle !== other).map(v => element('option', { value: v.handle, text: `${clean(v.name || v.handle)} (@${v.handle})` })));
      sel.value = current; sel.addEventListener('change', () => { set(sel.value); draw(); }); return sel;
    };
    const row = (k, label) => {
      const x = valueOf(a, k), y = valueOf(b, k), m = Math.max(1, x, y);
      return element('div', { class: 'social-vs-row', 'data-row': k },
        element('span', { class: `social-vs-n${x > y ? ' win' : ''}`, text: num(x) }),
        element('span', { class: 'social-vs-bars' }, element('i', { class: 'l', style: `width:${(x / m * 50).toFixed(1)}%` }), element('i', { class: 'r', style: `width:${(y / m * 50).toFixed(1)}%` })),
        element('span', { class: `social-vs-n${y > x ? ' win' : ''}`, text: num(y) }), element('small', { class: 'muted social-vs-label', text: label }));
    };
    return [element('div', { class: 'card social-compare', id: 'social-compare' },
      element('div', { class: 'social-vs-pick' }, pick('social-cmp-a', cmpA, cmpB, (h) => { cmpA = h; }), element('span', { class: 'social-vs', text: 'vs' }), pick('social-cmp-b', cmpB, cmpA, (h) => { cmpB = h; })),
      row('posts', 'Posts'), row('likes', 'Likes'), row('reposts', 'Reposts'), row('replies', 'Replies'), row('influence', 'Influence'),
      element('div', { class: 'social-actions' }, shareButton('social-share-matchup', 'Share matchup',
        `$NOID head to head on X in ${windowText()}: @${a.handle} ${num(influence(a))} vs @${b.handle} ${num(influence(b))} influence. On Parano1d World.`, [a.handle, b.handle],
        { kind: 'vs', pill: `HEAD TO HEAD · ${windowLabel()}`, pair: [a, b] })))];
  }
  function postsSection(f) {
    const pool = postsMode === 'latest' ? f.feed?.latest : (f.feed?.top || f.topPosts);
    const list = (Array.isArray(pool) ? pool : []).filter(x => x?.handle && !isHidden(x.handle) && allowed(x)).slice(0, 40);
    return [choices([['top', 'Top'], ['latest', 'Latest']], postsMode, 'data-posts', (k) => { postsMode = k; draw(); }),
      ...(list.length ? list.map(p => postCard(p.handle, p.name, p)) : [element('p', { class: 'card-note', text: 'No posts in this period yet.' })])];
  }
  function analyticsSection(f) {
    const parts = [];
    const topics = (Array.isArray(f.topics) ? f.topics : []).filter(t => t?.tag && !OFFENSIVE.test(String(t.tag))).slice(0, 16);
    parts.push(eyebrow('TOPICS THIS WEEK'));
    if (!topics.length) parts.push(element('p', { class: 'card-note', text: 'No other tags or accounts mentioned with $NOID in this period yet.' }));
    else parts.push(element('div', { class: 'card social-topics', id: 'social-topics' }, element('p', { class: 'card-note', text: 'Mentioned with $NOID: this week against last week.' }),
      ...topics.map(t => {
        const d = (+t.thisWeek || 0) - (+t.lastWeek || 0), tag = String(t.tag);
        const url = tag.startsWith('@') && HANDLE.test(tag.slice(1)) ? xLink(tag.slice(1)) : `https://x.com/search?q=${encodeURIComponent(tag)}`;
        return element('button', { class: 'social-topic', type: 'button', 'data-tag': tag, onclick: () => openLink(url) },
          element('strong', { text: clean(tag) }), element('span', { class: 'muted', text: ` ${num(t.thisWeek)} · last week ${num(t.lastWeek)}` }),
          element('span', { class: `social-trend ${d > 0 ? 'up' : d < 0 ? 'down' : ''}`, text: d > 0 ? `↑ ${d}` : d < 0 ? `↓ ${-d}` : '=' }));
      })));
    const clock = Array.isArray(f.clock) && f.clock.length === 7 ? f.clock.map(r => Array.isArray(r) ? r.slice(0, 24).map(Number) : []) : null;
    parts.push(eyebrow('WHEN PEOPLE POST'));
    if (!clock) parts.push(element('p', { class: 'card-note', text: 'No posting hours yet.' }));
    else {
      const max = Math.max(1, ...clock.flat());
      const line = element('p', { class: 'card-note social-hour-value', id: 'social-hour-value', 'aria-live': 'polite',
        text: hour ? `${DAYS[hour[0]]} ${String(hour[1]).padStart(2, '0')}:00 UTC · ${count('posts', clock[hour[0]][hour[1]] || 0)}` : 'Tap an hour to see its number. Times are UTC.' });
      const grid = element('div', { class: 'social-hours', id: 'social-hours', role: 'grid', 'aria-label': 'Posts by weekday and UTC hour' },
        element('span'), ...Array.from({ length: 24 }, (_, h) => element('span', { class: 'social-hour-label muted', text: h % 6 === 0 ? String(h).padStart(2, '0') : '' })));
      clock.forEach((row, d) => {
        grid.append(element('span', { class: 'social-hour-label muted', text: DAYS[d] }));
        for (let h = 0; h < 24; h++) {
          const v = row[h] || 0, lvl = v ? Math.min(4, 1 + Math.floor(v / max * 3.999)) : 0;
          grid.append(element('button', { class: `social-hour h${lvl}${hour && hour[0] === d && hour[1] === h ? ' on' : ''}`, type: 'button', 'data-cell': `${d},${h}`,
            'aria-label': `${DAYS[d]} ${String(h).padStart(2, '0')}:00 UTC · ${count('posts', v)}`, onclick: () => { hour = [d, h]; draw(); } }));
        }
      });
      parts.push(element('div', { class: 'card' }, line, grid));
    }
    return parts;
  }
  function notices(f) {
    const parts = [];
    if (f?.paused) parts.push(`New posts paused (${String(f.paused).replace(/^Paused:\s*/i, '').replace(/\s*reached\.?$/i, '')})`);
    const since = String(f?.collectingSince || '').slice(0, 10);
    if (/^\d{4}-\d{2}-\d{2}$/.test(since)) parts.push(`Since ${since}`);
    if (f?.sample) parts.push('Sample data');
    if (stale) parts.push('Couldn’t refresh. Showing the last update.');
    return parts.length ? element('p', { class: `card-note social-notices${stale ? ' orange' : ''}`, id: 'social-notices', text: parts.join(' · ') }) : '';
  }
  function periodMenu() {
    const current = WINDOWS.find(w => w[0] === windowKey) || WINDOWS[1];
    const button = element('button', { class: 'social-period', id: 'social-period', type: 'button', 'aria-haspopup': 'true', 'aria-expanded': String(menuOpen),
      'aria-label': `Period: ${current[2]}`, onclick: () => { menuOpen = !menuOpen; draw(); } }, `${current[1]} ▾`);
    const menu = menuOpen ? element('div', { class: 'social-period-menu social-windows', role: 'menu' }, ...WINDOWS.map(([key, , label]) =>
      element('button', { class: key === windowKey ? 'active' : '', role: 'menuitemradio', 'aria-checked': String(key === windowKey), 'aria-pressed': String(key === windowKey), 'data-window': key, type: 'button', text: label,
        onclick: () => { menuOpen = false; if (windowKey === key) { draw(); return; } windowKey = key; feed = null; stale = false; hour = null; load(true); } }))) : '';
    return element('div', { class: 'social-period-wrap' }, button, menu);
  }
  function draw() {
    const panel = $('social-panel'); if (!panel || panel.hidden) return;
    const f = feed, hiddenSet = hidden();
    const head = element('div', { class: 'social-head' },
      element('div', { class: 'social-head-row' },
        element('div', {}, element('span', { class: 'eyebrow', text: 'SOCIAL' }), element('h2', { text: '$NOID on X' })), periodMenu()),
      notices(f),
      element('p', { class: 'card-note', id: 'social-not-advice', text: 'Community activity. Not advice.' }));
    const tabs = element('nav', { class: 'social-sections', id: 'social-sections', role: 'tablist', 'aria-label': 'Social sections' }, ...SECTIONS.map(([key, label]) =>
      element('button', { class: key === section ? 'active' : '', role: 'tab', 'aria-selected': String(key === section), 'data-section': key, type: 'button', text: label,
        onclick: () => { if (key === section) return; section = key; setPref('section', key); draw(); const p = $('social-panel'), s = $('social-sections'); if (p && s && p.scrollTop > s.offsetTop) p.scrollTop = s.offsetTop; } })));
    const parts = [head, tabs];
    if (loading && !f) parts.push(element('p', { class: 'card-note', text: 'Loading…' }));
    if (error) parts.push(element('div', { class: 'card' }, element('p', { class: 'card-note orange', id: 'social-error', text: error }),
      element('button', { class: 'outline-button', text: 'Try again', onclick: () => load(true) })));
    if (f) {
      const body = section === 'voices' ? voicesSection() : section === 'compare' ? compareSection() : section === 'posts' ? postsSection(f) : section === 'analytics' ? analyticsSection(f) : overview(f);
      parts.push(element('div', { class: 'social-section', id: `social-section-${section}` }, ...body));
      if (hiddenSet.size) parts.push(element('button', { class: 'text-button', id: 'social-unhide', text: `Show hidden accounts (${hiddenSet.size})`, onclick: () => { unhideAll(); draw(); } }));
      const updated = Date.parse(f.updatedAt);
      parts.push(element('p', { class: 'card-note muted', text: `${f.dataSource ? 'Public posts from X, collected by the Parano1d World gateway.' : ''}${isNaN(updated) ? '' : ` Updated ${when(f.updatedAt)}.`}` }));
    }
    parts.push(element('p', { class: 'card-note', id: 'social-contact' }, 'Questions, removal requests or a post to report: ',
      element('button', { class: 'text-button inline', text: SUPPORT, onclick: () => run(null, () => native('report_email', { subject: 'Social', body: '' })) })));
    panel.replaceChildren(element('div', { class: 'social-page' }, ...parts));
  }

  return { setup, render, load, clean, isHidden, hide, draw, shareUrl, shareText };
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
