// iOS 221 Translate, Android: the WebView's built-in on-device translator only (owner, 30 Nov: no outside services,
// no MyMemory). Without a built-in translator there is no Translate button.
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
    const none = await page(browser, errors, () => { delete window.Translator; delete window.LanguageDetector; });
    assert.equal(await none.locator('.translate-button').count(), 0, 'no built-in translator: no Translate button');
    await none.locator('#message-hello .message-text').click({ button: 'right' });
    await none.locator('.message-menu-actions').waitFor();
    assert.equal(await none.locator('.message-menu-actions').getByRole('button', { name: 'Translate' }).count(), 0);
    await none.close();
    checks.push('no built-in translator: no Translate button or menu item');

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
