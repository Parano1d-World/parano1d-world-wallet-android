// NOID gift card, version 2: the link carries the card's key only in encrypted form.
// The receiver also needs the claim code, sent separately. Same file for the website and the
// Android app's page (WebCrypto). Nothing here stores or logs the key or the code.
//
// Link:  https://parano1dworld.com/#Claim?v=2&c=<base64url( salt[16] | nonce[12] | ciphertext[32] | tag[16] )>
// Code:  12 characters from ALPHABET, shown as XXXX-XXXX-XXXX (about 59 bits).
// Key:   AES-256-GCM key = PBKDF2-HMAC-SHA-256(code without dashes, upper case; salt; 600,000 rounds; 32 bytes).
// AAD:   the UTF-8 text "parano1d-gift-card-v2".
(function (root) {
  'use strict';
  const ALPHABET = '23456789ABCDEFGHJKMNPQRSTUVWXYZ'; // no 0 O 1 I L
  const ROUNDS = 600000, AAD = new TextEncoder().encode('parano1d-gift-card-v2');
  const subtle = () => {
    const c = (root.crypto || (typeof require === 'function' && require('crypto').webcrypto));
    if (!c || !c.subtle) throw new Error('This page can’t open gift cards here (secure context needed).');
    return c;
  };
  const b64u = bytes => btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  const unb64u = text => {
    if (!/^[A-Za-z0-9_-]+$/.test(text)) throw new Error('That isn’t a valid gift card link.');
    const bin = atob(text.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - text.length % 4) % 4));
    return Uint8Array.from(bin, ch => ch.charCodeAt(0));
  };
  const hexBytes = hex => { if (!/^[0-9a-f]{64}$/.test(hex)) throw new Error('Invalid card key.'); return Uint8Array.from(hex.match(/../g), h => parseInt(h, 16)); };
  const toHex = bytes => Array.from(bytes, b => b.toString(16).padStart(2, '0')).join('');

  /** "abcd-efgh jkmn" → "ABCDEFGHJKMN"; null unless it is exactly 12 allowed characters. */
  function normalizeCode(text) {
    const code = String(text || '').toUpperCase().replace(/[\s-]/g, '');
    return code.length === 12 && [...code].every(ch => ALPHABET.includes(ch)) ? code : null;
  }
  const formatCode = code => code.match(/.{4}/g).join('-');
  /** A new random claim code (unbiased). */
  function newCode() {
    const c = subtle(); let out = '';
    while (out.length < 12) {
      const [b] = c.getRandomValues(new Uint8Array(1));
      if (b < 248) out += ALPHABET[b % 31]; // 248 = 8 × 31, so every character is equally likely
    }
    return formatCode(out);
  }
  async function aesKey(code, salt, usage) {
    const c = subtle();
    const base = await c.subtle.importKey('raw', new TextEncoder().encode(code), 'PBKDF2', false, ['deriveKey']);
    return c.subtle.deriveKey({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: ROUNDS }, base, { name: 'AES-GCM', length: 256 }, false, [usage]);
  }
  /** Website only: wraps a card key. `fixed` (salt, nonce) is for tests; leave it out in real use. */
  async function seal(keyHex, codeText, fixed) {
    const code = normalizeCode(codeText); if (!code) throw new Error('Invalid claim code.');
    const c = subtle(), plain = hexBytes(keyHex);
    const salt = fixed ? fixed.salt : c.getRandomValues(new Uint8Array(16));
    const nonce = fixed ? fixed.nonce : c.getRandomValues(new Uint8Array(12));
    const sealed = new Uint8Array(await c.subtle.encrypt({ name: 'AES-GCM', iv: nonce, additionalData: AAD, tagLength: 128 }, await aesKey(code, salt, 'encrypt'), plain));
    plain.fill(0);
    const blob = new Uint8Array(76); blob.set(salt, 0); blob.set(nonce, 16); blob.set(sealed, 28);
    return 'https://parano1dworld.com/#Claim?v=2&c=' + b64u(blob);
  }
  /** Reads a gift card link. → { version: 2, blob } or { version: 1, key } (old links with the plain key), or null. */
  function parseLink(text) {
    const t = String(text || '').trim();
    // Room for the website's display fields after c= (d, t, f, m; at most 30/30/80 characters, URL-encoded).
    if (t.length > 1500) return null;
    // Old links (#Claim?…), tap-to-open links (/gift/<design>#…, website kit 1645) and the app link paramo1d://claim?….
    const m = t.match(/^(?:https:\/\/(?:www\.)?parano1dworld\.com(?:\/?#Claim\?|\/gift\/[a-z]{3,12}\/?#)|paramo1d:\/\/claim\/?\?)([^\s#]+)$/);
    if (!m) return null;
    const q = new URLSearchParams(m[1]);
    if (q.get('v') === '2') { const blob = q.get('c') || ''; return /^[A-Za-z0-9_-]{102}$/.test(blob) ? { version: 2, blob } : null; }
    const k = q.get('k') || '';
    return !q.has('v') && /^[0-9a-fA-F]{64}$/.test(k) ? { version: 1, key: k.toLowerCase() } : null;
  }
  /** Opens a version-2 card with its claim code. → the card key as 64 hex characters. Keep it in memory only. */
  async function open(blobText, codeText) {
    const code = normalizeCode(codeText); if (!code) throw new Error('Enter the 12-character claim code.');
    const blob = unb64u(blobText); if (blob.length !== 76) throw new Error('That isn’t a valid gift card link.');
    try {
      const plain = new Uint8Array(await subtle().subtle.decrypt({ name: 'AES-GCM', iv: blob.slice(16, 28), additionalData: AAD, tagLength: 128 },
        await aesKey(code, blob.slice(0, 16), 'decrypt'), blob.slice(28)));
      if (plain.length !== 32) throw new Error('bad length');
      const hex = toHex(plain); plain.fill(0); return hex;
    } catch (_) { throw new Error('That code doesn’t match this card.'); }
  }
  const api = Object.freeze({ ALPHABET, ROUNDS, normalizeCode, formatCode, newCode, seal, parseLink, open });
  if (typeof module !== 'undefined' && module.exports) module.exports = api; else root.GiftCardV2 = api;
})(typeof globalThis !== 'undefined' ? globalThis : this);
