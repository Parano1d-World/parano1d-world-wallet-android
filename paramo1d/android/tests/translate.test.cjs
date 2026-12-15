// iOS 221 Translate, Android: the WebView's built-in on-device translator where it exists, otherwise the app's own
// on-device engine on Mozilla's open models (owner, 10 Dec). Message text is never sent anywhere; only a language
// download, after the person agrees.
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

async function page(browser, errors, init) {
  const p = await browser.newPage({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 1 });
  p.on('pageerror', e => errors.push(e.message));
  await bridge(p);
  if (init) await p.addInitScript(init);
  await p.goto(`http://127.0.0.1:${server.address().port}/`);
  await p.locator('#message-hello').waitFor();
  return p;
}
(async () => {
  await fs.mkdir(output, { recursive: true });
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] }); // no calls to Google during tests
  const errors = [], checks = [];
  try {
    // No built-in translator: the app's own engine. The language files are offered once, with their size, and nothing
    // is downloaded until Download; message text never leaves the page.
    const local = await page(browser, errors, () => {
      delete window.Translator; delete window.LanguageDetector;
      window.outside = [];
      const f = window.fetch; window.fetch = (...a) => { const u = String(a[0]?.url || a[0]); if (!u.startsWith(location.origin) && !u.startsWith('/')) window.outside.push(u); return f(...a); };
    });
    await local.waitForFunction(() => !!window.LocalTranslate);
    await local.evaluate(() => {
      window.tCalls = []; window.tDetect = { language: 'es', confidence: 0.9 }; let installed = {};
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      const reply = (id, r) => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(r)) }));
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded);
        if (!r.op.startsWith('translate_')) return base(id, encoded);
        window.tCalls.push(r);
        if (r.op === 'translate_detect') return reply(id, window.tDetect);
        if (r.op === 'translate_languages') return reply(id, { from: ['es', 'de', 'en'], to: ['en', 'en', 'es'], installed });
        if (r.op === 'translate_plan') { const pair = r.from + '_' + String(r.to).split('-')[0]; return reply(id, { from: r.from, to: String(r.to).split('-')[0], route: [pair], missing: installed[pair] ? [] : [pair], bytes: 37000000, installed }); }
        if (r.op === 'translate_download') { installed = { ...installed, [r.from + '_' + String(r.to).split('-')[0]]: { model: { size: 31561787 }, lex: { size: 4636248 }, vocab: { size: 816054 } } }; return reply(id, { installed }); }
        if (r.op === 'translate_remove') { installed = {}; return reply(id, { installed }); }
      };
      window.LocalTranslate.translate = async (text, from, to, inst) => `[local ${from}>${to}] ${text}`;
    });
    assert.equal(await local.locator('#message-hello .translate-button').count(), 1, 'a Translate button without a built-in translator');
    await local.click('#message-hello .translate-button');
    await local.locator('#message-hello .translate-offer').waitFor();
    const offer = await local.locator('#message-hello .message-translation').innerText();
    assert.match(offer, /Spanish → English needs a one-time download of 37 MB from parano1dworld\.com/);
    assert.match(offer, /Your messages are never sent anywhere/);
    assert.equal((await local.evaluate(() => window.tCalls.filter(c => c.op === 'translate_download').length)), 0, 'nothing downloads before Download');
    await local.getByRole('button', { name: 'Not now' }).click();
    assert.equal(await local.locator('#message-hello .message-translation').count(), 0);
    await local.click('#message-hello .translate-button');
    await local.getByRole('button', { name: /Download \(37 MB\)/ }).click();
    await local.locator('#message-hello .message-translation .message-text').waitFor();
    assert.match(await local.locator('#message-hello .message-translation').innerText(), /Translated on this phone\s+\[local es>en\] Good morning, everyone\./);
    // Second time: no offer, straight to the translation.
    await local.evaluate(() => document.querySelector('#message-hello .message-translation')?.remove());
    await local.click('#message-hello .translate-button');
    await local.locator('#message-hello .message-translation .message-text').waitFor();
    assert.equal(await local.evaluate(() => window.tCalls.filter(c => c.op === 'translate_download').length), 1);
    // Unknown language: the person picks it.
    await local.evaluate(() => { window.tDetect = {}; document.querySelector('#message-hello .message-translation')?.remove(); });
    await local.click('#message-hello .translate-button');
    await local.locator('#message-hello .translate-pick').selectOption('es');
    await local.locator('#message-hello .message-translation .message-text').waitFor();
    assert.equal(await local.evaluate(() => window.tCalls.find(c => c.op === 'translate_detect')?.text), 'Good morning, everyone. Who is building today?', 'the text is only given to the on-phone detector');
    // Chat storage shows how much room the downloaded languages take, and removes them (11 Dec).
    await local.locator('#settings-button').click();
    await local.locator('#modal-content .settings-row', { hasText: 'Chat' }).first().click();
    await local.getByRole('button', { name: /^Chat storage/ }).click();
    await local.locator('#storage-languages-remove').waitFor();
    assert.match(await local.locator('#storage-languages').innerText(), /Translation languages on this phone: 35\.3 MB/);
    await local.locator('#storage-languages-remove').click();
    await local.locator('#storage-languages').waitFor({ state: 'hidden' });
    assert.equal(await local.evaluate(() => window.tCalls.filter(c => c.op === 'translate_remove').length), 1);
    await local.evaluate(() => document.getElementById('modal').close());
    await local.evaluate(() => { window.tDetect = { language: 'es', confidence: 0.9 }; document.querySelector('#message-hello .message-translation')?.remove(); });
    await local.click('#message-hello .translate-button');
    await local.locator('#message-hello .translate-offer').waitFor();
    checks.push('downloaded languages: size shown in Chat storage, Remove deletes them, the next translation offers the download again');
    assert.deepEqual(await local.evaluate(() => window.outside), [], 'nothing sent to an outside service');
    await local.close();
    checks.push('no built-in translator: the app\'s own engine; a one-time download offered with its size, nothing before Download, then offline; unknown language picked by the person; no outside requests');

    const tr = await page(browser, errors, () => {
      window.LanguageDetector = { create: async () => ({ detect: async () => [{ detectedLanguage: 'es', confidence: 0.9 }] }) };
      window.Translator = { availability: async () => 'available', create: async o => ({ translate: async t => `[${o.sourceLanguage}>${o.targetLanguage}] ${t}` }) };
      window.outside = [];
      const f = window.fetch; window.fetch = (...a) => { const u = String(a[0]?.url || a[0]); if (!u.startsWith(location.origin) && !u.startsWith('/')) window.outside.push(u); return f(...a); };
      const x = XMLHttpRequest.prototype.open; XMLHttpRequest.prototype.open = function (m, u, ...r) { if (/^https?:/.test(u) && !String(u).startsWith(location.origin)) window.outside.push(u); return x.call(this, m, u, ...r); };
    });
    await tr.click('#message-hello .translate-button');
    await tr.locator('#message-hello .message-translation .message-text').waitFor();
    assert.match(await tr.locator('#message-hello .message-translation').innerText(), /Translated on this phone\s+\[es>en\] Good morning, everyone\./);
    assert.equal(await tr.locator('#message-payment .translate-button').count(), 0, 'not on payment cards');
    assert.equal(await tr.locator('.message.mine .translate-button').count(), 0, 'not on my own messages');
    await tr.screenshot({ path: path.join(output, 'chat-translate.png') });
    // Long-press menu item does the same.
    await tr.evaluate(() => document.querySelector('#message-hello .message-translation')?.remove());
    await tr.locator('#message-hello .message-text').first().click({ button: 'right' });
    await tr.locator('.message-menu-actions').getByRole('button', { name: 'Translate' }).click();
    await tr.locator('#message-hello .message-translation .message-text').waitFor();
    // Same language: a short note, no request anywhere.
    await tr.evaluate(() => { window.LanguageDetector = { create: async () => ({ detect: async () => [{ detectedLanguage: 'en' }] }) }; });
    await tr.click('#message-hello .translate-button');
    await tr.getByText('This message is already in your language.').waitFor();
    assert.deepEqual(await tr.evaluate(() => window.outside), [], 'nothing sent to an outside service');
    await tr.close();
    checks.push('built-in translator: Translate on received text (footer and long-press menu), shown under the message, same-language note, no outside requests');
    assert.deepEqual(errors, []);
    console.log(JSON.stringify({ ok: true, checks }, null, 1));
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; server.close(); });
