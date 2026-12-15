'use strict';
/*
 * Languages (Dec 2026): finds every English string the app can show, so the build can check each one has a
 * Spanish, Simplified Chinese and Traditional Chinese entry (or is listed in i18n/untranslated.json on purpose).
 *   page():   string literals, template literals and "a" + x + "b" chains in assets/*.js, plus index.html text
 *   java():   string literals and "a" + x + "b" chains in the Java sources
 *   kotlin(): string literals with $name / ${...} in the Wear sources
 * Built values become %1$s, %2$s in order, the same placeholders the tables use.
 */
const fs = require('fs');
const path = require('path');
const acorn = require('./vendor/acorn.js');
const walk = require('./vendor/acorn-walk.js');

const CLASSY = /^(active|selected|hidden|open|small|muted|mint|orange|red|green|row|card|icon|button|primary|secondary|danger|warn|mono|tiny|big|wide|full|on|off|dark|light|show|hide|is|has|and|or|not|true|false|null|text|label|note|pill|chip|tab|panel|list|item|title|value|grid|flex|block|inline|none|auto|left|right|top|bottom|center|avatar|round|segmented|eyebrow|move-wait|busy|framed|placeholder|column|connected|pending|failed|canceled|masked|moderated|emoji|use|withdrawn)$/;

