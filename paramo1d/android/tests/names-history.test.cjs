// 19–20 Dec (the design notes, the design notes,
// as iOS 119/122): Parano1d Names history cards (order, refund, fee share, name received), "Paid <site>" and No1d Swap
// rows for payments a site asked for, "Allow payment requests from <site>?" asked in the moment, and a site's burn of a
// name NFT (warning, "can't be undone" tick, Burned @name card). Old names checked in the retired collection are forgotten.
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const tx = (n) => n.repeat(64 / n.length);
const ORDER = tx('a1'), REFUND = tx('a2'), FEE = tx('a3'), GOT = tx('a4'), PAID = tx('a5'), SWAP = tx('a6'), BURN = tx('a7'), IN = tx('a8'), PLAIN = tx('a9');
const NAMES = 'abf6b83f460d38388ebb04499c82d081aba79f6d6aa97d089eb0ff569449ec23';
const SHOP = 'o1nlk24kspy066fhe68kukqmjv6du082utgsld48ns74mp9ar7f8dq3cndeu';
const PIC = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==';
(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] });
  const errors = [], checks = [];
  const calls = (page, op) => page.evaluate(o => testCalls.filter(c => c.op === o), op);
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await page.addInitScript(() => { localStorage.setItem('names.verified.v1', '{"o1x":"old"}'); localStorage.setItem('names.paid.v1', '{"old":"o1x"}'); });
    await bridge(page);
    await page.addInitScript((f) => {
      window.testKeepHome = true; window.testCalls = window.testCalls || [];
      const s = window.testState;
      s.wallet_link = { links: [], paid: [{ txid: f.PAID, origin: 'https://parano1dworld.com', host: 'parano1dworld.com', app: false }, { txid: f.SWAP, origin: 'app:no1dswap', host: 'no1dswap (desktop app)', app: true }, { txid: f.IN, origin: 'https://parano1dworld.com', host: 'parano1dworld.com', app: false }],
        burns: [{ txid: f.BURN, origin: 'https://parano1dworld.com', host: 'parano1dworld.com', collection_id: f.NAMES, serial: '9', name: 'rocky' }] };
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      const reply = (id, result) => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded); window.testCalls.push(r);
        const w = s.wallet_link;
        if (r.op === 'asset_pending') return reply(id, { entries: [] });
        if (r.op === 'assets') return reply(id, { installed: true, holdings: { height: 400000, items: [
          { type: 'nft', owner: s.profile.address, collection_id: f.NAMES, serial: '4', metadata_hash: 'b4'.repeat(32) },
          { type: 'nft', owner: s.profile.address, collection_id: f.NAMES, serial: '9', metadata_hash: 'b9'.repeat(32) },
          { type: 'nft', owner: s.profile.address, collection_id: '9226462e7c871481368f5679458d437514fe67b369ce7f76ab3a2cdec2a5d73c', serial: '7', metadata_hash: 'b7'.repeat(32) }], collections: [] }, listings: { items: [] }, markets: { items: [] } });
        if (r.op === 'asset_media') return reply(id, r.hash === 'b4'.repeat(32) ? { name: 'neo', thumbnail: f.PIC } : { name: 'rocky', thumbnail: f.PIC });
        if (r.op === 'block_times') return reply(id, { times: Object.fromEntries(r.heights.map(h => [h, 1797000000 + h])) });
        if (r.op === 'history_insights') return reply(id, { address: s.profile.address, rows: [
          { txid: f.ORDER, height: 399990, received_micro: '0', spent_micro: '10100000', explorer_kind: 'name_order', insight: { kind: 'name_order', name: 'neo', total_micro: '10100000', paid_micro: '10000000', fee_micro: '100000' } },
          { txid: f.REFUND, height: 399989, received_micro: '10000000', spent_micro: '0', explorer_kind: 'name_refund', insight: { kind: 'name_refund', name: 'neox', amount_micro: '10000000' } },
          { txid: f.FEE, height: 399988, received_micro: '250000', spent_micro: '0', explorer_kind: 'name_fee', insight: { kind: 'name_fee', name: 'neo', party: 'miners', amount_micro: '250000' } },
          { txid: f.GOT, height: 399987, received_micro: '0', spent_micro: '0', explorer_kind: 'name_received', insight: { kind: 'name_received', name: 'neo', serial: '4' } },
          { txid: f.PAID, height: 399986, received_micro: '0', spent_micro: '12509800' },
          { txid: f.SWAP, height: 399985, received_micro: '0', spent_micro: '5009800' },
          { txid: f.BURN, height: 399984, received_micro: '890200', spent_micro: '1000000' },
          { txid: f.IN, height: 399983, received_micro: '3000000', spent_micro: '0', with: f.SHOP },
          { txid: f.PLAIN, height: 399982, received_micro: '0', spent_micro: '2009800' }] });
        if (r.op === 'wallet_link_payments_ask') { if (r.allow) { delete w.request.ask_payments; w.links.forEach(l => l.payments = true); } else delete w.request; return reply(id, s); }
        if (r.op === 'asset_send_prepare') return reply(id, { review_hash: 'rhb', expires_in_ms: 60000, review: { fee_micronoid: '9800', txid: 'cd'.repeat(32) } });
        if (r.op === 'asset_send_approve') return reply(id, { txid: 'cd'.repeat(32), submitted: true });
        if (r.op === 'wallet_link_request_done') { delete w.request; return reply(id, s); }
        if (r.op === 'payment_preview') return reply(id, { review_id: 'pv1', to: r.address, amount: r.amount, fee: '0.009800', total: (Number(r.amount) + 0.0098).toFixed(6) });
        return base(id, encoded);
      };
    }, { ORDER, REFUND, FEE, GOT, PAID, SWAP, BURN, IN, PLAIN, NAMES, PIC, SHOP });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile && !!window.WalletLinkUI);
    await page.evaluate(() => { testState.chain = { height: 400000, balance: '50.000000' }; testState.backup_saved = true; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });

    // 0. Names checked in the retired collection are forgotten once.
    assert.deepEqual(await page.evaluate(() => [localStorage.getItem('names.verified.v1'), localStorage.getItem('names.paid.v1')]), [null, null]);
    checks.push('Names checked in the retired NOID Names collection are forgotten once (names.verified.v1 / names.paid.v1 removed)');

    // 1. History rows.
    await page.waitForFunction(() => !!assetState.data);
    await page.evaluate(() => { for (const h of ['b4'.repeat(32), 'b9'.repeat(32)]) mediaFor(h); historyView.shown = 50; showHistory(); historyView.shown = 50; });
    await page.waitForFunction((t) => !!document.querySelector(`#history-list [data-txid="${t}"]`), ORDER);
    await page.waitForFunction(() => assetState.media.has('b4'.repeat(32)) && assetState.media.has('b9'.repeat(32)));
    await page.evaluate(() => { historyView.shown = 50; renderHistory(); });
    const rowText = (t) => page.locator(`#history-list [data-txid="${t}"]`).innerText();
    assert.match(await rowText(ORDER), /^Name order @neo[\s\S]*−10\.100000 NOID/);
    assert.match(await rowText(REFUND), /^Name order refund @neox[\s\S]*\+10\.000000 NOID/);
    assert.match(await rowText(FEE), /^Miners’ bonus from name fees[\s\S]*\+0\.250000 NOID/);
    assert.match(await rowText(GOT), /^@neo received[\s\S]*#4$/);
    assert.equal(await page.locator(`#history-list [data-txid="${GOT}"] .history-icon img`).getAttribute('src'), PIC, 'the name’s own picture is the row icon');
    assert.match(await rowText(PAID), /^Paid parano1dworld\.com[\s\S]*−12\.509800 NOID/);
    assert.match(await rowText(SWAP), /^No1d Swap · NOID locked for a swap[\s\S]*−5\.009800 NOID/);
    assert.equal(await page.locator(`#history-list [data-txid="${SWAP}"] use`).first().getAttribute('href'), 'icons.svg#swap');
    assert.match(await rowText(BURN), /^Burned @rocky/);
    assert.match(await rowText(IN), /^Received/, 'money coming in is never labelled as a site payment');
    assert.match(await rowText(PLAIN), /^Sent/);
    await page.screenshot({ path: path.join(output, 'names-history-rows.png'), fullPage: true });
    checks.push('Rows: “Name order @neo” −, “Name order refund @neox” +, “Miners’ bonus from name fees” +, “@neo received” with its picture and #4, “Paid parano1dworld.com”, “No1d Swap · NOID locked for a swap”, “Burned @rocky”; money in is never a site payment');

    // 2. Cards.
    const card = async (t) => { await page.click(`#history-list [data-txid="${t}"]`); await page.waitForFunction(() => $('modal').open); const text = await page.locator('#modal').innerText(); return text; };
    const close = () => page.evaluate(() => { $('modal').close(); showHistory(); historyView.shown = 50; renderHistory(); });
    let text = await card(ORDER);
    assert.match(text, /Name order @neo[\s\S]*Name\s*@neo[\s\S]*Paid\s*10\.000000 NOID[\s\S]*Network fee\s*0\.100000 NOID[\s\S]*Total\s*10\.100000 NOID/);
    assert.match(text, /You paid 10\.100000 NOID for the Parano1d name @neo, network fee included\./);
    assert.match(text, /Next: the name is made and sent to the address you chose\./);
    await close();
    text = await card(REFUND); assert.match(text, /Refunded\s*10\.000000 NOID/); assert.match(text, /Your order for @neox was refunded/); await close();
    text = await card(FEE); assert.match(text, /From\s*Parano1d Names fees · miners’ bonus/); assert.match(text, /The miners’ bonus from Parano1d Names fees arrived in this wallet\./); await close();
    text = await card(GOT);
    assert.match(text, /NFT\s*Parano1d Names #4[\s\S]*Points to\s*This wallet, while it holds the NFT/);
    assert.match(text, /Your Parano1d name @neo arrived as Parano1d Names #4\. Payments to that name now come to this wallet while it holds the NFT\./);
    await page.screenshot({ path: path.join(output, 'names-history-received.png') });
    await close();
    text = await card(PAID); assert.match(text, /Paid parano1dworld\.com[\s\S]*Asked by\s*parano1dworld\.com/); assert.doesNotMatch(text, /desktop app names itself/); await close();
    text = await card(SWAP);
    assert.match(text, /Atomic swap with another person: no middleman holds the NOID\./);
    assert.match(text, /A desktop app names itself; this wallet can’t check that name\./);
    assert.match(text, /No1d Swap asked this wallet for 5\.009800 NOID for an atomic swap\./);
    await close();
    text = await card(BURN);
    assert.match(text, /Burned @rocky[\s\S]*NFT\s*Parano1d Names #9[\s\S]*Network fee\s*0\.109800 NOID[\s\S]*Asked by\s*parano1dworld\.com/);
    assert.match(text, /You burned @rocky at a site’s request\./);
    await close();
    checks.push('Cards: name order (Paid, Network fee, Total, Next…), refund, fee share (From … miners’ bonus), name received (NFT, Points to), Paid <site> (Asked by), No1d Swap (atomic swap + desktop-app note), Burned @rocky');

    // 3. Payment requests asked in the moment.
    await page.evaluate(() => { $('modal').close(); });
    const TO = 'o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759';
    await page.evaluate(TO => { testState.wallet_link.links = [{ sid: 's1', origin: 'app:no1dswap', host: 'no1dswap (desktop app)', connected: true, payments: false, app: true }];
      testState.wallet_link.request = { id: 'p1', origin: 'app:no1dswap', host: 'no1dswap (desktop app)', ask_payments: true, app: true, request: { action: 'transfer_noid', recipient: TO, amount_micronoid: '12500000' } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, TO);
    await page.locator('#wl-pay-allow').waitFor();
    text = await page.locator('#modal').innerText();
    assert.match(text, /Allow payment requests from no1dswap \(desktop app\)\?/);
    assert.match(text, /Amount\s*12\.500000 NOID/);
    assert.ok(text.replace(/\s/g, '').includes(TO), 'the full recipient');
    assert.match(text, /A desktop app names itself; this wallet can’t check that name\./);
    await page.screenshot({ path: path.join(output, 'names-ask-payments.png') });
    await page.click('#wl-pay-not-now');
    await page.waitForFunction(() => testCalls.some(c => c.op === 'wallet_link_payments_ask'));
    assert.deepEqual((await calls(page, 'wallet_link_payments_ask')).map(c => [c.id, c.allow]), [['p1', false]]);
    assert.equal(await calls(page, 'payment_preview').then(c => c.length), 0, 'Not now: nothing prepared');
    // Closing the sheet is a no too.
    await page.evaluate(TO => { testState.wallet_link.request = { id: 'p2', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', ask_payments: true, request: { action: 'transfer_noid', recipient: TO, amount_micronoid: '1000000' } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, TO);
    await page.locator('#wl-pay-allow').waitFor();
    assert.equal(await page.locator('#wl-pay-app').count(), 0, 'a website gets no desktop-app note');
    await page.evaluate(() => $('modal').close());
    await page.waitForFunction(() => testCalls.filter(c => c.op === 'wallet_link_payments_ask').length === 2);
    assert.deepEqual((await calls(page, 'wallet_link_payments_ask')).at(-1), { op: 'wallet_link_payments_ask', id: 'p2', allow: false });
    // Allow and review: the switch turns on and the normal Send review follows.
    await page.evaluate(TO => { testState.wallet_link.request = { id: 'p3', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', ask_payments: true, request: { action: 'transfer_noid', recipient: TO, amount_micronoid: '1000000' } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, TO);
    await page.locator('#wl-pay-allow').waitFor();
    await page.waitForTimeout(700); // the approving button's accidental-tap guard
    await page.click('#wl-pay-allow');
    await page.waitForFunction(() => testCalls.some(c => c.op === 'payment_preview'));
    assert.deepEqual((await calls(page, 'wallet_link_payments_ask')).at(-1), { op: 'wallet_link_payments_ask', id: 'p3', allow: true });
    await page.locator('#noid-site').waitFor();
    assert.match(await page.locator('#modal').innerText(), /Check this payment request[\s\S]*Requested by\s*parano1dworld\.com/);
    assert.equal((await calls(page, 'wallet_link_payments_ask')).length, 3, 'asked once per request');
    await page.evaluate(() => { $('modal').close(); delete testState.wallet_link.request; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    checks.push('“Allow payment requests from <site>?” with the amount, full recipient and the desktop-app note; Not now and closing answer no with nothing prepared; Allow and review opens the normal Send review');

    // 4. A site's burn of a name NFT.
    await page.evaluate(() => { testState.wallet_link.request = { id: 'b1', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', request: { action: 'burn_nft', collection_id: 'abf6b83f460d38388ebb04499c82d081aba79f6d6aa97d089eb0ff569449ec23', serial: '9' } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.locator('#burn-approve').waitFor();
    text = await page.locator('#modal').innerText();
    assert.match(text, /Burn @rocky\?/);
    assert.match(text, /This permanently destroys @rocky\. Anyone can register it after this\./);
    assert.match(text, /Goes to\s*No one: it’s destroyed/);
    assert.equal(await page.locator('#burn-approve').isDisabled(), true, 'needs the tick');
    await page.screenshot({ path: path.join(output, 'names-burn-review.png') });
    await page.check('#burn-confirm');
    await page.click('#burn-approve');
    await page.waitForFunction(() => testCalls.some(c => c.op === 'wallet_link_request_done' && c.id === 'b1'));
    const approved = (await calls(page, 'asset_send_approve')).at(-1);
    assert.equal(approved.confirmed_burn, true); assert.equal(approved.confirmed_nft, 'abf6b83f460d38388ebb04499c82d081aba79f6d6aa97d089eb0ff569449ec23:9'); assert.equal(approved.site_request, true);
    assert.equal(approved.confirmed_to, undefined, 'a burn has no recipient');
    const done = (await calls(page, 'wallet_link_request_done')).at(-1);
    assert.deepEqual([done.txid, done.burn_name], ['cd'.repeat(32), 'rocky']);
    // Any other collection never reaches a review (the phone refuses it too).
    const before = (await calls(page, 'asset_send_prepare')).length;
    await page.evaluate(() => { testState.wallet_link.request = { id: 'b2', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', request: { action: 'burn_nft', collection_id: 'ef'.repeat(32), serial: '9' } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.waitForFunction(() => testCalls.some(c => c.op === 'wallet_link_request_done' && c.id === 'b2'));
    assert.equal((await calls(page, 'wallet_link_request_done')).at(-1).txid, undefined);
    assert.equal((await calls(page, 'asset_send_prepare')).length, before, 'nothing planned');
    // 24 Dec: a retired names NFT is hidden in the gallery, but a site's burn of it still reaches the review.
    const OLD = '9226462e7c871481368f5679458d437514fe67b369ce7f76ab3a2cdec2a5d73c';
    assert.equal(await page.evaluate(o => (assetView()?.nfts || []).some(n => n.collection_id === o), OLD), false, 'hidden in the gallery');
    await page.evaluate((o) => { testState.wallet_link.request = { id: 'b3', origin: 'https://parano1dworld.com', host: 'parano1dworld.com', request: { action: 'burn_nft', collection_id: o, serial: '7' } }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, OLD);
    await page.waitForSelector('#burn-approve');
    assert.match(await page.locator('#modal').innerText(), /Old NOID Names NFT/);
    await page.check('#burn-confirm'); await page.click('#burn-approve');
    await page.waitForFunction(() => testCalls.some(c => c.op === 'wallet_link_request_done' && c.id === 'b3'));
    assert.equal((await calls(page, 'asset_send_approve')).at(-1).confirmed_nft, OLD + ':7');
    assert.equal((await calls(page, 'wallet_link_request_done')).at(-1).txid, 'cd'.repeat(32));
    // No burn button anywhere in the app.
    await page.evaluate(() => $('modal').close());
    await page.evaluate(() => { try { selectTab('nfts'); } catch { } });
    await page.waitForTimeout(300);
    assert.equal(await page.evaluate(() => [...document.querySelectorAll('button')].filter(b => !b.closest('#modal') && /burn/i.test(b.textContent)).length), 0);
    checks.push('Burn: only from a site, only names collections; warning, “Goes to: No one”, tick required; approval carries confirmed_burn and no recipient; the name goes back for the history card; no burn button in the app');

    assert.deepEqual(errors, []);
    console.log(checks.map(c => '✓ ' + c).join('\n')); console.log(`names-history: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
