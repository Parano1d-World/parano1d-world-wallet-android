// Peer review 8 Dec 2026 (iOS AF-04): the Wallets page's last verified balance per wallet is kept in the app's
// encrypted store (native op wallet_balance_save → state.saved_balances), never in WebView storage. Older copies in
// WebView storage are moved there once and removed.
const assert = require('node:assert/strict');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server } = require('./ui.test.cjs');
const A = 'o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759';
(async () => {
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage();
    page.on('pageerror', e => errors.push(e.message));
    await bridge(page);
    await page.addInitScript((A) => {
      window.testKeepHome = true;
      if (!sessionStorage.getItem('seeded')) { sessionStorage.setItem('seeded', '1'); localStorage.setItem('wallet-balance:' + A, JSON.stringify({ balance: '3.000000', height: 90 })); localStorage.setItem('wallet-balance:junk', 'not json'); }
      const s = window.testState; s.profile = { ...s.profile, address: A }; s.chain = { height: 100, balance_height: 100, balance: '12.500000' };
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded);
        if (r.op === 'wallet_balance_save') { window.testCalls.push(r); const old = s.saved_balances?.[r.address]; const saved = !old || Number(old.height) < r.height; if (saved) s.saved_balances = { ...(s.saved_balances || {}), [r.address]: { balance: r.balance, height: r.height } }; queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: { saved } })); return; }
        return base(id, encoded);
      };
    }, A);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.waitForFunction(() => testCalls.filter(c => c.op === 'wallet_balance_save').length >= 2);
    await page.waitForTimeout(300);
    const saves = await page.evaluate(() => testCalls.filter(c => c.op === 'wallet_balance_save'));
    assert.ok(saves.some(c => c.address === 'o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759' && c.balance === '12.500000' && c.height === 100), 'the verified balance goes to the encrypted store');
    assert.ok(saves.some(c => c.balance === '3.000000' && c.height === 90), 'the old WebView copy is moved over');
    const left = await page.evaluate(() => Object.keys(localStorage).filter(k => k.startsWith('wallet-balance:')));
    assert.deepEqual(left, [], 'no balance is left in WebView storage');
    checks.push('verified balance saved through wallet_balance_save; old WebView copies moved and removed');
    const shown = await page.evaluate(A => WalletBalances.get(A), A);
    assert.equal(shown.balance, '12.500000', 'the Wallets page reads the encrypted copy');
    const count = saves.length;
    await page.evaluate(() => { paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.waitForTimeout(300);
    assert.equal(await page.evaluate(() => testCalls.filter(c => c.op === 'wallet_balance_save').length), count, 'an unchanged balance is not saved again');
    checks.push('Wallets page reads state.saved_balances; unchanged balance not re-saved');
    await page.reload(); await page.waitForFunction(() => typeof state === 'object' && !!state?.profile); await page.waitForTimeout(500);
    assert.deepEqual(await page.evaluate(() => Object.keys(localStorage).filter(k => k.startsWith('wallet-balance:'))), [], 'nothing is written back to WebView storage');
    checks.push('after a reload nothing is written to WebView storage');
    assert.deepEqual(errors, []);
    console.log(checks.map(c => '✓ ' + c).join('\n')); console.log('savedbalances: ' + checks.length + ' checks passed');
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
