// 15 Dec (owner, the design notes): a NOID | USD switch on the Send amount.
// Typing dollars shows the NOID it makes; the NOID amount (6 decimals) is what goes to review and is signed.
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const TO = 'o1nlk24kspy066fhe68kukqmjv6du082utgsld48ns74mp9ar7f8dq3cndeu';
(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 320, height: 720 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await bridge(page);
    await page.addInitScript(() => {
      window.testKeepHome = true; window.testCalls = [];
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      window.Paramo1d.request = (id, encoded) => { const r = JSON.parse(encoded); window.testCalls.push(r); return base(id, encoded); };
    });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.evaluate(() => { testState.chain = { ...(testState.chain || {}), height: 300000, balance: '100.000000', checked_at_ms: Date.now() }; testState.backup_saved = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState)));
      usdQuote = { usd: '0.5', updated_ms: Date.now(), fetched: Date.now() }; });

    for (const layout of ['quick', 'standard']) {
      await page.evaluate((l) => { localStorage.setItem('send.layout.v2', l); showSend({ paymentLink: true, to: 'o1nlk24kspy066fhe68kukqmjv6du082utgsld48ns74mp9ar7f8dq3cndeu', amount: '' }); }, layout);
      await page.locator('#send-unit-usd').waitFor();
      const amount = page.locator(layout === 'quick' ? '.quick-amount' : '#modal input[inputmode="decimal"]').first();
      await amount.fill('2');
      assert.match(await page.locator('#send-usd-line').innerText(), /^≈ \$1\.00 at \$0\.5 per NOID$/, `${layout}: NOID shows ≈ USD`);
      await page.click('#send-unit-usd');
      assert.equal(await amount.inputValue(), '1.00', 'switching converts what was typed');
      await amount.fill('15');
      assert.equal(await page.locator('#send-usd-line').innerText(), '= 30 NOID at $0.5 per NOID · the NOID amount is what is sent');
      await page.locator('#send-usd-line').scrollIntoViewIfNeeded();
      await page.screenshot({ path: path.join(output, `send-usd-entry-${layout}.png`) });
      await page.locator('#modal .primary-button', { hasText: 'Review payment' }).click();
      await page.waitForFunction(() => window.testCalls.some(c => c.op === 'payment_preview'));
      const preview = (await page.evaluate(() => window.testCalls)).filter(c => c.op === 'payment_preview').pop();
      assert.equal(preview.amount, '30', `${layout}: the NOID amount goes to review`);
      assert.equal(preview.address, TO);
      await page.screenshot({ path: path.join(output, `send-usd-${layout}.png`) });
      await page.evaluate(() => { window.testCalls = []; $('modal').open && $('modal').close(); });
      checks.push(`${layout} Send: NOID | USD switch; dollars show the NOID they make; review gets the NOID amount`);
    }

    // Rounding: 6 decimals; dollars take at most 2 decimals; no price → no USD.
    assert.equal(await page.evaluate(() => { usdQuote = { usd: '0.3', updated_ms: Date.now(), fetched: Date.now() }; return usdToNoid('1'); }), '3.333333');
    assert.equal(await page.evaluate(() => usdToNoid('1.234')), '', 'at most 2 decimals of dollars');
    await page.evaluate(() => { localStorage.setItem('send.layout.v2', 'quick'); usdQuote = null; showSend({ paymentLink: true, to: '', amount: '' }); });
    await page.click('#send-unit-usd');
    assert.equal(await page.locator('#send-usd-line').innerText(), 'No USD price right now: switch to NOID');
    await page.locator('.quick-amount').fill('15');
    await page.locator('#modal .primary-button', { hasText: 'Review payment' }).click();
    assert.equal((await page.evaluate(() => window.testCalls)).filter(c => c.op === 'payment_preview').length, 0, 'no price: nothing goes to review in USD');
    checks.push('Rounding to 6 decimals; dollars up to 2 decimals; no fresh price → “No USD price right now: switch to NOID”, nothing reviewed');

    // Max always works in NOID.
    await page.evaluate(() => { usdQuote = { usd: '0.5', updated_ms: Date.now(), fetched: Date.now() }; $('modal').close(); showSend({ paymentLink: true, to: '', amount: '' }); });
    await page.click('#send-unit-usd');
    await page.click('#quick-max-button');
    assert.equal(await page.locator('#send-unit-noid').getAttribute('aria-pressed'), 'true', 'Max switches back to NOID');
    checks.push('Max switches back to NOID');

    assert.deepEqual(errors, []);
    for (const c of checks) console.log('✓ ' + c);
    console.log(`send-usd: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
