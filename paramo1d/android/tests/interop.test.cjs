// Chat interop with iOS (iOS 42/241 #31 and request cancel): replies, quotes, reactions and cancels written by iPhones
// read correctly on Android, and Android's own replies are in the format iOS reads.
const assert = require('node:assert/strict');
const fs = require('node:fs'), path = require('node:path');
global.window = {};
eval(fs.readFileSync(path.join(__dirname, '../app/src/main/assets/chat-text.js'), 'utf8'));
const C = window.ChatText, id = 'ab'.repeat(32);
// iOS's own reply: "↪ Name:\nquoted\n\nreply".
assert.deepEqual(C.parse('↪ Alice:\nhello there\n\nThanks!'), { text: 'Thanks!', reply: { id: null, name: 'Alice', excerpt: 'hello there' } });
// iOS reply without a name line.
assert.deepEqual(C.parse('↪ just words\n\nOK'), { text: 'OK', reply: { id: null, name: '', excerpt: 'just words' } });
// Other apps' quote blocks, with and without a message link.
assert.deepEqual(C.parse(`> [Bob](paramo1d://message/${id})\n> hi\n> there\n\nyes`), { text: 'yes', reply: { id, name: 'Bob', excerpt: 'hi\nthere' } });
assert.deepEqual(C.parse('> quoted\nanswer'), { text: 'answer', reply: { id: null, name: '', excerpt: 'quoted' } });
// A quote of an iOS reply drops the arrow, keeps the words.
assert.equal(C.parse('> ↪ Old words\n\nNew').reply.excerpt, 'Old words');
// Reactions: with a link they target that message; iOS's arrow form reads "Reacted ❤️ to Alice".
assert.equal(C.parse(`> [Bob](paramo1d://message/${id})\n> hi\n\nReaction: ❤️`).text, 'Reaction: ❤️');
assert.equal(C.reactionLine(C.parse('↪ Alice:\nhello\n\nReaction: ❤️')), 'Reacted ❤️ to Alice');
assert.equal(C.reactionLine(C.parse('↪ Alice:\nhello\n\nReaction: this is a sentence')), null);
// Request cancel from iOS.
assert.equal(C.cancelOf('parano1d:cancel-request:v1:' + 'c'.repeat(32)), 'c'.repeat(32));
assert.equal(C.cancelOf('parano1d:cancel-request:v1:XYZ'), null);
// Android's replies are the linked quote block iOS reads (ChatText.messageLink + ">" lines).
const reply = C.reply('Sure', { id, sender: { name: 'Bob' } }, 'see you\nat 5');
assert.equal(reply, `> [Bob](paramo1d://message/${id})\n> see you\n> at 5\n\nSure`);
assert.deepEqual(C.parse(reply), { text: 'Sure', reply: { id, name: 'Bob', excerpt: 'see you\nat 5' } });
// Plain text is untouched.
assert.deepEqual(C.parse('plain'), { text: 'plain', reply: null });
console.log('PASS: chat interop with iOS (replies, quotes, reactions, request cancel).');
assert.equal(C.unlink(`see [Bob](paramo1d://message/${id}) said`), 'see Bob said');
assert.equal(C.parse(`↪ Alice:\nhi\n\nas [Bob](paramo1d://message/${id}) said`).text, 'as Bob said');
console.log('PASS: inline message links show as their label.');
