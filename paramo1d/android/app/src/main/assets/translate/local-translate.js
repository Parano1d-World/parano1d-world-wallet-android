// On-device chat translation (owner, 10 Dec: Mozilla's open models; nothing goes to a translation service).
// The engine (Bergamot, MPL-2.0) runs in a worker inside this page. Models are read only from the app's own storage
// (/tmodels/, served by the app itself), never from the network, and each file is checked against the SHA-256 the
// app pinned for it. Message text never leaves the phone.
import { LatencyOptimisedTranslator, TranslatorBacking } from './translator.js';

const ROLES = ['model', 'lex', 'vocab', 'srcvocab', 'trgvocab'];

class LocalBacking extends TranslatorBacking {
  constructor(installed) { super({ pivotLanguage: 'en', downloadTimeout: 0, installed }); }
  async loadModelRegistery() {
    const installed = this.options.installed || {};
    return Object.entries(installed).filter(([pair]) => pair.split('_').length === 2).map(([pair, f]) => {
      const [from, to] = pair.split('_');
      const files = {};
      for (const role of ROLES) if (f[role]) files[role] = { name: `/tmodels/${pair}/${f[role].name}`, expectedSha256Hash: f[role].sha256 };
      return { from, to, files };
    });
  }
}

let current = null, currentKey = '';
function translatorFor(installed) {
  const key = JSON.stringify(Object.keys(installed).sort().map(pair => [pair, ROLES.map(role => installed[pair][role]?.sha256 || '')]));
  if (!current || key !== currentKey) { current?.delete(); current = new LatencyOptimisedTranslator({}, new LocalBacking(installed)); currentKey = key; }
  return current;
}

window.LocalTranslate = {
  async translate(text, from, to, installed) {
    const result = await translatorFor(installed).translate({ from, to, text, html: false });
    return result.target.text;
  },
  reset() { current?.delete(); current = null; currentKey = ''; },
};
