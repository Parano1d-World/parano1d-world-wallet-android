'use strict';

// Audit fixes (iOS parity, the design notes):
// - 177b Message requests: messages from people who aren't contacts wait here. No notification, no
//   watch, no unread badge. Text only; payments stay closed. Names are as the sender claims.
// - R1 Older messages: long conversations keep their oldest messages on this phone, viewable here.
window.ChatRequests = (() => {
  function senders() { return state?.requests || []; }
  function plural(n, word) { return `${n} ${word}${n === 1 ? '' : 's'}`; }
  function when(ms) { return `${new Date(ms).toLocaleDateString((window.P1WI18N?.lang || 'en'), { day: 'numeric', month: 'short' })} ${time(ms)}`; }
  function close() { if ($('modal').open) $('modal').close(); }

  /** A quiet row at the top of Chats: "Message requests (n)", n = number of senders. */
  function sent() { return state?.chat_requests_sent || []; }
  const REQUEST_RE = /^Private chat (request|accepted|request withdrawn)\s*\n/;
  /** A request, acceptance or withdrawal shows as a small card, never the raw link (iOS 58/60). */
  function requestCard(text) {
    const m = String(text || '').match(REQUEST_RE); if (!m) return null;
    const lines = String(text).trim().split('\n'); const note = lines.slice(1, -1).join('\n').trim();
    const title = m[1] === 'request' ? 'Private chat request' : m[1] === 'accepted' ? 'Accepted your chat request' : 'Withdrew their chat request';
    return element('div', { class: `request-card ${m[1] === 'request withdrawn' ? 'request-withdrawn' : ''}` }, element('strong', { text: title }), note ? element('p', { text: note }) : '');
  }
  function row() {
    const n = senders().length + (sent().length ? 1 : 0);
    if (!n || !state?.profile) return null;
    return element('button', { class: 'conversation-row requests-row', onclick: () => openList() },
      element('span', { class: 'avatar requests-avatar' }, icon('inbox')),
      element('span', { class: 'row-text' }, element('strong', { text: `Requests (${senders().length})` }), element('p', { text: sent().length && !senders().length ? `Sent by you (${sent().length})` : 'From people who aren’t your contacts' })));
  }

  function openList() {
    const rows = senders().map((r) => element('button', { class: 'conversation-row', onclick: () => void openSender(r) },
      WarriorAvatar.node(r.id, r.name),
      element('span', { class: 'row-text' }, element('strong', { text: r.name }), element('p', { text: r.kind === 'request' ? `Wants to chat privately · ${short(r.id)}` : r.kind === 'withdrawn' ? `Withdrew their chat request · ${short(r.id)}` : `Unverified · ${short(r.id)} · ${plural(r.count, 'message')}` })),
      element('time', { text: time(r.last_ms) })));
    // iOS 60: every unanswered request this phone sent, each with Cancel (asks first).
    const mine = sent().map((r) => element('div', { class: 'conversation-row sent-request' },
      WarriorAvatar.node(r.id, r.name),
      element('span', { class: 'row-text' }, element('strong', { text: r.name || short(r.id) }), element('p', { text: `Waiting for them to accept · ${when(r.sent_ms)}` })),
      element('button', { class: 'text-button', text: 'Cancel', onclick: () => cancel(r) })));
    modal('Requests', [
      element('p', { class: 'request-note', text: 'Names are as the sender claims and are not verified. Requests never notify you or reach your watch.' }),
      ...(rows.length ? rows : [element('p', { text: 'No requests.' })]),
      ...(mine.length ? [element('h3', { class: 'settings-section-title', text: 'Sent by you' }), ...mine] : []),
    ], 'REQUESTS');
  }

  async function openSender(r) {
    let detail;
    try { detail = await native('requests_open', { sender: r.id }); } catch (error) { toast(explainError(error.message)); return; }
    // iOS 60: a sender can withdraw a chat request ("Private chat request withdrawn", then their public contact link).
    const withdrawn = (m) => !m.hidden && /^Private chat request withdrawn\s*(\n|$)/.test(String(m.text || ''));
    const items = detail.messages.map((m) => element('div', { class: 'request-message' },
      element('time', { text: when(m.created_ms) }),
      m.hidden ? element('p', { class: 'request-hidden', text: m.hidden }) : withdrawn(m) ? element('p', { class: 'request-withdrawn', text: 'Withdrew their chat request' }) : requestCard(m.text) || element('p', { text: m.text })));
    const isRequest = detail.kind === 'request';
    const after = async (message) => { render(); if (senders().length) openList(); else close(); toast(message); };
    modal(r.name, [
      element('p', { class: 'request-note', text: `Unverified · ${short(r.id)}` }),
      ...items,
      isRequest ? element('p', { class: 'request-note', text: 'Accept checks their signed invitation, saves them as a contact, moves these messages into Chats and tells them you accepted.' })
        : element('p', { class: 'request-note', text: 'To chat, add this person from their own contact invitation (QR code or link). Their messages then move into Chats.' }),
      isRequest ? element('button', { class: 'primary-button', id: 'request-accept', text: 'Accept', onclick: (event) => run(event.currentTarget, async () => {
        const result = await native('chat_request_accept', { sender: r.id }); state = result; close(); render(); toast(result.notice || 'Accepted. They’re in your Chats now.');
      }) }) : '',
      element('div', { class: 'request-actions' },
        element('button', { class: 'outline-button', text: isRequest ? 'Decline' : 'Delete', onclick: (event) => run(event.currentTarget, async () => { state = await native('requests_delete', { sender: r.id }); await after('Requests deleted.'); }) }),
        element('button', { class: 'outline-button danger', text: 'Block and delete', onclick: (event) => run(event.currentTarget, async () => { state = await native('requests_block', { sender: r.id }); await after('Blocked. New messages from them are dropped.'); }) })),
    ], 'REQUESTS');
  }

  function cancel(r) {
    modal('Cancel request?', [element('p', { text: `${r.name || 'They'} won’t be able to accept it. If they already accepted, you can still remove the contact later.` }),
      element('button', { class: 'primary-button', id: 'request-cancel-confirm', text: 'Cancel request', onclick: (event) => run(event.currentTarget, async () => {
        const result = await native('chat_request_cancel', { id: r.id }); state = result; close(); render(); toast(result.notice || 'Request cancelled.');
      }) }),
      element('button', { class: 'text-button', text: 'Keep it', onclick: () => close() })], 'REQUESTS');
  }
  /** Member page in #parano1d (iOS 58): optional note, then Request private chat. */
  function memberActions(peer, again) {
    const pending = sent().some(r => r.id === peer.id);
    if (pending) return [element('p', { class: 'request-note', id: 'request-sent-note', text: `Request sent. Waiting for ${peer.name || 'them'} to accept.` }),
      element('button', { class: 'outline-button', id: 'member-cancel-request', text: 'Cancel request', onclick: () => cancel(peer) })];
    const note = element('textarea', { class: 'request-note-input', id: 'member-request-note', maxlength: '200', placeholder: 'Add a note (optional)' });
    return [note, element('button', { class: 'primary-button', id: 'member-request', text: 'Request private chat', onclick: (event) => run(event.currentTarget, async () => {
      state = await native('chat_request_send', { card: { id: peer.id, name: peer.name, address: peer.address, box_key: peer.box_key }, note: note.value }); render(); again?.(); toast('Request sent. You’ll chat once they accept.');
    }) }), element('p', { class: 'request-note', text: 'They see your name, your note and your contact card (which includes your wallet address) in Requests, and can accept or decline.' })];
  }
  function olderCount(key) { return Number(state?.older_counts?.[key] || 0); }

  async function openOlder(key) {
    let result;
    try { result = await native('chat_older', { chat: key }); } catch (error) { toast(explainError(error.message)); return; }
    const list = result.messages.slice().sort((a, b) => a.created_ms - b.created_ms || a.id.localeCompare(b.id));
    const items = list.map((m) => element('div', { class: 'request-message' },
      element('time', { text: `${m.sender?.name || ''} · ${when(m.created_ms)}` }),
      element('p', { text: ChatUI.preview(m.message) }),
      element('button', { class: 'outline-button older-delete', text: 'Delete', 'aria-label': 'Delete this older message', onclick: (event) => run(event.currentTarget, async () => {
        state = await native('chat_older_delete', { id: m.id }); render();
        if (olderCount(key)) await openOlder(key); else close();
      }) })));
    modal(`Older messages (${list.length})`, [
      element('p', { class: 'request-note', text: 'Long conversations keep their oldest messages here, on this phone. Nothing is deleted automatically.' }),
      ...(items.length ? items : [element('p', { text: 'No older messages.' })]),
    ], 'OLDER');
  }

  return { row, openList, olderCount, openOlder, memberActions, requestCard, cancel };
})();
