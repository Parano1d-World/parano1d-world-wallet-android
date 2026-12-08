// Audit fixes (the design notes) and the price change (iOS 193): UI checks with the test bridge.
// - Message requests row, sender list ("Unverified"), text only, payments closed, Delete, Block and delete.
// - "Show older messages (n)" in a conversation, the older list, deleting an older message.
// - The USD price shows on Home and its source is never named; Settings shows only "Updated <time>".
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const MALLORY = 'ee'.repeat(32), BOB = '22'.repeat(32);

async function extras(page) {
  await page.addInitScript(([mallory, bob]) => {
    (() => { // installed before the app's scripts run
      const base = window.Paramo1d.request.bind(window.Paramo1d), now = Date.now();
      window.testRequests = { [mallory]: [
        { id: 'r1', created_ms: now - 60000, text: 'Hi, I saw you in the community chat.' },
        { id: 'r2', created_ms: now - 30000, hidden: 'Contains a payment or payment request. Add this person as a contact to view it.' },
        { id: 'r3', created_ms: now - 10000, text: 'Private chat request withdrawn\n\nparamo1d://contact/withdrawn-fixture' }] };
      window.testOlder = [1, 2, 3].map(n => ({ id: 'old-' + n, chat: 'd:' + bob, sender: { id: bob, name: 'Bob' }, message: { type: 'text', text: 'Older note ' + n }, created_ms: now - 864e5 * (10 - n) }));
      const summary = () => Object.entries(window.testRequests).map(([id, list]) => ({ id, name: id === mallory ? 'Mallory' : 'Quinn', short: id.slice(0, 6), count: list.length, last_ms: now, kind: window.testKinds?.[id] || '' }));
      window.publishRequests = () => publish();
      const publish = () => { testState.requests = summary(); testState.older_counts = { ['d:' + bob]: window.testOlder.length }; };
      publish();
      window.Paramo1d.request = (id, encoded) => {
        const request = JSON.parse(encoded); window.testCalls.push(request);
        const reply = result => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result: JSON.parse(JSON.stringify(result)) }));
        if (request.op === 'asset_pending') return reply({ entries: [] });
        if (request.op === 'usd_quote') return reply({ usd: '0.094388', updated_ms: Date.now() - 60000 });
        if (request.op === 'requests_open') return reply({ sender: request.sender, messages: window.testRequests[request.sender] || [], kind: window.testKinds?.[request.sender] || '' });
        // iOS 58/60 chat requests: native checks the invitation; the mock keeps the lists the screens draw.
        if (request.op === 'chat_request_send') { testState.chat_requests_sent = [{ id: request.card.id, name: request.card.name, sent_ms: Date.now() }, ...(testState.chat_requests_sent || [])]; window.lastNote = request.note; return reply(testState); }
        if (request.op === 'chat_request_cancel') { testState.chat_requests_sent = (testState.chat_requests_sent || []).filter(r => r.id !== request.id); return reply({ ...testState, notice: 'Cancelled on this phone. They may still see your request until you’re back online.' }); }
        if (request.op === 'chat_request_accept') { delete window.testRequests[request.sender]; publish(); testState.contacts = [...(testState.contacts || []), { id: request.sender, name: 'Quinn', address: 'o1quinn', box_key: 'q'.repeat(64) }]; return reply(testState); }
        if (request.op === 'chat_requests_allow') { testState.allow_chat_requests = request.enabled; return reply(testState); }
        if (request.op === 'requests_delete' || request.op === 'requests_block') { delete window.testRequests[request.sender]; publish(); return reply(testState); }
        if (request.op === 'chat_older') return reply({ chat: request.chat, messages: window.testOlder });
        if (request.op === 'chat_older_delete') { window.testOlder = window.testOlder.filter(m => m.id !== request.id); publish(); return reply(testState); }
        return base(id, encoded);
      };
    })();
  }, [MALLORY, BOB]);
}

