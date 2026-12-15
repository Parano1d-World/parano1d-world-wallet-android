// Real on-device translation check (owner, 11 Dec: "try to break it"). Not part of the usual suites: it needs one
// real language model (Spanish -> English, about 37 MB) in TMODELS/es_en, unpacked and listed in ready.json exactly as
// the app's TranslateModels leaves it. It loads the app's own engine files under the app's own Content-Security-Policy
// and translates a real sentence, so a policy that blocks the engine, a wrong file type or a bad fingerprint shows here.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright');

const assets = path.join(__dirname, '..', 'app', 'src', 'main', 'assets');
const models = process.env.TMODELS;
const csp = /http-equiv="Content-Security-Policy" content="([^"]+)"/.exec(fs.readFileSync(path.join(assets, 'index.html'), 'utf8'))[1];
const types = { '.js': 'text/javascript', '.wasm': 'application/wasm', '.json': 'application/json', '.html': 'text/html' };

const server = http.createServer((req, res) => {
  const url = decodeURIComponent(req.url.split('?')[0]);
  if (url === '/') { res.writeHead(200, { 'Content-Type': 'text/html' }); res.end(`<!doctype html><meta charset="utf-8"><meta http-equiv="Content-Security-Policy" content="${csp}"><script type="module" src="translate/local-translate.js"></script>`); return; }
  const root = url.startsWith('/tmodels/') ? models : assets;
  const file = path.normalize(path.join(root, url.startsWith('/tmodels/') ? url.slice('/tmodels/'.length) : url));
  if (!file.startsWith(root) || !fs.existsSync(file) || !fs.statSync(file).isFile()) { res.writeHead(404); res.end(); return; }
  res.writeHead(200, { 'Content-Type': types[path.extname(file)] || 'application/octet-stream' }); fs.createReadStream(file).pipe(res);
});

(async () => {
  assert.ok(models && fs.existsSync(path.join(models, 'es_en', 'ready.json')), 'TMODELS/es_en/ready.json is missing');
  const ready = JSON.parse(fs.readFileSync(path.join(models, 'es_en', 'ready.json'), 'utf8'));
  await new Promise(r => server.listen(0, '127.0.0.1', r));
  const browser = await chromium.launch({ executablePath: process.env.CHROME || undefined, headless: true, args: ['--no-sandbox'] });
  const checks = [];
  try {
    const page = await browser.newPage();
    const errors = [], outside = [];
    page.on('pageerror', e => errors.push(e.message));
    page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
    page.on('request', r => { if (!r.url().startsWith(`http://127.0.0.1:${server.address().port}/`)) outside.push(r.url()); });
    await page.goto(`http://127.0.0.1:${server.address().port}/`);
    await page.waitForFunction(() => !!window.LocalTranslate, null, { timeout: 15000 });
    checks.push('engine module loads under the app\'s Content-Security-Policy');
    const started = Date.now();
    const out = await page.evaluate(installed => Promise.race([
      window.LocalTranslate.translate('Buenos días a todos. ¿Quién está construyendo hoy?', 'es', 'en', installed),
      new Promise((_, reject) => setTimeout(() => reject(new Error('translation timed out after 90 s')), 90000)),
    ]).catch(e => 'ERR:' + (e && e.message)), { es_en: ready });
    console.log('translation:', JSON.stringify(out), `(${Date.now() - started} ms)`);
    assert.ok(!String(out).startsWith('ERR:'), 'the engine failed: ' + out + ' | page errors: ' + errors.join(' | '));
    assert.match(out, /good morning/i);
    assert.match(out, /today/i);
    checks.push('a real Spanish sentence is translated to English on this machine');
    // A tampered model must be refused (the fingerprint recorded at download time no longer matches).
    const bad = JSON.parse(JSON.stringify(ready)); bad.vocab.sha256 = '0'.repeat(64);
    const refused = await page.evaluate(installed => { window.LocalTranslate.reset(); return window.LocalTranslate.translate('Hola', 'es', 'en', installed).then(t => 'OK:' + t, e => 'ERR:' + (e && e.message)); }, { es_en: bad });
    assert.ok(String(refused).startsWith('ERR:'), 'a model file with the wrong fingerprint must not load: ' + refused);
    checks.push('a model file with the wrong fingerprint is refused');
    // Hostile text is returned as text, never run.
    const hostile = await page.evaluate(installed => { window.LocalTranslate.reset(); window.pwned = 0; return window.LocalTranslate.translate('<img src=x onerror="window.pwned=1"> hola', 'es', 'en', installed).catch(e => 'ERR:' + e.message); }, { es_en: ready });
    assert.equal(await page.evaluate(() => window.pwned), 0);
    console.log('hostile:', JSON.stringify(hostile));
    checks.push('markup in a message is handled as plain text');
    // Languages with two separate vocabulary files (Japanese, Korean, Chinese), and a route through English.
    if (fs.existsSync(path.join(models, 'en_ja', 'ready.json'))) {
      const ja = JSON.parse(fs.readFileSync(path.join(models, 'en_ja', 'ready.json'), 'utf8'));
      assert.ok(ja.srcvocab && ja.trgvocab && !ja.vocab, 'English -> Japanese ships two vocabularies');
      const both = { es_en: ready, en_ja: ja };
      const run = (text, from, to) => page.evaluate(([text, from, to, installed]) => { window.LocalTranslate.reset(); return Promise.race([window.LocalTranslate.translate(text, from, to, installed), new Promise((_, reject) => setTimeout(() => reject(new Error('timed out')), 120000))]).catch(e => 'ERR:' + (e && e.message)); }, [text, from, to, both]);
      const direct = await run('Good morning everyone. Who is building today?', 'en', 'ja');
      console.log('en>ja:', JSON.stringify(direct));
      assert.match(direct, /[\u3040-\u30ff\u4e00-\u9fff]/, 'English -> Japanese: ' + direct);
      checks.push('a model with two vocabulary files translates (English to Japanese)');
      const through = await run('Buenos días a todos.', 'es', 'ja');
      console.log('es>en>ja:', JSON.stringify(through));
      assert.match(through, /[\u3040-\u30ff\u4e00-\u9fff]/, 'Spanish -> Japanese through English: ' + through);
      checks.push('two models chain through English (Spanish to Japanese)');
      const nothing = await run('Hallo', 'de', 'ja');
      assert.ok(String(nothing).startsWith('ERR:'), 'a language that is not installed is an error, not a guess: ' + nothing);
      checks.push('a language that is not installed fails cleanly');
    }
    assert.deepEqual(outside, [], 'nothing was requested from outside this machine');
    checks.push('no request left this machine');
    console.log(JSON.stringify({ ok: true, checks }, null, 1));
  } finally { await browser.close(); server.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; server.close(); });
