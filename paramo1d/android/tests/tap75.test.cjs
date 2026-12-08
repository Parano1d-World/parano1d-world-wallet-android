// iOS 73 + 75 on Android (8 Dec): the Tap to pay hub (Pay / Get paid switch, rings, the code in four boxes,
// Received → Sent → Confirmed), "any amount" requests, "Approve and tap" (a fresh approval held 60 s for one amount),
// and the shared Send-style amount entry (chat request, charge, cold wallet, gift cards). The native side owns every
// rule (TapPayTest, TapApprovalTest); this mock keeps only what the screens draw. Screenshots: tap75-*.png.
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const ADDRESS = 'o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759';
async function extras(page) {
  await page.addInitScript((ADDRESS) => {
    window.testKeepHome = true;
    const base = window.Paramo1d.request.bind(window.Paramo1d);
    const s = window.testState;
    s.chain = { height: 2000, balance: '12.500000' };
    s.tap = {}; s.tap_received = [];
    window.Paramo1d.request = (id, encoded) => {
      const request = JSON.parse(encoded); window.testCalls?.push(request);
      const reply = result => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
      const fail = error => queueMicrotask(() => window.paramo1dReply(id, { ok: false, error }));
      if (request.op === 'tap_receive_start') {
        s.tap = { mode: 'receive', status: 'Ready. Hold the phones close together.', code: '4821', request: { v: 1, type: 'tap_request', request_id: 'aa'.repeat(16), address: s.profile.address, amount: request.amount, name: request.note } };
        return reply(s);
      }
      if (request.op === 'tap_pay_start') { s.tap = { mode: 'pay', status: 'Hold the phones close together.' }; return reply(s); }
      if (request.op === 'tap_stop') { s.tap = {}; delete s.tap_approval; return reply(s); }
      if (request.op === 'tap_approve') { const now = Date.now(); s.tap_approval = { amount_micronoid: window.microOf(request.amount), at_ms: now, expires_ms: now + 60000 }; return reply(s); }
      if (request.op === 'tap_approval_cancel') { delete s.tap_approval; return reply(s); }
      if (request.op === 'payment_preview') return reply({ review_id: 'r1', to: request.address, amount: request.amount, fee: '0.000150', total: request.amount });
      if (request.op === 'invoice') return reply(s);
      if (request.op === 'charge_status') return reply({ charge: null });
      return base(id, encoded);
    };
    window.microOf = (v) => { const [w, f = ''] = String(v).split('.'); return (BigInt(w || '0') * 1000000n + BigInt((f + '000000').slice(0, 6))).toString(); };
    window.testFound = (amount, name) => { s.tap = { mode: 'pay', status: 'Check the code matches their screen, then review.', code: '0371', found: { v: 1, type: 'tap_request', request_id: 'bb'.repeat(16), address: ADDRESS, amount, name } }; paramo1dUpdate(JSON.parse(JSON.stringify(s))); };
  }, ADDRESS);
}
const shot = async (page, name) => { await page.waitForTimeout(250); await page.screenshot({ path: path.join(output, `tap75-${name}.png`) }); };
const text = page => page.locator('#modal-content').innerText();
const calls = (page, op) => page.evaluate(o => testCalls.filter(c => c.op === o), op);

