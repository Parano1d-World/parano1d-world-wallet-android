/* Gift Cards tab (internal edition): gift card with v2 claim code, paper wallet, merch balance, claim of paper keys. */
const assert = require('node:assert/strict');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server, output } = require('./ui.test.cjs');

const KEY = '000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f';
async function main() {
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] }); // no calls to Google during tests
  const errors = [];
  try {
    for (const width of [320, 390]) {
    const page = await browser.newPage({ viewport: { width, height: 844 } });
    page.on('pageerror', (e) => errors.push(e.message));
    await page.addInitScript(() => { window.testKeepHome = true; window.testHeldPoll = 200; try { localStorage.setItem('parano1d.giftcards.tab', 'on'); } catch { } });
    await bridge(page);
    await page.addInitScript((KEY) => {
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      let cards = []; window.gcCalls = [];
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded); window.gcCalls.push(r);
        const reply = (result) => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result }));
        const fail = (error) => queueMicrotask(() => window.paramo1dReply(id, { ok: false, error }));
        if (r.op === 'gift_new_key') return reply({ key: KEY, address: 'o1giftcardaddressfixture00000000000000000000000000000000000' });
        if (r.op === 'gift_card_next') return reply({ key: KEY, address: 'o1giftcardaddressfixture00000000000000000000000000000000000', index: 20, root: 'o1rootwallet' });
        if (r.op === 'gift_card_reclaim') return r.root === 'o1rootwallet' && r.index === 20 ? reply({ key: KEY }) : fail('Switch to the wallet that made this card first.');
        if (r.op === 'gift_card_find') return reply({ root: 'o1rootwallet', cards: [{ index: 3, address: 'o1foundcard', balance_micronoid: '2000000' }] });
        if (r.op === 'app_store_link') return reply({ url: 'https://apps.apple.com/us/app/parano1d-world-wallet/id1234567890' });
        if (r.op === 'gift_address') return reply({ address: r.key === KEY ? 'o1giftcardaddressfixture00000000000000000000000000000000000' : 'o1other' });
        if (r.op === 'gift_card_save') { if (Object.keys(r).some(k => /key|code|link/.test(k))) return fail('secret sent'); cards = [r, ...cards.filter(c => c.address !== r.address)]; return reply({ cards }); }
        if (r.op === 'gift_cards') return reply({ cards, root: 'o1rootwallet' });
        if (r.op === 'gift_card_remove') { cards = cards.filter(c => c.address !== r.address); return reply({ cards }); }
        if (r.op === 'secure_screen' || r.op === 'print_html' || r.op === 'share' || r.op === 'gift_share_image' || r.op === 'copy' || r.op === 'open_link' || r.op === 'gift_compose') return reply({ ok: true });
        if (r.op === 'usd_quote') return reply({ usd: '0.1125', updated_ms: Date.now() });
        if (r.op === 'merch_balance') return reply({ code: 'NOID-AAAA-BBBB-CCCC-DDDD', left_cents: 1250, issued_cents: 2500 });
        if (r.op === 'gift_check') return reply({ gift_address: 'o1gift', balance: '1.000000', balance_micronoid: '1000000', height: 300001 });
        if (r.op === 'gift_card_funded') { cards = cards.map(c => c.address === r.address ? (({ unfunded, ...rest }) => ({ ...rest, fund_txid: r.txid, ...(r.micro ? { micro: r.micro } : {}) }))(c) : c); return reply({ cards }); }
        if (r.op === 'gift_card_held') return reply({ address: r.address, micro: window.testHeld || '0' });
        if (r.op === 'paste_text') return reply({ text: window.testClipboard || '' });
        if (r.op === 'payment_preview' && r.send_max) return window.testBusyCard ? fail('All NOID here is already in a transfer that is confirming. Try again after it confirms.')
          : reply({ review_id: 'review-max', to: r.address, amount: '0.990000', fee: '0.010000', total: '1.000000', left_pieces: window.testLeftPieces || 0, height: 300001, valid_through_height: 300096 });
        return base(id, encoded);
      };
    }, KEY);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof GiftCardsUI === 'object' && !!document.querySelector('.mobile-tabs [data-tab="giftcards"]'));
    assert.equal(await page.locator('.mobile-tabs [data-tab="giftcards"]').isVisible(), true, 'The Gift Cards tab shows when turned on');
    assert.equal(await page.locator('.mobile-tabs').evaluate(n => n.scrollWidth <= n.clientWidth + 1), true, 'The tab bar still fits');
    await page.locator('.mobile-tabs [data-tab="giftcards"]').click();
    await page.locator('#gc-make').waitFor();

    // ---- Gift card: the website's 18 designs, dollar amounts, For / From / Message ----
    const keys = await page.evaluate(() => GiftThemes.KEYS);
    assert.equal(keys.length, 18, 'Eighteen designs');
    assert.deepEqual(await page.evaluate(() => GiftThemes.GROUPS.map(g => GiftThemes.LIST.filter(t => t.group === g).length)), [10, 7, 1]);
    const sizes = await page.evaluate((keys) => Promise.all(keys.map(k => new Promise(r => { const i = new Image(); i.onload = () => r(`${k}:${i.naturalWidth === 1200 && Math.abs(i.naturalHeight - 759) <= 4 ? 'ok' : i.naturalWidth + 'x' + i.naturalHeight}`); i.onerror = () => r(`${k}:missing`); i.src = GiftThemes.image(k); }))), keys);
    assert.deepEqual(sizes, keys.map(k => `${k}:ok`), 'Every design loads its 1200 × 759 picture');
    assert.equal(await page.locator('.gc-preview .gc-face.gc-t-christmas').count(), 1, 'Christmas is the default design');
    assert.equal(await page.locator('.gc-preview .gc-heading').innerText(), 'Merry Christmas');
    assert.equal(await page.inputValue('#gc-message'), 'Wishing you a wonderful year ahead.', 'The design fills in its suggested message');
    await page.waitForFunction(() => /223/.test(document.querySelector('#gc-sample')?.innerText || ''));
    await page.locator('#gc-sample').screenshot({ path: path.join(output, `giftcards-sample-${width}.png`) });
    await page.locator('.gc-picker').screenshot({ path: path.join(output, `giftcards-picker-${width}.png`) });
    await page.waitForFunction(() => /\$25 ≈ 223 NOID/.test(document.querySelector('#gc-conversion')?.textContent || ''));
    assert.equal(await page.locator('.gc-preview .gc-amount strong').innerText(), '223', '$25 at $0.1125 rounds up to whole NOID');
    await page.click('[data-usd="5"]'); assert.equal(await page.locator('.gc-preview .gc-amount strong').innerText(), '45');
    await page.click('[data-usd="other"]'); await page.fill('#gc-other-usd', '1'); assert.equal(await page.locator('.gc-preview .gc-amount strong').innerText(), '8.89', 'Below 10 NOID rounds up to 0.01');
    await page.click('.gc-designs [data-design="thanks"]');
    assert.equal(await page.inputValue('#gc-message'), 'I really appreciate you.');
    assert.equal(await page.locator('.gc-preview .gc-face.gc-t-thanks.gc-dark').count(), 1, 'Thank-you uses dark text');
    await page.fill('#gc-message', 'Enjoy it!'); await page.selectOption('#gc-design', 'gold');
    assert.equal(await page.inputValue('#gc-message'), 'Enjoy it!', 'A message the giver typed is kept when the design changes');
    assert.equal(await page.locator('.gc-designs [data-design="gold"]').getAttribute('aria-pressed'), 'true', 'The drop-down and the samples agree');
    await page.click('[data-usd="other"]'); await page.click('#gc-unit [data-unit="noid"]');
    assert.equal(await page.locator('#gc-other-usd').isVisible(), false, 'Under Other: NOID instead of dollars');
    assert.equal(await page.locator('#gc-mode [data-mode="two"]').getAttribute('aria-pressed'), 'true', 'Two-step is the default');
    assert.match(await page.locator('#gc-mode-note').innerText(), /Safest\./);
    await page.fill('#gc-amount', '0.001'); await page.click('#gc-make'); await page.getByText('A gift card needs at least 0.01 NOID').waitFor();
    await page.fill('#gc-amount', '25'); await page.fill('#gc-to', 'Sam'); await page.fill('#gc-from', 'Jordan');
    assert.equal(await page.locator('.gc-preview .gc-face.gc-t-gold .gc-amount strong').innerText(), '25');
    assert.equal(await page.locator('.gc-preview .gc-from').innerText(), 'From Jordan');
    assert.equal(await page.locator('.gc-preview .gc-left').evaluate(n => n.getBoundingClientRect().width <= n.parentElement.getBoundingClientRect().width * 0.6 + 1), true, 'Text stays in the left 60%');
    await page.screenshot({ path: path.join(output, `giftcards-form-${width}.png`) });
    await page.click('#gc-make'); await page.locator('#gc-code').waitFor({ timeout: 20000 });
    const code = await page.locator('#gc-code').innerText();
    assert.match(code, /^[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}-[2-9A-HJKMNP-Z]{4}$/);
    const calls = await page.evaluate(() => window.gcCalls);
    assert(calls.some(c => c.op === 'secure_screen' && c.on === true), 'Secret screen is kept out of screenshots');
    const saved = calls.find(c => c.op === 'gift_card_save');
    assert.deepEqual(Object.keys(saved).sort(), ['address', 'design', 'from', 'index', 'message', 'micro', 'op', 'root', 'to', 'unfunded', 'usd_cents'].sort());
    assert.equal(saved.unfunded, true, 'Saved as not funded until the funding payment is sent');
    // iOS 225: funding is part of making. The payment review opens at once with the card's address and amount.
    await page.locator('#sheet-approve').waitFor();
    const fundPreview = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'payment_preview').pop();
    assert.equal(fundPreview.address, 'o1giftcardaddressfixture00000000000000000000000000000000000'); assert.equal(fundPreview.amount, '25');
    assert.equal(await page.locator('#modal').getByText('From your wallet to the gift card’s address.').count(), 1);
    await page.evaluate(() => $('modal').close()); // backing out
    await page.locator('#gc-fund-state').getByText('NOT FUNDED YET').waitFor();
    assert.equal(await page.locator('#gc-fund').isDisabled(), false, 'Fund stays on the card');
    assert.equal(await page.locator('.gc-step-n').count() + await page.getByText(/STEP \d OF \d/).count(), 0, 'No step labels on the made card');
    await page.check('#gc-saved');
    assert.equal(await page.locator('#gc-send, #gc-share, #gc-print, #gc-email, #gc-phone').count(), 0, 'No send or print options before funding (13 Dec)');
    await page.uncheck('#gc-saved');
    await page.click('#gc-fund'); await page.locator('#sheet-approve').waitFor();
    await page.click('#sheet-approve'); await page.click('#sheet-approve');
    await page.locator('#gc-funded-continue').waitFor();
    const funded = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_card_funded').pop();
    assert.equal(funded.address, 'o1giftcardaddressfixture00000000000000000000000000000000000'); assert.match(funded.txid, /^[0-9a-f]{64}$/);
    await page.click('#gc-funded-continue');
    await page.locator('#gc-fund-state').getByText('FUNDED · CONFIRMING').waitFor();
    assert.equal(await page.locator('#gc-fund').count(), 0, 'No second Fund button');
    assert.equal(saved.micro, '25000000'); assert.equal(saved.design, 'gold'); assert.equal(saved.from, 'Jordan'); assert.equal(saved.usd_cents, 0, 'An exact NOID card has no dollar value');
    assert.equal(saved.index, 20); assert.equal(saved.root, 'o1rootwallet');
    assert.equal(await page.locator('#gc-code').isVisible(), true, 'The claim code shows at once so it can be saved');
    // 13 Dec (owner): no card picture and no sending until the card's address holds NOID.
    assert.equal(await page.locator('.gc-preview .gc-face:not(.gc-face-blank)').count(), 0, 'No picture before the card is loaded');
    assert.equal(await page.locator('#gc-face-pending').innerText(), '', 'The blank card carries no amount, names or message');
    assert.equal(await page.locator('#gc-pending-note').innerText(), 'Waiting for the NOID to reach the card. The card, and the options to send or print it, appear once it’s loaded.');
    await page.locator('#gc-held-empty').waitFor();
    await page.screenshot({ path: path.join(output, `giftcards-blank-${width}.png`) });
    await page.check('#gc-saved');
    assert.equal(await page.locator('#gc-send, #gc-email-send, #gc-text, #gc-share, #gc-print, #gc-email, #gc-phone').count(), 0, 'Send and print are hidden until the card holds NOID');
    await page.evaluate(() => { window.testHeld = '25000000'; });
    await page.locator('#gc-fund-state').getByText('LOADED').waitFor();
    for (const id of ['#gc-email-send', '#gc-text', '#gc-share', '#gc-print']) assert.equal(await page.locator(id).isDisabled(), false, `${id} on once loaded and the code is saved`);
    await page.uncheck('#gc-saved');
    for (const id of ['#gc-email-send', '#gc-text', '#gc-share', '#gc-print']) assert.equal(await page.locator(id).isDisabled(), true, `${id} locked until the code is saved`);
    assert.equal(await page.locator('#gc-code-send').isVisible(), false);
    await page.check('#gc-saved');
    assert((await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_card_held').every(c => c.address === 'o1giftcardaddressfixture00000000000000000000000000000000000'), 'Checks only the card address');
    assert.equal(await page.locator('#gc-held-differs').count(), 0, 'No note when the held amount is the card amount');
    assert.equal(await page.locator('.gc-preview .gc-amount strong').innerText(), '25');
    assert.equal(await page.locator('#gc-saved').isChecked(), true, 'The saved tick survives the redraw');
    await page.click('#gc-share');
    await page.waitForFunction(() => window.gcCalls.some(c => c.op === 'gift_share_image'));
    const sharedCall = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_share_image').pop();
    // iOS 226: Share sends the card front as a 2400 px PNG with the message; the picture never carries the link or code.
    const pngSize = await page.evaluate(b64 => new Promise(r => { const i = new Image(); i.onload = () => r(`${i.naturalWidth}x${i.naturalHeight}`); i.src = 'data:image/png;base64,' + b64; }), sharedCall.png_base64);
    assert.equal(pngSize, '2400x1518');
    await page.evaluate(b64 => { const i = new Image(); i.id = 'share-png'; i.style = 'position:fixed;top:0;left:0;width:390px;z-index:99999'; i.src = 'data:image/png;base64,' + b64; document.body.append(i); }, sharedCall.png_base64);
    await page.locator('#share-png').screenshot({ path: path.join(output, `giftcards-share-png-${width}.png`) }); await page.evaluate(() => document.getElementById('share-png').remove());
    assert.equal(sharedCall.subject, 'Jordan sent you a Parano1d gift card');
    assert(sharedCall.text.startsWith('Hi Sam! Enjoy it! - Jordan \nA Parano1d gift card for you: 25 NOID. Claim it here: https://parano1dworld.com/gift/gold#v=2&c='), sharedCall.text);
    assert(sharedCall.text.endsWith("It's locked with a claim code. Jordan will send you the code separately (it looks like ABCD-EFGH-JKMN).\nGet the Parano1d World Wallet app: https://apps.apple.com/us/app/parano1d-world-wallet/id1234567890"), sharedCall.text);
    const link = sharedCall.text.match(/https:\/\/parano1dworld\.com\/gift\/\S+/)[0];
    assert.match(link, /^https:\/\/parano1dworld\.com\/gift\/gold#v=2&c=[A-Za-z0-9_-]{102}&d=gold&t=Sam&f=Jordan&m=Enjoy%20it%21$/, 'Tap-to-open link (website kit 1645)');
    assert.match(link, /^[A-Za-z0-9_=&%.#:\/?-]+$/, "Passes the website's strict link check");
    assert(!link.includes(code.replace(/-/g, '')), 'The link never carries the code');
    assert.equal(await page.evaluate(async ([link, code]) => GiftCardV2.open(GiftCardV2.parseLink(link).blob, code), [link, code]), KEY, 'The made link (with display fields) opens to the card key');
    assert.deepEqual(await page.evaluate((link) => GiftThemes.parseDisplay(link), link), { design: 'gold', to: 'Sam', from: 'Jordan', message: 'Enjoy it!' });
    assert.equal(await page.locator('#gc-code-send').isVisible(), true, 'After sending, the claim code is offered separately');
    await page.fill('#gc-phone', '+1 (555) 010-1234'); await page.click('#gc-text-code');
    const codeSms = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_compose').pop();
    assert.deepEqual(codeSms, { op: 'gift_compose', kind: 'sms', to: '+15550101234', body: `The claim code for your Parano1d gift card from Jordan: ${code}` });
    await page.click('#gc-text');
    const cardSms = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_compose').pop();
    assert.equal(cardSms.kind, 'sms'); assert(cardSms.body.includes(link) && !cardSms.body.includes(code), 'The card text has the link and never the code');
    await page.fill('#gc-email', 'sam@example.com'); await page.click('#gc-email-send');
    const mail = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_compose').pop();
    assert.equal(mail.kind, 'email'); assert.equal(mail.to, 'sam@example.com'); assert.equal(mail.subject, 'Jordan sent you a Parano1d gift card');
    assert(mail.body.startsWith('Hi Sam,\n\nEnjoy it!\n\n- Jordan\n\nYou\'ve been given a Parano1d gift card: 25 NOID.') && mail.body.includes(link) && !mail.body.includes(code));
    await page.click('#gc-print');
    await page.waitForFunction(() => window.gcCalls.some(c => c.op === 'print_html'));
    const printed = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'print_html').pop().html;
    assert(printed.includes(code) && printed.includes('fold here') && printed.includes('For Sam') && printed.includes('From Jordan'), 'Folded print page with the code inside');
    assert(printed.includes('Get Parano1d World Wallet on the App Store'), 'The printout points to the app once it is live');
    assert(/<img src="data:image\/jpeg;base64,/.test(printed), 'The print page carries the design picture');
    await page.screenshot({ path: path.join(output, `giftcards-made-${width}.png`) });
    // Old links and the app link still parse; the claim code is picked out of a pasted code message.
    const oldLink = link.replace('/gift/gold#', '/#Claim?');
    assert.equal(await page.evaluate(l => GiftCardV2.parseLink(l)?.version, oldLink), 2);
    assert.equal(await page.evaluate(l => GiftCardV2.parseLink(l)?.version, oldLink.replace('https://parano1dworld.com/#Claim?', 'paramo1d://claim?')), 2);
    assert.equal(await page.evaluate(() => GiftCardV2.parseLink('https://parano1dworld.com/gift/../#v=2&c=x')), null);
    assert.deepEqual(await page.evaluate(() => ['The claim code for your Parano1d gift card from Test: K7MQ-2XWP-9HDR', 'ksjwr5a583bz', 'KSJW R5A5 83BZ', 'k7mq'].map(GiftThemes.codeFrom)), ['K7MQ2XWP9HDR', 'KSJWR5A583BZ', 'KSJWR5A583BZ', 'K7MQ']);

    // ---- Claim screen draws the card from the link's display fields; the amount comes from the node ----
    await page.evaluate(() => Payments.showGift());
    await page.fill('#gift-link', `The claim code for your Parano1d gift card from Jordan: ${code}`);
    assert.equal(await page.inputValue('#gift-code'), code, 'A code pasted into the link box moves to the code box');
    assert.match(await page.locator('#gift-code-hint').innerText(), /That’s the claim code/);
    await page.fill('#gift-link', link);
    assert.equal(await page.locator('#gift-face .gc-face.gc-t-gold').count(), 1);
    assert.equal(await page.locator('#gift-face .gc-amount strong').innerText(), 'A NOID gift for you');
    assert.equal(await page.locator('#gift-face .gc-to').innerText(), 'For Sam');
    assert.equal(await page.locator('#gift-sender-note').innerText(), 'The names and message were written by the sender. The amount is checked by this phone’s node.');
    await page.fill('#gift-code', code); await page.click('#gift-check'); await page.locator('#gift-claim').waitFor({ timeout: 30000 });
    assert.equal(await page.locator('#gift-face .gc-amount strong').innerText(), '1', 'The node’s balance, not the link');
    await page.screenshot({ path: path.join(output, `giftcards-claim-face-${width}.png`) });
    await page.evaluate(() => $('modal').close());
    // A tapped /gift/ link opens the Claim screen prefilled: card front first, Claim turns it over to the code.
    await page.evaluate(l => window.parano1dOpenClaim(l), link);
    await page.locator('#gift-turn').waitFor();
    assert.equal(await page.locator('#gift-face .gc-face.gc-t-gold').count(), 1);
    assert.equal(await page.locator('#gift-code').isVisible(), false, 'The code waits on the back');
    await page.screenshot({ path: path.join(output, `giftcards-tapped-front-${width}.png`) });
    await page.click('#gift-turn'); await page.locator('#gift-code').waitFor();
    await page.evaluate(c => { window.testClipboard = `The claim code for your Parano1d gift card from Jordan: ${c}`; }, code);
    await page.click('#gift-code-paste');
    assert.equal(await page.inputValue('#gift-code'), code, 'Paste picks the code out of the whole message');
    await page.click('#gift-check'); await page.locator('#gift-claim').waitFor({ timeout: 30000 });
    assert.equal(await page.locator('#gift-holds').innerText(), 'This card holds 1 NOID. Ignore any other amount you were shown.', 'The claim screen names the verified amount (13 Dec)');
    assert.equal(await page.locator('#gift-face .gc-amount strong').innerText(), '1', 'The claim card shows what it holds');
    await page.evaluate(() => { window.testLeftPieces = 96; });
    await page.click('#gift-claim'); await page.locator('#sheet-approve').waitFor();
    const maxPlan = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'payment_preview').pop();
    assert.equal(maxPlan.send_max, true, 'One send-max plan, no probe and no amount'); assert.equal(maxPlan.amount, undefined); assert.equal(maxPlan.gift_key, KEY);
    assert.match(await page.locator('#gift-into').innerText(), /Into/);
    assert.match(await page.locator('#gift-left-pieces').innerText(), /largest 504; the rest \(96 pieces\) moves in a second claim/);
    await page.screenshot({ path: path.join(output, `giftcards-claim-into-${width}.png`) });
    await page.evaluate(() => { window.testLeftPieces = 0; $('modal').close(); });

    // ---- One-step: the key in the link, no code; the giver confirms they understand ----
    await page.evaluate(() => selectTab('giftcards'));
    await page.click('#gc-another'); // the made card stays until Make another, lock or 5 minutes away (iOS 225)
    await page.locator('#gc-make').waitFor();
    await page.click('#gc-mode [data-mode="one"]');
    assert.match(await page.locator('#gc-mode-note').innerText(), /anyone who sees the link or its QR can claim it first/);
    await page.fill('#gc-to', 'Alex'); await page.click('#gc-make'); await page.locator('#gc-one-step-note').waitFor({ timeout: 20000 });
    assert.equal(await page.locator('#gc-code').count(), 0, 'No claim code for One-step');
    assert.equal(await page.locator('#gc-saved').count(), 0, 'One-step has no tick (iOS 215)');
    await page.locator('#sheet-approve').waitFor(); await page.click('#sheet-approve'); await page.click('#sheet-approve');
    await page.evaluate(() => { window.testHeld = '0'; });
    await page.click('#gc-funded-continue');
    assert.equal(await page.locator('#gc-text').count(), 0, 'One-step waits for the NOID to be on the card');
    // 13 Dec (owner): a card typed as a large amount that holds only 0.1 NOID never shows or sends the typed amount.
    await page.evaluate(() => { window.testHeld = '100000'; });
    await page.locator('#gc-held-differs').waitFor();
    const typedOne = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_card_save').pop().micro;
    assert.notEqual(typedOne, '100000');
    assert.equal(await page.locator('.gc-preview .gc-amount strong').innerText(), '0.1', 'The picture shows what the card holds');
    assert.match(await page.locator('#gc-held-differs').innerText(), /This card holds 0\.1 NOID, not the [\d,.]+ NOID you entered\./);
    await page.screenshot({ path: path.join(output, `giftcards-held-differs-${width}.png`) });
    // A long held amount still fits the card front, with one NOID label.
    await page.evaluate(() => { const box = document.createElement('div'); box.className = 'gc-preview'; box.id = 'gc-long-test'; box.style.width = getComputedStyle(document.querySelector('.gc-preview')).width;
      box.append(GiftThemes.face({ design: 'christmas', amount: GiftThemes.plain('1234567891234'), to: 'Alex', from: '', message: 'Wishing you a wonderful year ahead.', address: 'o1x' })); document.querySelector('.gc-preview').after(box); });
    assert.match(await page.locator('#gc-long-test .gc-amount').innerText(), /1,234,567\.891234/);
    const fits = await page.locator('#gc-long-test .gc-amount').evaluate(n => { const a = n.getBoundingClientRect(), f = n.closest('.gc-face').getBoundingClientRect(); return a.right <= f.right + 0.5 && a.left >= f.left - 0.5 && [...n.children].every(c => c.scrollWidth <= c.clientWidth + 1 && c.getBoundingClientRect().right <= f.right + 0.5) && (n.textContent.match(/NOID/g) || []).length === 1; });
    assert.equal(fits, true, 'A long amount fits the card with one NOID label');
    await page.locator('#gc-long-test').screenshot({ path: path.join(output, `giftcards-held-long-${width}.png`) });
    await page.evaluate(() => document.getElementById('gc-long-test').remove());
    assert.equal(await page.locator('#gc-text').isDisabled(), false, 'One-step sends once loaded, no tick');
    await page.click('#gc-text');
    const oneSms = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_compose').pop();
    assert(oneSms.body.includes('0.1 NOID') && !/\b223 NOID/.test(oneSms.body), 'The message names the held amount only');
    assert(!/\$\d/.test(oneSms.body), 'No dollar value when the held amount differs');
    const oneLink = oneSms.body.match(/https:\/\/parano1dworld\.com\/gift\/\S+/)[0];
    assert.equal(oneLink, `https://parano1dworld.com/gift/christmas#k=${KEY}&d=christmas&t=Alex&m=Wishing%20you%20a%20wonderful%20year%20ahead.`);
    assert(oneSms.body.includes("No code needed: whoever opens this link first can claim it, so claim it soon and don't forward it."));
    assert.equal(await page.locator('#gc-code-send').count(), 0, 'No "Text the claim code" for One-step');
    assert.equal((await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_card_save').pop().one_step, true);
    await page.click('#gc-print');
    await page.waitForFunction(() => window.gcCalls.filter(c => c.op === 'print_html').length >= 2);
    const onePrint = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'print_html').pop().html;
    assert(!onePrint.includes('class="code"') && onePrint.includes('anyone who scans this QR can claim it'), 'One-step printout: no code box, plain warning');
    await page.screenshot({ path: path.join(output, `giftcards-one-step-${width}.png`) });
    await page.click('#gc-another');

    // ---- Add NOID (iOS 225): only while unclaimed; the node checks the card first ----
    await page.locator('.gc-add').first().waitFor();
    await page.evaluate(() => { window.testBusyCard = true; });
    await page.locator('.gc-add').first().click();
    await page.getByText('This card is being claimed right now. Make a new card instead.').waitFor();
    await page.evaluate(() => { window.testBusyCard = false; });
    await page.locator('.gc-add').first().click();
    await page.locator('#gc-add-amount').waitFor({ timeout: 20000 });
    await page.fill('#gc-add-amount', '5'); await page.click('#gc-add-review'); await page.locator('#sheet-approve').waitFor();
    const topUp = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'payment_preview').pop();
    assert.equal(topUp.amount, '5'); assert.equal(topUp.send_max, undefined); assert.equal(topUp.gift_key, undefined, 'The top-up is a normal payment to the card');
    await page.click('#sheet-approve'); await page.click('#sheet-approve'); await page.locator('#gc-funded-continue').click();
    assert.equal((await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_card_funded').pop().micro, '6000000', 'Saved amount = node balance + top-up');
    // A card that was never funded (the app locked first) waits at the top with its Fund button.
    await page.evaluate(() => native('gift_card_save', { address: 'o1unfundedcard', micro: '3000000', design: 'love', unfunded: true }));
    await page.evaluate(() => { selectTab('wallet'); selectTab('giftcards'); });
    await page.locator('#gc-unfunded-callout .gc-fund-waiting').waitFor();
    assert.match(await page.locator('#gc-unfunded-callout').innerText(), /NOT FUNDED YET[\s\S]*3 NOID card/);
    assert.equal(await page.locator('.gc-take-back[data-address="o1unfundedcard"]').count(), 0, 'Nothing to take back from an unfunded card');
    await page.screenshot({ path: path.join(output, `giftcards-unfunded-${width}.png`) });

    // ---- Take back and find unclaimed cards ----
    await page.locator('.gc-take-back').first().waitFor();
    await page.locator('.gc-take-back').first().click();
    await page.locator('#gift-claim').waitFor({ timeout: 20000 });
    assert.match(await page.locator('#modal').innerText(), /Take back/);
    assert.equal(await page.locator('#gift-claim').innerText(), 'Take back 1.000000 NOID');
    assert.equal(await page.locator('#gift-holds').count(), 0, 'Take back has no "ignore" line');
    assert.equal((await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_check').pop().gift_key, KEY, 'The remade key is checked like any card');
    await page.evaluate(() => $('modal').close());
    // Share again (the card's own page, 13 Dec): blank card while checking, "No NOID on this card" when empty, then drawn from what it holds.
    await page.evaluate(() => { window.testHeld = '0'; });
    await page.locator('.gc-share-again').first().click();
    await page.locator('#gc-held-empty').getByText('No NOID on this card.').waitFor({ timeout: 20000 });
    assert.equal(await page.locator('.gc-preview .gc-face:not(.gc-face-blank)').count() + await page.locator('#gc-send').count(), 0, 'An empty card has no picture and no send options');
    await page.evaluate(() => { window.testHeld = '1500000'; });
    await page.locator('#gc-fund-state').getByText('LOADED').waitFor();
    assert.equal(await page.locator('.gc-preview .gc-amount strong').innerText(), '1.5');
    await page.click('#gc-another');
    await page.click('#gc-find'); await page.getByText('1 unclaimed card from this wallet. Tap Take back to move the NOID home.').waitFor();
    const foundSave = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_card_save').pop();
    assert.equal(foundSave.address, 'o1foundcard'); assert.equal(foundSave.index, 3); assert.equal(foundSave.root, 'o1rootwallet');
    assert.equal(await page.locator('.gc-take-back[data-address="o1foundcard"]').count(), 1);
    await page.screenshot({ path: path.join(output, `giftcards-list-${width}.png`) });

    // ---- Paper wallet ----
    await page.evaluate(() => selectTab('giftcards'));
    await page.click('[data-section="paper"]'); await page.locator('#pw-make').waitFor();
    assert.equal(await page.locator('#gc-network').count(), 1);
    await page.fill('#pw-password', 'short'); await page.fill('#pw-again', 'short'); await page.click('#pw-make'); await page.getByText('at least 10 characters').waitFor();
    await page.fill('#pw-password', 'correct horse battery'); await page.fill('#pw-again', 'correct horse battery'); await page.click('#pw-make');
    await page.locator('#pw-secret').waitFor({ timeout: 30000 });
    const secret = await page.locator('#pw-secret').innerText();
    assert.match(secret, /^p1wenc1\.[A-Za-z0-9_-]{22}\.[A-Za-z0-9_-]{16}\.[A-Za-z0-9_-]{64}$/);
    assert.equal(await page.evaluate(async (s) => PaperWallet.decrypt(s, 'correct horse battery'), secret), KEY);
    assert.equal(await page.evaluate(async (s) => PaperWallet.decrypt(s, 'wrong password!!').catch(e => e.message), secret), 'Wrong password, or the key text has a typo.');
    const tampered = secret.slice(0, -2) + (secret.endsWith('A') ? 'BB' : 'AA');
    assert.equal(await page.evaluate(async (s) => PaperWallet.decrypt(s, 'correct horse battery').catch(e => e.message), tampered), 'Wrong password, or the key text has a typo.');
    await page.screenshot({ path: path.join(output, `paper-wallet-${width}.png`) });
    await page.fill('#pw-test', secret); await page.locator('#giftcards-panel input[type="password"]').fill('correct horse battery');
    await page.click('#pw-check'); await page.getByText('✓ Matches this paper wallet. Safe to load.').waitFor({ timeout: 30000 });
    await page.click('#pw-print');
    const paperPrint = (await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'print_html').pop().html;
    assert(paperPrint.includes(secret) && paperPrint.includes('PUBLIC'), 'Paper wallet prints both halves');
    await page.click('#pw-done'); await page.locator('#pw-make').waitFor();
    assert.equal(await page.locator('#pw-secret').count(), 0, 'Done erases it');

    // ---- Merch card ----
    assert.equal(await page.locator('[data-section="merch"]').count(), 0, 'Three sections: the merch check lives under Claim');
    await page.click('[data-section="claim"]'); await page.click('#gc-merch-toggle');
    await page.fill('#merch-code', 'noid aaaa bbbb cccc dddd'); await page.click('#merch-check');
    await page.getByText('$12.50 left of $25.00').waitFor();

    // ---- Claim: protected paper key + password, and a plain key with spaces ----
    await page.click('#gc-claim-open');
    await page.fill('#gift-link', secret); assert.equal(await page.locator('#gift-password').isVisible(), true);
    await page.fill('#gift-password', 'correct horse battery'); await page.click('#gift-check'); await page.locator('#gift-claim').waitFor({ timeout: 30000 });
    assert.equal((await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'gift_check').pop().gift_key, KEY);
    await page.evaluate(() => $('modal').close()); await page.click('#gc-claim-open');
    await page.fill('#gift-link', `https://parano1dworld.com/#Claim?k=${KEY}&d=love`);
    assert.equal(await page.locator('#gift-v1-warning').innerText(), 'One-step card: no code needed. Anyone with this link can claim it, so claim it now.');
    assert.equal(await page.locator('#gift-face .gc-face.gc-t-love').count(), 1);
    await page.fill('#gift-link', KEY.match(/.{4}/g).join(' ')); assert.equal(await page.locator('#gift-v1-warning').isVisible(), true);
    await page.click('#gift-check'); await page.locator('#gift-claim').waitFor();
    await page.evaluate(() => $('modal').close());

    // Leaving the tab forgets everything and lifts the screenshot block.
    await page.evaluate(() => selectTab('wallet'));
    assert.equal((await page.evaluate(() => window.gcCalls)).filter(c => c.op === 'secure_screen').pop().on, false);
    await page.close();
    }
    assert.deepEqual(errors, []);
    console.log('PASS: Gift Cards tab at 320 and 390 px: Two-step and One-step, cards from wallet numbers with Take back and Find unclaimed cards, USD/NOID under Other, merch check under Claim, the App Store line, 18 designs load, picker and samples agree, dollar amounts round like the website, From and Message, links with d/t/f/m still open with the code, website send wording, claim screen draws the card; gift card (v2 link opens to the key, code only on screen, saving gates print/share/fund, fold print, funding prefill, forget), paper wallet (p1wenc1 round trip, wrong password and tampering refused, printout check, print, erase), merch balance, claim of protected and plain paper keys.');
  } finally { await browser.close(); server.close(); }
}
main().catch((error) => { console.error(error); process.exitCode = 1; server.close(); });
