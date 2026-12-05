/* Get paid, gift card claim, pay-link amount fill and the step-by-step payment sheet (27 Nov). */
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

async function main() {
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] }); // no calls to Google during tests
  const errors = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', (e) => errors.push(e.message));
    await page.addInitScript(() => { window.testKeepHome = true; });
    await bridge(page);
    // Payment ops answered the way MainActivity answers them.
    await page.addInitScript(() => {
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      let charge = null, statusCalls = 0;
      window.giftCalls = [];
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded);
        const reply = (result) => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result }));
        const fail = (error) => queueMicrotask(() => window.paramo1dReply(id, { ok: false, error }));
        if (r.op === 'charge_status') return reply({ charge });
        if (r.op === 'charge_check') { statusCalls++; if (charge && statusCalls >= 2) Object.assign(charge, { paid: true, paid_height: 300010, confirmations: 3, final: false, second_payment: statusCalls >= 3 }); else if (charge) charge.status = 'Payment seen, not in a block yet.'; return reply({ charge }); }
        if (r.op === 'charge_create') {
          if (!/^\d+$/.test(r.amount_micronoid)) return fail('bad amount');
          const micro = (BigInt(r.amount_micronoid) / 1000n) * 1000n + 427n;
          charge = { address: 'o1fixture-alice', amount_micronoid: micro.toString(), amount: (Number(micro) / 1e6).toFixed(6), label: r.label, usd: r.usd, created_ms: Date.now(), hold_until_ms: Date.now() + 600000, checked_height: 300000, paid: false };
          window.lastCharge = r; return reply({ charge });
        }
        if (r.op === 'charge_end') { charge = null; return reply({ ok: true }); }
        if (r.op === 'paste_address') return reply({ address: 'o1fixture-merchant', amount: '1.250427', label: 'Coffee' });
        if (r.op === 'gift_check') { window.giftCalls.push(r); return r.gift_key === 'ee'.repeat(32) ? reply({ gift_address: 'o1gift', balance: '0.000000', balance_micronoid: '0', height: 300001 }) : reply({ gift_address: 'o1gift', balance: '5.000000', balance_micronoid: '5000000', height: 300001 }); }
        if (r.op === 'payment_preview' && r.gift_key) { window.giftCalls.push(r); return reply({ review_id: 'gift-review', to: r.address, amount: r.send_max ? '4.990000' : r.amount, fee: '0.010000', total: r.send_max ? '5.000000' : (Number(r.amount) + 0.01).toFixed(6), height: 300001, using_saved_state: false }); }
        if (r.op === 'payment_send' && r.gift_key) { window.giftCalls.push(r); return reply({ state: window.testState, txid: 'ef'.repeat(32), submitted: true }); }
        return base(id, encoded);
      };
    });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof Payments === 'object');

    // ---- Get paid ----
    await page.evaluate(() => Payments.open());
    await page.locator('#charge-amount-input').waitFor();
    await page.fill('#charge-amount-input', '1.25'); await page.fill('#charge-label-input', 'Coffee');
    await page.click('#charge-create');
    await page.locator('#charge-amount .charge-digits').waitFor();
    assert.equal(await page.locator('#charge-amount .charge-digits').innerText(), '427', 'The 3 unique digits are highlighted');
    assert.equal((await page.evaluate(() => window.lastCharge)).amount_micronoid, '1250000');
    assert(await page.locator('#charge-qr svg, #charge-qr').count());
    await page.getByText('Waiting for the payment').waitFor();
    await page.getByText('Payment seen, not in a block yet.').waitFor({ timeout: 10000 });
    assert.match(await page.locator('#charge-hold').innerText(), /Price held for (9|10):/);
    assert.equal(await page.locator('body').evaluate((b) => b.scrollWidth <= window.innerWidth), true, 'Charge view fits the phone');
    await page.screenshot({ path: path.join(output, 'get-paid-waiting.png') });
    await page.getByText(/Paid ✓ · 3 of 18 confirmations/).waitFor({ timeout: 40000 });
    await page.screenshot({ path: path.join(output, 'get-paid-paid.png') });
    // Stores handoff (3 Dec) #8: a second payment of the same amount after Paid is flagged, never matched to a sale.
    await page.locator('#charge-second-payment').waitFor({ timeout: 40000 });
    assert.match(await page.locator('#charge-second-payment').innerText(), /second payment of this amount arrived[\s\S]*refund it if it isn’t yours to keep/);
    const links = await page.evaluate(() => { const c = { address: 'o1x', amount: '1.250427', amount_micronoid: '1250427', label: 'Coffee & cake' }; return [Payments.payLink(c), Payments.checkoutLink(c), Payments.buttonHtml(c)]; });
    assert.equal(links[0], 'paramo1d://pay?to=o1x&amount=1.250427');
    assert.equal(links[1], 'https://parano1dworld.com/#Checkout?to=o1x&amount=1250427&label=Coffee%20%26%20cake');
    assert.match(links[2], /^<a href="https:\/\/parano1dworld\.com\/#Checkout\?to=o1x&amp;amount=1250427&amp;label=Coffee%20%26%20cake"><img src="https:\/\/parano1dworld\.com\/brand\/pay-with-noid\.svg" alt="Pay 1\.250427 NOID" width="220" height="48"><\/a>$/);
    await page.click('#charge-end');
    await page.locator('#charge-amount-input').waitFor();

    // ---- Gift card ----
    assert.equal(await page.evaluate(() => Payments.giftKeyFrom('https://parano1dworld.com/#Claim?k=' + 'AB'.repeat(32))), 'ab'.repeat(32));
    assert.equal(await page.evaluate(() => Payments.giftKeyFrom('https://evil.example/#Claim?k=' + 'ab'.repeat(32))), null, 'Only parano1dworld.com claim links');
    assert.equal(await page.evaluate(() => Payments.giftKeyFrom('https://parano1dworld.com/#Claim?k=' + 'ab'.repeat(31))), null);
    // v2 (claim code): the website's test vector, a wrong code, a tampered link, and no code.
    const V2 = 'https://parano1dworld.com/#Claim?v=2&c=oKGio6SlpqeoqaqrrK2urxAREhMUFRYXGBkaG-joXrOFdBlB55f-JDMv-vLwuJUUrrn5zIFOHkAYSHfg8r8lpLv4g_o1EfDjbWi0Gg';
    await page.evaluate(() => Payments.showGift());
    await page.fill('#gift-link', V2);
    assert.equal(await page.locator('#gift-code').isVisible(), true); assert.equal(await page.locator('#gift-v1-warning').isVisible(), false);
    await page.click('#gift-check'); await page.getByText('Enter the 12-character claim code.').waitFor();
    await page.fill('#gift-code', 'K7MQ2XWP9HDS'); await page.click('#gift-check'); await page.getByText('That code doesn’t match this card.').waitFor(); await page.waitForFunction(() => !document.querySelector('#gift-check').disabled);
    await page.fill('#gift-link', V2.slice(0, -3) + (V2.endsWith('A') ? 'BGg' : 'AGg')); await page.fill('#gift-code', 'k7mq 2xwp 9hdr'); await page.click('#gift-check'); await page.waitForFunction(() => !document.querySelector('#gift-check').disabled && document.querySelector('#gift-code').value === '');
    assert.equal((await page.evaluate(() => window.giftCalls)).length, 0, 'No code, a wrong code or a tampered link never reaches gift_check');
    await page.fill('#gift-link', V2); await page.fill('#gift-code', 'k7mq 2xwp 9hdr');
    assert.equal(await page.inputValue('#gift-code'), 'K7MQ-2XWP-9HDR');
    await page.click('#gift-check'); await page.locator('#gift-claim').waitFor({ timeout: 8000 }).catch(async () => { throw new Error('modal: ' + await page.locator('#modal').innerText()); });
    assert.equal((await page.evaluate(() => window.giftCalls))[0].gift_key, '000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f');
    assert.equal(await page.inputValue('#gift-code'), '', 'The code is cleared after it opens the card');
    await page.evaluate(() => { window.giftCalls.length = 0; $('modal').close(); });
    // v1 (key in the link): still read, with the warning.
    await page.evaluate(() => Payments.showGift());
    await page.fill('#gift-link', 'https://parano1dworld.com/#Claim?k=' + 'ee'.repeat(32));
    assert.equal(await page.locator('#gift-v1-warning').isVisible(), true); assert.equal(await page.locator('#gift-code').isVisible(), false);
    await page.click('#gift-check'); await page.locator('#gift-empty').waitFor();
    assert.equal(await page.locator('#gift-link').inputValue(), '', 'The key is cleared from the field');
    await page.fill('#gift-link', 'https://parano1dworld.com/#Claim?k=' + 'cd'.repeat(32));
    await page.click('#gift-check'); await page.locator('#gift-claim').waitFor();
    await page.screenshot({ path: path.join(output, 'gift-found.png') });
    await page.click('#gift-claim');
    await page.locator('#sheet-approve').waitFor();
    assert.equal(await page.locator('#sheet-amount').innerText(), '4.990000', 'Claims the card minus the fee');
    await page.screenshot({ path: path.join(output, 'sheet-review.png') });
    await page.click('#sheet-approve'); assert.match(await page.locator('#sheet-approve').innerText(), /^Confirm: claim 4\.990000 \+ fee 0\.010000/);
    await page.click('#sheet-approve');
    await page.getByRole('heading', { name: 'Gift card claimed' }).waitFor();
    await page.locator('.sheet-done .drawn-check').waitFor(); await page.waitForTimeout(1000);
    await page.screenshot({ path: path.join(output, 'sheet-sent.png') });
    const gc = await page.evaluate(() => window.giftCalls);
    const previews = gc.filter((c) => c.op === 'payment_preview');
    // iOS 225: one send-max plan (no probe, no amount), into the open wallet.
    assert.equal(previews.length, 1); assert(previews.every((c) => c.address === 'o1fixture-alice' && c.use_cached === false && c.gift_key === 'cd'.repeat(32) && c.send_max === true && c.amount === undefined));
    assert.equal(gc.find((c) => c.op === 'payment_send').gift_key, 'cd'.repeat(32));
    await page.evaluate(() => $('modal').close());

    // ---- Quick send paste fills the amount from a pay link ----
    await page.evaluate(() => showQuickSend());
    await page.locator('.quick-paste').click();
    await page.waitForFunction(() => [...document.querySelectorAll('#modal input')].some((i) => i.value === '1.250427'));


    assert.deepEqual(errors, []);
    console.log('PASS: Get paid (unique digits, hold, Paid ✓ count, links and button), gift card claim (v2 claim code: vector, wrong code, tampered link, no code; v1 warning; empty, found, whole-card claim through the sheet), pay-link amount fill.');
  } finally { await browser.close(); server.close(); }
}
main().catch((error) => { console.error(error); process.exitCode = 1; server.close(); });
