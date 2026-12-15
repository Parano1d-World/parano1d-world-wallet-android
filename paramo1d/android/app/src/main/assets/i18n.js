'use strict';
/*
 * Languages (Dec 2026, to match iOS): English, Spanish, Simplified and Traditional Chinese.
 * Follows the phone's language (Android's per-app language setting included); there is no picker in the app.
 * The page code stays in English. This file swaps visible English text for the phone's language as it
 * appears on screen, using the tables in i18n/<lang>.json (the same tables the Java side uses).
 * Never translated: anything marked translate="no", typed fields, chat message text, addresses and amounts
 * (they are not in the tables, so they pass through unchanged).
 */
(() => {
  const SUPPORTED = ['es', 'zh-Hans', 'zh-Hant'];
  function pick(tag) {
    const t = String(tag || '').replace('_', '-');
    if (/^es\b/i.test(t)) return 'es';
    if (/^zh\b/i.test(t)) return /Hant|-(TW|HK|MO)\b/i.test(t) ? 'zh-Hant' : 'zh-Hans';
    return 'en';
  }
  let lang = 'en', table = null;
  try { lang = pick(window.Paramo1d && typeof Paramo1d.locale === 'function' ? Paramo1d.locale() : navigator.language); } catch { lang = 'en'; }
  if (SUPPORTED.includes(lang)) {
    try {
      const fromApp = window.Paramo1d && typeof Paramo1d.i18nTable === 'function' ? Paramo1d.i18nTable() : '';
      if (fromApp) table = JSON.parse(fromApp);
      else {
        const request = new XMLHttpRequest();
        request.open('GET', `i18n/${lang}.json`, false);
        request.send();
        if (request.status === 200 || (request.status === 0 && request.responseText)) table = JSON.parse(request.responseText);
      }
    } catch { table = null; }
  }
  if (!table) lang = 'en';
  document.documentElement.lang = lang;

  const norm = s => s.replace(/[’‘]/g, "'").replace(/[“”]/g, '"').replace(/…/g, '...').replace(/\s+/g, ' ').trim();
  const ARROW = /\s*([↗↓↻↑])$/;
  const cache = new Map();
  let patterns = null, upper = null;
  function compile() {
    patterns = [];
    for (const key of Object.keys(table)) {
      if (!/%\d+\$s/.test(key)) continue;
      const parts = key.split(/(%\d+\$s)/);
      const order = [], plural = [];
      let source = '^';
      parts.forEach((part, i) => {
        const slot = part.match(/^%(\d+)\$s$/);
        // A value glued to a word ("wallet%2$s") is only ever a plural ending. Other values are a number, a name or
        // a short phrase: never a whole sentence, so a short template can't swallow a paragraph around it.
        if (slot) {
          const glued = /[A-Za-z]$/.test(parts[i - 1] || '');
          order.push(Number(slot[1])); plural.push(glued);
          source += glued ? '([a-z]{0,3}|(?!\\. )[^A-Za-z\\n](?:(?!\\. )[^\\n]){0,79}?)' : `((?:(?!\\. )[^\\n]){0,${i ? 80 : 40}}?)`;
        }
        else source += part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
      });
      const literal = parts.filter(p => !/^%\d+\$s$/.test(p)).sort((a, b) => b.length - a.length)[0] || '';
      if (literal.replace(/[^A-Za-z]/g, '').length < 2) continue;
      patterns.push({ key, re: new RegExp(source + '$'), order, plural, literal, weight: literal.length });
    }
    patterns.sort((a, b) => b.weight - a.weight);
  }
  // Spanish marks plurals as "billetera(s)": keep the ending when the English value was plural, drop it when singular.
  function plurals(template, p, values, m) {
    const many = {};
    p.order.forEach((n, i) => { if (p.plural[i] && /^[a-z]{0,3}$/.test(m[i + 1])) many[n] = m[i + 1] !== ''; });
    if (!Object.keys(many).length || !/\((?:s|es|as|os)\)/.test(template)) return template;
    const tokens = [...template.matchAll(/\((s|es|as|os)\)|%(\d+)\$s/g)];
    let out = '', at = 0;
    tokens.forEach((token, i) => {
      if (!token[1]) return;
      const after = tokens.slice(i + 1).find(x => x[2] && x[2] in many), before = tokens.slice(0, i).reverse().find(x => x[2] && x[2] in many);
      const slot = after || before;
      out += template.slice(at, token.index) + (slot && many[slot[2]] ? token[1] : ''); at = token.index + token[0].length;
    });
    return out + template.slice(at);
  }
  function fill(template, values) {
    return template.replace(/%(\d+)\$s/g, (_, n) => values[Number(n)] ?? '');
  }
  function core(text, depth) {
    const key = norm(text);
    if (!key || !/[A-Za-z]/.test(key)) return text;
    if (Object.prototype.hasOwnProperty.call(table, key)) return table[key];
    const arrow = key.match(ARROW);
    if (arrow) { const inner = core(key.slice(0, arrow.index), depth); return inner === key.slice(0, arrow.index) ? text : `${inner} ${arrow[1]}`; }
    if (depth > 2) return text;
    if (!patterns) compile();
    for (const p of patterns) {
      if (!key.includes(p.literal)) continue;
      const m = key.match(p.re);
      if (!m) continue;
      const values = {};
      p.order.forEach((n, i) => {
        const value = m[i + 1];
        // "wallet%2$s" with "s": the English plural ending. Each translation already says it its own way.
        if (p.plural[i] && /^[a-z]{0,3}$/.test(value)) { values[n] = ''; return; }
        // A value that is itself app text ("app code", "3 attempts left.") is translated too; others stay as they are.
        const lead = value.match(/^\s*/)[0], trail = value.slice(lead.length).match(/\s*$/)[0], inner = value.trim();
        values[n] = !inner ? value : lead + (Object.prototype.hasOwnProperty.call(table, norm(inner)) ? table[norm(inner)] : /[A-Za-z]{3}/.test(inner) ? core(inner, depth + 1) : inner) + trail;
      });
      return fill(plurals(table[p.key], p, values, m), values);
    }
    // Headings written in capitals ("SETTINGS") use the same entry as their sentence-case English.
    if (/[A-Z]{3}/.test(key) && key === key.toUpperCase()) {
      if (!upper) { upper = new Map(); for (const k of Object.keys(table)) if (!upper.has(k.toUpperCase())) upper.set(k.toUpperCase(), k); }
      const k = upper.get(key);
      if (k) return lang === 'es' ? table[k].toUpperCase() : table[k];
    }
    // Lists joined in code: "Name · detail" and labels such as "Lab, Research and tools, lab.parano1d.org".
    for (const glue of [' · ', ', ']) {
      if (!key.includes(glue)) continue;
      const pieces = key.split(glue);
      const out = pieces.map(piece => core(piece, depth + 1));
      if (out.some((piece, i) => piece !== pieces[i] && (glue === ' · ' || Object.prototype.hasOwnProperty.call(table, norm(pieces[i]))))) return out.join(lang === 'es' || glue === ' · ' ? glue : '，');
    }
    return text;
  }
  function t(text) {
    if (!table || typeof text !== 'string') return text;
    if (cache.has(text)) return cache.get(text);
    const lead = text.match(/^\s*/)[0], trail = text.match(/\s*$/)[0];
    const body = text.slice(lead.length, text.length - trail.length);
    const result = body ? lead + core(body, 0) + trail : text;
    if (cache.size > 5000) cache.clear();
    cache.set(text, result);
    return result;
  }
  /** Same as t(), with %1$s… filled in afterwards: for text built in code before it reaches the page. */
  function f(template, ...values) { return fill(t(template), Object.fromEntries(values.map((v, i) => [i + 1, String(v)]))); }

  window.P1WI18N = { lang, t, f, active: !!table };
  if (!table) return;

  // Text that is someone's own words, or a value, stays exactly as written.
  const KEEP = '[translate="no"],script,style,textarea,input,[contenteditable],.message-text:not(.muted):not(.avatar-shared-text),.message-quote,code,pre';
  const ATTRIBUTES = ['aria-label', 'placeholder', 'title', 'alt'];
  const done = new WeakMap();
  function keep(node) { const el = node.nodeType === 1 ? node : node.parentElement; return !el || !!el.closest(KEEP); }
  function text(node) {
    if (keep(node)) return;
    const value = node.nodeValue;
    if (done.get(node) === value) return;
    const out = t(value);
    if (out !== value) node.nodeValue = out;
    done.set(node, out);
  }
  function attributes(el) {
    if (el.closest('[translate="no"]')) return;
    for (const name of ATTRIBUTES) {
      const value = el.getAttribute(name);
      if (!value) continue;
      const out = t(value);
      if (out !== value) el.setAttribute(name, out);
    }
    if (el.tagName === 'INPUT' && (el.type === 'button' || el.type === 'submit') && el.value) { const out = t(el.value); if (out !== el.value) el.value = out; }
  }
  function walk(root) {
    if (root.nodeType === 3) { text(root); return; }
    if (root.nodeType !== 1 && root.nodeType !== 11) return;
    if (root.nodeType === 1) { if (root.matches('script,style')) return; attributes(root); }
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT);
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      if (node.nodeType === 3) text(node); else attributes(node);
    }
  }
  const observer = new MutationObserver(records => {
    for (const record of records) {
      if (record.type === 'characterData') text(record.target);
      else if (record.type === 'attributes') attributes(record.target);
      else record.addedNodes.forEach(walk);
    }
  });
  function start() {
    walk(document.documentElement);
    observer.observe(document.documentElement, { subtree: true, childList: true, characterData: true, attributes: true, attributeFilter: [...ATTRIBUTES, 'value'] });
    document.title = t(document.title);
  }
  if (document.documentElement && document.documentElement.nodeType) start();
  // Dialogs built by the browser itself.
  for (const name of ['alert', 'confirm', 'prompt']) {
    const original = window[name];
    if (typeof original === 'function') window[name] = (message, ...rest) => original.call(window, t(String(message ?? '')), ...rest);
  }
})();
