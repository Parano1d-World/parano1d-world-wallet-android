// 19 Dec (handoff-all-1219-wallet-and-key-naming and handoff-all-1219-wallet-switching-fixes, as iOS 117):
// a pencil by every key and wallet name, sheets that say which level they rename, KEY / WALLET labels, the
// "Also call the key …?" offer, and each other key's menu (Open this key, Rename key, Open at launch if the last wallet is gone).
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const A = 'o1' + 'a'.repeat(58), B = 'o1' + 'k'.repeat(58);
(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await bridge(page);
    await page.addInitScript(([a, b]) => {
      window.testKeepHome = true; window.testCalls = [];
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      const s = window.testState;
      s.backup_saved = true; s.profile = { ...s.profile, address: a };
      s.accounts = { selected_root: a, default_root: b, wallets: [
        { root: a, name: 'Wallet 3', origin: false, selected: 0, scan_next: 0, accounts: [{ index: 0, name: 'Account 1', address: a }] },
        { root: b, name: 'Main wallet', origin: true, selected: 0, scan_next: 0, accounts: [{ index: 0, name: 'Noid Mint', address: b }] }] };
      const view = () => queueMicrotask(() => {});
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded); window.testCalls.push(r);
        const reply = () => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(s)) }));
        const w = (root) => s.accounts.wallets.find(x => x.root === root);
        if (r.op === 'accounts_rename') { w(r.root).accounts.find(x => x.index === r.index).name = r.name; return reply(); }
        if (r.op === 'accounts_rename_root') { w(r.root).name = r.name; return reply(); }
        if (r.op === 'accounts_select') { s.accounts.selected_root = r.root; s.profile = { ...s.profile, address: w(r.root).accounts[0].address }; return reply(); }
        if (r.op === 'accounts_default') { s.accounts.default_root = r.root; return reply(); }
        return base(id, encoded);
      };
    }, [A, B]);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.accounts);
    await page.evaluate(() => openSettingsPage('accounts'));
    await page.locator('#wallet-cards').waitFor();
    const calls = (op) => page.evaluate((op) => window.testCalls.filter(c => c.op === op), op);

    // Labels and pencils.
    assert.match(await page.locator('.wallet-total').innerText(), /KEY[\s\S]*Wallet 3 · 1 wallet/);
    assert.equal(await page.locator('#current-key-rename').getAttribute('aria-label'), 'Rename key Wallet 3');
    assert.equal(await page.locator('.wallet-card .wallet-card-name').first().getAttribute('aria-label'), 'Rename wallet Account 1');
    assert.match(await page.locator('.wallet-card').first().innerText(), /WALLET/);
    assert.match(await page.locator('.wallet-key summary').innerText(), /KEY[\s\S]*Main wallet[\s\S]*· 1 wallet/);
    assert.equal(await page.locator('.wallet-key summary [aria-label="Rename key Main wallet"]').count(), 1);
    await page.screenshot({ path: path.join(output, 'wallet-naming.png'), fullPage: true });
    checks.push('KEY / WALLET labels and a pencil by every name (“Rename key Wallet 3”, “Rename wallet Account 1”)');

    // Rename the wallet: the sheet says what it renames; then the one-tap offer to name the key too.
    await page.locator('.wallet-card .wallet-card-name').first().click();
    assert.equal(await page.locator('#modal-title').innerText(), 'Rename wallet');
    assert.equal(await page.locator('#rename-what').innerText(), `This address: ${A.slice(0, 9)}…${A.slice(-6)}, under the key Wallet 3.`);
    await page.locator('#modal input').fill('KoAjent Wallet');
    await page.getByRole('button', { name: 'Save' }).click();
    await page.locator('#rename-key-too').waitFor();
    assert.match(await page.locator('#modal').innerText(), /Also call the key "KoAjent Wallet"\? It is now called "Wallet 3"\./);
    assert.equal(await page.locator('#rename-key-keep').innerText(), 'Keep "Wallet 3"');
    assert.equal((await calls('accounts_rename_root')).length, 0, 'never renamed silently');
    await page.click('#rename-key-too');
    await page.waitForFunction(() => state.accounts.wallets[0].name === 'KoAjent Wallet');
    assert.deepEqual((await calls('accounts_rename_root')).pop(), { op: 'accounts_rename_root', root: A, name: 'KoAjent Wallet' });
    checks.push('Rename wallet: the sheet names the address and its key; then “Also call the key …?” (Yes / Keep), never silent');

    // Rename a key: the sheet says what the key holds.
    await page.locator('#wallet-cards').waitFor();
    await page.locator('.wallet-key summary [aria-label="Rename key Main wallet"]').click();
    assert.equal(await page.locator('#modal-title').innerText(), 'Rename master key');
    assert.equal(await page.locator('#rename-what').innerText(), `This key holds 1 wallet: Noid Mint (${B.slice(0, 9)}…${B.slice(-6)}). The key's backup is unchanged.`);
    await page.getByRole('button', { name: 'Cancel' }).click();
    checks.push('Rename master key: the sheet lists the wallets it holds and says the backup is unchanged');

    // Another key's menu: Open this key, Rename key, Open at launch if the last wallet is gone.
    await page.locator('.wallet-key summary [aria-label="Options for key Main wallet"]').click();
    assert.deepEqual(await page.locator('#modal .modal-actions button').allInnerTexts().then(t => t.slice(0, 2)), ['Open this key', 'Rename key']);
    assert.equal(await page.locator('#key-default').count(), 0, 'already the default');
    await page.click('#key-open');
    await page.waitForFunction((b) => state.accounts.selected_root === b, B);
    checks.push('Other key ⋯ menu: Open this key (switches), Rename key, Open at launch if the last wallet is gone');
    await page.evaluate(() => openSettingsPage('accounts'));
    await page.locator('.wallet-key summary [aria-label="Options for key KoAjent Wallet"]').click();
    await page.click('#key-default');
    await page.waitForFunction((a) => state.accounts.default_root === a, A);
    checks.push('“Open at launch if the last wallet is gone” sets the fallback key');
    assert.deepEqual(errors, []);
    for (const c of checks) console.log('✓ ' + c);
    console.log(`wallet-naming: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