(async () => {
  await fs.mkdir(output, { recursive: true });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', error => errors.push(error.stack || error.message));
    await bridge(page); await extras(page);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.evaluate(() => { testState.settings.theme = 'dark'; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); selectTab('wallet'); });

    // More › Tap to pay: one entry with Pay / Get paid.
    await page.evaluate(() => showHomeMore());
    await page.locator('#more-tap').waitFor();
    assert.match(await text(page), /Tap to pay[\s\S]*Pay or get paid by holding phones together · works without internet/);
    await page.locator('#more-tap').click();
    await page.locator('#tap-sides').waitFor();
    assert.equal(await page.locator('#tap-side-pay').getAttribute('aria-pressed'), 'true');
    assert.equal((await calls(page, 'tap_pay_start')).length, 1, 'Pay starts looking');
    let t = await text(page);
    assert.match(t, /NOID available/); assert.match(t, /25%[\s\S]*50%[\s\S]*75%[\s\S]*Max/);
    assert.match(t, /Optional\. Leave it empty to pay what they ask\. Approving holds this amount for 60 seconds; you still match the code and tap Send\./);
    assert.match(t, /Hold the phones close together\./);
    assert.doesNotMatch(t, /top to top/i);
    assert.equal(await page.locator('#tap-approve').isDisabled(), true, 'nothing to approve without an amount');
    assert.equal(await page.locator('.tap-pulse.active').count(), 1, 'rings while looking');
    await shot(page, 'pay');
    checks.push('More › Tap to pay opens the hub on Pay: Send-style amount with what is available, 25/50/75/Max, rings, calm wording, Approve and tap disabled until there is an amount');

    // Approve and tap: a fresh approval, held 60 seconds.
    await page.locator('[data-percent="50"]').click();
    assert.equal(await page.inputValue('#tap-pay-amount'), '6.25', '50% of 12.5');
    await page.fill('#tap-pay-amount', '2.5');
    await page.locator('#tap-approve').click();
    await page.locator('#tap-approved').waitFor();
    assert.equal((await calls(page, 'tap_approve')).at(-1).amount, '2.500000');
    assert.match(await page.locator('#tap-approved').innerText(), /Approved for (59|60) seconds · hold the phones close together/);
    assert.equal(await page.locator('#tap-pay-amount').isDisabled(), true, 'the approved amount is held');
    await shot(page, 'approved');
    // Their phone asks for exactly that amount: Send.
    await page.evaluate(() => testFound('2.5', 'Corner Cafe'));
    await page.locator('#tap-request').waitFor();
    t = await text(page);
    assert.match(t, /2\.5 NOID/); assert.match(t, /To Corner Cafe/); assert.match(t, /Match this code/);
    assert.equal(await page.locator('.tap-code-boxes span').count(), 4);
    assert.equal(await page.locator('#tap-review').innerText(), 'Send');
    assert.match(t, /your earlier approval covers it/);
    await shot(page, 'found');
    // A different amount: the normal review, with the warning.
    await page.evaluate(() => testFound('3', 'Corner Cafe'));
    await page.waitForFunction(() => document.getElementById('tap-mismatch'));
    assert.match(await page.locator('#tap-mismatch').innerText(), /They asked for 3 NOID, not the amount you approved\. Review it before paying\./);
    assert.equal(await page.locator('#tap-review').innerText(), 'Review payment');
    checks.push('Approve and tap: 50% fills from what is available, a fresh approval for 2.5 NOID is held with a countdown; the request for 2.5 shows Send, a request for 3 asks to review and warns');

    // An "any amount" request takes the payer's own amount; without one, the payer types it there.
    await page.locator('#tap-approval-cancel').click().catch(() => { });
    await page.evaluate(async () => { state = await native('tap_approval_cancel'); render(); });
    await page.evaluate(() => testFound('0', ''));
    await page.waitForFunction(() => /2\.5 NOID/.test(document.getElementById('tap-request')?.innerText || ''));
    await page.evaluate(() => { document.getElementById('tap-pay-amount').value = ''; document.getElementById('tap-pay-amount').dispatchEvent(new Event('input')); state.tap = {}; render(); });
    await page.evaluate(() => testFound('0', ''));
    await page.waitForFunction(() => /They didn’t set an amount/.test(document.getElementById('tap-request')?.innerText || ''));
    assert.equal(await page.locator('#tap-review').isDisabled(), true);
    await page.fill('#tap-pay-inline', '1.75');
    assert.equal(await page.locator('#tap-review').isDisabled(), false);
    await page.locator('#tap-review').click();
    await page.waitForFunction(() => testCalls.some(c => c.op === 'payment_preview'));
    const preview = (await calls(page, 'payment_preview')).at(-1);
    assert.equal(preview.address, 'o1lhhsuqy5d35c3zarhnuj7kpywrke5wwsr8ukc6x8y4dvhe38vs2qzg2759'); assert.equal(preview.amount, '1.75');
    checks.push('any-amount request: the payer types the amount on the request card, then reviews exactly that to the tapped phone');

    // Get paid: empty amount = any amount, with a note.
    await page.evaluate(() => { $('modal').close(); showTapHub('receive'); });
    await page.locator('#tap-receive-start').waitFor();
    t = await text(page);
    assert.equal(await page.locator('#tap-side-receive').getAttribute('aria-pressed'), 'true');
    assert.equal(await page.getAttribute('#tap-receive-amount', 'placeholder'), 'Any');
    assert.doesNotMatch(t, /NOID available/, 'receiving shows no balance');
    assert.equal(await page.locator('.amount-entry[data-mode="receive"] [data-percent]').count(), 0, 'no percent row when receiving');
    assert.match(t, /Leave the amount empty to receive any amount: the payer chooses it\./);
    await page.fill('#tap-receive-note', 'Table 4');
    await page.locator('#tap-receive-start').click();
    await page.locator('#tap-amount').waitFor();
    const start = (await calls(page, 'tap_receive_start')).at(-1);
    assert.equal(start.amount, '0'); assert.equal(start.note, 'Table 4');
    assert.equal(await page.locator('#tap-amount').innerText(), 'Ready to receive any amount');
    assert.equal(await page.locator('.tap-code-boxes span').count(), 4);
    assert.match(await text(page), /Ask the other person to check that this code matches their screen before they approve\./);
    await shot(page, 'get-paid');
    // Paid: the amount actually paid and the tracker.
    await page.evaluate(() => { const s = testState; s.tap = { ...s.tap, received: { request_id: 'aa'.repeat(16) } }; s.tap_received = [{ txid: 'cd'.repeat(32), amount_micronoid: '3200000', received_ms: Date.now(), status: 'sent' }]; paramo1dUpdate(JSON.parse(JSON.stringify(s))); });
    await page.locator('#tap-steps').waitFor();
    assert.equal(await page.locator('#tap-amount').innerText(), '3.2 NOID');
    assert.equal(await page.locator('#tap-steps .tap-step.done').count(), 2, 'Received and Sent');
    assert.match(await text(page), /Not in your balance until the network confirms it\./);
    await page.evaluate(() => { testState.tap_received[0].status = 'failed'; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    await page.waitForFunction(() => /Not accepted/.test(document.getElementById('tap-steps')?.innerText || ''));
    assert.equal(await page.locator('#tap-steps .tap-step.bad').count(), 1);
    await shot(page, 'not-accepted');
    // Switching sides stops the other side first.
    const stops = (await calls(page, 'tap_stop')).length;
    await page.locator('#tap-side-pay').click();
    await page.waitForFunction(n => testCalls.filter(c => c.op === 'tap_stop').length > n, stops);
    checks.push('Get paid: empty amount asks for any amount (sent as "0") with the note; four code boxes; the amount actually paid, Received → Sent, then a red Not accepted; switching sides stops the other first');

    // Shared amount entry on the other screens.
    await page.evaluate(() => { $('modal').close(); chat = 'd:' + testState.contacts[0].id; showInvoice(); });
    await page.locator('#invoice-amount').waitFor();
    assert.equal(await page.locator('#invoice-note').getAttribute('placeholder'), 'Note (optional)');
    await page.fill('#invoice-amount', '4'); await page.fill('#invoice-note', 'Lunch');
    await page.getByText('Send payment request').click();
    await page.waitForFunction(() => testCalls.some(c => c.op === 'invoice'));
    const inv = (await calls(page, 'invoice')).at(-1); assert.equal(inv.amount, '4'); assert.equal(inv.memo, 'Lunch');
    await page.evaluate(() => { chat = ''; Payments.open(); });
    await page.locator('#charge-amount-input').waitFor();
    assert.equal(await page.locator('#charge-label-input').getAttribute('placeholder'), 'Note (optional)');
    await shot(page, 'charge');
    checks.push('chat payment request and Get paid (charge) use the Send-style amount with a Note field');

    assert.deepEqual(errors, []);
    console.log(JSON.stringify({ suite: 'tap75', checks }, null, 1));
  } finally { await browser.close(); server.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