(async () => {
  await fs.mkdir(output, { recursive: true });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] }); // no calls to Google during tests
  const errors = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', error => errors.push(error.stack || error.message));
    await bridge(page); await extras(page);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    await page.evaluate(() => paramo1dUpdate(JSON.parse(JSON.stringify(testState))));

    // Message requests (177b)
    await page.evaluate(() => selectTab('direct'));
    const row = page.locator('.requests-row');
    await row.waitFor();
    assert.match(await row.innerText(), /Requests \(1\)/);
    assert.equal(await page.locator('.requests-row .unread').count(), 0, 'requests have no unread badge');
    await page.screenshot({ path: path.join(output, 'requests-row-mobile.png') });
    await row.click();
    await page.locator('#modal').getByText('Mallory').waitFor();
    assert.match(await page.locator('#modal-content').innerText(), /Unverified/);
    await page.locator('#modal-content .conversation-row').first().click();
    await page.locator('#modal-content').getByText('Hi, I saw you in the community chat.').waitFor();
    const detail = await page.locator('#modal-content').innerText();
    assert.match(detail, /Contains a payment or payment request/);
    assert.match(detail, /Withdrew their chat request/); assert.doesNotMatch(detail, /withdrawn-fixture/); // iOS 60
    assert.equal(await page.locator('#modal-content .payment-card, #modal-content [data-pay]').count(), 0, 'no payment screen from a request');
    assert.match(detail, /own contact invitation/);
    await page.screenshot({ path: path.join(output, 'requests-detail-mobile.png') });
    await page.locator('#modal-content').getByRole('button', { name: 'Delete', exact: true }).click();
    await page.waitForFunction(() => !document.querySelector('.requests-row'));
    assert.ok((await page.evaluate(() => testCalls.map(c => c.op))).includes('requests_delete'));

    // iOS 58/60 chat requests: a request shows as a card with Accept/Decline; Accept goes through native.
    const QUINN = '44'.repeat(32);
    await page.evaluate((q) => {
      window.testRequests[q] = [{ id: 'q1', created_ms: Date.now(), text: 'Private chat request\n\nSaw your post about the miner.\n\nparamo1d://contact/quinn-fixture' }];
      window.testKinds = { [q]: 'request' }; publishRequests(); paramo1dUpdate(JSON.parse(JSON.stringify(testState)));
    }, QUINN);
    await page.locator('.requests-row').click();
    assert.match(await page.locator('#modal-content').innerText(), /Wants to chat privately/);
    await page.locator('#modal-content .conversation-row', { hasText: 'Quinn' }).click();
    await page.locator('#request-accept').waitFor();
    const quinn = await page.locator('#modal-content').innerText();
    assert.match(quinn, /Private chat request[\s\S]*Saw your post about the miner/); assert.doesNotMatch(quinn, /quinn-fixture/);
    assert.match(quinn, /Decline/);
    await page.locator('#request-accept').click();
    await page.waitForFunction(() => testCalls.some(c => c.op === 'chat_request_accept'));
    await page.waitForFunction(() => !document.querySelector('.requests-row'));
    // A withdrawn request has no Accept.
    await page.evaluate((q) => { window.testRequests[q] = [{ id: 'q2', created_ms: Date.now(), text: 'Private chat request withdrawn\n\nparamo1d://contact/quinn-fixture' }]; window.testKinds = { [q]: 'withdrawn' }; publishRequests(); paramo1dUpdate(JSON.parse(JSON.stringify(testState))); }, QUINN);
    await page.locator('.requests-row').click();
    await page.locator('#modal-content .conversation-row', { hasText: 'Quinn' }).click();
    await page.locator('#modal-content').getByText('Withdrew their chat request').first().waitFor();
    assert.equal(await page.locator('#request-accept').count(), 0, 'no Accept once withdrawn');
    await page.locator('#modal-content').getByRole('button', { name: 'Delete', exact: true }).click();
    await page.waitForFunction(() => !document.querySelector('.requests-row'));
    // Member page in #parano1d: Request private chat with a note, then "Request sent" and Cancel (asks first).
    const member = { id: '55'.repeat(32), name: 'Sky', address: 'o1skyfixture', box_key: 's'.repeat(64) };
    await page.evaluate((m) => showContact(m), member);
    await page.locator('#member-request').waitFor();
    assert.equal(await page.locator('#modal-content').getByRole('button', { name: /Message/ }).count(), 0, 'non-contacts get a request, not Message');
    await page.locator('#member-request-note').fill('Hi from the room');
    await page.locator('#member-request').click();
    await page.locator('#request-sent-note').waitFor();
    assert.match(await page.locator('#request-sent-note').innerText(), /Request sent\. Waiting for Sky to accept\./);
    assert.equal(await page.evaluate(() => window.lastNote), 'Hi from the room');
    await page.evaluate(() => $('modal').close());
    assert.match(await page.locator('.requests-row').innerText(), /Sent by you \(1\)/);
    await page.locator('.requests-row').click();
    await page.locator('#modal-content .sent-request', { hasText: 'Sky' }).getByRole('button', { name: 'Cancel' }).click();
    await page.locator('#request-cancel-confirm').click();
    await page.waitForFunction(() => testCalls.some(c => c.op === 'chat_request_cancel'));
    await page.waitForFunction(() => !document.querySelector('.requests-row'));
    // Settings → Chat: Allow chat requests (on by default).
    await page.evaluate(() => openSettingsPage('chat'));
    assert.match(await page.locator('#modal-content').innerText(), /Allow chat requests/);
    await page.evaluate(() => $('modal').close());

    // Older messages (R1)
    await page.locator('.conversation-row').filter({ hasText: 'Bob' }).click();
    const older = page.locator('#messages .history-button', { hasText: 'Show older messages (3)' });
    await older.waitFor();
    await page.screenshot({ path: path.join(output, 'older-button-mobile.png') });
    await older.click();
    await page.locator('#modal-title', { hasText: 'Older messages (3)' }).waitFor();
    await page.locator('#modal-content').getByText('Older note 1').waitFor();
    await page.locator('#modal-content .older-delete').first().click();
    await page.locator('#modal-title', { hasText: 'Older messages (2)' }).waitFor();
    await page.screenshot({ path: path.join(output, 'older-list-mobile.png') });
    await page.evaluate(() => document.getElementById('modal').close());

    // Price (iOS 193): shown on Home, never names its source
    await page.evaluate(() => selectTab('wallet'));
    await page.evaluate(() => refreshUsd(true));
    await page.waitForFunction(() => /NOID \$0\.0943/.test(document.getElementById('noid-price')?.textContent || ''));
    await page.screenshot({ path: path.join(output, 'price-home-mobile.png') });
    await page.locator('#settings-button').click();
    await page.locator('#settings-privacynet').click(); // iOS 68: Privacy and network › Network
    await page.locator('#modal-content .settings-row:has(strong:text-is("Network"))').click(); // the design notes: Live USD sits under Network
    await page.locator('#modal-content').getByText('Live USD estimates').waitFor();
    const settings = await page.locator('#modal-content').innerText();
    assert.match(settings, /Updated \d/);
    for (const name of ['SafeTrade', 'CoinPaprika', 'Paprika', 'NOID Scan quote']) assert.ok(!settings.includes(name), `Settings must not name the price source (${name})`);
    const everywhere = await page.evaluate(() => document.documentElement.innerText);
    assert.ok(!/coinpaprika|safetrade/i.test(everywhere), 'no price source named anywhere');
    // An empty verified wallet is told at once instead of waiting for a payment to be prepared.
    await page.evaluate(() => { testState.chain = { height: 100, balance: '0.000000', running: false }; paramo1dUpdate(JSON.parse(JSON.stringify(testState))); });
    const before = await page.evaluate(() => testCalls.filter(c => c.op === 'payment_preview').length);
    await page.evaluate(() => reviewPayment('o1fixture-bob', '1'));
    assert.equal(await page.evaluate(() => testCalls.filter(c => c.op === 'payment_preview').length), before, 'a zero balance is refused at once');
  } finally { await browser.close(); server.close(); }
  assert.deepEqual(errors, []);
  console.log('requests, older messages and price checks passed');
})().catch(error => { console.error(error); process.exitCode = 1; });
