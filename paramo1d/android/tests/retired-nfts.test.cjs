// 23 Dec (owner, after website kit 0123): the two retired names collections are hidden everywhere in the app, as on
// the website: not in the NFT gallery, not among the wallet's listed NFTs, not as a profile picture choice.
const assert = require('node:assert/strict');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');
const { bridge, server } = require('./ui.test.cjs');

const NAMES = 'abf6b83f460d38388ebb04499c82d081aba79f6d6aa97d089eb0ff569449ec23';
const OLD = '9226462e7c871481368f5679458d437514fe67b369ce7f76ab3a2cdec2a5d73c';
const MISTAKE = '212640a5fa1d36102074c4410cbb70017d411ac8337a3fdb06cf84655091849b';
const ART = 'cc'.repeat(32);
(async () => {
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox', '--disable-background-networking', '--disable-component-update', '--disable-sync', '--no-first-run'] });
  const errors = [], checks = [];
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
    page.on('pageerror', e => errors.push(e.stack || e.message));
    await bridge(page);
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => typeof state === 'object' && !!state?.profile);
    const view = await page.evaluate(({ NAMES, OLD, MISTAKE, ART }) => {
      const me = state.profile.address;
      const nft = (c, s) => ({ type: 'nft', owner: me, collection_id: c, serial: s, metadata_hash: 'ab'.repeat(32) });
      assetState.data = { installed: true, holdings: { height: 400000, items: [nft(NAMES, '4'), nft(OLD, '7'), nft(MISTAKE, '1'), nft(ART, '2')],
        collections: [{ collection_id: OLD }, { collection_id: MISTAKE }, { collection_id: ART }] },
        listings: { items: [{ seller: me, collection_id: OLD, serial: '8', ask_micronoid: '1000' }, { seller: me, collection_id: ART, serial: '3', ask_micronoid: '1000' }] }, markets: { items: [] } };
      const v = assetView();
      return { nfts: v.nfts.map(n => n.collection_id), listed: v.listed.map(n => n.collection_id), collections: v.collections.map(c => c.collection_id) };
    }, { NAMES, OLD, MISTAKE, ART });
    assert.deepEqual(view.nfts.sort(), [NAMES, ART].sort());
    assert.deepEqual(view.listed, [ART]);
    assert.ok(!view.collections.includes(OLD) && !view.collections.includes(MISTAKE), 'no retired collection groups');
    assert.ok(view.collections.includes(NAMES) && view.collections.includes(ART), 'others stay');
    checks.push('Gallery, collections and own listings leave out both retired names collections; the Parano1d Names and other NFTs stay');
    // A profile picture picked earlier from a retired collection: shared as initials, never an error.
    const shared = await page.evaluate(({ OLD }) => {
      const r = state.profile.id, me = state.profile.address;
      localStorage.setItem(`profile.avatar.mode.${r}`, 'nft'); localStorage.setItem(`profile.avatar.nft.${r}`, `${OLD}:7:${me}`);
      try { return { text: Avatars.selected() }; } catch (e) { return { error: e.message }; }
    }, { OLD });
    assert.equal(shared.error, undefined, 'no error for a hidden picture');
    assert.match(shared.text, /"kind":"initials"/); assert.ok(!shared.text.includes(OLD), 'the retired NFT is not shared');
    checks.push('A profile picture from a retired collection is shared as initials, not an error');
    // 24 Dec audit fix: an ordinary NFT picked as the profile picture is found in the verified holdings and shared.
    const art = await page.evaluate(({ ART }) => {
      const r = state.profile.id, me = state.profile.address;
      localStorage.setItem(`profile.avatar.nft.${r}`, `${ART}:2:${me}`);
      try { return { text: Avatars.selected() }; } catch (e) { return { error: e.message }; }
    }, { ART });
    assert.equal(art.error, undefined, 'a held NFT can be the profile picture');
    assert.match(art.text, /"kind":"nft"/); assert.ok(art.text.includes(ART) && art.text.includes('"serial":"2"'));
    checks.push('A held NFT picked as the profile picture is found in the verified holdings');
    assert.deepEqual(errors, []);
    console.log(checks.map(c => '✓ ' + c).join('\n')); console.log(`retired-nfts: ${checks.length} checks passed`);
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exit(1); });
