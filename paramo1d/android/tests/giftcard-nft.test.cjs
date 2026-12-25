// 24 Dec (the design notes §3): a gift card can hold a Parano1d name. This
// app moves only a card's NOID, so a card that holds a name or another NFT is never claimed or taken back here: no
// Claim button, nothing planned, a pointer to parano1dworld.com. A card with NOID only still claims as before.
const assert = require('node:assert/strict');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server } = require('./ui.test.cjs');

const NAMED = 'a1'.repeat(32), MANY = 'a2'.repeat(32), ONE = 'a3'.repeat(32), PLAIN = 'cd'.repeat(32), UNKNOWN = 'a4'.repeat(32);
(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await page.addInitScript(() => { window.testKeepHome = true; });
    await bridge(page);
    await page.addInitScript((k) => {
      const base = window.Paramo1d.request.bind(window.Paramo1d);
      window.giftCalls = [];
      window.Paramo1d.request = (id, encoded) => {
        const r = JSON.parse(encoded);
        const reply = (result) => queueMicrotask(() => window.paramo1dReply(id, { ok: true, result }));
        const fail = (error) => queueMicrotask(() => window.paramo1dReply(id, { ok: false, error }));
        if (r.op === 'gift_check') {
          window.giftCalls.push(r);
          const card = { gift_address: 'o1gift', balance: '0.050000', balance_micronoid: '50000', height: 300001 };
          if (r.gift_key === k.UNKNOWN) return fail('Couldn’t check whether this card also holds a name or another NFT. Nothing was moved. Open the NFTs tab once so this phone can check, or try again in a moment.');
          if (r.gift_key === k.NAMED) return reply({ ...card, holds_nft: true, nft_count: 1, nft_name: 'neo' });
          if (r.gift_key === k.MANY) return reply({ ...card, holds_nft: true, nft_count: 3 });
          if (r.gift_key === k.ONE) return reply({ ...card, balance: '0.000000', balance_micronoid: '0', holds_nft: true, nft_count: 1 });
          return reply({ ...card, balance: '5.000000', balance_micronoid: '5000000', holds_nft: false, nft_count: 0 });
        }
        if (r.op === 'payment_preview' && r.gift_key) { window.giftCalls.push(r); return reply({ review_id: 'gift-review', to: r.address, amount: '4.990000', fee: '0.010000', total: '5.000000', height: 300001, using_saved_state: false }); }
        return base(id, encoded);
      };
    }, { NAMED, MANY, ONE, PLAIN, UNKNOWN });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof Payments === 'object');
    const open = async (key) => {
      await page.evaluate(() => { try { $('modal').close(); } catch { } window.giftCalls.length = 0; Payments.showGift(); });
      await page.fill('#gift-link', 'https://parano1dworld.com/#Claim?k=' + key);
      await page.click('#gift-check');
    };
    const previews = async () => (await page.evaluate(() => window.giftCalls)).filter(c => c.op === 'payment_preview').length;

    await open(NAMED); await page.locator('#gift-holds-nft').waitFor();
    assert.equal(await page.locator('#gift-holds-nft').innerText(), 'This card holds the Parano1d name @neo.');
    assert.match(await page.locator('#gift-holds-nft-note').innerText(), /can’t move a card’s NFT yet\. Claim the card on parano1dworld\.com, so the NFT moves into your wallet with the NOID\. Nothing was moved\./);
    assert.equal(await page.locator('#gift-claim').count(), 0, 'no Claim button'); assert.equal(await previews(), 0, 'nothing planned');
    assert.equal(await page.locator('#gift-link').inputValue(), '', 'the key is cleared from the field');
    checks.push('A card that holds a name: “This card holds the Parano1d name @neo.”, sent to parano1dworld.com, no Claim button, nothing planned');

    await open(MANY); await page.locator('#gift-holds-nft').waitFor();
    assert.equal(await page.locator('#gift-holds-nft').innerText(), 'This card holds 3 NFTs.'); assert.equal(await page.locator('#gift-claim').count(), 0);
    await open(ONE); await page.locator('#gift-holds-nft').waitFor();
    assert.equal(await page.locator('#gift-holds-nft').innerText(), 'This card holds an NFT.');
    assert.equal(await page.locator('#gift-empty').count(), 0, 'a card with an NFT and no NOID is not called empty');
    checks.push('Several NFTs, or one NFT and no NOID: the same stop, never “empty”');

    await open(UNKNOWN); await page.locator('#gift-error').waitFor();
    assert.match(await page.locator('#gift-error').innerText(), /Nothing was moved/); assert.equal(await page.locator('#gift-claim').count(), 0); assert.equal(await previews(), 0);
    checks.push('A check that can’t be made waits: the reason is shown and there is no Claim button');

    // Take back (the giver's own card): the same stop, pointed at the website.
    await page.evaluate((k) => { $('modal').close(); window.giftCalls.length = 0; Payments.showGift({ takeBack: true, key: k }); }, NAMED);
    await page.locator('#gift-holds-nft').waitFor();
    assert.match(await page.locator('#gift-holds-nft-note').innerText(), /Take the card back on parano1dworld\.com, so the NFT comes back with the NOID\. Nothing was moved\./);
    assert.equal(await page.locator('#gift-claim').count(), 0); assert.equal(await previews(), 0);
    checks.push('Take back of a card that holds a name: stopped the same way');

    await open(PLAIN); await page.locator('#gift-claim').waitFor();
    assert.equal(await page.locator('#gift-holds-nft').count(), 0);
    await page.click('#gift-claim'); await page.locator('#sheet-approve').waitFor();
    assert.equal(await previews(), 1);
    checks.push('A card with NOID only still claims as before');

    assert.deepEqual(errors, []);
    console.log(checks.map(c => '✓ ' + c).join('\n')); console.log(`giftcard-nft: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
