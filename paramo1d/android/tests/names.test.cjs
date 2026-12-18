// 18 Dec (handoff-all-1217-noid-names, as iOS 116): send to a typed @name. The resolver is only a pointer; the address is
// filled in only after the phone's own check (native name_lookup). Look-alike names, changed hands, own name, Parano1d mode.
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const NEO = 'o1' + 'n'.repeat(58), NE0 = 'o1' + 'p'.repeat(58), MOVED = 'o1' + 'r'.repeat(58);
const PIC = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII=';
(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await bridge(page);
    await page.addInitScript((f) => {
      window.testKeepHome = true; window.testCalls = []; window.nameAnswers = {};
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded); window.testCalls.push(r);
        const reply = result => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
        const fail = error => queueMicrotask(() => window.paramo1dReply(id, { ok: false, error }));
        if (r.op === 'name_lookup') {
          const a = window.nameAnswers[r.name];
          if (!a) return fail('No one holds this name.');
          if (a.error) return fail(a.error);
          return reply({ name: r.name, holder: a.holder, serial: '12', since_height: 401000, metadata_hash: 'ab'.repeat(32), collection_id: 'cd'.repeat(32), tier: 'Legendary', checked: true, ...(a.picture ? { picture: f.PIC } : {}) });
        }
        return base(id, encoded);
      };
    }, { PIC });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.evaluate(() => { testState.chain = { height: 402000, balance: '10.000000' }; testState.backup_saved = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.evaluate((a) => { window.nameAnswers = { neo: { holder: a.NEO, picture: true }, ne0: { holder: a.NE0 }, mine: { holder: state.profile.address }, gone: { error: 'This name’s holder couldn’t be confirmed on the chain. Nothing was filled in.' } }; }, { NEO, NE0 });
    const openSend = async () => { await page.evaluate(() => { try { $('modal').close(); } catch { } showQuickSend(); }); await page.locator('#modal .quick-panel input').first().waitFor(); };
    const to = () => page.locator('#modal .quick-panel input').first();

    // Typing @neo offers a look-up; nothing is filled in before the phone's check.
    await openSend();
    await to().fill('@Neo');
    await page.locator('#name-lookup-button').waitFor();
    assert.equal(await page.locator('#name-lookup-button').innerText(), 'Look up @neo');
    assert.ok(!(await page.evaluate(() => window.testCalls.some(c => c.op === 'name_lookup'))), 'nothing asked before the tap');
    await page.click('#modal button.primary-button:has-text("Review payment")');
    assert.ok(!(await page.evaluate(() => window.testCalls.some(c => c.op === 'payment_preview' && /neo/.test(c.address)))), 'a typed name never goes to review');
    await page.click('#name-lookup-button');
    await page.locator('#name-card').waitFor();
    assert.match(await page.locator('#name-title').innerText(), /@neo/);
    assert.equal(await page.locator('#name-address').innerText(), `${NEO.slice(0, 9)}…${NEO.slice(-6)}`);
    assert.equal(await page.locator('#name-since').innerText(), 'Name held since block 401,000');
    assert.equal(await page.locator('#name-card img').count(), 1, 'its checked picture');
    assert.equal(await page.locator('#name-card .name-check').count(), 1);
    assert.deepEqual(await page.evaluate(() => window.testCalls.filter(c => c.op === 'name_lookup').map(c => c.name)), ['neo'], 'only the name is sent');
    await page.screenshot({ path: path.join(output, 'names-confirm.png') });
    await page.click('#name-use');
    assert.equal(await to().inputValue(), NEO, 'the checked holder is filled in');
    checks.push('Send to @neo: Look up → card with picture, check mark, address start and end, “Name held since block 401,000” → Send fills in the holder');

    // After paying @neo, a look-alike name gets the red warning; the name shows in history-style naming.
    await page.evaluate((a) => NoidNameUI.paid(a), NEO);
    assert.equal(await page.evaluate((a) => whoName(a), NEO), '@neo', 'a checked name names the address');
    await page.evaluate((a) => { state.contacts = [...(state.contacts || []), { name: 'Neo Contact', address: a }]; }, NEO);
    assert.equal(await page.evaluate((a) => whoName(a), NEO), 'Neo Contact', 'a contact’s own name comes first');
    await page.evaluate((a) => { state.contacts = state.contacts.filter(c => c.address !== a); }, NEO);
    await openSend();
    await to().fill('@ne0');
    await page.click('#name-lookup-button');
    await page.locator('#name-lookalike').waitFor();
    assert.match(await page.locator('#name-lookalike').innerText(), /looks like @neo, a name you paid before/);
    assert.equal(await page.locator('#name-use').innerText(), 'It’s the right name, use it');
    await page.screenshot({ path: path.join(output, 'names-lookalike.png') });
    checks.push('Look-alike: @ne0 after paying @neo shows the red warning and “It’s the right name, use it”; checked names name addresses after contacts');

    // The name moved to a new holder since the last payment.
    await page.evaluate((a) => { window.nameAnswers.neo = { holder: a }; }, MOVED);
    await openSend();
    await to().fill('neo');
    await page.click('#name-lookup-button');
    await page.locator('#name-moved').waitFor();
    assert.match(await page.locator('#name-moved').innerText(), /changed hands since your last payment/);
    assert.equal(await page.evaluate((a) => whoName(a), NEO), `${NEO.slice(0, 9)}…${NEO.slice(-6)}`, 'the old holder no longer shows the name');
    checks.push('Changed hands: “This name changed hands since your last payment to it.”; the old address loses the name');

    // Failures fill nothing in; the own wallet's name can't be sent to.
    await openSend();
    await to().fill('@gone');
    await page.click('#name-lookup-button');
    await page.locator('#name-problem').waitFor();
    assert.match(await page.locator('#name-problem').innerText(), /couldn’t be confirmed/);
    assert.equal(await to().inputValue(), '@gone');
    await to().fill('@nobody');
    await page.click('#name-lookup-button');
    await page.locator('#name-problem').waitFor();
    assert.match(await page.locator('#name-problem').innerText(), /No one holds this name/);
    const realMe = await page.evaluate((a) => { const m = state.profile.address; state.profile.address = a; window.nameAnswers.mine = { holder: a }; return m; }, 'o1' + 'q'.repeat(58));
    await to().fill('@mine');
    await page.click('#name-lookup-button');
    await page.locator('#name-own').waitFor();
    assert.equal(await page.locator('#name-use').count(), 0);
    await page.evaluate((m) => { state.profile.address = m; }, realMe);
    checks.push('Not confirmed / not held / own name: nothing is filled in');

    // A plain address never shows the name panel; Parano1d mode turns look-ups off.
    await to().fill(NEO);
    assert.equal(await page.locator('#name-lookup').isHidden(), true);
    await page.evaluate(() => { state.paranoid_mode = true; });
    await openSend();
    await to().fill('@neo');
    await page.locator('#name-problem').waitFor();
    assert.match(await page.locator('#name-problem').innerText(), /off in Parano1d mode/);
    assert.equal(await page.locator('#name-lookup-button').count(), 0);
    await page.evaluate(() => { state.paranoid_mode = false; $('modal').close(); });
    checks.push('Addresses skip the name panel; Parano1d mode: name look-ups off');
    assert.deepEqual(errors, []);
    for (const c of checks) console.log('✓ ' + c);
    console.log(`names: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
