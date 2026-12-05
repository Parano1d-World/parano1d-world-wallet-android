'use strict';

// Replies remain ordinary signed text so existing clients can read the quote.
window.ChatText = Object.freeze({
  bytes(text) { return new TextEncoder().encode(text).length; },
  /** Message links inside a sentence show as their label (iOS ChatText.unlink); other links stay as written. */
  unlink(text = '') { return String(text).replace(/\[([^\]\n]{1,64})\]\(paramo1d:\/\/message\/[0-9a-f]{64}\)/g, '$1'); },
  parse(text = '') {
    const parsed = this.parseRaw(text);
    return parsed.reply ? { text: this.unlink(parsed.text), reply: { ...parsed.reply, excerpt: this.unlink(parsed.reply.excerpt) } } : { text: this.unlink(parsed.text), reply: null };
  },
  parseRaw(text = '') {
    const match = text.match(/^> \[([^\]\n]{1,64})\]\(paramo1d:\/\/message\/([0-9a-f]{64})\)\n((?:> [^\n]*\n){1,4})\n([\s\S]+)$/);
    if (match) return { text: match[4], reply: { id: match[2], name: match[1], excerpt: match[3].trimEnd().split('\n').map(line => line.slice(2)).join('\n') } };
    // iOS 42/241 #31: other Parano1d apps' formats. Read, never trusted: a quote is what the sender typed.
    const trimmed = String(text).trim();
    const strip = (q) => q.replace(/^↪️? /, '');
    // 1. iOS's own replies: "↪ Name:\nquoted\n\nreply".
    const arrow = trimmed.match(/^↪️? ([\s\S]*?)\n\n([\s\S]+)$/);
    if (arrow) {
      const [first, ...more] = arrow[1].split('\n');
      const named = /^[^\n]{1,40}:$/.test(first) && more.length;
      return { text: arrow[2].trim(), reply: { id: null, name: named ? first.slice(0, -1) : '', excerpt: strip((named ? more : [first, ...more]).join('\n')).trim() } };
    }
    // 2. Leading "> " quote blocks, optionally starting with [Name](paramo1d://message/<id>).
    if (trimmed.startsWith('>')) {
      const lines = trimmed.split('\n'), quoted = []; let i = 0;
      for (; i < lines.length && lines[i].startsWith('>'); i++) quoted.push(lines[i].replace(/^> ?/, ''));
      const body = lines.slice(i).join('\n').trim();
      if (body) {
        let name = '', id = null;
        const link = quoted[0]?.match(/^\[([^\]\n]{1,64})\]\(paramo1d:\/\/message\/([0-9a-f]{64})\)$/);
        if (link) { name = link[1]; id = link[2]; quoted.shift(); }
        return { text: body, reply: { id, name, excerpt: strip(quoted.join('\n').trim()) } };
      }
    }
    return { text, reply: null };
  },
  reply(text, original, excerpt) {
    if (!/^[0-9a-f]{64}$/.test(original.id)) throw new Error('This message cannot be quoted.');
    const name = Array.from(original.sender.name.replace(/[\[\]\r\n]/g, ' ')).slice(0, 32).join('');
    const snippet = Array.from(excerpt.replace(/\r/g, '')).slice(0, 220).join('').split('\n').slice(0, 3).map(line => `> ${line}`).join('\n');
    return `> [${name}](paramo1d://message/${original.id})\n${snippet}\n\n${text}`;
  },
  /** iOS request cancel: "parano1d:cancel-request:v1:<32 hex invoice id>". Returns the invoice id or null. */
  CANCEL_PREFIX: 'parano1d:cancel-request:v1:',
  cancelOf(text = '') { const m = String(text).trim().match(/^parano1d:cancel-request:v1:([0-9a-f]{32})$/); return m ? m[1] : null; },
  /** iOS reaction without a message link ("↪ Name:\nquote\n\nReaction: ❤️"): "Reacted ❤️ to Name". */
  reactionLine(parsed) {
    const m = parsed?.reply && String(parsed.text).match(/^Reaction: (\S{1,8})$/u);
    return m && !parsed.reply.id ? `Reacted ${m[1]}${parsed.reply.name ? ` to ${parsed.reply.name}` : ''}` : null;
  },
  contacts(text = '') { return [...text.matchAll(/paramo1d:\/\/contact\/[A-Za-z0-9_-]+/g)].map(match => ({ uri: match[0], at: match.index })); },
});