function pageVisible(s) {
  const t = s.trim();
  if (t.length < 2 || !/[A-Za-z]{2}/.test(t.replace(/%\d+\$s/g, ''))) return false;
  if (/^[MmLlCcQqZzHhVvAaSsTt][\d.\-\s,MmLlCcQqZzHhVvAaSsTt%$]*$/.test(t)) return false;
  if (/^(https?:|mailto:|paramo1d:|parano1d:|data:|blob:|icons\.svg|P1W|P1M1|[a-z]+\/[a-z])/.test(t)) return false;
  if (/^\d*\s*%?\d*\$?s?px |^(bold |italic |\d+ )?[\d%$s]+px /.test(t)) return false;
  if (/^[a-z0-9_\-\s%$:.#[\]=*>+~(),'"]+$/.test(t)) {
    const words = t.replace(/%\d+\$s/g, ' ').trim().split(/\s+/);
    if (/[#[\]=>~_]|^[.-]|--|:\S/.test(t) || words.length < 2 || !words.every(w => /^[a-z0-9'(),.:-]+$/.test(w)) || words.filter(w => /^[a-z]{2,}$/.test(w)).length < 1) return false;
    if (/^[a-z]+(-[a-z0-9]+)*( [a-z]+(-[a-z0-9]+)*)*$/.test(t) && t.split(' ').every(w => w.includes('-') || CLASSY.test(w))) return false;
  }
  if (/^[a-z][a-zA-Z0-9_]*$/.test(t)) return false;
  if (/^[A-Z0-9_]{2,}$/.test(t) && !/^(NOID|USD|NFT|NFTS|OK|GPU|QR|PIN|VPN)$/.test(t)) return false;
  if (/^(rgba?|hsla?|var|url|translate|rotate|scale|matrix|linear-gradient)\(/.test(t)) return false;
  if (/[{};]|=>/.test(t) && !/^[A-Z]/.test(t)) return false;
  if (/^[a-z-]+:\s*[^ ]+;?$/.test(t)) return false;
  return /[A-Z]/.test(t[0]) || /^[¡¿"“‘(0-9$•›⚠✓✗·%+−]/.test(t) || /[a-z] [a-z]/.test(t);
}

function nativeVisible(s) {
  const t = s.trim();
  if (t.length < 3 || !/[A-Za-z]{2}/.test(t)) return false;
  if (/^[a-z0-9_.:/#@\-[\]=*>+~ ,()|%$]+$/.test(t)) return false;
  if (/^(https?:|mailto:|paramo1d:|content:|file:|android\.|org\.|com\.|\/)/.test(t)) return false;
  if (/^[A-Z0-9_]+$/.test(t)) return false;
  if (/^[a-z][a-zA-Z0-9]*$/.test(t)) return false;
  if (/[{};]|\\u|^\W+$/.test(t) && !/^[A-Z]/.test(t)) return false;
  if (/^(SELECT|INSERT|CREATE|UPDATE) /.test(t)) return false;
  return /^[A-Z"“‘(0-9¡•›⚠✓%+−]/.test(t) && (t.includes(' ') || t.endsWith('.') || /^[A-Z][a-z]+$/.test(t));
}

function add(out, s, file, visible) { if (visible(s)) { if (!out.has(s)) out.set(s, new Set()); out.get(s).add(file); } }

function page(dir) {
  const out = new Map();
  const skipFiles = new Set(['storage-shim.js', 'edition.js', 'qrcode.js', 'i18n.js']);
  for (const f of fs.readdirSync(dir).filter(n => n.endsWith('.js') && !skipFiles.has(n)).sort()) {
    const src = fs.readFileSync(path.join(dir, f), 'utf8');
    const ast = acorn.parse(src, { ecmaVersion: 'latest', sourceType: 'script', allowHashBang: true });
    const skip = [];
    walk.full(ast, n => { // moderation word lists are matched against what people type: never translated
      if (n.type === 'VariableDeclarator' && n.id.name && /^(PHRASES|WORDS|SLURS|BLOCKED|BANNED)/.test(n.id.name)) skip.push([n.start, n.end]);
    });
    const skipped = n => skip.some(([a, b]) => n.start >= a && n.end <= b);
    walk.full(ast, n => {
      if (skipped(n)) return;
      if (n.type === 'Literal' && typeof n.value === 'string') add(out, n.value, f, pageVisible);
      if (n.type === 'TemplateLiteral') add(out, n.quasis.map((q, i) => q.value.cooked + (i < n.expressions.length ? `%${i + 1}$s` : '')).join(''), f, pageVisible);
      if (n.type === 'BinaryExpression' && n.operator === '+') {
        const parts = [];
        (function flat(x) { if (x.type === 'BinaryExpression' && x.operator === '+') { flat(x.left); flat(x.right); } else parts.push(x); })(n);
        if (!parts.some(p => p.type === 'Literal' && typeof p.value === 'string')) return;
        let i = 0, s = '';
        for (const p of parts) {
          if (p.type === 'Literal' && typeof p.value === 'string') s += p.value;
          else if (p.type === 'TemplateLiteral' && p.expressions.length === 0) s += p.quasis[0].value.cooked;
          else s += `%${++i}$s`;
        }
        if (i) add(out, s, f, pageVisible);
      }
    });
  }
  const html = fs.readFileSync(path.join(dir, 'index.html'), 'utf8').replace(/<script[\s\S]*?<\/script>/g, '').replace(/<style[\s\S]*?<\/style>/g, '');
  for (const m of html.matchAll(/>([^<>]+)</g)) add(out, m[1].replace(/\s+/g, ' ').trim().replace(/&amp;/g, '&').replace(/&rsquo;/g, '’'), 'index.html', pageVisible);
  for (const m of html.matchAll(/(?:aria-label|placeholder|title|alt)="([^"]+)"/g)) add(out, m[1], 'index.html', pageVisible);
  return out;
}

/** A small Java/Kotlin lexer: strings (with Kotlin templates), chars, comments, words and single punctuation. */
function lex(src, kotlin) {
  const tokens = [];
  let i = 0;
  const n = src.length;
  while (i < n) {
    const c = src[i];
    if (/\s/.test(c)) { i++; continue; }
    if (src.startsWith('//', i)) { const e = src.indexOf('\n', i); i = e < 0 ? n : e; continue; }
    if (src.startsWith('/*', i)) { const e = src.indexOf('*/', i + 2); i = e < 0 ? n : e + 2; continue; }
    if (src.startsWith('"""', i)) { const e = src.indexOf('"""', i + 3); tokens.push({ t: 'x' }); i = e < 0 ? n : e + 3; continue; }
    if (c === "'") { let j = i + 1; while (j < n && src[j] !== "'") j += src[j] === '\\' ? 2 : 1; tokens.push({ t: 'x' }); i = j + 1; continue; }
    if (c === '"') {
      let j = i + 1, value = '', slots = 0;
      while (j < n && src[j] !== '"') {
        if (src[j] === '\\') {
          const e = src[j + 1];
          if (e === 'u') { value += String.fromCharCode(parseInt(src.slice(j + 2, j + 6), 16)); j += 6; continue; }
          value += { n: '\n', t: '\t', r: '\r', b: '\b', '0': '\0' }[e] ?? e; j += 2; continue;
        }
        if (kotlin && src.startsWith('${', j)) {
          let depth = 0, k = j + 1;
          for (; k < n; k++) {
            if (src[k] === '{') depth++;
            else if (src[k] === '}') { depth--; if (!depth) break; }
            else if (src[k] === '"') { k++; while (k < n && src[k] !== '"') k += src[k] === '\\' ? 2 : 1; }
          }
          value += `%${++slots}$s`; j = k + 1; continue;
        }
        if (kotlin && src[j] === '$' && /[A-Za-z_]/.test(src[j + 1] || '')) { let k = j + 1; while (/[A-Za-z0-9_]/.test(src[k] || '')) k++; value += `%${++slots}$s`; j = k; continue; }
        value += src[j]; j++;
      }
      tokens.push({ t: 's', v: value, slots }); i = j + 1; continue;
    }
    if (/[A-Za-z0-9_$.]/.test(c)) { let j = i; while (j < n && /[A-Za-z0-9_$.]/.test(src[j])) j++; tokens.push({ t: 'w', v: src.slice(i, j) }); i = j; continue; }
    tokens.push({ t: 'p', v: c }); i++;
  }
  return tokens;
}

/** "a" + x + "b" as one template; values joined in between become %1$s… (one per operand that isn't a literal). */
function chains(tokens, visible, file, out) {
  const open = '([{', close = ')]}';
  const STOP = ['+', ',', ';', '?', ':', '=', '<', '>', '&', '|', '!'];
  const forward = start => { // end index (exclusive) of one operand at depth 0
    let depth = 0, k = start;
    for (; k < tokens.length; k++) {
      const t = tokens[k];
      if (t.t === 'p' && open.includes(t.v)) depth++;
      else if (t.t === 'p' && close.includes(t.v)) { if (!depth) break; depth--; }
      else if (!depth && t.t === 'p' && STOP.includes(t.v)) break;
      else if (!depth && t.t === 'w' && /^(return|new|case|throw)$/.test(t.v) && k > start) break;
    }
    return k;
  };
  const backward = end => { // start index of the operand that ends just before `end`
    let depth = 0, k = end - 1;
    for (; k >= 0; k--) {
      const t = tokens[k];
      if (t.t === 'p' && close.includes(t.v)) depth++;
      else if (t.t === 'p' && open.includes(t.v)) { if (!depth) break; depth--; }
      else if (!depth && t.t === 'p' && STOP.includes(t.v)) break;
      else if (!depth && t.t === 'w' && /^(return|case|throw|else)$/.test(t.v)) break;
    }
    return k + 1;
  };
  const isPlus = k => tokens[k] && tokens[k].t === 'p' && tokens[k].v === '+' && !(tokens[k + 1] && tokens[k + 1].t === 'p' && ['+', '='].includes(tokens[k + 1].v)) && !(tokens[k - 1] && tokens[k - 1].t === 'p' && tokens[k - 1].v === '+');
  const done = new Set();
  for (let i = 0; i < tokens.length; i++) {
    const tok = tokens[i];
    if (tok.t !== 's') continue;
    add(out, tok.v, file, visible);
    if (tok.slots || done.has(i)) continue;
    // Find where this chain starts: walk back over "x +" operands.
    let start = i;
    while (isPlus(start - 1)) { const b = backward(start - 1); if (b >= start - 1) break; start = b; }
    let s = '', slots = 0, any = false, j = start;
    for (;;) {
      const t = tokens[j];
      const end = t && t.t === 's' && !t.slots && (!tokens[j + 1] || tokens[j + 1].t !== 'p' || !['.', '['].includes(tokens[j + 1].v)) ? j + 1 : forward(j);
      if (end === j) break;
      if (end === j + 1 && t.t === 's' && !t.slots) { s += t.v; done.add(j); }
      else { s += `%${++slots}$s`; any = true; }
      j = end;
      if (!isPlus(j)) break;
      j++;
    }
    if (any && /[A-Za-z]{2}/.test(s.replace(/%\d+\$s/g, ''))) add(out, s, file, visible);
  }
}

function sources(dir, ext) {
  const files = [];
  (function each(d) { for (const e of fs.readdirSync(d, { withFileTypes: true })) { const p = path.join(d, e.name); if (e.isDirectory()) each(p); else if (p.endsWith(ext)) files.push(p); } })(dir);
  return files.sort();
}

function java(dir) {
  const out = new Map();
  for (const file of sources(dir, '.java')) chains(lex(fs.readFileSync(file, 'utf8'), false), nativeVisible, path.basename(file), out);
  return out;
}

function kotlin(dir) {
  const out = new Map();
  for (const file of sources(dir, '.kt')) for (const tok of lex(fs.readFileSync(file, 'utf8'), true)) if (tok.t === 's') add(out, tok.v, path.basename(file), nativeVisible);
  return out;
}

/** The lookup form both runtimes use: straight quotes, "...", single spaces, no trailing arrow or " · ". */
function base(s) {
  return s.replace(/[’‘]/g, "'").replace(/[“”]/g, '"').replace(/…/g, '...').replace(/\s+/g, ' ').trim().replace(/\s*[↗↓↻↑]$/, '').replace(/^[\s·]+|[\s·]+$/g, '');
}

module.exports = { page, java, kotlin, base, lex };

if (require.main === module) {
  const [assets, javaDir, wearDir, outFile] = process.argv.slice(2);
  const all = new Map();
  for (const [name, found] of [['page', page(assets)], ['java', java(javaDir)], ['wear', kotlin(wearDir)]])
    for (const [s, files] of found) { const k = base(s); if (!k) continue; if (!all.has(k)) all.set(k, new Set()); for (const f of files) all.get(k).add(`${name}:${f}`); }
  fs.writeFileSync(outFile, JSON.stringify(Object.fromEntries([...all].map(([k, v]) => [k, [...v].sort()])), null, 0));
  console.log(all.size);
}
