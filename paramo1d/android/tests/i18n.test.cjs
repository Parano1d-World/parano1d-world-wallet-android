// Languages (Dec 2026, the design notes): English, Spanish, Simplified and
// Traditional Chinese, following the phone's language.
//  1. Every English string the app can show has all three translations (or is listed in i18n/untranslated.json).
//  2. Placeholders (%1$s…) match in every language.
//  3. The page in each language: the screens read in that language, people's own words stay as written,
//     English stays English, and nothing is cut off at a large font size. Screenshots go to target/courier-preview.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server } = require('./ui.test.cjs');
const harvest = require('./i18n-harvest.cjs');

const root = path.resolve(__dirname, '..');
const assets = path.join(root, 'app/src/main/assets');
const table = lang => JSON.parse(fs.readFileSync(path.join(assets, `i18n/${lang}.json`), 'utf8'));
const LANGS = { es: 'es-ES', 'zh-Hans': 'zh-CN', 'zh-Hant': 'zh-TW' };
const output = path.resolve(root, '../target/courier-preview');

(async () => {
  const checks = [];
  // 1 and 2: the tables.
  const kept = new Set(JSON.parse(fs.readFileSync(path.join(assets, 'i18n/untranslated.json'), 'utf8')));
  const tables = Object.fromEntries(Object.keys(LANGS).map(l => [l, table(l)]));
  const found = new Map();
  for (const [name, strings] of [['page', harvest.page(assets)], ['java', harvest.java(path.join(root, 'app/src/main/java'))],
    ['car', fs.existsSync(path.join(root, 'app/src/car/java')) ? harvest.java(path.join(root, 'app/src/car/java')) : new Map()],
    ['wear', harvest.kotlin(path.join(root, 'wear/src/main/java'))]])
    for (const [s, files] of strings) { const k = harvest.base(s); if (k && !found.has(k)) found.set(k, `${name}:${[...files][0]}`); }
  const missing = [...found].filter(([k]) => !kept.has(k) && Object.values(tables).some(t => !(k in t)));
  assert.deepEqual(missing.map(([k, where]) => `${where}: ${k}`), [], 'English text without a translation');
  const slots = s => [...new Set(s.match(/%\d+\$s/g) || [])].sort().join(',');
  for (const [lang, t] of Object.entries(tables)) {
    assert.equal(Object.keys(t).length, Object.keys(tables.es).length, `${lang} has a different number of strings`);
    for (const [k, v] of Object.entries(t)) assert.equal(slots(v), slots(k), `${lang} placeholders differ for: ${k}`);
  }
  // The watch ships the part of the tables it uses, word for word the same.
  for (const lang of Object.keys(LANGS)) {
    const file = path.join(root, `wear/src/main/assets/i18n/${lang}.json`);
    if (!fs.existsSync(file)) continue;
    for (const [k, v] of Object.entries(JSON.parse(fs.readFileSync(file, 'utf8')))) assert.equal(v, tables[lang][k], `watch ${lang} differs for: ${k}`);
  }
  checks.push(`tables: ${found.size} strings found, ${Object.keys(tables.es).length} translated in each language, ${kept.size} kept in English`);

  // 3: the page.
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking'] });
  const errors = [];
  fs.mkdirSync(output, { recursive: true });
  const open = async (locale, zoom) => {
    const context = await browser.newContext({ locale, viewport: { width: 390, height: 844 } });
    const page = await context.newPage();
    page.on('pageerror', e => errors.push(`${locale}: ${e.message}`));
    await page.addInitScript(() => { window.testKeepHome = true; });
    await bridge(page);
    await page.addInitScript(() => { // the move screen's own state (move.test.cjs covers the flow itself)
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded);
        if (r.op === 'move_state') return queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: { stage: 'idle', role: '', transport: '', code: '', error: '', has_wallet: true, watch_only: false, wifi: true } }));
        return base(id, encoded);
      };
    });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof window.render === 'function' && document.querySelector('#wallet-panel'));
    await page.waitForTimeout(400);
    if (zoom) await page.evaluate(z => { document.documentElement.style.zoom = String(z); }, zoom);
    return page;
  };
  const bodyText = page => page.evaluate(() => document.body.innerText);
  const clipped = page => page.evaluate(() => {
    const out = [];
    for (const el of document.querySelectorAll('body *')) {
      const cs = getComputedStyle(el), r = el.getBoundingClientRect();
      if (r.width <= 2 || cs.display === 'none' || cs.visibility === 'hidden' || el.closest('[hidden],svg,.sr-only,.paranoid-label,.conversation-row,.account-chip')) continue; // 1 px boxes are read-aloud-only text
      if (![...el.childNodes].some(n => n.nodeType === 3 && /\S/.test(n.nodeValue))) continue;
      if ((cs.overflow !== 'visible' || cs.textOverflow === 'ellipsis') && el.scrollWidth > el.clientWidth + 2) out.push(el.textContent.trim().slice(0, 60));
    }
    return out;
  });
  // Text that sits on top of other text (a title running under a switch label, say).
  const overlaps = page => page.evaluate(() => {
    const boxes = [];
    for (const el of document.querySelectorAll('strong,span,p,small,button,label,h1,h2,h3')) {
      const cs = getComputedStyle(el), r = el.getBoundingClientRect();
      if (r.width <= 2 || r.height <= 2 || cs.visibility === 'hidden' || el.closest('[hidden],.sr-only,.paranoid-label,svg,dialog:not([open])')) continue;
      if (![...el.childNodes].some(n => n.nodeType === 3 && /\S/.test(n.nodeValue))) continue;
      let layer = null; // bars that stay put while the page scrolls under them are a layer of their own
      for (let p = el; p && p !== document.body; p = p.parentElement) { const pos = getComputedStyle(p).position; if (pos === 'fixed' || pos === 'sticky') { layer = p; break; } }
      const range = document.createRange(); range.selectNodeContents(el);
      for (const box of range.getClientRects()) if (box.width > 2 && box.height > 2) boxes.push({ el, box, layer });
    }
    const out = [];
    for (let i = 0; i < boxes.length; i++) for (let j = i + 1; j < boxes.length; j++) {
      const a = boxes[i], b = boxes[j];
      if (a.el.contains(b.el) || b.el.contains(a.el) || a.layer !== b.layer) continue;
      const x = Math.min(a.box.right, b.box.right) - Math.max(a.box.left, b.box.left), y = Math.min(a.box.bottom, b.box.bottom) - Math.max(a.box.top, b.box.top);
      if (x > 4 && y > 4) out.push(`${a.el.textContent.trim().slice(0, 30)} / ${b.el.textContent.trim().slice(0, 30)}`);
    }
    return out;
  });
  const screens = [['home', null], ['nfts', p => p.evaluate(() => selectTab('nfts'))], ['chat', p => p.evaluate(() => selectTab('groups'))],
    ['settings', p => p.evaluate(() => showSettings())], ['security', p => p.evaluate(() => openSettingsPage('security'))],
    ['privacy', p => p.evaluate(() => openSettingsPage('privacy'))], ['move', p => p.evaluate(() => DeviceMoveUI.open())]];

  // English is unchanged.
  const en = await open('en-US');
  assert.equal(await en.evaluate(() => document.documentElement.lang), 'en');
  assert.match(await bodyText(en), /Update balance/);
  await en.evaluate(() => showSettings());
  assert.match(await bodyText(en), /Move or sync devices/);
  checks.push('English: unchanged');

  const expect = {
    es: { home: /Actualizar saldo/, settings: /Mover o sincronizar dispositivos/, move: /Obtener billeteras de mi otro dispositivo/, heading: 'AJUSTES' },
    'zh-Hans': { home: /更新余额/, settings: /迁移或同步设备/, move: /从我的另一台设备获取钱包/, heading: '设置' },
    'zh-Hant': { home: /更新餘額/, settings: /搬移或同步裝置/, move: /從我的另一台裝置取得錢包/, heading: '設定' },
  };
  for (const [lang, locale] of Object.entries(LANGS)) {
    const page = await open(locale);
    assert.equal(await page.evaluate(() => document.documentElement.lang), lang);
    assert.match(await bodyText(page), expect[lang].home);
    // Someone's own words stay as they wrote them: Bob's community message.
    await page.evaluate(() => selectTab('groups')); await page.waitForTimeout(250);
    assert.match(await bodyText(page), /Good morning, everyone\. Who is building today\?/);
    await page.evaluate(() => showSettings()); await page.waitForTimeout(250);
    assert.match(await bodyText(page), expect[lang].settings);
    await page.evaluate(() => DeviceMoveUI.open()); await page.waitForTimeout(250);
    assert.match(await page.locator('#move-view').innerText(), expect[lang].move);
    // Code-built text: a template with a number, and an accessibility label.
    assert.equal(await page.evaluate(() => P1WI18N.t('SETTINGS')), expect[lang].heading);
    assert.notEqual(await page.evaluate(() => P1WI18N.t('Verified at block 322,100.')), 'Verified at block 322,100.');
    assert.equal(await page.evaluate(() => P1WI18N.t('o1qxyfixture · 12.500000 NOID')), 'o1qxyfixture · 12.500000 NOID');
    await page.context().close();

    // Largest standard font size (130 %): nothing cut off, nothing on top of other text; screenshots for review.
    const big = await open(locale, 1.3);
    for (const [name, go] of screens) {
      if (go) { await go(big); await big.waitForTimeout(300); }
      const cut = await clipped(big), on = await overlaps(big);
      assert.deepEqual(cut, [], `${lang} ${name}: text cut off`);
      assert.deepEqual(on, [], `${lang} ${name}: text on top of other text`);
      await big.screenshot({ path: path.join(output, `i18n-${lang}-${name}.png`) });
    }
    await big.context().close();
    checks.push(`${lang}: screens translated, own words kept, nothing cut off at 130 %`);
  }
  await browser.close(); server.close();
  assert.deepEqual(errors, []);
  console.log(checks.map(c => 'ok ' + c).join('\n'));
  console.log(`i18n: ${checks.length} checks passed`);
})().catch(e => { console.error(e); process.exit(1); });
