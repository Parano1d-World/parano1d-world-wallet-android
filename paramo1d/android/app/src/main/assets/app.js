'use strict';

const $ = (id) => document.getElementById(id);
const pending = new Map();
let requestNumber = 0;
let state = null;
let tab = 'wallet'; // Parano1d: Home first, like iOS
let lastChatTab = 'groups';
let chat = 'g:parano1d';
let polling = false;
let pollTimer;
let walletBusy = false;
const readingChats = new Set();
let reportedChat;
let scanNumber = 0, scanContext = null;
const shownVpnHelp = new Set();

function native(op, args = {}) {
  return new Promise((resolve, reject) => {
    if (!window.Paramo1d?.request) {
      reject(new Error('Open Parano1d on Android to connect your local identity.'));
      return;
    }
    const id = String(++requestNumber);
    const timeout = setTimeout(() => {
      pending.delete(id);
      reject(new Error('This operation is taking longer than expected.'));
    // Operations that run the chain or ask for a fresh approval (fingerprint, phone screen lock or app code) get longer.
    }, ['sync', 'payment_preview', 'payment_send', 'receipt_verify', 'asset_send_approve', 'asset_send_prepare', 'app_code_set', 'app_code_erase', 'wallet_key_reveal',
      'accounts_select', 'accounts_add', 'accounts_default', 'accounts_remove', 'accounts_remove_root', 'accounts_scan', 'wallet_import', 'wallet_create_finish', 'mining_pair', 'mining_command', 'gift_check',
      'move_confirm', 'move_import', 'move_file_save', 'move_file_unlock', 'move_frames'].includes(op) ? 300000 : 45000);
    pending.set(id, { resolve, reject, timeout });
    window.Paramo1d.request(id, JSON.stringify({ op, ...args }));
  });
}

window.paramo1dReply = (id, response) => {
  const call = pending.get(id);
  if (!call) return;
  clearTimeout(call.timeout);
  pending.delete(id);
  if (response.ok) call.resolve(response.result);
  else call.reject(new Error(response.error || 'The operation could not be completed.'));
};
window.paramo1dUpdate = (updated) => { state = updated; render(); };
window.paramo1dKeyboard = (visible) => {
  document.body.classList.toggle('keyboard-open', !!visible);
  ChatUI.layoutChanged();
};

function element(tag, attributes = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(attributes)) {
    if (key === 'class') node.className = value;
    else if (key === 'text') node.textContent = value;
    else if (key.startsWith('on')) node.addEventListener(key.slice(2), value);
    // 16 Dec: the page's CSP (style-src 'self') ignores style attributes, so inline styles go through the CSSOM, which it
    // allows. Before this, bars and sizes set this way (stake progress, mesh progress, site logo height) never showed.
    else if (key === 'style') node.style.cssText = value;
    else node.setAttribute(key, value);
  }
  for (const child of children.flat()) if (child != null) node.append(typeof child === 'string' ? document.createTextNode(child) : child);
  if (tag === 'button' && attributes.class && typeof attributes.text === 'string' && /(?:primary|outline|text)-button/.test(attributes.class)) {
    const match = attributes.text.match(/\s*([↗↓↻↑])$/);
    if (match) { node.textContent = attributes.text.slice(0, match.index); node.append(icon({ '↗': 'outgoing', '↓': 'receive', '↻': 'refresh', '↑': 'send' }[match[1]])); }
  }
  return node;
}

function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.classList.add('icon'); svg.setAttribute('aria-hidden', 'true');
  const use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
  use.setAttribute('href', `icons.svg#${name}`); svg.append(use); return svg;
}

/** After approving a send (iOS 221): back to Home with "Sent 2 NOID · confirming"; tapping it shows the pending list. */
function sentBanner(what, stage = 'sent') {
  const wallet = tab === 'nfts' ? $('nfts-panel') : $('wallet-panel');
  document.getElementById('sent-banner')?.remove();
  const banner = element('button', { type: 'button', class: 'sent-banner', id: 'sent-banner', role: 'status',
    onclick: () => { banner.remove(); $('pending-payments')?.scrollIntoView({ behavior: 'smooth', block: 'center' }); } },
    icon('check'), element('span', { text: stage === 'saved' ? `Saved ${what} on this phone · it sends when you're online` : stage === 'sending' ? `Approved ${what} · sending` : `Sent ${what} · confirming` }));
  if (wallet) wallet.prepend(banner); else document.body.append(banner);
  clearTimeout(sentBanner.timer); sentBanner.timer = setTimeout(() => banner.remove(), 12000);
}
/** iOS 230 large-payment pause, shown by the host after the approval: "Sending in N s" with Cancel. Nothing has been
 *  signed yet; Cancel stops the payment before signing. Called with 0 to close. */
window.parano1dLargeHold = (seconds, amount = '', to = '') => {
  document.getElementById('large-hold')?.remove(); clearInterval(window.parano1dLargeHold.timer);
  if (!seconds) return;
  let left = Number(seconds) || 10;
  const count = element('strong', { id: 'large-hold-count', text: `Sending in ${left} s` });
  const cancel = element('button', { class: 'primary-button danger-button', id: 'large-hold-cancel', text: 'Cancel payment', onclick: () => { try { window.Paramo1d?.cancelLargeHold?.(); } catch { } cancel.disabled = true; count.textContent = 'Cancelling…'; } });
  const panel = element('div', { class: 'large-hold', id: 'large-hold', role: 'alertdialog', 'aria-live': 'assertive' },
    element('div', { class: 'large-hold-card' }, icon('clock'), count,
      element('small', { class: 'mono', text: `${amount} NOID to ${to.length > 14 ? `${to.slice(0, 7)}…${to.slice(-5)}` : to}` }), cancel,
      element('small', { class: 'card-note', text: 'Nothing has been signed yet.' })));
  ($('modal').open ? $('modal') : document.body).append(panel);
  window.parano1dLargeHold.timer = setInterval(() => { left -= 1; if (left > 0 && !cancel.disabled) count.textContent = `Sending in ${left} s`; if (left <= 0) clearInterval(window.parano1dLargeHold.timer); }, 1000);
};
function toast(message) {
  $('toast').textContent = message;
  $('toast').hidden = false;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { $('toast').hidden = true; }, 5500);
}

async function run(button, work, busyLabel) {
  if (button?.disabled) return;
  const original = button?.innerHTML;
  if (button) { button.disabled = true; if (busyLabel) button.textContent = busyLabel; }
  try { return await work(); } catch (error) { if (ChatStorageUI.isFullError(error.message)) ChatStorageUI.reportFull(); else toast(explainError(error.message)); }
  finally { if (button) { button.disabled = false; if (busyLabel) button.innerHTML = original; } }
}

function explainError(message = 'Please try again.') {
  if (needsNewApproval(message)) return 'This payment expired. Its sender needs to connect, update the wallet and approve a new payment.';
  if (message.startsWith('Insufficient available NOID')) return 'Not enough available NOID. Check pending payments or update your balance.';
  if(message.startsWith('Peers cannot supply') || message.includes('no mainnet candidate')) return 'Current wallet data is not available yet. The app will retry automatically.';
  if (message.includes('Connect once') || message.includes('offline view')) return 'Connect to the internet and tap Update balance before making an offline payment.';
  if (message.includes('State advanced') || message.includes('crossed a block boundary') || message.includes('Wallet data is ahead')) return 'The network changed during the check. Update your balance and try again.';
  if (message.startsWith('Invalid recipient')) return 'Check the recipient’s NOID address and try again.';
  return message.replaceAll('Check balance', 'Update balance');
}

function needsNewApproval(message = '') { return message.includes('BadEpochAnchor') || message.startsWith('Payment epoch changed.'); }

/** the design notes §5: your own avatar is a wallet icon in a soft accent circle (Android has no avatar picker), never "?". */
function walletAvatar(node = element('span', { class: 'avatar' })) {
  if (!node.classList.contains('default-avatar')) { node.classList.remove('warrior-avatar'); node.classList.add('avatar', 'default-avatar'); node.replaceChildren(icon('wallet')); }
  node.setAttribute('aria-label', 'Wallet avatar'); return node;
}
/** Your own avatar where there is one (your identity's avatar); the wallet icon only when there's none. */
/** Your own avatar (iOS PersonalAvatar): what you picked, else the wallet icon. See avatar-ui.js. */
function ownAvatar(node = element('span', { class: 'avatar' })) { return Avatars.own(node); }
// No "?" anywhere (update 194 §5): with no name, initials are empty and callers show a person icon.
function initials(name) { return String(name || '').trim().split(/\s+/).filter(Boolean).slice(0, 2).map((v) => [...v][0]).join('').toUpperCase(); }
function personAvatar(name) { const text = initials(name); return text ? element('span', { class: 'avatar', text }) : element('span', { class: 'avatar person-avatar', 'aria-label': 'No name' }, icon('person')); }
function short(id) { return id ? `${id.slice(0, 8)} · ${id.slice(-8)}` : ''; }
function time(ms) { return new Date(ms).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }); }
function contact(id) { return state?.contacts?.find((c) => c.id === id); }
function chatMessages(key) { return ChatSafety.visible((state?.messages || []).filter((m) => m.chat === key)); }
function preview(message) {
  if (!message) return 'Start the conversation';
  return ChatUI.preview(message);
}

function applyTheme() {
  const mode = state?.settings?.theme || 'system';
  // "Parano1d World" (optional, never the default): the retro lime-on-black look, built on the dark theme.
  // Cyber and Parano1d World share the pixel layout (iOS DisplayStyle.mono); private-only chat turns the accent orange.
  const mono = mode === 'world' || mode === 'cyber';
  // Terminal (owner approved 27 Nov): its own palette and Home layout on the standard (non-pixel) panels; always dark.
  const terminal = mode === 'terminal';
  document.documentElement.dataset.look = mono ? mode : terminal ? 'terminal' : '';
  document.documentElement.dataset.mono = String(mono);
  // iOS 173: the orange look follows Parano1d mode (the Peers wallet route), in every appearance.
  // Private-only chat is a separate switch and no longer changes colours.
  document.documentElement.dataset.orange = String(!!state?.paranoid_mode);
  if (applyTheme.paranoid !== undefined && applyTheme.paranoid !== !!state?.paranoid_mode) setTimeout(() => refreshUsd(true), 0);
  applyTheme.paranoid = !!state?.paranoid_mode;
  document.documentElement.dataset.theme = mode === 'system' ? (matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light') : mono || terminal ? 'dark' : mode;
  const mark = document.querySelector('.brand-bar .wordmark');
  if (mark) {
    // Cyber: pixel "Parano1d / Wallet". World and the standard looks: the official PARANO1D WORLD wordmark.
    const wanted = mode === 'cyber' ? '<span>Parano1d</span><small>Wallet</small>' : '<span>PARANO<b>1</b>D</span><small>WORLD</small>';
    if (mark.innerHTML !== wanted) mark.innerHTML = wanted;
  }
  const paranoid = !!state?.paranoid_mode;
  document.documentElement.dataset.paranoid = String(paranoid);
  $('paranoid-switch').setAttribute('aria-checked', String(paranoid));
  // Every build (26 Nov): off = an outline shield; on = a filled shield with a tick, in the accent colour (orange in Parano1d mode), in every look.
  $('paranoid-switch').setAttribute('aria-label', paranoid ? 'Parano1d mode, On, wallet uses mainnet peers only' : 'Parano1d mode, Off');
  $('paranoid-switch').title = paranoid ? 'Parano1d mode on · wallet uses mainnet peers only' : 'Parano1d mode off';
  const protection = state?.protection || {};
  const vpnOn = !!(protection.enabled || protection.checking || protection.connected);
  const vpnStatus = !vpnOn ? 'off' : protection.checking ? 'connecting' : protection.connected ? 'connected' : 'unavailable';
  const vpnButton = $('vpn-switch');
  vpnButton.setAttribute('aria-checked', String(vpnOn));
  vpnButton.dataset.status = vpnStatus;
  vpnButton.disabled = !!vpnButton.switching || !!state?.chain?.running && !state?.chain?.automatic;
  const vpnDescription = !state?.my_vpn?.saved && !vpnOn ? 'Not set up. Tap to use your own VPN for the wallet’s traffic.'
    : protection.system_vpn ? 'VPN active: your phone’s own VPN carries the wallet’s traffic.'
    : protection.direct ? 'On. Your VPN is down; the wallet is connecting directly until it’s back.'
    : {off:'Off. Uses your normal phone connection.',connecting:'On. Connecting to your VPN.',connected:'On. Connected through your VPN. Only Parano1d uses it.',unavailable:'On. Your VPN is unavailable. Open Connections for details.'}[vpnStatus];
  vpnButton.title = `My VPN · ${vpnDescription}`;
  $('vpn-description').textContent = vpnDescription;
  document.querySelector('meta[name="theme-color"]').content = paranoid ? '#ff9b36' : '#00ff80';
}
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', applyTheme);
/** iOS 229: receipts verify in the background, with no screen open. When the phone's own watcher has found a sent
 *  payment's receipt, this phone checks it against its verified chain. One at a time, each at most every 2 minutes. */
const receiptTries = new Map(); let receiptChecking = false;
function autoVerifyReceipts() {
  if (receiptChecking || !state?.profile || state.offline || state.chain?.running || state.watch_only) return;
  const verified = new Set((state.receipts || []).filter(r => r.verified).map(r => r.txid));
  const mine = new Set((state.prepared_payments || []).map(p => p.txid));
  const found = (state.observations || []).find(o => o.chat === 'wallet' && o.message?.stage === 'included' && o.message.receipt_hex
    && mine.has(o.message.txid) && !verified.has(o.message.txid) && Date.now() - (receiptTries.get(o.message.txid) || 0) > 120000);
  if (!found) return;
  receiptChecking = true; receiptTries.set(found.message.txid, Date.now());
  native('receipt_verify', { receipt_hex: found.message.receipt_hex, expected_txid: found.message.txid })
    .then(result => { if (result?.state) { state = result.state; render(); } }).catch(() => { }).finally(() => { receiptChecking = false; });
}
function render() {
  setTimeout(autoVerifyReceipts, 0);
  if (tapView && $('modal').open) try { tapView(); } catch { }
  if ($('modal').open && $('modal').dataset.kind === 'NEARBY REFRESH') try { MeshUI.draw(); } catch { }
  if (typeof ColdWalletUI !== 'undefined') try { ColdWalletUI.home(); if ($('modal').open && $('modal').dataset.kind === 'COLD WALLET') ColdWalletUI.draw(); } catch { }
  applyTheme();
  try { Avatars.observe(state?.messages); } catch { }
  // Wallet setup (iOS WalletSetupView): Create / Import / Watch. Stays open on "Your wallet is ready." until Open wallet.
  if (!state?.profile || WalletSetup.active()) { WalletSetup.show(); return; }
  // iOS watch-only wallet: Home shows the watched address; chat and sending are off.
  document.documentElement.dataset.watch = String(!!state.watch_only);
  if (state.watch_only && !['wallet', 'nfts', 'ecosystem', 'mining'].includes(tab)) tab = 'wallet';
  $('onboarding').hidden = true;
  try { AppCodeSetup.enforce(); } catch { }
  $('my-name').textContent = state.profile.name;
  ownAvatar($('my-avatar'));
  $('my-fingerprint').textContent = short(state.profile.id);
  if(state.community_paused && (tab === 'groups' || chat?.startsWith('g:'))) { ChatUI.beforeSwitch(); tab='direct'; chat=null; }
  document.querySelectorAll('[data-tab="groups"]').forEach(button => button.hidden=!!state.community_paused);
  $('welcome-group').hidden=!!state.community_paused;
  $('welcome-description').textContent=state.community_paused?'Add a contact or scan their contact QR code.':'Add a contact or meet someone in the community chat.';
  renderConnection();
  ChatStorageUI.renderNotice();
  const chatTab = tab === 'groups' || tab === 'direct';
  document.querySelectorAll('[data-tab]').forEach((button) => button.classList.toggle('active', button.dataset.tab === tab || button.dataset.tab === 'chat' && chatTab));
  document.querySelectorAll('[data-chat]').forEach((button) => { button.classList.toggle('active', button.dataset.chat === tab); button.setAttribute('aria-selected', String(button.dataset.chat === tab)); });
  document.querySelectorAll('[data-chat="groups"]').forEach(button => button.hidden = !!state.community_paused);
  const unreadDirect = Object.entries(state.unread || {}).filter(([key]) => key.startsWith('d:')).reduce((sum, [, count]) => sum + Number(count), 0);
  // iOS 60: new #parano1d posts since the room was last on screen (counted on this phone; no extra request), on the
  // switch and in the Chat tab's total. Opening the room resets it. Not while the room is paused (Parano1d mode).
  const publicSeen = Number(localStorage.getItem('public-seen-ms') || 0);
  if (tab === 'groups' && !document.hidden) { try { localStorage.setItem('public-seen-ms', String(Date.now())); } catch { } }
  const unreadPublic = state.community_paused || tab === 'groups' ? 0 : (state.messages || []).filter(m => m.chat === 'g:parano1d' && m.status === 'received' && Number(m.created_ms) > publicSeen).length;
  const setBadge = (button, count) => {
    let badge = button.querySelector('.tab-unread');
    if (!count) { badge?.remove(); return; }
    if (!badge) { badge = element('span', { class: 'tab-unread' }); button.append(badge); }
    badge.textContent = count > 99 ? '99+' : String(count);
  };
  document.querySelectorAll('[data-chat="direct"]').forEach(button => setBadge(button, unreadDirect));
  document.querySelectorAll('[data-chat="groups"]').forEach(button => setBadge(button, publicSeen ? unreadPublic : 0));
  document.querySelectorAll('[data-tab="chat"]').forEach(button => setBadge(button, unreadDirect + (publicSeen ? unreadPublic : 0)));
  $('list-heading').textContent = tab === 'direct' ? 'Private' : '#parano1d';
  $('new-button').hidden = tab !== 'direct';
  $('new-button').setAttribute('aria-label', 'Add a contact');
  $('list-footnote').textContent = tab === 'direct' ? 'Private messages are encrypted on your device.' : 'One community. Direct connections.';
  renderConversations();
  renderChat();
  renderWallet();
  renderNearbyPanel();
  renderBackgroundSetting();
  renderSecuritySetting();
  renderCaptureSetting();
  renderNodeSetting();
  const page = !chatTab;
  $('wallet-panel').hidden = tab !== 'wallet';
  $('nfts-panel').hidden = tab !== 'nfts';
  if (tab === 'nfts') renderAssets();
  $('ecosystem-panel').hidden = tab !== 'ecosystem';
  if (tab === 'ecosystem') renderEcosystem();
  // iOS 185: Mining (optional tab; also opens on its own for a pairing link).
  $('mining-panel').hidden = tab !== 'mining';
  if (typeof MiningUI !== 'undefined') { if (tab === 'mining') MiningUI.render(); else MiningUI.hidden(); }
  if (typeof GiftCardsUI !== 'undefined') GiftCardsUI.render(tab === 'giftcards'); // internal edition only
  if (typeof SocialUI !== 'undefined') SocialUI.render(tab === 'social'); // 13 Dec: Social, from the optional extra tab
  $('chat-panel').hidden = page || !chat;
  $('welcome-panel').hidden = page || !!chat;
  document.body.classList.toggle('chat-open', !!chat && !page);
  document.body.classList.toggle('direct-open', !!chat?.startsWith('d:') && !page);
  document.body.classList.toggle('wallet-open', page);
  reportVisibleChat();
  maybeSuggestVpn();
}

function maybeSuggestVpn() {
  const help=state?.network_help;
  if(!state?.profile || !help?.recommend_vpn || !help.id || shownVpnHelp.has(help.id) || state.protection?.enabled || state.protection?.checking || state.protection?.connected || (state.nearby?.peers||[]).length || document.hidden || $('modal').open || document.activeElement?.matches('input,textarea')) return;
  shownVpnHelp.add(help.id);
  native('vpn_help_seen',{id:help.id}).catch(() => {});
  const connect=element('button',{class:'primary-button',text:state.my_vpn?.saved?'Use my VPN':'Set up my VPN',onclick:()=>run(connect,async()=>{
    if(!state.my_vpn?.saved){$('modal').close();MyVpn.show();return;}
    state=await native('protection_enable');$('modal').close();render();toast(MyVpn.toastText());
  })});
  const later=element('button',{class:'outline-button',text:'Not now',onclick:()=>$('modal').close()});
  const text=help.issue==='wallet'
    ? 'Your phone has internet, but your wallet is waiting too long for a network response. Try your own VPN. It may help on restricted connections and only applies to Parano1d. Your wallet check will resume through it.'
    : 'Your phone has internet, but Parano1d cannot connect. Your own VPN may help on restricted connections. Only Parano1d uses it.';
  modal('Having trouble connecting?',[element('p',{text}),connect,later],'CONNECTION HELP');
}

// ---- Bring-your-own VPN (owner, 6 Dec): no server of ours. The person imports their own provider's WireGuard
// configuration; only the wallet's traffic uses it. Its private key stays in native storage and never comes back here.
const MyVpn = (() => {
  const info = () => state?.my_vpn || {};
  const on = () => !!(state?.protection?.enabled || state?.protection?.checking || state?.protection?.connected);
  let scanId = null, hooked = false;
  // The QR is imported natively; only "imported" comes back here. Hooked at first use, after app.js has set the
  // default handler and mining.js / cold-wallet.js have wrapped it.
  function hook() {
    if (hooked) return; hooked = true;
    const original = window.paramo1dScanResult;
    window.paramo1dScanResult = result => {
      if (!scanId || result?.scan_id !== scanId) return original?.(result);
      scanId = null;
      if (result.cancelled) return;
      if (result.error) { toast(explainError(result.error)); return; }
      if (result.kind === 'vpn' && result.imported) { toast('VPN configuration imported.'); if ($('modal').open) $('modal').close(); show(); }
    };
  }
  const WORDING = 'Your VPN provider can see the traffic your mobile carrier or Wi-Fi would otherwise see. A VPN doesn’t make you anonymous.';
  function toastText() { const p = state?.protection || {}; return p.connected ? 'My VPN connected. Only Parano1d uses it.' : p.system_vpn ? 'VPN active: your phone’s own VPN already carries the wallet’s traffic.' : 'My VPN on. Connecting…'; }
  async function importText(text, button) {
    await run(button, async () => { state = await native('vpn_import', { text }); render(); $('modal').close(); toast('VPN configuration imported.'); show(); });
  }
  function show() {
    const v = info(), nodes = [];
    if (!v.saved) {
      nodes.push(element('p', { text: 'Use your own VPN for the wallet’s traffic. Import the WireGuard configuration your VPN provider gives you. Parano1d runs no VPN server and recommends none.' }));
      const box = element('textarea', { class: 'vpn-paste', id: 'vpn-paste', rows: '6', placeholder: '[Interface]\nPrivateKey = …\n\n[Peer]\n…', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false' });
      const paste = element('button', { class: 'primary-button', id: 'vpn-import', text: 'Import pasted configuration', onclick: (event) => { const text = box.value; box.value = ''; importText(text, event.currentTarget); } });
      const file = element('button', { class: 'outline-button', id: 'vpn-file', text: 'Choose a .conf file', onclick: () => run(null, async () => { await native('vpn_import_file'); }) });
      const scan = element('button', { class: 'outline-button', id: 'vpn-scan', text: 'Scan the provider’s QR', onclick: () => {
        if (scanId) return; hook(); scanId = String(Date.now() % 1e12);
        native('scan_qr', { kind: 'vpn', scan_id: scanId }).catch(error => { scanId = null; toast(explainError(error.message)); });
      } });
      nodes.push(box, paste, file, scan);
    } else {
      nodes.push(element('div', { class: 'review-row' }, element('span', { text: 'Server' }), element('strong', { id: 'vpn-server', text: v.summary?.server || '' })));
      nodes.push(element('div', { class: 'review-row' }, element('span', { text: 'Use my VPN' }), connectionToggle('Use my VPN', on(), async () => { state = await native(on() ? 'protection_disable' : 'protection_enable'); render(); $('modal').close(); show(); toast(on() ? toastText() : 'My VPN off.'); })));
      nodes.push(element('div', { class: 'review-row' }, element('span', { text: 'Block wallet traffic when my VPN is down' }), connectionToggle('Block wallet traffic when my VPN is down', !!v.block_when_down, async () => { state = await native('vpn_block_when_down', { enabled: !v.block_when_down }); render(); $('modal').close(); show(); })));
      nodes.push(element('p', { class: 'card-note', text: v.block_when_down ? 'On: if your VPN drops, nothing goes out directly until it’s back.' : 'Off: if your VPN drops, the app says so and connects directly until it’s back.' }));
      if (state?.protection?.problem) nodes.push(element('p', { class: 'danger', id: 'vpn-problem', text: state.protection.problem }));
      nodes.push(element('button', { class: 'outline-button danger', id: 'vpn-remove', text: 'Remove my VPN', onclick: (event) => run(event.currentTarget, async () => { state = await native('vpn_remove'); render(); $('modal').close(); toast('Your VPN configuration was erased from this phone.'); }) }));
    }
    if (v.system_vpn) nodes.push(element('p', { class: 'card-note mint', id: 'vpn-system', text: 'VPN active: your phone already has a VPN on, so Parano1d doesn’t start a second one.' }));
    nodes.push(element('p', { class: 'card-note', text: WORDING }), element('p', { class: 'card-note', text: 'The configuration holds a private key. It stays encrypted on this phone, never in backups, exports, logs or reports. Parano1d mode keeps working with or without it.' }));
    modal('My VPN', nodes, 'CONNECTION');
  }
  function card(protection, online) {
    const v = info(), isOn = on();
    const toggle = connectionToggle('Use my VPN', isOn, async () => { if (!isOn && !v.saved) { MyVpn.show(); return; } state = await native(isOn ? 'protection_disable' : 'protection_enable'); render(); });
    toggle.disabled = !!state.chain?.running && !state.chain?.automatic;
    const detail = !v.saved ? 'Not set up · use your own VPN for the wallet’s traffic' : protection.checking ? 'On · connecting…' : isOn ? (online && protection.connected ? 'On · connected' : protection.system_vpn ? 'VPN active (your phone’s VPN)' : protection.direct ? 'On · your VPN is down · connecting directly' : 'On · waiting for your VPN') : 'Off · using your normal connection';
    const section = element('section', { class: 'connection-card' }, element('div', { class: 'connection-card-heading' }, element('strong', { text: 'My VPN' }), toggle),
      element('p', { class: 'connection-detail', id: 'my-vpn-detail', text: detail }), element('p', { text: 'Your own VPN. Only Parano1d uses it.' }),
      element('button', { class: 'text-button', id: 'my-vpn-open', text: v.saved ? 'VPN settings' : 'Set up my VPN', onclick: () => { $('modal').close(); show(); } }));
    if (protection.problem) section.append(element('p', { class: 'danger', text: protection.problem }));
    return section;
  }
  return Object.freeze({ show, card, toastText });
})();
function renderConnection() {
  if (state?.my_vpn?.notice) { const notice = state.my_vpn.notice; delete state.my_vpn.notice; toast(notice); if (notice === 'VPN configuration imported.' && $('modal').open && $('modal').dataset.kind === 'CONNECTION') { $('modal').close(); MyVpn.show(); } }
  const online = !!state?.connection?.online;
  const nearby = (state?.nearby?.peers || []).length > 0;
  const status = state?.protection?.checking || !online && state?.connection?.checking ? 'connecting' : online ? 'online' : nearby ? 'nearby' : 'offline';
  const label = { online: 'Online', nearby: 'Bluetooth only', offline: 'Offline', connecting: 'Connecting…' }[status];
  const button = $('connection');
  button.dataset.status = status;
  button.classList.toggle('online', status === 'online');
  button.classList.toggle('nearby', status === 'nearby');
  button.setAttribute('aria-label', `Connection options: ${label.toLowerCase()}`);
  $('connection-status').textContent = label;
}

function renderConversations() {
  const list = $('conversation-list');
  list.replaceChildren();
  const query = $('search').value.trim().toLowerCase();
  const conversations = tab === 'direct'
    ? (state.contacts || []).map((c) => ({ key: `d:${c.id}`, title: c.name, avatar: initials(c.name), description: short(c.id), contact: c }))
    : [{ key: 'g:parano1d', title: '#parano1d', avatar: '#', description: 'Community chat' }];
  if (!list.dataset.reorder) { list.dataset.reorder = '1'; ChatSafety.draggable(list); }
  if (tab === 'direct' && !query) { const requests = ChatRequests.row(); if (requests) list.append(requests); }
  for (const item of ChatSafety.ordered(conversations).filter((c) => `${c.title} ${c.description}`.toLowerCase().includes(query))) {
    if (item.contact && ChatSafety.isBlocked(item.contact.id)) item.description = 'Blocked on this device';
    const messages = chatMessages(item.key);
    const last = messages.at(-1);
    const shown = last && !ChatSafety.isBlocked(item.contact?.id) ? preview(last.message) : item.description;
    // Someone's own words are never translated (languages, Dec 2026).
    const ownWords = !!last && shown !== item.description && last.message.type === 'text' && shown === ChatText.parse(last.message.text).text;
    const row = element('button', { class: `conversation-row${chat === item.key ? ' selected' : ''}`, onclick: () => openChat(item.key) },
      item.contact ? WarriorAvatar.node(item.contact.id, item.contact.name) : element('span', { class: 'avatar' }, icon('community')),
      element('span', { class: 'row-text' }, element('strong', { text: item.title }), element('p', ownWords ? { text: shown, translate: 'no' } : { text: shown })),
      last ? element('time', { text: time(last.created_ms) }) : null);
    row.dataset.chatKey = item.key;
    if (item.contact) list.append(element('div', { class: 'conversation-item', 'data-chat-key': item.key }, row,
      element('button', { class: 'icon-button conversation-options', 'aria-label': `Options for ${item.title}`, onclick: () => showChatOptions(item.key) }, icon('more'))));
    else { row.dataset.chatKey = item.key; list.append(row); }
    row.addEventListener('contextmenu', event => { event.preventDefault(); showChatOptions(item.key); });
    const count = Number(state.unread?.[item.key] || 0);
    if (count) row.append(element('span', { class: 'unread', 'aria-label': `${count} unread messages`, text: count > 99 ? '99+' : String(count) }));
  }
  if (!list.querySelector('.conversation-item, .conversation-row:not(.requests-row)')) list.append(query ? empty('No contacts found', 'Try another name.') : empty('No private chats yet', state.community_paused?'Tap Add contact or scan a contact QR code.':'Tap Add contact, or tap someone’s name in the community chat.'));
}

function empty(title, description) {
  return element('div', { class: 'empty-state' }, element('span', { class: 'empty-symbol' }, icon('chat')), element('strong', { text: title }), element('p', { text: description }));
}

async function openChat(key) {
  if(state?.community_paused && key.startsWith('g:')) return;
  if (key.startsWith('g:')) ChatSafety.refreshModeration();
  ChatUI.beforeSwitch();
  chat = key;
  tab = key.startsWith('d:') ? 'direct' : 'groups';
  render();
  await markCurrentRead(true);
  await poll();
  $('message-scroll').scrollTop = $('message-scroll').scrollHeight;
}

function renderChat() {
  ChatUI.render();
}

async function markCurrentRead(force = false) {
  const key = chat;
  if (!key || tab === 'wallet' || $('modal').open || !state?.profile || document.hidden || readingChats.has(key) || !force && !Number(state.unread?.[key])) return;
  readingChats.add(key);
  try { state = await native('mark_read', { chat: key, message_id: chatMessages(key).at(-1)?.id || '' }); render(); }
  catch { }
  finally { readingChats.delete(key); }
}

async function reportVisibleChat() {
  if (!state?.profile) return;
  const key = document.hidden || $('modal').open || tab === 'wallet' ? '' : chat || '';
  const paymentFlow=$('modal').open && ['SEND','NOID / SEND','AUTHORIZE'].includes($('modal').dataset.kind); // Quick Send is 'SEND'
  const walletVisible=!document.hidden && tab==='wallet' && !$('modal').open;
  const marker=key+String(paymentFlow)+String(walletVisible);
  if (reportedChat === marker) return;
  reportedChat = marker;
  try { await native('view_chat', { chat: key, payment_flow:paymentFlow, wallet_visible:walletVisible }); }
  catch { if (reportedChat === marker) reportedChat = undefined; }
}

function paymentCard(item, mine) {
  const message = item.message;
  if (message.type === 'transaction') {
    return transactionCard(item, mine);
  }
  if (message.type === 'invoice') {
    const checked = (state.receipts || []).find(r => r.verified && r.invoice_id === message.invoice_id);
    const received = chatMessages(item.chat).some(m => m.message.type === 'receipt' && m.message.invoice_id === message.invoice_id);
    // iOS: "parano1d:cancel-request:v1:<id>" from the same sender cancels the request.
    const canceled = chatMessages(item.chat).some(m => m.message.type === 'text' && m.sender?.id === item.sender?.id && ChatText.cancelOf(m.message.text) === message.invoice_id);
    if (canceled && !checked) {
      const card = element('div', { class: 'payment-card canceled', 'data-invoice-id': message.invoice_id }, element('header', { text: 'PAYMENT REQUEST' }));
      card.append(element('div', {}, element('div', { class: 'amount' }, message.amount, ' ', element('span', { text: 'NOID' })), element('p', { class: 'orange', text: mine ? 'You canceled this request.' : 'Request canceled by sender' })));
      return card;
    }
    const card = element('div', { class: 'payment-card', 'data-invoice-id': message.invoice_id }, element('header', { text: checked ? 'PAYMENT CHECKED' : 'PAYMENT REQUEST' }));
    const content = element('div', {}, element('div', { class: 'amount' }, message.amount, ' ', element('span', { text: 'NOID' })), element('p', { text: message.memo || 'A direct payment in NOID.' }), element('code', { text: short(message.address) }));
    if (checked) content.append(element('p', { text: 'Receipt checked on this phone.' }), element('button', { class: 'primary-button', text: 'View receipt ↗', onclick: () => showReceipt(checked) }));
    else if (!mine) content.append(element('button', { class: 'primary-button', text: 'Review payment ↗', onclick: (event) => reviewPayment(message.address, message.amount, message.invoice_id, event.currentTarget) }));
    else if (received) content.append(element('p', { text: 'Receipt received. Check it below.' }));
    else content.append(element('p', { text: 'Waiting for a payment receipt.' }),
      element('button', { class: 'text-button', id: `cancel-request-${message.invoice_id}`, text: 'Cancel request', onclick: () => run(null, async () => {
        state = await native('send', { chat: item.chat, message: { type: 'text', text: ChatText.CANCEL_PREFIX + message.invoice_id } }); render(); }) }));
    card.append(content); return card;
  }
  const verified = (state.receipts || []).find((r) => r.message_id === item.id);
  const card = element('div', { class: 'payment-card' }, element('header', { text: verified ? 'VERIFIED PAYMENT' : 'PAYMENT RECEIPT' }));
  const content = element('div', {}, element('p', { text: verified ? `Included at block ${verified.height.toLocaleString()}.` : 'Check this receipt against your verified chain.' }));
  content.append(element('button', { class: 'primary-button', text: verified ? 'View receipt ↗' : 'Check payment ↗', onclick: () => verified ? showReceipt(verified) : verifyMessageReceipt(item) }));
  card.append(content); return card;
}

function transactionCard(item, mine) {
  const txid = item.payment?.txid;
  const reports = (state.observations || []).filter((o) => o.message.txid === txid && o.chat === item.chat);
  const latest = reports.slice().sort((a, b) => b.created_ms - a.created_ms)[0];
  const evidence = reports.find((o) => o.message.stage === 'included' && o.message.receipt_hex);
  const verified = (state.receipts || []).find((r) => r.txid === txid && r.verified);
  const ownPacket = (state.prepared_payments || []).find((p) => p.txid === txid);
  const outdated = !verified && !evidence && needsNewApproval(item.broadcast_error || ownPacket?.delivery_error || '');
  const card = element('div', { class: `payment-card transaction-card${verified ? ' verified' : ''}`, 'data-txid': txid || '' });
  const title = verified ? (verified.finalized ? 'FINALIZED PAYMENT' : 'PAYMENT CHECKED') : 'PAYMENT';
  card.append(element('header', { text: title }));
  const content = element('div');
  const statuses = { submitted: 'Sent · waiting for confirmation', in_mempool: 'Sent · waiting for confirmation', included: 'Payment found · ready to check', rejected: 'A helper reported rejection' };
  content.append(element('strong', { class: 'payment-stage', text: verified ? `Block ${Number(verified.height).toLocaleString()}` : outdated ? 'Payment expired' : statuses[latest?.message.stage] || 'Waiting to reach the network' }));
  if (!mine && !verified) {
    const me = state?.profile?.address || ''; let toMe = 0n;
    for (const o of item.payment?.outputs || []) if (o.address === me) { try { toMe += BigInt(o.amount_micronoid); } catch { } }
    if (toMe > 0n) content.append(element('p', { class: 'incoming-note' }, ...(item.via_nearby ? [icon('nearby')] : []),
      document.createTextNode(`+${formatMicronoid(toMe)} NOID to you · not confirmed${item.via_nearby ? ' · received over Bluetooth' : ''}`)));
  } else if (mine && !verified && item.nearby_delivered) content.append(element('p', { class: 'incoming-note' }, icon('nearby'), document.createTextNode('Handed to their phone over Bluetooth · not confirmed yet')));
  if (txid) content.append(element('code', { text: short(txid) }));
  if (verified) content.append(element('p', { text: 'This phone checked that the payment is included in the blockchain.' }));
  else if (outdated) content.append(element('p', { class: 'danger', text: mine ? 'Connect, update your wallet and approve a new payment.' : 'Ask the sender to connect, update their wallet and send a new payment.' }));
  else if (latest) content.append(element('p', { class: 'report-meta', text: `${latest.sender.name} · ${time(latest.created_ms)} · network observation` }));
  else content.append(element('p', { text: 'This payment is already approved by its sender. Help it reach the network.' }));
  const helpers = new Set(reports.map((o) => o.sender.id)).size;
  if (helpers) content.append(element('small', { class: 'helper-count', text: `${helpers} ${helpers === 1 ? 'helper' : 'helpers'} · status updates appear here` }));
  if (evidence && !verified) {
    const check = element('button', { class: 'primary-button', text: 'Check payment ↗', onclick: () => run(check, async () => {
      const result = await native('receipt_verify', { receipt_hex: evidence.message.receipt_hex, expected_txid: txid, message_id: item.id });
      state = result.state; render(); showReceipt(result.receipt);
    }) });
    content.append(check);
  }
  if (!verified) {
    if (outdated && mine && ownPacket?.to && !ownPacket.replaced_by) content.append(element('button', { class: 'primary-button', text: 'Review fresh payment ↗', onclick: event => reviewPayment(ownPacket.to, ownPacket.amount, ownPacket.invoice_id || '', event.currentTarget, false, txid) }));
    const broadcast = element('button', { class: evidence || outdated ? 'outline-button' : 'primary-button', text: outdated ? 'Retry network submission ↗' : 'Help send this payment ↗', onclick: () => inspectBroadcast(item) });
    content.append(broadcast);
  } else content.append(element('button', { class: 'outline-button', text: 'View verified receipt ↗', onclick: () => showReceipt(verified) }));
  if (!state.community_paused && mine && !outdated && item.chat.startsWith('d:')) content.append(element('button', { class: 'text-button', text: 'Ask the community to help', onclick: () => sharePrepared(txid) }));
  card.append(content); return card;
}

async function inspectBroadcast(item) {
  await run(null, async () => {
    const review = await native('broadcast_preview', { message_id: item.id });
    const outputs = review.outputs.map((o) => element('div', { class: 'detail', text: `${formatMicronoid(o.amount_micronoid)} NOID → ${o.address}` }));
    const forward = element('button', { class: 'primary-button', text: 'Send to the network ↗', onclick: () => run(forward, async () => {
      await native('broadcast_send', { message_id: item.id, txid: review.txid }); $('modal').close(); await poll(); toast('Forwarded. This card will collect status updates.');
    }) });
    modal('Help it reach the network.', [element('p', { text: 'Send the approved payment to the network. Its sender pays the fee. This uses no NOID from your wallet.' }), ...outputs, element('div', { class: 'review-row' }, element('span', { text: 'Network fee' }), element('span', { text: `${review.fee} NOID` })), element('div', { class: 'detail', text: review.txid }), forward], 'BROADCAST');
  });
}

function formatMicronoid(value) { const amount = BigInt(value); return `${amount / 1000000n}.${String(amount % 1000000n).padStart(6, '0')}`; }
function paymentAmount(value) {
  const amount = String(value).trim().replace(',', '.');
  if (!/^\d+(?:\.\d{1,6})?$/.test(amount) || !/[1-9]/.test(amount)) throw new Error('Enter an amount greater than zero, with up to six decimal places.');
  return amount;
}
async function sharePrepared(txid) { if(state?.community_paused) return; await run(null, async () => { state = await native('share_prepared', { txid }); $('modal').close(); await openChat('g:parano1d'); toast('Help request shared. Updates will appear on its card.'); }); }

// iOS 188 item 52: while there's no verified or saved verified balance, show the public explorer's balance,
// labelled "ESTIMATE · VERIFYING". Display only: kept in memory for at most 10 minutes, refetched at most once a
// minute, off in Parano1d mode, with My VPN and offline. Sending, tokens and NFTs still wait for the verified State.
let explorerEstimate = null, explorerEstimateAt = 0, explorerEstimateLoading = false;
function estimateAllowed() { return !!state?.profile?.address && !state.chain?.balance && !state.paranoid_mode && !state.protection?.enabled && state.connection?.online !== false && state.privacy?.effective?.server_lookups !== false; }
function currentEstimate() {
  if (!estimateAllowed() || !explorerEstimate || explorerEstimate.address !== state.profile.address || Date.now() - explorerEstimate.at > 600000) return null;
  return explorerEstimate;
}
function loadEstimate() {
  if (!estimateAllowed() || explorerEstimateLoading || Date.now() - explorerEstimateAt < 60000) return;
  explorerEstimateLoading = true; explorerEstimateAt = Date.now();
  const address = state.profile.address;
  native('explorer_balance').then((result) => {
    if (result?.address === address && state?.profile?.address === address) { explorerEstimate = { address, balance: result.balance, at: Date.now() }; renderWallet(); }
  }).catch(() => {}).finally(() => { explorerEstimateLoading = false; });
}

// ---- the design notes §1: transaction history ----
// Newest first. The full page starts with 5; each "Show more" adds 20; it resets when the wallet changes.
const historyView = { open: false, shown: 5, wallet: '', filter: 'all' };
function sortedReceipts() { return [...(state?.receipts || [])].map((r, i) => [r, i]).sort((a, b) => (Number(b[0].height) || 0) - (Number(a[0].height) || 0) || b[1] - a[1]).map(([r]) => r); }
/** iOS 228/229: how a sent payment ended. Receipt found → "Finalized"; window closed and its coins spent → "Completed";
 *  window closed and its coins all still there → "Didn't go through"; otherwise it's still pending. */
function sendOutcome(p) {
  const receipt = (state?.receipts || []).find(r => r.verified && r.txid === p.txid);
  // iOS 237 #19: "Confirming · N of 18" until the block is 18 deep (CONSENSUS_FINALITY_DEPTH), then Finalized.
  if (receipt) {
    const depth = Number(state?.chain?.height || 0) - Number(receipt.height) + 1;
    if (!receipt.finalized && depth > 0 && depth < 18) return { tag: 'confirming', text: `Confirming · ${depth} of 18 · verified on phone (block ${Number(receipt.height).toLocaleString()})`, height: Number(receipt.height) };
    return { tag: '', text: `Finalized · verified on phone (block ${Number(receipt.height).toLocaleString()})`, height: Number(receipt.height) };
  }
  if (p.outcome === 'spent') return { tag: '', text: `Completed · its coins are spent in your verified balance (block ${Number(p.outcome_height || 0).toLocaleString()})` };
  if (p.outcome === 'unspent') return { tag: 'failed', text: `Didn’t go through · the coins are back in your balance (block ${Number(p.outcome_height || 0).toLocaleString()})` };
  if (p.replaced_by || needsNewApproval(p.delivery_error)) return { tag: 'failed', text: 'Didn’t go through · approve a new payment' };
  // iOS 234: an approved payment is sent again automatically (identical bytes) until it confirms or its window closes.
  // iOS 55/251: a saved payment shows about how long it still has to reach the network (the chain's payment period).
  const left = Number(p.send_by_ms || 0) - Date.now();
  const window = !p.submitted && p.send_by_ms ? (left > 60000 ? ` · must reach the network within about ${Math.round(left / 60000)} min` : ' · its time to reach the network is nearly over') : '';
  const bluetooth = carriedOverBluetooth(p.txid) ? ' · handed over by Bluetooth' : '';
  return { tag: 'pending', bluetooth: !!bluetooth, text: (p.submitted ? 'Sent · confirming' : state?.connection?.online ? 'Approved · sending, tries again automatically' : 'Saved on this phone · sends when you’re online') + bluetooth + window };
}
// ---- 17 Dec (owner: every kind of transaction gets good visuals; handoff-all-1217-history-nft-sales-and-token-buys,
// as iOS 113): explorer-reported rows, token buys, NFT sales, and "time · who" on every row line. Display only. ----
const MARKET_ADDRESS = 'o1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqzd5kxq';
const FUND_ADDRESS = 'o1r3djxaz54k47kr54x76cwqkhl6xqucescv943m5m8uvc5w6x7euqct3h07';
/** Every verified listing this wallet sells (root, collection, serial, ask, picture hash), kept on this phone so a later
 *  sale can show its NFT. A sale is tied to one only when the explorer places the listing's output in the sale. */
const OwnListings = (() => {
  const key = (owner) => `nft-own-listings-v1:${owner}`;
  function list(owner) { try { const v = JSON.parse(localStorage.getItem(key(owner)) || '[]'); return Array.isArray(v) ? v : []; } catch { return []; } }
  function remember(d) {
    const me = state?.profile?.address || '';
    if (!me || !d?.installed) return;
    const collections = new Map((d.holdings?.collections || []).map(c => [c.collection_id, c.metadata_hash || '']));
    const saved = list(me), roots = new Set(saved.map(l => l.root)); let changed = false;
    for (const l of d.listings?.items || []) {
      if (l?.seller !== me || !/^[0-9a-f]{64}$/.test(l.root || '') || roots.has(l.root)) continue;
      saved.push({ root: l.root, collection_id: String(l.collection_id || ''), serial: String(l.serial || ''), metadata_hash: String(l.metadata_hash || ''),
        ask_micronoid: String(l.ask_micronoid || ''), collection_hash: collections.get(l.collection_id) || '' });
      roots.add(l.root); changed = true;
    }
    if (changed) try { localStorage.setItem(key(me), JSON.stringify(saved.slice(-300))); } catch { }
  }
  return { list, remember };
})();
/** The explorer's rows for this wallet with each one's insight (MainActivity history_insights), saved per wallet so
 *  History opens with them; asked again at most every 30 s while History is open. Never in Parano1d mode or with
 *  address lookups off. */
const ExplorerHistory = (() => {
  let cache = { wallet: '', rows: [] }, loading = false, lastAsk = 0;
  const key = (w) => `explorer-history-v1:${w}`;
  const allowed = () => !state?.paranoid_mode && state?.privacy?.effective?.server_lookups !== false;
  function rows() {
    const me = state?.profile?.address || '';
    if (!allowed() || !me) return [];
    if (cache.wallet !== me) {
      cache = { wallet: me, rows: [] };
      try { const v = JSON.parse(localStorage.getItem(key(me)) || 'null'); if (Array.isArray(v?.rows)) cache.rows = v.rows; } catch { }
    }
    return cache.rows;
  }
  const insightFor = (txid) => rows().find(r => r?.txid === txid)?.insight || null;
  async function refresh(then) {
    const me = state?.profile?.address || '';
    if (!me || !allowed() || loading || Date.now() - lastAsk < 30000) return;
    loading = true; lastAsk = Date.now();
    try {
      const r = await native('history_insights', { listings: OwnListings.list(me) });
      if (r?.address === me && Array.isArray(r.rows)) {
        cache = { wallet: me, rows: r.rows };
        try { localStorage.setItem(key(me), JSON.stringify({ rows: r.rows.slice(0, 100) })); } catch { }
        then?.();
      }
    } catch { } finally { loading = false; }
  }
  return { rows, insightFor, refresh };
})();
/** A name for an address, as the From/To badges: this wallet, a contact, a saved address, the staking fund; otherwise
 *  a short address (first 9 characters … last 6). */
function whoName(address) {
  const me = state?.profile?.address || '';
  if (!address) return '';
  if (address === me) return state?.wallet_name || 'Main wallet'; // as the wallet header names it
  const contact = (state?.contacts || []).find(c => c?.address === address)?.name;
  if (contact) return contact;
  const saved = AddressBook.nameFor?.(address);
  if (saved) return saved;
  if (address === FUND_ADDRESS) return 'O1 Network Fund';
  // 18 Dec (NOID Names, as iOS 116): a name this phone checked itself, after own wallets, contacts and saved names.
  const checked = NoidNameUI?.nameFor(address);
  if (checked) return `@${checked}`;
  return shortAddr(address);
}
/** Who a row was with (never the transaction ID): the row's own counterparty, then a received payment's sender, then
 *  this wallet. */
function historyWho(e) {
  const me = state?.profile?.address || '';
  if (e.kind === 'send') return e.p.to || me;
  if (e.kind === 'stake') return me;
  const txid = e.kind === 'receipt' ? e.r.txid : e.x.txid, ins = ExplorerHistory.insightFor(txid);
  if (e.kind === 'receipt' && historyGroup(e) === 'sent') {
    const to = e.r.to || (state.prepared_payments || []).find(p => p.txid === e.r.txid)?.to;
    if (to) return to;
  }
  // 18 Dec (kit 0112): an NFT bought from a listing names its seller.
  if (ins?.kind === 'nft_buy' && /^o1[0-9a-z]{58}$/.test(ins.seller || '')) return ins.seller;
  if (ins && ins.kind !== 'token_buy' && ins.from && historyGroup(e) !== 'sent') return ins.from;
  // 17 Dec (kit 0108): the explorer's own counterparty when no checked sender is known.
  if (e.kind === 'explorer' && ins?.kind !== 'token_buy' && /^o1[0-9a-z]{58}$/.test(e.x.with || '')) return e.x.with;
  return me;
}
/** 17 Dec (iOS 115 Explain): the plain sentence on a history card, on a mint background with a lightbulb. */
function explainLine(text) {
  return element('p', { class: 'explain-line', id: 'tx-explain' }, element('span', { class: 'explain-icon', 'aria-hidden': 'true' }, icon('bulb')), element('span', { text }));
}
const hiddenOr = (v) => hideBalances ? '••••' : v;
function explainSentence(kind, d = {}) {
  switch (kind) {
    case 'token_buy': return hideBalances ? 'You paid the market for tokens and a network fee. The rest of the coin came straight back as change.'
      : `You paid ${micro(d.paid_micro)} NOID to the market for tokens and a ${micro(d.fee_micro)} NOID network fee. The other ${micro(d.change_micro)} NOID came straight back as change.`;
    case 'nft_buy': { const what = d.what || 'an NFT'; return hideBalances ? `You bought ${what} from a listing and paid a network fee. The NFT is now in your wallet and the seller was paid.`
      : `You bought ${what} from a listing for ${micro(d.price_micro)} NOID plus a ${micro(d.fee_micro || '0')} NOID network fee. The NFT is now in your wallet and the seller was paid.`; }
    case 'nft_sale': { const what = d.what || 'your NFT'; return hideBalances ? `A buyer bought ${what}. The NFT went to them and the sale price arrived in your wallet.` : `A buyer bought ${what}. The NFT went to them and ${micro(d.change_micro || d.price_micro)} NOID arrived in your wallet.`; }
    // 19 Dec (kit 0115, as iOS 119): names rows and payments a site or app asked for.
    case 'name_order': return hideBalances ? `You paid for the Parano1d name @${d.name} and a network fee. Next, the name is made and sent to the address you chose.`
      : `You paid ${micro(d.total_micro)} NOID for the Parano1d name @${d.name}, network fee included. Next, the name is made and sent to the address you chose.`;
    case 'name_refund': return hideBalances ? `Your order for @${d.name} was refunded to this wallet.` : `Your order for @${d.name} was refunded: ${micro(d.amount_micro)} NOID came back to this wallet.`;
    case 'name_fee': return d.party === 'miners' ? 'The miners’ bonus from Parano1d Names fees arrived in this wallet.' : d.party === 'team' ? 'The team’s share of Parano1d Names fees arrived in this wallet.' : 'A share of Parano1d Names fees arrived in this wallet.';
    case 'name_received': return `Your Parano1d name @${d.name} arrived as Parano1d Names #${d.serial}. Payments to that name now come to this wallet while it holds the NFT.`;
    case 'name_burned': return d.name ? `You burned @${d.name} at a site’s request. The NFT is destroyed and anyone can register the name again.` : 'You burned a Parano1d Names NFT at a site’s request. The NFT is destroyed and anyone can register its name again.';
    case 'site_pay': return d.swap ? `${d.host} asked this wallet for ${hiddenOr(d.amount)} NOID for an atomic swap. It waits in the swap’s lock until the other side completes, or comes back to this wallet after the swap’s deadline.`
      : `${d.host} asked this wallet for a payment, and you approved ${hiddenOr(d.amount)} NOID in your Send review.`;
    case 'stake': return `You locked ${hiddenOr(d.amount)} ${d.name} until block ${Number(d.to || 0).toLocaleString('en-US')}. They stay in your wallet.`;
    case 'combine': return 'You combined your coins into one. Only the network fee left the wallet.';
    case 'mining': return d.amount && !hideBalances ? `A block this wallet mined created ${d.amount} NOID for it. Nobody sent it: the network pays each block’s miner.` : 'A block this wallet mined created new NOID for it. Nobody sent it: the network pays each block’s miner.';
    case 'reward': return 'A staking reward from the O1 Network Fund.';
    case 'sent': return hideBalances ? 'You sent NOID and paid a network fee.' : d.fee ? `You sent ${d.amount} NOID and paid a ${d.fee} NOID network fee.` : `You sent ${d.amount} NOID.`;
    default: return hideBalances || !d.amount ? 'NOID arrived in this wallet.' : `${d.amount} NOID arrived in this wallet.`;
  }
}
/** 17 Dec (iOS 115): "Explain this transaction" — reads /api/explorer/tx through the phone and lists, display only,
 *  the kind, who paid, each output, the fee and the block. */
const ZERO_MARKET = 'o1qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqzd5kxq';
function explainKind(body) {
  const tx = body?.tx || {}, inputs = body?.inputs || [], outputs = body?.outputs || [];
  const zeroOut = outputs.some(o => Number(o?.amountMicro) === 0);
  if (tx.coinbase) return 'A mining reward';
  if (tx.inputOwner === ZERO_MARKET) return 'A token trade with the market';
  if (zeroOut && inputs.filter(i => Number(i?.amountMicro) === 100000).length === 1) return 'An NFT bought from a listing';
  if (zeroOut) return 'Tokens or NFTs moved';
  return 'A NOID payment';
}
function explainLines(body) {
  const tx = body?.tx || {}, outputs = Array.isArray(body?.outputs) ? body.outputs : [];
  const amt = (v) => hideBalances ? '••••' : `${micro(String(v))} NOID`;
  const lines = [explainKind(body)];
  lines.push(tx.coinbase ? 'Paid by the network (new coins)' : /^o1[0-9a-z]{58}$/.test(tx.inputOwner || '') ? (tx.inputOwner === ZERO_MARKET ? 'Paid by the market' : `Paid by ${whoName(tx.inputOwner)}`) : 'Paid by an unknown owner');
  for (const o of outputs.slice(0, 12)) {
    if (Number(o?.amountMicro) === 0) lines.push('Tokens or an NFT went to a new owner record');
    else if (/^[0-9]{1,20}$/.test(String(o?.amountMicro))) lines.push(`${amt(o.amountMicro)} to ${o.owner === ZERO_MARKET ? 'the market' : whoName(o.owner || '')}`);
  }
  if (outputs.length > 12) lines.push(`and ${outputs.length - 12} more outputs`);
  if (/^[0-9]{1,20}$/.test(String(tx.feeMicro ?? ''))) lines.push(`Network fee ${hideBalances ? '••••' : `${micro(String(tx.feeMicro))} NOID`}`);
  lines.push(Number(tx.height) > 0 ? `Block ${Number(tx.height).toLocaleString('en-US')}` : 'Not in a block yet');
  return lines;
}
async function showExplain(txid, back) {
  const body = await native('explorer_tx_body', { txid });
  modal('Explain this transaction', [
    element('ol', { class: 'explain-list', id: 'explain-list' }, ...explainLines(body).map(text => element('li', { text }))),
    element('div', { class: 'detail', text: txid }),
    element('p', { class: 'card-note', id: 'explain-source', text: 'Read from the Parano1d World explorer. Display only: nothing was signed.' }),
    back ? element('button', { class: 'outline-button', id: 'explain-back', text: 'Back', onclick: back }) : ''], 'EXPLAIN');
}
function explainButton(txid, back) {
  if (!/^[0-9a-f]{64}$/i.test(String(txid || '')) || state?.paranoid_mode || state?.privacy?.effective?.server_lookups === false) return element('span');
  const button = element('button', { class: 'outline-button explain-button', id: 'explain-button', text: 'Explain this transaction', onclick: () => run(button, () => showExplain(String(txid).toLowerCase(), back)) });
  return button;
}
function withClass(node, name) { node.classList.add(name); return node; }
function microBig(v) { try { return /^[0-9]{1,20}$/.test(String(v)) ? BigInt(v) : null; } catch { return null; } }
/** An explorer row's NOID change for this wallet (received − spent), or for a token buy −(paid + fee). */
function explorerNet(x) {
  const ins = x.insight;
  if (ins?.kind === 'token_buy') { const n = microBig(ins.net_micro); return n == null ? null : -n; }
  const r = microBig(x.received_micro), s = microBig(x.spent_micro);
  return r == null || s == null ? null : r - s;
}
function signedNoid(n) { if (hideBalances) return '••••'; const v = micro((n < 0n ? -n : n).toString()); return n < 0n ? `−${v} NOID` : `+${v} NOID`; }
/** The sold NFT's name and picture (hash-checked, artwork setting respected), when the sale is tied to a listing. */
function soldNft(ins) {
  if (!ins?.collection_id) return null;
  const media = mediaFor(ins.metadata_hash), coll = ins.collection_hash ? mediaFor(ins.collection_hash) : null;
  const name = coll?.name || media?.name || 'NFT';
  return { name, serial: ins.serial, thumbnail: media?.thumbnail || '', title: ins.serial ? `${name} #${ins.serial}` : name };
}
const NAME_KINDS = ['name_order', 'name_refund', 'name_fee', 'name_received'];
const INSIGHT_KINDS = ['token_buy', 'nft_sale', 'nft_buy', ...NAME_KINDS];
const isInsight = (ins) => INSIGHT_KINDS.includes(ins?.kind);
const isNameKind = (ins) => NAME_KINDS.includes(ins?.kind);
/** 20 Dec: the one collection whose NFTs are names (NoidNames.OFFICIAL_COLLECTION). */
const NAMES_COLLECTION = 'abf6b83f460d38388ebb04499c82d081aba79f6d6aa97d089eb0ff569449ec23';
/** 23 Dec (owner): the two retired names collections are hidden everywhere in the app, as on the website. */
const RETIRED_NAMES_COLLECTIONS = new Set(['9226462e7c871481368f5679458d437514fe67b369ce7f76ab3a2cdec2a5d73c', '212640a5fa1d36102074c4410cbb70017d411ac8337a3fdb06cf84655091849b']);
/** The picture of a name NFT this wallet holds (hash-checked media, artwork setting respected), or ''. */
function namePicture(serial) {
  if (!serial || typeof assetView !== 'function') return '';
  const held = (assetView()?.nfts || []).find(n => n.collection_id === NAMES_COLLECTION && String(n.serial) === String(serial));
  return held ? (mediaFor(held.metadata_hash)?.thumbnail || '') : '';
}
const NAME_FEE_FROM = { miners: 'Miners’ bonus from name fees', team: 'Team share of name fees', koajent: 'Name fees' };
/** 19 Dec (as iOS 119): a NOID payment a linked site or app asked for, kept on this phone only (WalletLinkHub link_paid). */
function sitePayFor(txid) {
  const e = txid && (state?.wallet_link?.paid || []).find(p => p?.txid === txid);
  return e ? { ...e, swap: e.origin === 'app:no1dswap', host: e.origin === 'app:no1dswap' ? 'No1d Swap' : e.host || 'A site' } : null;
}
/** 20 Dec (as iOS 122): a name NFT burned at a site's request (WalletLinkHub link_burns). */
function nameBurnFor(txid) { return txid ? (state?.wallet_link?.burns || []).find(b => b?.txid === txid) || null : null; }
function insightIcon(ins) {
  if (isNameKind(ins)) {
    const pic = ins.kind === 'name_received' ? namePicture(ins.serial) : '';
    return withClass(element('span', { class: 'history-icon', 'aria-hidden': 'true' }, pic ? element('img', { src: pic, alt: '' }) : icon('at'),
      ins.kind === 'name_received' ? '' : element('i', { class: 'history-badge' }, icon(ins.kind === 'name_order' ? 'outgoing' : 'receive'))), 'name-row');
  }
  if (ins?.kind === 'token_buy') { const coin = element('span', { class: 'history-icon', 'aria-hidden': 'true' }, element('b', { text: 'N' })); coin.classList.add('coin'); return coin; }
  const nft = soldNft(ins), bought = ins?.kind === 'nft_buy';
  return withClass(element('span', { class: 'history-icon', 'aria-hidden': 'true' }, nft?.thumbnail ? element('img', { src: nft.thumbnail, alt: '' }) : icon('photo'),
    element('i', { class: 'history-badge' }, icon(bought ? 'outgoing' : 'tag'))), bought ? 'nft-bought' : 'nft-sold');
}
function insightTitle(ins) {
  if (ins?.kind === 'name_order') return `Name order @${ins.name}`;
  if (ins?.kind === 'name_refund') return `Name order refund @${ins.name}`;
  if (ins?.kind === 'name_fee') return NAME_FEE_FROM[ins.party] || 'Name fees';
  if (ins?.kind === 'name_received') return `@${ins.name} received`;
  if (ins?.kind === 'token_buy') return 'Bought tokens';
  if (ins?.kind === 'nft_buy') { const nft = soldNft(ins); return nft ? `Bought ${nft.title}` : 'NFT bought'; }
  const nft = soldNft(ins);
  return nft ? `Sold ${nft.title}` : 'NFT sold';
}
/** The card for a token buy or an NFT sale (explorer-reported, or checked on this phone when a receipt exists). */
function showInsight(txid, height, ins, checked) {
  const note = element('p', { class: 'card-note', id: 'insight-source', text: checked ? 'Checked on this phone.' : 'Explorer-reported activity · verify a receipt before relying on settlement.' });
  const details = element('details', { class: 'advanced-settings', id: 'insight-details' }, element('summary', { text: 'Details' }),
    element('div', { class: 'review-row' }, element('span', { text: 'Block' }), element('span', { text: Number(height || 0).toLocaleString('en-US') })),
    element('div', { class: 'detail', text: txid }), explorerButton(txid), explainButton(txid, () => showInsight(txid, height, ins, checked)));
  const row = (label, value, id) => element('div', { class: 'review-row', ...(id ? { id } : {}) }, element('span', { text: label }), element('strong', { text: hideBalances ? '••••' : value }));
  const plain = (label, value, id) => element('div', { class: 'review-row', ...(id ? { id } : {}) }, element('span', { text: label }), element('strong', { text: value }));
  // 19 Dec (kit 0115, as iOS 119): names cards. Amounts from the row itself.
  if (ins.kind === 'name_order') {
    modal(`Name order @${ins.name}`, [txTile('sent', micro(ins.total_micro)),
      plain('Name', `@${ins.name}`, 'insight-name'),
      ins.paid_micro ? row('Paid', `${micro(ins.paid_micro)} NOID`, 'insight-paid') : '',
      ins.fee_micro ? row('Network fee', `${micro(ins.fee_micro)} NOID`, 'insight-fee') : '',
      row('Total', `${micro(ins.total_micro)} NOID`, 'insight-total'),
      explainLine(explainSentence('name_order', ins)),
      element('p', { class: 'card-note', id: 'insight-next', text: 'Next: the name is made and sent to the address you chose.' }), note, details], 'HISTORY');
    return;
  }
  if (ins.kind === 'name_refund' || ins.kind === 'name_fee') {
    modal(ins.kind === 'name_refund' ? `Name order refund @${ins.name}` : (NAME_FEE_FROM[ins.party] || 'Name fees'), [txTile('received', micro(ins.amount_micro)),
      ins.kind === 'name_refund' ? plain('Name', `@${ins.name}`, 'insight-name') : '',
      row(ins.kind === 'name_refund' ? 'Refunded' : 'Received', `${micro(ins.amount_micro)} NOID`, 'insight-amount'),
      ins.kind === 'name_fee' ? plain('From', ins.party === 'miners' ? 'Parano1d Names fees · miners’ bonus' : ins.party === 'team' ? 'Parano1d Names fees · team share' : 'Parano1d Names fees', 'insight-from') : '',
      explainLine(explainSentence(ins.kind, ins)), note, details], 'HISTORY');
    return;
  }
  if (ins.kind === 'name_received') {
    const pic = namePicture(ins.serial);
    modal(`@${ins.name} received`, [
      element('div', { class: 'tx-tile nft-sale-tile', id: 'tx-tile' },
        element('span', { class: 'nft-sale-art', 'aria-hidden': 'true' }, pic ? element('img', { src: pic, alt: '' }) : icon('at')),
        element('span', {}, element('small', { text: 'Your Parano1d name' }), element('strong', { text: `@${ins.name}` }))),
      plain('Name', `@${ins.name}`, 'insight-name'),
      plain('NFT', `Parano1d Names #${ins.serial}`, 'insight-nft'),
      plain('Points to', 'This wallet, while it holds the NFT', 'insight-points'),
      explainLine(explainSentence('name_received', ins)), note, details], 'HISTORY');
    return;
  }
  if (ins.kind === 'token_buy') {
    modal('Bought tokens', [
      element('div', { class: 'tx-tile', id: 'tx-tile' }, withClass(element('span', { class: 'tx-coin', 'aria-hidden': 'true' }, element('b', { text: 'N' }), element('i', {}, icon('outgoing'))), 'out'),
        element('span', {}, element('small', { text: 'You paid' }), element('strong', { text: hideBalances ? '••••' : `${micro(ins.net_micro)} NOID` }))),
      row('Paid to the market', `${micro(ins.paid_micro)} NOID`, 'insight-paid'), row('Network fee', `${micro(ins.fee_micro)} NOID`, 'insight-fee'),
      row('Change back to you', `${micro(ins.change_micro)} NOID`, 'insight-change'),
      explainLine(explainSentence('token_buy', ins)),
      element('p', { class: 'card-note', id: 'insight-not-deposit', text: 'Not a deposit. Your own coin paid the market for the tokens, and the rest came back to you as change.' }),
      note, details], 'HISTORY');
    return;
  }
  if (ins.kind === 'nft_buy') {
    // 18 Dec (kit 0112): the buyer's own card, after the phone's checks (HistoryInsights.classifyBuy + the listing's output).
    const nft = soldNft(ins), what = nft ? nft.title : '';
    modal('NFT bought', [
      element('div', { class: 'tx-tile nft-sale-tile', id: 'tx-tile' },
        nft?.thumbnail ? element('span', { class: 'nft-sale-art', 'aria-hidden': 'true' }, element('img', { src: nft.thumbnail, alt: '' })) : withClass(element('span', { class: 'tx-coin', 'aria-hidden': 'true' }, icon('photo')), 'out'),
        element('span', {}, element('small', { text: nft ? `You bought ${nft.title} for` : 'You bought an NFT for' }), element('strong', { text: hideBalances ? '••••' : `${micro(ins.total_micro)} NOID` }))),
      row('Price paid', `${micro(ins.price_micro)} NOID`, 'insight-price'),
      ins.fee_micro ? row('Network fee', `${micro(ins.fee_micro)} NOID`, 'insight-fee') : '',
      row('Total from your balance', `−${micro(ins.total_micro)} NOID`, 'insight-total'),
      explainLine(explainSentence('nft_buy', { ...ins, what })),
      element('div', { class: 'review-row', id: 'insight-nft' }, element('span', { text: 'NFT' }), element('strong', { text: nft ? nft.title : `#${ins.serial}` })),
      element('div', { class: 'review-row', id: 'insight-seller' }, element('span', { text: 'Bought from' }), element('span', { class: 'mono', text: whoName(ins.seller) })),
      element('div', { class: 'review-row', id: 'insight-to' }, element('span', { text: 'NFT went to' }), element('strong', { text: 'This wallet' })),
      note, details], 'HISTORY');
    return;
  }
  const nft = soldNft(ins);
  modal('NFT sold', [
    element('div', { class: 'tx-tile nft-sale-tile', id: 'tx-tile' },
      nft?.thumbnail ? element('span', { class: 'nft-sale-art', 'aria-hidden': 'true' }, element('img', { src: nft.thumbnail, alt: '' })) : withClass(element('span', { class: 'tx-coin', 'aria-hidden': 'true' }, icon('tag')), 'in'),
      element('span', {}, element('small', { text: nft ? `You sold ${nft.title} for` : 'You sold an NFT for' }), element('strong', { text: hideBalances ? '••••' : `${micro(ins.price_micro)} NOID` }))),
    row('Sale price received', `${micro(ins.price_micro)} NOID`, 'insight-price'),
    // 17 Dec (kit 0108): the 0.1 NOID listing record was this wallet's own coin.
    ins.change_micro ? row('Change to your balance', `+${micro(ins.change_micro)} NOID`, 'insight-change') : '',
    explainLine(explainSentence('nft_sale', { ...ins, what: nft?.serial ? `#${nft.serial}` : nft ? nft.title : '' })),
    element('div', { class: 'review-row', id: 'insight-buyer' }, element('span', { text: 'NFT went to' }), element('strong', { text: 'The buyer' })),
    ins.buyer ? element('div', { class: 'review-row' }, element('span', { text: 'Buyer' }), element('span', { class: 'mono', text: whoName(ins.buyer) })) : '',
    nft ? '' : element('p', { class: 'card-note', text: 'Which NFT shows once this phone has seen the listing and the explorer places it in the sale.' }),
    note, details], 'HISTORY');
}
/** A plain explorer-reported row's card: received or sent, from or to, and where it came from. */
/** 23 Dec (as iOS 133): the NOID coin with a pick badge. */
function miningIcon() { return withClass(element('span', { class: 'history-icon', 'aria-hidden': 'true' }, element('b', { class: 'mining-coin' }), element('i', { class: 'history-badge' }, icon('mining'))), 'mining-row'); }
const confirmationsOf = (height) => { const tip = Number(state?.chain?.height || 0), h = Number(height || 0); return tip && h && tip >= h ? tip - h + 1 : 0; };
/** 23 Dec (handoff-all-1223-mining-rewards-history, as iOS 133): a block reward this wallet mined. */
function showMiningReward(x) {
  const net = explorerNet(x), amount = net == null ? '' : micro((net < 0n ? -net : net).toString()), ms = historyTime({ kind: 'explorer', x }), conf = confirmationsOf(x.height);
  const row = (label, value, id) => element('div', { class: 'review-row', id }, element('span', { text: label }), element('strong', { text: value }));
  modal('Mining reward', [txTile('received', amount),
    element('p', { class: 'card-note', id: 'mining-what', text: 'New NOID created by a block this wallet mined. Nobody sent it: the network paid it to the block’s miner.' }),
    row('Block', Number(x.height || 0).toLocaleString('en-US'), 'mining-block'),
    ms ? row('Mined', `${historyDay(ms)} · ${historyClock(ms)}`, 'mining-time') : '',
    conf ? row('Confirmations', conf.toLocaleString('en-US'), 'mining-conf') : '',
    explainLine(explainSentence('mining', { amount })),
    element('p', { class: 'card-note', text: 'Explorer-reported activity · your balance and sending still come from this phone’s node.' }),
    element('details', { class: 'advanced-settings' }, element('summary', { text: 'Details' }),
      element('div', { class: 'detail', text: x.txid }), explorerButton(x.txid), explainButton(x.txid, () => showMiningReward(x)))], 'HISTORY');
}
/** A day's run of 3 or more rewards: one entry, each block listed when opened. */
function showMiningDay(d) {
  const total = d.entries.reduce((s, e) => s + (explorerNet(e.x) || 0n), 0n);
  const heights = d.entries.map(e => Number(e.x.height || 0)).sort((a, b) => a - b);
  modal(`Mining rewards · ${d.entries.length} blocks`, [txTile('received', micro(total.toString())),
    element('p', { class: 'card-note', id: 'mining-day-range', text: `Blocks ${heights[0].toLocaleString('en-US')} to ${heights[heights.length - 1].toLocaleString('en-US')}` }),
    element('div', { class: 'mining-day-list', id: 'mining-day-list' }, ...d.entries.map(e => element('button', { class: 'receipt-row compact-row', type: 'button', 'data-txid': e.x.txid, onclick: () => showMiningReward(e.x) },
      miningIcon(), element('span', { class: 'compact-main' }, element('strong', { text: `Block ${Number(e.x.height || 0).toLocaleString('en-US')}` }), element('small', { class: 'history-line', text: [historyClock(historyTime(e)), 'Explain'].join(' · ') })),
      element('span', { class: 'compact-side' }, element('span', { class: 'compact-amount amount-in', text: signedNoid(explorerNet(e.x)) })))))], 'HISTORY');
}
function miningDayRow(d) {
  const total = d.entries.reduce((s, e) => s + (explorerNet(e.x) || 0n), 0n);
  const heights = d.entries.map(e => Number(e.x.height || 0)).sort((a, b) => a - b);
  return element('button', { class: 'receipt-row compact-row', id: `mining-day-${d.day.replace(/\W+/g, '-')}`, 'data-kind': 'received', onclick: () => showMiningDay(d) },
    miningIcon(), element('span', { class: 'compact-main' }, element('strong', { text: `Mining rewards · ${d.entries.length} blocks` }),
      element('small', { class: 'history-line', text: `Blocks ${heights[0].toLocaleString('en-US')} to ${heights[heights.length - 1].toLocaleString('en-US')}` })),
    element('span', { class: 'compact-side' }, element('span', { class: 'compact-amount amount-in', text: signedNoid(total) })));
}
/** Folds each day's 3+ mining rewards into one entry where the newest of them sits. */
function foldMiningDays(list) {
  const byDay = new Map();
  for (const e of list) if (isMining(e) && !e.pinned) { const d = historyDay(historyTime(e)); (byDay.get(d) || byDay.set(d, []).get(d)).push(e); }
  const fold = new Map([...byDay].filter(([, es]) => es.length >= 3));
  if (!fold.size) return list;
  const out = [], placed = new Set();
  for (const e of list) {
    const d = isMining(e) && !e.pinned ? historyDay(historyTime(e)) : null;
    if (!d || !fold.has(d)) { out.push(e); continue; }
    if (!placed.has(d)) { out.push({ kind: 'mining-day', day: d, entries: fold.get(d), key: e.key, pinned: false, time: historyTime(e) }); placed.add(d); }
  }
  return out;
}
function showExplorerRow(x) {
  if (x.coinbase && !(explorerNet(x) < 0n)) return showMiningReward(x);
  const net = explorerNet(x), sent = net != null && net < 0n, who = historyWho({ kind: 'explorer', x });
  const amount = net == null ? '' : micro((sent ? -net : net).toString());
  const kind = sent ? 'sent' : x.coinbase ? 'mining' : explorerReward(x) ? 'reward' : 'received';
  modal(sent ? 'Sent' : kind === 'mining' ? 'Mining reward' : kind === 'reward' ? 'Staking reward' : 'Received', [txTile(sent ? 'sent' : 'received', amount),
    explainLine(explainSentence(kind, { amount })),
    element('div', { class: 'review-row', id: 'explorer-who' }, element('span', { text: sent ? 'To' : 'From' }), element('strong', { class: 'mono', text: whoName(who) })),
    element('p', { class: 'card-note', id: 'insight-source', text: 'Explorer-reported activity · verify a receipt before relying on settlement.' }),
    element('details', { class: 'advanced-settings' }, element('summary', { text: 'Details' }),
      element('div', { class: 'review-row' }, element('span', { text: 'Block' }), element('span', { text: Number(x.height || 0).toLocaleString('en-US') })),
      element('div', { class: 'detail', text: x.txid }), explorerButton(x.txid), explainButton(x.txid, () => showExplorerRow(x)))], 'HISTORY');
}
/** 19 Dec (as iOS 119): "Paid <site>" — a NOID payment a linked site or app asked for and this phone sent. */
function showSitePay(pay, txid, amount, fee, height) {
  const row = (label, value, id) => element('div', { class: 'review-row', id }, element('span', { text: label }), element('strong', { text: hideBalances ? '••••' : value }));
  modal(pay.swap ? 'No1d Swap · NOID locked for a swap' : `Paid ${pay.host}`, [txTile('sent', amount),
    amount ? row('Paid', `${amount} NOID`, 'sitepay-paid') : '',
    fee ? row('Network fee', `${fee} NOID`, 'sitepay-fee') : '',
    element('div', { class: 'review-row', id: 'sitepay-asked' }, element('span', { text: 'Asked by' }), element('strong', { text: pay.host })),
    pay.swap ? element('p', { class: 'card-note', id: 'sitepay-swap', text: 'Atomic swap with another person: no middleman holds the NOID.' }) : '',
    pay.app ? element('p', { class: 'card-note orange', id: 'sitepay-app', text: 'A desktop app names itself; this wallet can’t check that name.' }) : '',
    explainLine(explainSentence('site_pay', { host: pay.host, amount, swap: pay.swap })),
    element('p', { class: 'card-note', text: 'Which site asked is kept on this phone only.' }),
    element('details', { class: 'advanced-settings' }, element('summary', { text: 'Details' }),
      height ? element('div', { class: 'review-row' }, element('span', { text: 'Block' }), element('span', { text: Number(height).toLocaleString('en-US') })) : '',
      element('div', { class: 'detail', text: txid }), explorerButton(txid), explainButton(txid, () => showSitePay(pay, txid, amount, fee, height)))], 'HISTORY');
}
/** 20 Dec (as iOS 122): "Burned @name" — a name NFT burned at a site's request. */
function showNameBurn(burn, txid, fee, height) {
  modal(burn.name ? `Burned @${burn.name}` : 'Burned a name NFT', [
    element('div', { class: 'tx-tile', id: 'tx-tile' }, withClass(element('span', { class: 'tx-coin', 'aria-hidden': 'true' }, icon('flame')), 'out'),
      element('span', {}, element('small', { text: 'Destroyed' }), element('strong', { text: burn.name ? `@${burn.name}` : `Name NFT No. ${burn.serial}` }))),
    element('div', { class: 'review-row', id: 'burn-card-nft' }, element('span', { text: 'NFT' }), element('strong', { text: `${burn.collection_id === NAMES_COLLECTION ? 'Parano1d Names' : 'Old NOID Names'} #${burn.serial}` })),
    fee ? element('div', { class: 'review-row', id: 'burn-card-fee' }, element('span', { text: 'Network fee' }), element('strong', { text: hideBalances ? '••••' : `${fee} NOID` })) : '',
    element('div', { class: 'review-row', id: 'burn-card-asked' }, element('span', { text: 'Asked by' }), element('strong', { text: burn.host || 'A site' })),
    explainLine(explainSentence('name_burned', burn)),
    element('details', { class: 'advanced-settings' }, element('summary', { text: 'Details' }),
      height ? element('div', { class: 'review-row' }, element('span', { text: 'Block' }), element('span', { text: Number(height).toLocaleString('en-US') })) : '',
      element('div', { class: 'detail', text: txid }), explorerButton(txid), explainButton(txid, () => showNameBurn(burn, txid, fee, height)))], 'HISTORY');
}
function explorerReward(x) { return (state?.staking_rewards || []).includes(x.txid) || x.insight?.from === FUND_ADDRESS || x.with === FUND_ADDRESS; }
/** iOS 229 history order: one sort key per row (indexed rows by block, this phone's own rows by when they were signed,
 *  as an estimated block at 30 s per block); a pending transfer stays pinned at the top until it confirms or fails. */
function historyEntries() {
  const me = state?.profile?.address || '', tip = Number(state?.chain?.height || 0), now = Date.now();
  const verified = new Set((state?.receipts || []).filter(r => r.verified).map(r => r.txid));
  const rows = sortedReceipts().map(r => ({ kind: 'receipt', r, key: Number(r.height) || 0, pinned: false }));
  for (const p of state?.prepared_payments || []) try {
    if (!p || p.gift_claim || verified.has(p.txid) || (p.from && me && p.from !== me)) continue;
    const o = sendOutcome(p);
    const estimate = tip ? tip - Math.max(0, Math.floor((now - Number(p.created_ms || now)) / 30000)) : Number(p.created_ms || 0) / 30000;
    rows.push({ kind: 'send', p, o, key: Number(p.outcome_height) || estimate, pinned: o.tag === 'pending' });
  } catch { /* iOS 237: one unreadable row never empties the whole history */ }
  // 14 Dec (as iOS 98/295): stakes signed on this phone get their own card, not a generic token row.
  for (const k of state?.stakes || []) try {
    if (!k?.txid) continue;
    const estimate = Number(k.locked_height) || (tip ? tip - Math.max(0, Math.floor((now - Number(k.at_ms || now)) / 30000)) : 0);
    rows.push({ kind: 'stake', k, key: estimate, pinned: false });
  } catch { }
  // 17 Dec: explorer-reported rows this phone hasn't already got (its own sends, stakes and checked receipts come first).
  const known = new Set(rows.map(e => e.kind === 'receipt' ? e.r.txid : e.kind === 'send' ? e.p.txid : e.k.txid));
  for (const x of ExplorerHistory.rows()) try {
    if (!/^[0-9a-f]{64}$/.test(x?.txid || '') || known.has(x.txid) || explorerNet(x) == null) continue;
    known.add(x.txid); rows.push({ kind: 'explorer', x, key: Number(x.height) || 0, pinned: false });
  } catch { }
  return rows.sort((a, b) => (b.pinned - a.pinned) || (b.key - a.key));
}
const ONE_TOKEN = 'd39e112bd3b6fb5bc3d26e9a32676a888850d11de25c8390cd8b5a18e7de4eb8';
/** A token's name by its token ID (not its metadata hash): ONE falls back to "ONE", others to their symbol or name. */
function tokenName(assetId) {
  const held = (assetView()?.tokens || []).find(t => t.asset_id === assetId);
  const media = held ? mediaFor(held.metadata_hash) : null;
  // 14 Dec (owner, iOS 101): ONE is called by its name, "No One".
  if (assetId === ONE_TOKEN) return 'No One';
  return media?.symbol || media?.name || `token ${String(assetId || '').slice(0, 6)}…`;
}
/** Where a stake is: locked at block N, unlocks at block M, and how far along (blocks are about 30 s apart). */
function stakeProgress(k) {
  const tip = Number(state?.chain?.height || 0), from = Number(k.locked_height || 0), to = Number(k.unlock_height || 0);
  const left = Math.max(0, to - (tip || from)), span = Math.max(1, to - from);
  const done = tip >= to, share = done ? 1 : Math.min(1, Math.max(0, ((tip || from) - from) / span));
  const days = Math.round(left * 30 / 86400), when = new Date(Date.now() + left * 30000).toLocaleDateString((window.P1WI18N?.lang || 'en'), { day: 'numeric', month: 'short' });
  const status = done ? 'Unlocked' : !tip || tip < from ? 'Confirming' : days === 1 ? `About 1 day left · unlocks about ${when}` : days > 1 ? `About ${days} days left · unlocks about ${when}` : `Unlocks about ${when}`;
  return { share, status, done, from, to };
}
/** "Lock period: 7 days" from the number of blocks (about 30 s each). */
function lockPeriod(blocks) { const days = Math.round(blocks * 30 / 86400); return days >= 1 ? (days === 1 ? 'Lock period: 1 day' : `Lock period: ${days} days`) : `Lock period: ${Math.max(1, Math.round(blocks * 30 / 3600))} h`; }
function stakeBar(share) {
  return element('div', { class: 'stake-bar', role: 'progressbar', 'aria-valuemin': '0', 'aria-valuemax': '100', 'aria-valuenow': String(Math.round(share * 100)) }, element('i', { style: `width:${(share * 100).toFixed(1)}%` }));
}
/** 15 Dec (website handoff): a stake's start block when this phone didn't sign it: the program's 7, 30 or 90-day terms
 *  (unlock = start + 1 + days × 2,880 + 32), the shortest one that started at or before the verified block. */
function stakeStart(unlock, tip) {
  for (const days of [7, 30, 90]) { const from = unlock - days * 2880 - 33; if (from > 0 && from <= tip) return { from, about: true }; }
  return { from: 0, about: true };
}
/** 15 Dec (owner: "bolder, easier to glance at"): an estimate as a big number ("≈ 2.409 NOID a day") with the website's
 *  explanation under it; null when there is nothing to estimate. Used for the stake approval's preview. */
/** "Y% of all locked ONE × the fund's average of Z NOID a day over the last N days. An estimate, not a promise: …"
 *  (15 Dec, kit 0104: the fund pays by locked ONE, and its average counts rewards only). */
function stakeBasisText(share, avg, days) {
  const a = fourDigits(micro(avg));
  return Number(days) > 0 ? `${share}% of all locked ONE × the fund’s average of ${a} NOID a day over the last ${Number(days)} days. An estimate, not a promise: the fund decides each payout.`
    : `${share}% of all locked ONE × the fund’s average of ${a} NOID a day. An estimate, not a promise: the fund decides each payout.`;
}
function stakeEstimate(est, share, avg, id = 'stake-estimate', days = 0) {
  if (!est || !share || !avg) return null;
  return element('div', { class: 'stake-estimate', id },
    element('span', { class: 'eyebrow', text: 'ESTIMATED REWARD' }),
    element('div', { class: 'stake-estimate-line' }, element('strong', { class: 'stake-estimate-value', text: `≈ ${fourDigits(micro(est))} NOID` }), element('span', { class: 'stake-estimate-unit', text: 'a day' })),
    element('p', { class: 'card-note', text: stakeBasisText(share, avg, days) }));
}
/** The fund's answer for this wallet, asked at most once a minute (display only; nothing is decided from it). */
let stakingInfoCache = null;
function loadStakingInfo() {
  if (stakingInfoCache && Date.now() - stakingInfoCache.at < 60000) return stakingInfoCache.promise;
  const promise = native('staking_info', {}); stakingInfoCache = { at: Date.now(), promise };
  promise.catch(() => { if (stakingInfoCache?.promise === promise) stakingInfoCache = null; });
  return promise;
}
/** This wallet's locks of one token from the verified holdings, one per unlock block (outputs at one block add up),
 *  soonest first; the start block is the signed one, or the 7/30/90-day term's (about). */
function stakeLocks(assetId) {
  const d = assetState?.data, tip = Number(d?.holdings?.height || state?.chain?.height || 0), byBlock = new Map();
  for (const i of d?.holdings?.items || []) {
    if (i.type !== 'token' || i.asset_id !== assetId || !(Number(i.unlock_height || 0) > tip)) continue;
    const at = Number(i.unlock_height); let u = 0n; try { u = BigInt(i.units || '0'); } catch { }
    byBlock.set(at, (byBlock.get(at) || 0n) + u);
  }
  const signed = new Map((state?.stakes || []).map(k => [Number(k.unlock_height), k]));
  const locks = [...byBlock.entries()].sort((a, b) => a[0] - b[0]).map(([at, units]) => {
    const known = Number(signed.get(at)?.locked_height || 0);
    return { at, units, ...(known ? { from: known, about: false } : stakeStart(at, tip)) };
  });
  return { tip, locks };
}
/** 15 Dec (handoff-all-1215-staking-estimate-big-number; by-locked-one): the wallet's estimate split over its stakes by
 *  locked units (the fund pays every locked ONE alike, whatever the term), and what each makes by its unlock block. */
function stakeSplit(walletDailyMicro, locks, tip) {
  let daily = 0n; try { daily = BigInt(walletDailyMicro || '0'); } catch { }
  if (daily <= 0n || !locks.length) return null;
  const weights = locks.map(l => l.units);
  const sum = weights.reduce((a, b) => a + b, 0n); if (sum <= 0n) return null;
  let byLast = 0n;
  const rows = new Map(locks.map((l, n) => {
    const d = daily * weights[n] / sum, by = d * BigInt(Math.max(0, l.at - tip)) / 2880n; byLast += by;
    return [l.at, { daily: d, byUnlock: by }];
  }));
  return { rows, daily, byLast };
}
/** "≈ 0.672": micro-NOID rounded half-up to `places` decimals, trailing zeros dropped. */
function approxNoid(microValue, places) {
  const scale = 10n ** BigInt(6 - places), v = (BigInt(microValue) + scale / 2n) / scale, base = 10n ** BigInt(places);
  const whole = (v / base).toLocaleString('en-US'), frac = String(v % base).padStart(places, '0').replace(/0+$/, '');
  return `≈ ${whole}${frac ? '.' + frac : ''}`;
}
/** A stake card's soft mint row: "≈ 0.672 NOID a day" and "≈ 55.8 NOID by unlock". */
function stakeEstimateRow(e) {
  const hide = v => hideBalances ? '••••••' : v;
  return element('div', { class: 'stake-est-row' },
    element('span', { class: 'stake-est-left' }, element('span', { class: 'stake-est-icon', 'aria-hidden': 'true' }, icon('sym-sparkles')),
      element('strong', { class: 'stake-est-daily', text: hide(approxNoid(e.daily, 3)) }), element('small', { text: 'NOID a day' })),
    element('span', { class: 'stake-est-right' }, element('strong', { class: 'stake-est-by', text: hideBalances ? '••••••' : `${approxNoid(e.byUnlock, 2)} NOID` }), element('small', { text: 'by unlock' })));
}
/** The solid mint total card after the last stake. */
function stakeTotalCard(split, count, info) {
  return element('div', { class: 'stake-total-card', id: 'stake-total' },
    element('div', { class: 'stake-total-head' }, element('span', { text: 'TOTAL ESTIMATED REWARD' }), element('span', { text: count === 1 ? '1 stake' : `${count} stakes` })),
    element('div', { class: 'stake-total-line' }, element('strong', { class: 'stake-total-value', text: hideBalances ? '••••••' : approxNoid(split.daily, 3) }), element('span', { text: 'NOID a day' })),
    element('div', { class: 'stake-total-by' }, element('span', { class: 'stake-est-icon', 'aria-hidden': 'true' }, icon('clock')),
      element('span', { text: hideBalances ? '••••••' : `${approxNoid(split.byLast, 2)} NOID by the last unlock` })),
    hideBalances ? '' : element('p', { class: 'stake-total-note', text: `Estimated ≈ ${fourDigits(micro(info.est_daily_micro))} NOID a day · ${stakeBasisText(info.share_pct, info.avg_daily_micro, info.avg_over_days)}` }));
}
/** The "Staking rewards" card: payouts only (NOID from the O1 Network Fund, straight to this wallet); null when none. */
function stakePayoutsCard(info) {
  const pay = info?.payouts || {}, recent = pay.recent || [], count = Number(pay.count || 0);
  if (!(count > 0)) return null;
  return element('section', { class: 'stake-rewards', id: 'stake-rewards' },
    element('div', { class: 'stake-head' }, element('span', { class: 'stake-icon', 'aria-hidden': 'true' }, icon('gift')), element('strong', { text: 'Staking rewards' })),
    element('p', { id: 'stake-payouts', text: hideBalances ? (count === 1 ? 'NOID from the fund · 1 payout' : `NOID from the fund · ${count} payouts`)
      : count === 1 ? `NOID from the fund: ${micro(pay.total_micro)} · 1 payout` : `NOID from the fund: ${micro(pay.total_micro)} · ${count} payouts` }),
    ...recent.slice(0, 5).map(r => element('button', { class: 'receipt-row compact-row stake-payout', 'data-txid': r.txid, onclick: () => run(null, () => native('explorer_tx', { txid: r.txid })) },
      element('span', { class: 'compact-main' }, element('strong', { text: 'Staking reward' }), element('small', { text: `Block ${Number(r.height).toLocaleString('en-US')}` })),
      element('span', { class: 'compact-side' }, element('span', { class: 'compact-amount amount-in', text: hideBalances ? '••••' : `+${micro(r.amount_micro)} NOID` })))));
}
/** Fills a list of stake cards (elements with data-unlock) once the fund answers: each card's row, the total card
 *  after the last one, then the payouts card. Nothing is shown without an estimate; ONE only. */
function fillStakeRewards(cards, after, assetId, withTotal) {
  if (assetId !== ONE_TOKEN) return;
  loadStakingInfo().then(info => {
    const { tip, locks } = stakeLocks(assetId);
    const split = info?.est_daily_micro && info?.share_pct && info?.avg_daily_micro ? stakeSplit(info.est_daily_micro, locks, tip) : null;
    let anchor = after;
    if (split) {
      for (const card of cards) { const e = split.rows.get(Number(card.dataset.unlock)); if (e) card.append(stakeEstimateRow(e)); }
      if (withTotal) { const total = stakeTotalCard(split, locks.length, info); anchor.after(total); anchor = total; }
    }
    const payouts = stakePayoutsCard(info); if (payouts) anchor.after(payouts);
  }).catch(() => { });
}
function showStake(k) {
  const name = tokenName(k.asset_id), p = stakeProgress(k);
  modal('Stake', [
    element('div', { class: 'review-row stake-amount', id: 'stake-amount' }, element('span', { text: 'Amount staked' }), element('strong', { text: hideBalances ? '••••' : `${micro(k.units)} ${name}` })),
    element('div', { class: 'stake-card' },
      element('div', { class: 'stake-head' }, element('span', { class: 'stake-icon', 'aria-hidden': 'true' }, icon('lock')), element('strong', { id: 'stake-what', text: hideBalances ? `Staked ${name}` : `Staked ${micro(k.units)} ${name}` })),
      element('div', { class: 'stake-blocks' }, element('span', { text: `Locked at #${p.from.toLocaleString('en-US')}` }), element('span', { text: `Unlocks #${p.to.toLocaleString('en-US')}` })),
      p.from && p.to > p.from ? element('p', { class: 'card-note', id: 'stake-period', text: lockPeriod(p.to - p.from) }) : '',
      stakeBar(p.share), element('p', { class: 'card-note', id: 'stake-status', text: p.status })),
    explainLine(explainSentence('stake', { amount: micro(k.units), name, to: p.to })),
    element('div', { class: 'review-row' }, element('span', { text: 'Stays at' }), element('strong', { text: 'Your wallet' })),
    element('div', { class: 'review-row' }, element('span', { text: 'Early unlock' }), element('strong', { text: 'Not possible' })),
    // 15 Dec (owner, handoff-all-1215-history-no-site-line): History doesn't say which site asked (the saved field stays;
    // the approval screen still shows the requesting site before anything is signed).
    k.fee ? element('div', { class: 'review-row' }, element('span', { text: 'Network fee' }), element('span', { text: `${k.fee} NOID` })) : '',
    element('details', { class: 'advanced-settings', id: 'stake-technical' }, element('summary', { text: 'Technical details' }),
      element('div', { class: 'review-row column' }, element('span', { text: 'Token ID' }), element('span', { class: 'code', text: k.asset_id })),
      element('div', { class: 'review-row column' }, element('span', { text: 'Transaction' }), element('span', { class: 'code', text: k.txid })),
      element('button', { class: 'text-button', text: 'View in explorer', onclick: () => run(null, () => native('explorer_tx', { txid: k.txid })) }), explainButton(k.txid, () => showStake(k))),
    k.asset_id === ONE_TOKEN ? element('p', { class: 'card-note', id: 'stake-auto-unlock', text: 'Unlocks by itself at its unlock block. Nothing to claim.' }) : ''], 'HISTORY');
  // 15 Dec: this stake's estimate in its card, then the fund's payouts.
  const card = document.querySelector('#modal .stake-card'); if (card) { card.dataset.unlock = String(k.unlock_height); fillStakeRewards([card], document.getElementById('stake-auto-unlock') || card, k.asset_id, false); }
}
function sendRow(p, o) {
  return element('button', { class: `receipt-row send-row${o.tag ? ` tag-${o.tag}` : ''}`, 'data-txid': p.txid, onclick: () => p.txid && showPaymentStatus(p, o) },
    element('span', {}, element('strong', { text: `−${p.amount} NOID` }), element('small', { text: `${o.text} · ${short(p.txid || '')}` })),
    o.tag === 'pending' ? element('span', { class: 'history-tag pending', text: 'Pending' }) : o.tag === 'failed' ? element('span', { class: 'history-tag failed', text: 'Failed' }) : element('span', { text: '' }));
}
function showPaymentStatus(p, o) {
  // 14 Dec (owner, iOS 101): the same tile look as stakes: "You sent" and the quantity, then amount, fee and total.
  let total = ''; try { total = formatMicronoid(microNoid(p.amount) + microNoid(p.fee)); } catch { }
  const combine = !!p.to && p.to === state?.profile?.address;
  modal('Payment', [txTile('sent', p.amount),
    explainLine(explainSentence(combine ? 'combine' : 'sent', { amount: p.amount, fee: p.fee })),
    element('div', { class: 'review-row' }, element('span', { text: 'To' }), element('strong', { class: 'mono', text: AddressBook.nameFor?.(p.to) || short(p.to || '') })),
    element('div', { class: 'review-row' }, element('span', { text: 'Amount sent' }), element('strong', { text: hideBalances ? '••••' : `${p.amount} NOID` })),
    p.fee ? element('div', { class: 'review-row' }, element('span', { text: 'Network fee' }), element('span', { text: `${p.fee} NOID` })) : '',
    total && !hideBalances ? element('div', { class: 'review-row' }, element('span', { text: 'Total' }), element('strong', { id: 'payment-total', text: `${total} NOID` })) : '',
    element('p', { class: o.tag === 'failed' ? 'danger' : 'card-note', id: 'payment-status-text', text: o.text }),
    element('details', { class: 'advanced-settings', id: 'payment-details' }, element('summary', { text: 'Details' }),
      p.txid ? element('div', { class: 'detail', text: p.txid }) : '', explorerButton(p.txid), explainButton(p.txid, () => showPaymentStatus(p, o))),
    element('p', { class: 'card-note', text: 'Checked in the background while the app is open: soon after it confirms, and when its window closes this phone checks its coins.' })], 'PAYMENT');
}
/** The coin with an up (sent) or down (received) arrow badge, "You sent" / "You received" and the quantity. */
function txTile(direction, amount) {
  const sent = direction === 'sent';
  return element('div', { class: 'tx-tile', id: 'tx-tile' },
    element('span', { class: `tx-coin ${sent ? 'out' : 'in'}`, 'aria-hidden': 'true' }, element('b', { text: 'N' }), element('i', {}, icon(sent ? 'outgoing' : 'receive'))),
    element('span', {}, element('small', { text: sent ? 'You sent' : 'You received' }), element('strong', { text: hideBalances ? '••••' : amount ? `${amount} NOID` : '—' })));
}
/** iOS 237 #20: block times for history rows, read from this phone's verified headers; cached for the session. */
const BlockTimes = (() => {
  const known = new Map(); let asking = false;
  return {
    ms(height) { const t = known.get(Number(height)); return t ? (t > 1e12 ? t : t * 1000) : 0; },
    label(height) { const t = known.get(Number(height)); if (!t) return ''; const ms = t > 1e12 ? t : t * 1000; return new Date(ms).toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' }); },
    async fill(heights, then) {
      const want = [...new Set(heights.map(Number).filter(h => h > 0 && !known.has(h)))].slice(0, 200);
      if (!want.length || asking) return; asking = true;
      try { const r = await native('block_times', { heights: want }); for (const [h, t] of Object.entries(r.times || {})) if (Number(t) > 0) known.set(Number(h), Number(t)); if (r.times && Object.keys(r.times).length) then?.(); }
      catch { } finally { asking = false; }
    },
  };
})();
function receiptRow(r) {
  // Like iOS VerifiedReceiptCache: a saved verified receipt shows at once; one above the phone's current
  // verified height (e.g. after the node data was reset) is not shown as verified until the chain catches up.
  const tip = Number(state.chain?.balance_height || state.chain?.height || 0);
  const ahead = tip && Number(r.height) > tip;
  return element('button', { class: 'receipt-row', onclick: () => showReceipt(r) }, element('span', {}, element('strong', { text: r.amount ? `${r.amount} NOID` : 'Verified payment' }), element('small', { text: `${BlockTimes.label(r.height) ? `${BlockTimes.label(r.height)} · ` : ''}Block ${r.height} · ${short(r.txid)}` })), element('span', { text: ahead ? 'CHECK AGAIN ↗' : r.finalized ? 'FINALIZED ↗' : 'VERIFIED ↗' }));
}
function showHistory() {
  historyView.open = true; historyView.shown = 5; historyView.wallet = state?.profile?.address || ''; historyView.filter = 'all';
  modal('History', [element('div', { id: 'history-filters', class: 'history-filters', role: 'group', 'aria-label': 'Show' }), element('div', { id: 'history-list', class: 'receipts' })], 'WALLET');
  $('history-list').classList.add('compact-history');
  ExplorerHistory.refresh(() => { if (historyView.open) renderHistory(); });
  $('modal').addEventListener('close', () => { historyView.open = false; }, { once: true });
  renderHistory();
}
/** 14 Dec (as iOS 99): compact history. Filter chips; day groups; one line per row (icon, title, time) with the amount on
 *  the right (green "+" in, "−" out); a pill only when pending or failed. Tapping opens the summary; IDs sit under Details. */
const HISTORY_FILTERS = [['all', 'All'], ['sent', 'Sent'], ['received', 'Received'], ['swaps', 'Swaps'], ['stakes', 'Stakes']];
// 23 Dec (handoff-all-1223-mining-rewards-history, as iOS 133): a Mining chip, only for wallets that have mining rewards.
const isMining = (e) => e?.kind === 'explorer' && !!e.x?.coinbase;
function historyGroup(e) {
  if (e.kind === 'stake') return 'stakes';
  if (e.kind === 'send') return 'sent';
  if (e.kind === 'explorer') { if (e.x.coinbase) return 'received'; if (e.x.insight?.kind === 'token_buy') return 'swaps'; if (e.x.insight?.kind === 'name_order') return 'sent'; if (isNameKind(e.x.insight)) return 'received'; const n = explorerNet(e.x); return n != null && n < 0n ? 'sent' : 'received'; }
  if (ExplorerHistory.insightFor(e.r.txid)?.kind === 'token_buy') return 'swaps';
  const mine = (state?.prepared_payments || []).some(p => p.txid === e.r.txid);
  return mine || e.r.direction === 'sent' ? 'sent' : 'received';
}
function historyTime(e) {
  if (e.kind === 'stake') return Number(e.k.at_ms) || 0;
  if (e.kind === 'send') return Number(e.p.created_ms) || 0;
  const height = e.kind === 'explorer' ? e.x.height : e.r.height;
  const known = BlockTimes.ms(height); if (known) return known;
  // 23 Dec: the explorer's own block time (its `ts`), when this phone hasn't looked the block up yet.
  if (e.kind === 'explorer' && Number(e.x.timestamp) > 0) return Number(e.x.timestamp) * 1000;
  const tip = Number(state?.chain?.height || 0), h = Number(height || 0);
  return tip && h ? Date.now() - Math.max(0, tip - h) * 30000 : 0;
}
function historyDay(ms) {
  if (!ms) return 'Earlier';
  const d = new Date(ms), today = new Date(); today.setHours(0, 0, 0, 0);
  const day = new Date(d); day.setHours(0, 0, 0, 0);
  const diff = Math.round((today - day) / 86400000);
  if (diff === 0) return 'Today';
  if (diff === 1) return 'Yesterday';
  return d.toLocaleDateString((window.P1WI18N?.lang || 'en'), { weekday: 'short', month: 'short', day: 'numeric', ...(d.getFullYear() !== today.getFullYear() ? { year: 'numeric' } : {}) });
}
function historyClock(ms) { return ms ? new Date(ms).toLocaleTimeString((window.P1WI18N?.lang || 'en'), { hour: 'numeric', minute: '2-digit' }) : ''; }
function compactRow(e) {
  const group = historyGroup(e), ms = historyTime(e);
  let iconName = group === 'received' ? 'receive' : 'outgoing', title, amount = '', amountClass = '', pill = null, open, txid = '', bar = null, art = null;
  if (e.kind === 'stake') {
    const name = tokenName(e.k.asset_id), p = stakeProgress(e.k);
    iconName = 'lock'; title = hideBalances ? `Staked ${name}` : `Staked ${micro(e.k.units)} ${name}`; bar = stakeBar(p.share); open = () => showStake(e.k); txid = e.k.txid;
  } else if (e.kind === 'send') {
    const o = e.o; txid = e.p.txid;
    title = o.tag === 'pending' ? 'Sending' : o.tag === 'failed' ? 'Didn’t go through' : 'Sent';
    amount = hideBalances ? '••••' : `−${e.p.amount} NOID`; open = () => e.p.txid && showPaymentStatus(e.p, o);
    if (o.tag === 'pending') pill = element('span', { class: 'history-tag pending', text: 'Pending' });
    if (o.tag === 'failed') pill = element('span', { class: 'history-tag failed', text: 'Failed' });
    const pay = sitePayFor(e.p.txid);
    if (pay) { title = pay.swap ? 'No1d Swap · NOID locked for a swap' : `Paid ${pay.host}`; if (pay.swap) iconName = 'swap'; if (o.tag !== 'failed') open = () => showSitePay(pay, e.p.txid, e.p.amount, e.p.fee, null); }
  } else if (e.kind === 'explorer') {
    const x = e.x, ins = x.insight, net = explorerNet(x); txid = x.txid;
    const pay = !isNameKind(ins) && net != null && net < 0n ? sitePayFor(x.txid) : null, burn = !isInsight(ins) ? nameBurnFor(x.txid) : null;
    if (isInsight(ins)) { title = insightTitle(ins); art = insightIcon(ins); open = () => showInsight(x.txid, x.height, ins, false); }
    else if (burn) { title = burn.name ? `Burned @${burn.name}` : 'Burned a name NFT'; iconName = 'flame'; open = () => showNameBurn(burn, x.txid, net != null && net < 0n ? micro((-net).toString()) : '', x.height); }
    else if (pay) { title = pay.swap ? 'No1d Swap · NOID locked for a swap' : `Paid ${pay.host}`; if (pay.swap) iconName = 'swap'; open = () => showSitePay(pay, x.txid, micro((-net).toString()), '', x.height); }
    else if (x.coinbase && !(net < 0n)) { title = 'Mining reward'; art = miningIcon(); open = () => showExplorerRow(x); }
    else { title = net < 0n ? 'Sent' : explorerReward(x) ? 'Staking reward' : 'Received'; open = () => showExplorerRow(x); }
    amount = signedNoid(net); amountClass = net > 0n ? ' amount-in' : '';
    // 19 Dec (as iOS 119): a name that arrived shows its serial on the right, not an amount.
    if (ins?.kind === 'name_received') { amount = `#${ins.serial}`; amountClass = ''; }
  } else {
    const r = e.r; txid = r.txid;
    const amt = r.amount || (state.prepared_payments || []).find(p => p.txid === r.txid)?.amount;
    // 15 Dec: a payment from the O1 Network Fund is a staking reward.
    title = group === 'received' ? ((state?.staking_rewards || []).includes(r.txid) ? 'Staking reward' : 'Received') : 'Sent';
    if (amt) { amount = hideBalances ? '••••' : group === 'received' ? `+${amt} NOID` : `−${amt} NOID`; amountClass = group === 'received' ? ' amount-in' : ''; }
    open = () => showReceipt(r);
    // 17 Dec: a checked receipt that was a token buy or an NFT sale reads as one.
    const ins = ExplorerHistory.insightFor(r.txid);
    if (isInsight(ins)) {
      title = insightTitle(ins); art = insightIcon(ins); open = () => showInsight(r.txid, r.height, ins, true);
      if (ins.kind === 'token_buy') { amount = hideBalances ? '••••' : `−${micro(ins.net_micro)} NOID`; amountClass = ''; }
      if (ins.kind === 'name_received') { amount = `#${ins.serial}`; amountClass = ''; }
    } else if (group === 'sent' && sitePayFor(r.txid)) {
      // 19 Dec: money coming in is never labelled as a site payment.
      const pay = sitePayFor(r.txid), fee = (state.prepared_payments || []).find(p => p.txid === r.txid)?.fee;
      title = pay.swap ? 'No1d Swap · NOID locked for a swap' : `Paid ${pay.host}`; if (pay.swap) iconName = 'swap';
      open = () => showSitePay(pay, r.txid, amt, fee, r.height);
    }
  }
  // 17 Dec (owner): the row line is "time · who": a name when known, otherwise a short address; never the transaction ID.
  const whoAddress = historyWho(e), who = whoName(whoAddress);
  // 17 Dec (iOS 115): a sender that starts and ends like a known address but isn't it.
  const twin = group === 'received' && whoAddress !== (state?.profile?.address || '') ? lookalikeAddress(whoAddress) : null;
  const line = element('small', { class: 'history-line', text: isMining(e) ? [historyClock(ms), `Block ${Number(e.x.height || 0).toLocaleString('en-US')}`].filter(Boolean).join(' · ') : [historyClock(ms), who].filter(Boolean).join(' · ') });
  if (twin) line.append(' · ', element('span', { class: 'history-lookalike', text: 'Look-alike address' }));
  return element('button', { class: `receipt-row compact-row ${e.kind === 'send' ? 'send-row' : e.kind === 'stake' ? 'stake-row' : ''}${pill ? ` tag-${e.o.tag}` : ''}`, 'data-txid': txid, 'data-kind': group, onclick: open },
    art || element('span', { class: `history-icon${e.kind === 'stake' ? ' locked' : ''}`, 'aria-hidden': 'true' }, icon(iconName)),
    element('span', { class: 'compact-main' }, element('strong', { text: title }), line, bar || ''),
    element('span', { class: 'compact-side' }, amount ? element('span', { class: `compact-amount${amountClass}`, text: amount }) : '', pill || ''));
}
/** 17 Dec (iOS 115): a received row under 1 NOID from an unknown sender — explorer-reported, not a reward, not mining,
 *  not this phone's own, and with no kind marked by the explorer. */
function smallDeposit(e) {
  if (e.kind !== 'explorer' || isInsight(e.x.insight) || e.x.explorer_kind || e.x.coinbase || explorerReward(e.x)) return false;
  const net = explorerNet(e.x); if (net == null || net <= 0n || net >= 1000000n || microBig(e.x.spent_micro) !== 0n) return false;
  const who = historyWho(e), known = knownAddresses();
  return who !== (state?.profile?.address || '') && !known.includes(who) && !AddressBook.nameFor?.(who);
}
/** All small deposits become one "Small deposits · N" row where the newest of them sits; tapping it shows them in place. */
function foldSmallDeposits(list) {
  const dust = list.filter(smallDeposit);
  if (!dust.length) return list;
  const out = []; let placed = false;
  for (const e of list) {
    if (!dust.includes(e)) { out.push(e); continue; }
    if (!placed) { out.push({ kind: 'dust', entries: dust, key: e.key, pinned: false, time: historyTime(e) }); placed = true; }
    if (historyView.dustOpen) out.push(e);
  }
  return out;
}
function dustRow(d) {
  const open = !!historyView.dustOpen;
  return element('button', { class: 'receipt-row compact-row dust-row', id: 'history-dust', 'aria-expanded': String(open),
    'aria-label': `Small deposits, ${d.entries.length}. Under 1 NOID from unknown senders. Never copy an address from history.`,
    onclick: () => { historyView.dustOpen = !open; renderHistory(); } },
    withClass(element('span', { class: 'history-icon', 'aria-hidden': 'true' }, icon('inbox')), 'dust'),
    element('span', { class: 'compact-main' }, element('strong', { text: `Small deposits · ${d.entries.length}` }),
      element('small', { class: 'history-line', text: open ? 'Under 1 NOID from unknown senders · tap to fold away' : 'Under 1 NOID from unknown senders · tap to show' }),
      element('small', { class: 'dust-hint', text: 'Never copy an address from history.' })),
    element('span', { class: 'compact-side' }, icon(open ? 'up' : 'down')));
}
function renderHistory() {
  const list = $('history-list'); if (!list) { historyView.open = false; return; }
  const wallet = state?.profile?.address || '';
  if (wallet !== historyView.wallet) { historyView.wallet = wallet; historyView.shown = 5; historyView.dustOpen = false; }
  const filters = $('history-filters');
  const everything = historyEntries(), mined = everything.some(isMining);
  if (historyView.filter === 'mining' && !mined) historyView.filter = 'all';
  const chips = mined ? [...HISTORY_FILTERS, ['mining', 'Mining']] : HISTORY_FILTERS;
  if (filters) filters.replaceChildren(...chips.map(([key, label]) => element('button', { class: `history-chip${historyView.filter === key ? ' active' : ''}`, id: `history-filter-${key}`, 'aria-pressed': String(historyView.filter === key), text: label,
    onclick: () => { historyView.filter = key; historyView.shown = 5; renderHistory(); } })));
  const all = foldMiningDays(foldSmallDeposits(everything.filter(e => historyView.filter === 'all' || (historyView.filter === 'mining' ? isMining(e) : historyGroup(e) === historyView.filter))
    .map(e => [e, historyTime(e)]).sort((a, b) => (b[0].pinned - a[0].pinned) || (b[1] - a[1]) || (b[0].key - a[0].key)).map(([e]) => e)));
  const shown = all.slice(0, historyView.shown);
  BlockTimes.fill(shown.flatMap(e => e.kind === 'mining-day' ? e.entries : [e]).filter(e => e.kind === 'receipt' || e.kind === 'explorer').map(e => e.kind === 'explorer' ? e.x.height : e.r.height), () => { if (historyView.open) renderHistory(); });
  // Day groups; a pending transfer stays pinned at the top under "Pending". iOS 237: an unreadable row is skipped.
  const out = []; let last = null;
  for (const e of shown) {
    let row; try { row = e.kind === 'dust' ? dustRow(e) : e.kind === 'mining-day' ? miningDayRow(e) : compactRow(e); } catch { continue; }
    const day = e.pinned ? 'Pending' : historyDay(e.kind === 'dust' || e.kind === 'mining-day' ? e.time : historyTime(e));
    if (day !== last) { out.push(element('h3', { class: 'history-day', text: day })); last = day; }
    out.push(row);
  }
  list.replaceChildren(...out);
  const older = all.length - historyView.shown;
  if (older > 0) list.append(element('button', { class: 'show-more-button', id: 'history-more', onclick: () => { historyView.shown += 20; renderHistory(); } }, `Show more · ${older} older`));
  if (!all.length) list.append(historyView.filter === 'swaps' ? empty('No swaps yet.', 'Swaps made from this phone will show here.') : historyView.filter === 'stakes' ? empty('No stakes yet.', 'Stakes approved on this phone will show here.') : empty('Keep the proof.', 'Your payments and verified receipts are saved here.'));
}
function renderWallet() {
  if (!state) return;
  $('wallet-name').textContent = state.watch_only ? 'Watch-only' : state.wallet_name || 'Main wallet';
  if (!state.chain?.balance) loadEstimate(); else explorerEstimate = null;
  const estimate = currentEstimate();
  $('wallet-address').replaceChildren(highlightedAddress(state.profile?.address || ''));
  const balanceText = state.chain?.balance || estimate?.balance || '—';
  // iOS 54/250: while a payment is pending, the big number is the verified balance minus each pending amount and fee
  // ("after sending"); if the payment fails it comes back. Available, Pending and the note stay below.
  const afterSending = afterSendingBalance();
  $('balance').textContent = hideBalances ? '••••••' : afterSending ?? balanceText;
  $('asset-noid').textContent = hideBalances ? '••••' : balanceText;
  $('hide-balance').replaceChildren(element('span', {}));
  $('hide-balance').innerHTML = `<svg class="icon" aria-hidden="true"><use href="icons.svg#${hideBalances ? 'eye-off' : 'eye'}"></use></svg>`;
  $('hide-balance').setAttribute('aria-label', hideBalances ? 'Show balances' : 'Hide balances');
  const verifiedHeight = state.chain?.balance_height || state.chain?.height;
  // iOS 61: on a phone with ≤3.5 GB of memory, while the first chain check runs, artwork already shown is let go
  // and the automatic tokens/NFTs read waits. Opening the NFTs tab still works; the chain check itself never waits.
  if (state?.low_memory_first_sync) { if (assetState.media.size) { assetState.media.clear(); assetState.pending.clear(); assetState.queue.length = 0; } }
  else if (assetState.data) scheduleAssetRender(); else if (state?.profile && !assetState.loading && !assetState.error) loadAssets();
  // iOS 174: "≈ $… USD" under the NOID amount in every look; "USD value unavailable" without a fresh quote;
  // "USD estimate off" when live prices are off. Hide balances hides it.
  const livePricesOn = state?.prefs?.live_prices !== false && state?.connection?.online !== false;
  const usd = state.chain?.balance ? usdValue(state.chain.balance) : null;
  $('balance-usd').hidden = hideBalances;
  $('balance-usd').textContent = !livePricesOn ? 'USD estimate off' : !state.chain?.balance ? 'USD after the balance check' : usd ? `≈ ${usd} USD` : 'USD value unavailable';
  // iOS 174: the NOID price chip sits directly above the balance box, in every look, while live prices are on
  // and the app is online (orange in Parano1d mode through the accent colour).
  const fresh = priceFresh() && state?.connection?.online !== false;
  $('noid-price').hidden = !fresh; $('noid-price').textContent = fresh ? `NOID $${String(usdQuote.usd).slice(0, 7)}` : '';
  if (!usdQuote && state?.prefs?.live_prices !== false && !usdTimer) refreshUsd();
  $('verified-block').classList.toggle('estimate', !!estimate);
  $('balance-eyebrow').textContent = state.watch_only ? 'WATCH-ONLY' : estimate ? 'ESTIMATED NOID' : afterSending != null ? 'VERIFIED NOID · AFTER SENDING' : 'VERIFIED NOID';
  const known = state.watch_only && !verifiedHeight ? 'Public address' : estimate || !verifiedHeight ? 'Verifying'
    : state.offline ? 'Offline · saved' : !state.connection?.online ? `Saved · block ${Number(verifiedHeight).toLocaleString()}` : `Block ${Number(verifiedHeight).toLocaleString()}`;
  $('terminal-status-text').textContent = known;
  $('terminal-status').dataset.state = known === 'Verifying' ? 'verifying' : known.startsWith('Offline') || known.startsWith('Saved') ? 'saved' : 'ok';
  $('terminal-usd').textContent = hideBalances ? 'NOID' : `NOID · ${$('balance-usd').textContent}`;
  requestAnimationFrame(() => { fitText($('wallet-name'), 0.8); if (document.documentElement.dataset.look === 'terminal') { fitText($('balance'), 0.55); document.querySelectorAll('.round-actions button').forEach(b => fitText(b, 0.75)); } else { $('balance').style.fontSize = ''; document.querySelectorAll('.round-actions button').forEach(b => { b.style.fontSize = ''; }); } });
  renderSourceNote();
  if (typeof WalletBalances !== 'undefined') WalletBalances.save();
  $('verified-block').textContent = estimate ? 'ESTIMATE · VERIFYING' : verifiedHeight ? `Verified on this phone · block ${Number(verifiedHeight).toLocaleString()}` + (state.connection?.online ? '' : ' · saved') : 'Waiting for verification';
  renderReserved(); renderIncoming();
  const renewing = !!state.chain?.automatic && !!state.node?.renewing_authorization;
  const verifying = !!state.chain?.automatic && state.node?.phase === 'verifying' && !renewing;
  const peerScan = !!state.paranoid_mode && state.node?.phase === 'finding_coins' && !!state.chain?.running;
  const reconnecting = !!state.protection?.checking;
  const busy = reconnecting || !!state.chain?.running && !state.chain?.automatic || walletBusy || verifying || peerScan;
  const nodeText = reconnecting ? 'Connecting your VPN…' : peerScan ? 'Finding your coins…' : busy ? verifying ? state.paranoid_mode ? 'Checking your wallet…' : 'Checking a balance change…' : 'Checking for payments…' : state.chain?.retrying ? 'Wallet will retry' : state.node?.phase === 'starting' ? 'Connecting…' : state.chain?.height ? state.connection?.online ? 'Wallet ready' : 'Saved balance' : 'Preparing your wallet…';
  // the design notes: only the chip's icon turns while the phone is synchronizing; it stops and turns
  // into a green check once Synced. Offline and "needs attention" never spin. No page-level loader for the sync.
  // iOS 229 badge (owner: "syncing or synced accurate to what should be getting done"): Synced = verified within the
  // last 5 minutes (a short pause for a payment step still counts); Syncing = working or catching up; Offline only
  // without internet or in offline mode; Needs attention = verification itself failed with nothing recent.
  const badge = nodeBadge();
  const synced = badge === 'Synced';
  const chipState = { Synced: 'synced', Syncing: 'syncing', Offline: 'offline', 'Needs attention': 'attention' }[badge];
  $('node-status-text').textContent = state.offline ? 'Offline mode' : badge;
  $('node-status').dataset.state = state.offline ? 'offline' : chipState;
  $('node-status').setAttribute('aria-label', `On-device node: ${badge}${busy && !synced ? ` · ${nodeText}` : ''}`);
  $('sync-button').disabled = busy || !!state.offline;
  $('sync-button').textContent = reconnecting ? 'Connecting…' : peerScan ? 'Finding coins…' : busy ? verifying ? 'Updating…' : 'Checking…' : 'Update balance';
  $('balance-description').textContent = reconnecting ? 'Your wallet check will resume when My VPN connects.' : peerScan ? state.chain?.height ? 'Refreshing your saved wallet. You can keep chatting.' : 'First direct P2P check. You can keep chatting.' : busy ? verifying ? 'Verifying a change to your balance. You can keep chatting.' : 'Checking for new payments. You can keep chatting.' : !state.chain?.height ? 'Open your wallet online before making your first payment.' : !state.connection?.online ? 'Saved balance. Reconnect to check for changes.' : renewing ? 'Keeping payments ready in the background.' : state.chain?.retrying ? 'Showing your saved balance. Wallet updates will retry.' : 'Balance updates automatically.';
  if (state.offline) $('balance-description').textContent = 'Offline mode is on. This is the last balance this phone verified. Turn Offline mode off in Settings › Network to check again.';
  else if (estimate) $('balance-description').textContent = 'From the public explorer while this device verifies the chain. Sending waits for the verified balance.';
  const setup = $('wallet-setup'); setup.replaceChildren();
  if (state.watch_only) setup.append(element('section', { class: 'wallet-reminder watch-panel' },
    element('strong', { text: 'Watch-only address' }),
    element('p', { text: 'This address is not a local wallet. Add a master key to create a spend-capable wallet on this device.' }),
    element('button', { class: 'primary-button', text: 'Import a wallet', onclick: () => WalletSetup.open('import') }),
    element('button', { class: 'text-button', text: 'Create a new wallet', onclick: () => WalletSetup.open('create') }),
    element('button', { class: 'text-button', text: 'Stop watching', onclick: (event) => run(event.currentTarget, async () => { state = await native('watch_stop'); render(); }) })));
  if (!state.backup_saved && !state.watch_only) setup.append(element('section', { class: 'wallet-reminder' }, element('strong', { text: 'Keep access if you lose this phone' }), element('p', { text: 'Save an encrypted backup of your wallet and chats.' }), element('button', { class: 'outline-button', text: 'Save a backup', onclick: showBackup })));
  if (state.security && !state.security.available) setup.append(element('section', { class: 'wallet-reminder' }, element('strong', { text: 'Protect access to this wallet' }), element('p', { text: 'Set a phone PIN or fingerprint to lock Parano1d when you leave it.' }), element('button', { class: 'outline-button', text: 'Set up phone screen lock', onclick: () => run(null, () => native('phone_security')) })));
  // the design notes §1: Home shows the 5 most recent receipts, then "Show more · N older" opens the full history.
  const receipts = $('receipts'); receipts.replaceChildren();
  const all = sortedReceipts();
  for (const r of all.slice(0, 5)) receipts.append(receiptRow(r));
  if (all.length > 5) receipts.append(element('button', { class: 'show-more-button', id: 'receipts-more', onclick: showHistory }, `Show more · ${all.length - 5} older`));
  if (!receipts.children.length) receipts.append(empty('Keep the proof.', 'Verified payment receipts are saved here.'));
  if (historyView.open && $('history-list')) renderHistory();
  const pendingPayments = $('pending-payments'); pendingPayments.replaceChildren();
  const shownWallet = state?.profile?.address || '';
  for (const packet of (state.prepared_payments || []).filter((p) => !p.replaced_by && (!p.from || !shownWallet || p.from === shownWallet)).slice(-20).reverse()) {
    if ((state.receipts || []).some((r) => r.txid === packet.txid && r.verified)) continue;
    const outdated = needsNewApproval(packet.delivery_error);
    const row = element('div', { class: 'pending-payment' }, element('strong', { text: packet.gift_claim ? `Gift card · ${packet.amount || '—'} NOID` : `${packet.amount || '—'} NOID` }), element('p', { text: packet.submitted ? 'Sent. Waiting for confirmation.' : outdated ? 'Payment expired.' : 'Saved on this phone. Waiting to send.' }), element('code', { text: short(packet.txid) }));
    if (packet.delivery_error) row.append(element('p', { class: 'danger', text: explainError(packet.delivery_error) }), element('button', { class: 'outline-button', text: outdated ? 'Review fresh payment ↗' : 'Try sending again', onclick: (event) => outdated ? run(null, async () => { if (packet.chat?.startsWith('d:')) await openChat(packet.chat); await reviewPayment(packet.to, packet.amount, packet.invoice_id || '', event.currentTarget, false, packet.txid); }) : run(event.currentTarget, async () => { state = await native('retry_payment', { txid: packet.txid }); render(); toast('Trying to send the saved payment.'); }) }));
    if (!state.community_paused && !outdated) row.append(element('button', { class: 'outline-button', text: 'Ask the community to help ↗', onclick: () => sharePrepared(packet.txid) }));
    const evidence = (state.observations || []).find((o) => o.message.txid === packet.txid && o.message.stage === 'included' && o.message.receipt_hex);
    if (evidence) row.append(element('button', { class: 'primary-button', text: 'Check payment ↗', onclick: () => run(null, async () => { const result = await native('receipt_verify', { receipt_hex: evidence.message.receipt_hex, expected_txid: packet.txid }); state = result.state; render(); showReceipt(result.receipt); }) }));
    pendingPayments.append(row);
  }
}

function modal(title, children, eyebrow = 'PARANO1D') {
  $('modal').dataset.kind=eyebrow;
  $('modal-title').textContent = title;
  $('modal-eyebrow').textContent = eyebrow;
  $('modal-content').replaceChildren(...children);
  if (!$('modal').open) $('modal').showModal();
  reportVisibleChat();
}

function field(label, options = {}) {
  const input = element(options.multiline ? 'textarea' : 'input', { type: options.type || 'text', placeholder: options.placeholder || '', ...(options.value != null ? { value: options.value } : {}) });
  if (options.multiline) input.value = options.value || '';
  if (options.autocomplete) input.autocomplete = options.autocomplete;
  return { label: element('label', {}, label, input), input };
}

function scannedField(kind, value, preview, onContact, amountField) {
  const button = element('button', { class: 'scan-trigger', type: 'button', 'aria-label': kind === 'contact' ? 'Scan a contact QR code' : 'Scan a NOID address', onclick: async () => {
    if (scanContext) return;
    const scan = { id: String(++scanNumber), kind, input: value.input, button, preview, onContact, amountField };
    scanContext = scan; button.disabled = true;
    try { await native('scan_qr', { kind, scan_id: scan.id }); }
    catch (error) { if (scanContext === scan) scanContext = null; button.disabled = false; toast(explainError(error.message)); }
  } }, icon('scan'), 'Scan');
  return element('div', { class: 'scan-field' }, value.label, button);
}

window.paramo1dScanResult = result => {
  const scan = scanContext;
  if (!scan || result.scan_id !== scan.id) return;
  scanContext = null; scan.button.disabled = false;
  if (result.cancelled || !scan.input.isConnected || !$('modal').open) return;
  if (result.error) { toast(explainError(result.error)); return; }
  if (result.kind !== scan.kind || typeof result.text !== 'string') { toast('Please scan the QR code again.'); return; }
  scan.input.value = result.text; scan.input.dispatchEvent(new Event('input', { bubbles: true }));
  // A pay-link QR or a website checkout link also carries the amount (only into a NOID amount field).
  const amountInput = typeof scan.amountField === 'function' ? scan.amountField() : scan.amountField;
  if (scan.kind === 'address' && amountInput && typeof result.amount === 'string' && /^\d+(\.\d{1,6})?$/.test(result.amount)) { amountInput.value = result.amount; amountInput.dispatchEvent(new Event('input', { bubbles: true })); }
  if (scan.preview && result.contact) {
    scan.preview.replaceChildren(WarriorAvatar.node(result.contact.id, result.contact.name), element('span', {}, element('strong', { text: result.contact.name }), element('small', { text: short(result.contact.id) })));
    scan.preview.hidden = false;
    scan.onContact?.(result.contact);
  }
  toast(scan.kind === 'contact' ? 'Contact scanned. Tap Add contact to save it.' : 'Address scanned. Check the recipient before sending.');
};

function showContact(peer) {
  if (peer.id === state.profile.id) { showInvite(); return; }
  // iOS 58: existing contacts keep Message; anyone else from #parano1d gets Request private chat (they accept first).
  const isContact = (state.contacts || []).some(c => c.id === peer.id);
  const button = isContact ? element('button', { class: 'primary-button', text: 'Message ↗', onclick: () => run(button, async () => {
    $('modal').close(); await openChat(`d:${peer.id}`);
  }) }) : element('div', { class: 'member-request' }, ...ChatRequests.memberActions(peer, () => showContact(peer)));
  modal(peer.name, [element('div', { class: 'contact-head' }, WarriorAvatar.node(peer.id, peer.name), element('strong', { text: peer.name }), Favorites.button(peer, () => showContact(peer))),
    button,
    peer.address ? element('button', { class: 'outline-button', id: 'contact-save-address', text: 'Name address and choose icon', onclick: () => AddressBook.save(peer.address, peer.id, () => showContact(peer)) }) : '',
    element('details', { class: 'advanced-settings' }, element('summary', { text: 'Contact details' }), element('p', { text: 'Compare this code with the person you want to message.' }), element('div', { class: 'detail', text: peer.id }), element('p', { text: 'NOID address' }), element('div', { class: 'detail', text: peer.address }))], 'CONTACT');
}

function showInvite() {
  if (!state?.profile) return;
  const children = [element('p', { text: 'Share this contact to start an encrypted conversation.' })];
  if (window.qrcode && state.invite) {
    const box = element('div', { class: 'qr' });
    const code = qrcode(0, 'M'); code.addData(state.invite); code.make();
    // QR generator creates SVG from encoded modules, without user markup.
    box.innerHTML = code.createSvgTag({ cellSize: 3, margin: 3, scalable: true });
    children.push(box);
  }
  children.push(element('div', { class: 'detail', text: short(state.profile.id) }), element('button', { class: 'primary-button', text: 'Share contact ↗', onclick: () => run(null, () => native('share', { text: state.invite })) }), element('button', { class: 'text-button', text: 'Copy contact link', onclick: () => copy(state.invite) }));
  modal(state.profile.name, children, 'YOUR CONTACT');
}

// Add contact (every build, 26 Nov): "Scan theirs / Show mine" on one screen, so nobody leaves the scanner to find their
// own QR; once an invitation checks out, Add stays pinned at the bottom with the person's avatar and name.
function showAddContact(startMine = false) {
  let checkTimer = 0, offered = '';
  const uri = field('Contact link', { multiline: true, placeholder: 'paramo1d://contact/…' });
  const person = element('div', { class: 'scanned-contact contact-card-person', hidden: '' });
  const problem = element('p', { class: 'card-note orange', id: 'add-contact-problem', hidden: '' });
  const add = element('button', { class: 'primary-button', text: 'Add contact ↗', onclick: () => run(add, async () => {
    state = await native('import_contact', { uri: uri.input.value.trim() }); $('modal').close(); render();
  }) });
  const cancel = element('button', { class: 'icon-button add-contact-cancel', 'aria-label': 'Cancel this contact', text: '×', onclick: () => { uri.input.value = ''; hideBar(); } });
  const bar = element('div', { class: 'add-contact-bar', id: 'add-contact-bar', hidden: '' }, element('div', { class: 'add-contact-who' }, person, cancel), add);
  const hideBar = () => { clearTimeout(checkTimer); bar.hidden = true; person.hidden = true; problem.hidden = true; };
  // iOS 51/247 #62: once the invitation checks out, a confirmation opens by itself with one big Add button.
  const showBar = contact => {
    person.replaceChildren(WarriorAvatar.node(contact.id, contact.name), element('span', {}, element('strong', { text: contact.name }), element('small', { text: short(contact.id) })));
    person.hidden = false; problem.hidden = true;
    const text = uri.input.value.trim();
    // Once per invitation, and only while this Add screen is still the one showing.
    if (!text || offered === text) return; offered = text;
    setTimeout(() => { if (uri.input.isConnected) confirmContact(contact, text, startMine); }, 0);
  };
  uri.input.addEventListener('input', () => {
    hideBar();
    const text = uri.input.value.trim(); if (!text) return;
    checkTimer = setTimeout(() => {
      native('preview_contact', { uri: text }).then(result => { if (uri.input.value.trim() === text && result?.contact) showBar(result.contact); })
        .catch(() => { if (uri.input.value.trim() !== text) return; bar.hidden = true; problem.textContent = 'That isn’t a valid Parano1d invitation. Scan their QR code or paste the whole link.'; problem.hidden = false; });
    }, 350);
  });
  const scan = scannedField('contact', uri, person, showBar);
  const theirs = element('div', { id: 'add-contact-theirs' }, element('p', { text: 'Scan their contact QR code or paste their Parano1d contact link.' }), scan, problem);
  const mineNodes = [];
  if (window.qrcode && state?.invite) {
    const box = element('div', { class: 'qr', id: 'add-contact-qr' });
    const code = qrcode(0, 'M'); code.addData(state.invite); code.make();
    // QR generator creates SVG from encoded modules, without user markup.
    box.innerHTML = code.createSvgTag({ cellSize: 3, margin: 3, scalable: true });
    mineNodes.push(element('p', { text: 'Let them scan this with Add contact on their phone.' }), box,
      element('button', { class: 'outline-button', id: 'add-contact-share', text: 'Or share it privately', onclick: () => run(null, () => native('share', { text: state.invite })) }));
  } else mineNodes.push(element('p', { text: 'Set up your chat identity first, then your invitation shows here.' }));
  mineNodes.push(element('button', { class: 'primary-button', id: 'add-contact-now-scan', text: 'Now scan theirs', onclick: () => { show(false); scan.querySelector('.scan-trigger')?.click(); } }));
  const mine = element('div', { id: 'add-contact-mine', hidden: '' }, ...mineNodes);
  const seg = (value, text) => element('button', { 'data-mine': String(value), text, onclick: () => show(value) });
  const picker = element('div', { class: 'segmented add-contact-switch', role: 'group', 'aria-label': 'Add contact' }, seg(false, 'Scan theirs'), seg(true, 'Show mine'));
  function show(showMine) {
    theirs.hidden = showMine; mine.hidden = !showMine;
    for (const button of picker.children) { const on = button.dataset.mine === String(showMine); button.classList.toggle('active', on); button.setAttribute('aria-pressed', String(on)); }
  }
  show(!!startMine);
  modal('Add a contact', [picker, theirs, mine], 'MESSAGES');
}
/** iOS 51/247 #62: the Add-contact confirmation as its own dialog. Nothing is saved until Add; the chat opens after it. */
function confirmContact(contact, link, startMine = false) {
  const name = contact.name || 'this contact';
  const add = element('button', { class: 'primary-button add-contact-confirm', id: 'add-contact-confirm', text: `Add ${name}`, onclick: () => run(add, async () => {
    state = await native('import_contact', { uri: link }); $('modal').close(); render();
    if (contact.id && typeof openChat === 'function') await openChat(`d:${contact.id}`);
  }) });
  const cancel = element('button', { class: 'outline-button', id: 'add-contact-cancel', text: 'Cancel', onclick: () => showAddContact(startMine) });
  const avatar = WarriorAvatar.node(contact.id, contact.name); avatar.classList?.add('confirm-avatar');
  modal('Add contact', [element('div', { class: 'contact-confirm', id: 'add-contact-confirm-card' }, avatar,
      element('strong', { class: 'contact-confirm-name', text: name }),
      element('small', { class: 'mint', text: 'Signed invitation checked' }),
      contact.address ? element('small', { class: 'mono', text: `${contact.address.slice(0, 9)}…${contact.address.slice(-6)}` }) : ''),
    add, cancel,
    element('details', { class: 'advanced-settings' }, element('summary', { text: 'Full address and identity' }),
      contact.address ? element('p', { class: 'mono card-note', text: contact.address }) : '', element('p', { class: 'mono card-note', text: contact.id || '' }))], 'MESSAGES');
}

/** A settings card's title with its row icon (the design notes §4: every row has an icon). */
function cardTitle(name, text) { return element('span', { class: 'card-title' }, typeof settingsIcon === 'function' ? settingsIcon(name) : '', element('strong', { text })); }
function renderNodeSetting() {
  // iOS 229 Device node: status first in plain words, the technical details folded under Diagnostics.
  const panel = $('node-setting'); if (!panel) return;
  const height = Number(state?.chain?.balance_height || state?.chain?.height || 0);
  const checked = Number(state?.chain?.checked_at_ms || 0);
  const minutes = checked ? Math.max(0, Math.round((Date.now() - checked) / 60000)) : null;
  const assets = assetState.data, assetHeight = Number(assets?.holdings?.height || 0);
  const running = !!state?.chain?.running;
  const line = (label, value, id) => element('div', { class: 'review-row', ...(id ? { id } : {}) }, element('span', { text: label }), element('strong', { text: value }));
  const verify = element('button', { class: 'outline-button', id: 'node-verify-now', text: running ? 'Verifying…' : 'Verify now', onclick: () => run(verify, async () => { state = await native('sync'); render(); }) });
  verify.disabled = running || !!state?.offline || state?.connection?.online === false;
  const diagnostics = element('details', { class: 'advanced-settings', id: 'node-diagnostics' }, element('summary', { text: 'Diagnostics' }),
    line('Internal step', state?.node?.phase || (running ? 'verifying' : 'idle')),
    line('Route', state?.paranoid_mode ? 'Peers only (Parano1d)' : 'Fast: the Parano1d World node, your backup nodes, the public node, then peers'),
    element('button', { class: 'outline-button', id: 'speed-health-open', text: 'Speed and health', onclick: () => showSpeedHealth() }),
    element('p', { class: 'card-note', text: 'Verifies headers, proof of work, recursive State proofs and receipts. Not an archive or mining node; node data is bound to this verified State before spending.' }));
  panel.replaceChildren(element('section', { class: 'connection-card', id: 'device-node-card' }, cardTitle('refresh', 'On-device node'),
    line('Status', nodeBadge(), 'node-badge-word'),
    line('Verified block', height ? height.toLocaleString() : 'Not yet'),
    line('Last verified', minutes == null ? 'Not yet' : minutes < 1 ? 'Just now' : `${minutes} min ago`),
    line('NFT and token data', assets?.installed && assetHeight ? `Block ${assetHeight.toLocaleString()}` : 'Downloading'),
    // iOS 230: in Fast mode, where the data comes from and whether the public node lists the same coins.
    state?.paranoid_mode ? '' : line('Data from', 'Our nodes · checked here', 'node-data-from'),
    state?.paranoid_mode || !state?.source_check ? '' : line('Cross-check', state.source_check.agree ? 'Matches the public node' : 'Differs from the public node', 'node-crosscheck'),
    verify,
    state?.chain?.retrying ? element('p', { class: 'card-note orange', text: 'The last check didn’t finish. Trying again shortly.' }) : '',
    element('p', { class: 'card-note', text: 'This phone checks the blockchain itself. It pauses in the background and in offline mode.' }),
    diagnostics));
}

/** iOS 230: an orange note on Home when the public Parano1d node lists different coins for this wallet than our node.
 *  Every coin shown is still verified on this phone; this only flags a node that may be leaving coins out. */
function renderSourceNote() {
  const anchor = $('verified-block'); if (!anchor) return;
  let note = document.getElementById('source-note');
  const show = !state?.paranoid_mode && state?.source_check && state.source_check.agree === false;
  if (!show) { note?.remove(); return; }
  if (!note) { note = element('small', { class: 'card-note orange', id: 'source-note' }); anchor.after(note); }
  note.textContent = 'Our node and the public node list different coins for this wallet. Your balance shows only coins verified on this phone. Checking again shortly.';
}

/** iOS 230/236 Speed and health: typical (median) time and failures per step, then the recent steps with any failure
 *  reason (identities shortened). Kept on this phone only. */
async function showSpeedHealth() {
  let view;
  try { view = await native('speed_health'); } catch (error) { toast(error.message); return; }
  const secs = (ms) => `${(Number(ms || 0) / 1000).toFixed(1)} s`;
  const items = [];
  if (!view.entries?.length) items.push(element('p', { class: 'card-note', id: 'speed-empty', text: 'No steps recorded yet.' }));
  else {
    items.push(element('h3', { class: 'quick-title', text: `Summary · last ${view.entries.length} steps` }),
      element('div', { id: 'speed-summary' }, ...view.summary.map(r => element('div', { class: 'review-row' }, element('span', { text: r.name }),
        element('strong', { text: `typical ${secs(r.median_ms)}${r.failed ? ` · ${r.failed} failed` : ''}`, class: r.failed ? 'orange' : '' })))),
      element('h3', { class: 'quick-title', text: 'Recent' }),
      element('div', { id: 'speed-recent' }, ...view.entries.map(e => element('div', { class: 'speed-entry' },
        element('div', { class: 'review-row' }, element('span', { text: `${e.ok ? '✓' : '⚠'} ${e.name}` }), element('strong', { text: secs(e.work_ms) })),
        element('small', { class: 'card-note', text: new Date(Number(e.at_ms)).toLocaleTimeString() }),
        e.detail ? element('small', { class: e.ok ? 'card-note' : 'card-note orange', text: e.detail }) : ''))));
  }
  modal('Speed and health', items, 'DEVICE NODE');
}

function renderSecuritySetting() {
  const panel = $('security-setting'); if (!panel) return;
  const security = state.security || {}, code = state.app_code?.set;
  // With an app PIN or password (iOS), this switch only adds the phone's own unlock (fingerprint or screen lock).
  const title = code ? 'Unlock with fingerprint or phone screen lock' : 'App lock';
  const toggle = connectionToggle(title, !!security.enabled, async () => { state = await native('app_lock', { enabled: !security.enabled }); render(); });
  toggle.disabled = !security.available;
  const away = typeof autoLockLabel === 'function' ? autoLockLabel(state.auto_lock_seconds ?? 60).toLowerCase() : '';
  const text = !security.available ? (code ? 'Your app code unlocks the wallet. Set a phone PIN or fingerprint to also unlock with it.' : 'Set a phone PIN or fingerprint to protect access to your messages and wallet.')
    : code ? 'Your app code always unlocks the wallet. Turn this on to also unlock with your fingerprint or the phone’s screen lock. The phone still protects the wallet key.'
    : `Unlock on entry with your fingerprint or phone PIN. Auto-lock: ${away}.`;
  const card = element('section', { class: 'connection-card' }, element('div', { class: 'connection-card-heading' }, cardTitle(code ? 'key' : 'lock', title), toggle), element('p', { text }));
  if (!security.available) card.append(element('button', { class: 'outline-button', text: 'Set up phone screen lock', onclick: () => run(null, () => native('phone_security')) }));
  panel.replaceChildren(card);
}

// Wear OS companion: wallet PIN, watch sends, limits and confirm-on-watch.
async function renderWatchSetting() {
  const panel = $('watch-setting'); if (!panel) return;
  let w;
  try { w = await native('watch_settings'); } catch (error) { panel.replaceChildren(); return; }
  const save = async (change) => { w = await native('watch_settings_set', change); renderWatchSetting(); };
  const sends = connectionToggle('Send from watch', !!w.sends_enabled, () => save({ sends_enabled: !w.sends_enabled }));
  const confirm = connectionToggle('Confirm phone sends on watch', !!w.confirm_phone_sends, () => save({ confirm_phone_sends: !w.confirm_phone_sends }));
  const hide = connectionToggle('Hide balances on watch', !!w.hide_balances, () => save({ hide_balances: !w.hide_balances }));
  const pin = element('button', { class: 'outline-button', text: w.pin?.set ? 'Change wallet PIN' : 'Set wallet PIN', onclick: showWalletPin });
  const row = (title, toggle, text, name) => element('div', {}, element('div', { class: 'connection-card-heading' }, cardTitle(name, title), toggle), element('p', { text }));
  panel.replaceChildren(element('section', { class: 'connection-card' },
    cardTitle('watch', 'Wear OS watch'),
    element('p', { text: 'The watch holds no keys. It asks this phone to sign, and you confirm with your wallet PIN. Your phone must be unlocked and nearby, with Parano1d open in the background.' }),
    pin,
    row('Send from watch', sends, w.pin?.set ? 'Send any amount to your saved contacts. Each send shows the full address and amount, then asks for your wallet PIN.' : 'Set a wallet PIN first.', 'send'),
    row('Confirm phone sends on watch', confirm, 'After you approve a send here, approve or decline it on the watch within 60 seconds before it is signed.', 'check'),
    row('Hide balances on watch', hide, 'Shows “Hidden” on the watch and its complication.', 'eye-off'),
  ));
  sends.disabled = !w.pin?.set && !w.sends_enabled;
}
function showWalletPin() {
  const current = field('Current PIN (leave empty the first time)', { type: 'password' }); current.input.inputMode = 'numeric';
  const next = field('New PIN · 4 to 8 digits', { type: 'password' }); next.input.inputMode = 'numeric';
  const again = field('Repeat new PIN', { type: 'password' }); again.input.inputMode = 'numeric';
  const save = element('button', { class: 'primary-button', text: 'Save wallet PIN', onclick: () => run(save, async () => {
    if (next.input.value !== again.input.value) throw new Error('The new PINs do not match.');
    await native('wallet_pin_set', { current: current.input.value, pin: next.input.value }); $('modal').close(); toast('Wallet PIN saved.');
  }) });
  modal('Wallet PIN', [element('p', { text: 'Confirms sends, payment requests and messages on your Wear OS watch. Different from your phone screen lock. Five wrong tries lock it for a minute; ten lock it for 15 minutes.' }), current.label, next.label, again.label, save], 'WATCH');
}
function renderPublicChatSetting() {
  const panel = $('public-chat-setting'); if (!panel) return;
  // Same name and meaning as iOS (Chat → Private-only chat): on = the public room is off. iOS 47 #49: Parano1d mode pauses
  // the room without changing this choice.
  const privateOnly = state.private_only ?? !!state.community_paused;
  const toggle = connectionToggle('Private-only chat', privateOnly, async () => { state = await native('public_chat', { enabled: privateOnly }); render(); });
  panel.replaceChildren(element('section', { class: 'connection-card' }, element('div', { class: 'connection-card-heading' }, cardTitle('community', 'Private-only chat'), toggle),
    element('p', { id: 'public-chat-note', text: privateOnly ? 'On: the public room is off. Private chats still work.' : state.paranoid_mode ? 'The public room is paused while Parano1d mode is on.' : 'Off: the public #parano1d room is on.' })));
}
// ---- iOS 165 parity: address-poisoning protection ----
// A recipient that starts and ends like an address you already use, but differs, is stopped before review.
const confirmedLookalikes = new Set(); // this app session only
function knownAddresses() {
  const known = new Set();
  if (state?.profile?.address) known.add(state.profile.address);
  for (const c of state?.contacts || []) if (c.address) known.add(c.address);
  for (const p of state?.prepared_payments || []) if (p.to) known.add(p.to);
  // 17 Dec (iOS 115): saved addresses count as known too (recent recipients come from prepared payments above).
  try { for (const e of (typeof AddressBook !== 'undefined' && AddressBook.cached?.()?.entries) || []) if (e?.address) known.add(e.address); } catch { }
  // iOS: this phone's other wallets count as known too.
  for (const w of state?.accounts?.wallets || []) for (const a of w.accounts || []) if (a.address) known.add(a.address);
  return [...known];
}

// ---- iOS 63/259 parity: fake-token marking and the duplicate-send guard ----
/** Tokens are anyone's to create. A token or collection whose name reads like NOID or Parano1d (case, spacing, accents,
 *  width and look-alike characters ignored) is marked "Not NOID"; characters that can't be seen, or that change text
 *  direction, are removed from the shown name and the name is marked. */
const TokenSafety = (() => {
  const IMITATIONS = new Set(['noid', 'noidcoin', 'noidtoken', 'wnoid', 'officialnoid', 'noidofficial', 'paranoid', 'paranoidnoid', 'paranoidcoin', 'paranoidtoken']);
  const LOOKALIKES = { '0': 'o', 'о': 'o', 'ο': 'o', 'º': 'o', '1': 'i', 'l': 'i', '|': 'i', '!': 'i', 'і': 'i', 'ı': 'i', 'ι': 'i',
    'ԁ': 'd', 'ɗ': 'd', 'ո': 'n', 'п': 'n', 'η': 'n', 'а': 'a', 'α': 'a', 'р': 'p', 'ρ': 'p', 'г': 'r' };
  const EXTRA_HIDDEN = new Set([0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800]);
  const hidden = ch => /[\p{Cf}\p{Cc}\p{Co}\p{Cn}\p{Cs}]/u.test(ch) || EXTRA_HIDDEN.has(ch.codePointAt(0));
  // A zero-width joiner between two emoji builds one emoji (family, profession, flag): kept, unmarked (iOS 65 review).
  const emoji = ch => !!ch && (/\p{Emoji_Presentation}|\p{Extended_Pictographic}/u.test(ch) || ch === '\uFE0F' || /[\u{1F3FB}-\u{1F3FF}]/u.test(ch));
  function cleaned(name) {
    const all = [...String(name ?? '')]; let text = '', had = false;
    all.forEach((ch, i) => {
      if (ch === '\u200D' && i > 0 && i + 1 < all.length && emoji(all[i - 1]) && emoji(all[i + 1])) { text += ch; return; }
      if (hidden(ch)) had = true; else text += ch;
    });
    return { text, had };
  }
  function imitatesNOID(name) {
    const folded = cleaned(name).text.normalize('NFKC').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();
    let letters = '';
    for (const ch of folded) { const m = LOOKALIKES[ch] ?? ch; if (/^[a-z]$/.test(m)) letters += m; }
    return IMITATIONS.has(letters);
  }
  /** The name every screen shows for a token or collection. */
  function displayName(name) {
    const c = cleaned(name); let shown = c.text.trim() || 'Unnamed';
    if (c.had) shown += ' · hidden characters removed';
    if (imitatesNOID(name)) shown += ' · Not NOID';
    return shown;
  }
  return Object.freeze({ cleaned, imitatesNOID, displayName });
})();
/** Sending the same NOID amount to the same address as a payment approved in the last 10 minutes asks once first.
 *  It never blocks, and asks only once for that recipient and amount (this app session). */
const DuplicateSend = (() => {
  // iOS 67: the list (recipient and amount) is kept only in the phone's encrypted store (native); this screen reads
  // the fresh entries from the state and records through native. The old web-storage copy is removed once.
  const WINDOW_MS = 600000, acknowledged = new Set();
  try { localStorage.removeItem('send.recent.v1'); } catch { }
  const key = (to, amount) => `${to}|${amount}`;
  /** Only entries from the last 10 minutes (the native side also drops older ones whenever it reads the list). */
  function entries(now = Date.now()) { return (state?.recent_sends || []).filter(e => now - e.at < WINDOW_MS && e.at <= now + 60000); }
  function record(to, amount) {
    if (!to || !/^\d+$/.test(String(amount))) return;
    native('recent_send_record', { to, amount: String(amount) }).then(next => { if (next?.profile) state = next; }).catch(() => { });
  }
  function match(to, amount, now = Date.now(), list = entries(now)) {
    if (amount == null) return null;
    const e = list.find(x => x.to === to && x.amount === String(amount)); if (!e) return null;
    const age = now - e.at; if (age < 0 || age >= WINDOW_MS) return null;
    const k = key(to, String(amount)); if (acknowledged.has(k)) return null;
    return { key: k, minutes: Math.max(1, Math.ceil(age / 60000)) };
  }
  function ask(hit, proceed) {
    modal('Send this payment again?', [
      element('p', { text: `You approved this exact amount to this address ${hit.minutes} min ago. Check Activity before sending it again.` }),
      element('button', { class: 'primary-button', id: 'duplicate-send-again', text: 'Send again', onclick: () => { acknowledged.add(hit.key); $('modal').close(); proceed(); } }),
      element('button', { class: 'outline-button', id: 'duplicate-dont-send', text: 'Don’t send', onclick: () => $('modal').close() })], 'SAFETY');
  }
  return Object.freeze({ record, match, ask, entries, WINDOW_MS });
})();
function lookalikeAddress(address) {
  const a = String(address).trim().toLowerCase();
  if (a.length < 16) return null;
  return knownAddresses().find(k => { const b = k.toLowerCase(); return b !== a && b.slice(0, 7) === a.slice(0, 7) && b.slice(-5) === a.slice(-5); })
      || knownAddresses().find(k => { const b = k.toLowerCase(); return b !== a && b.slice(0, 5) === a.slice(0, 5) && b.slice(-4) === a.slice(-4); }) || null;
}
function highlightedAddress(address) {
  const text = String(address || '');
  if (text.length <= 12) return element('span', { class: 'addr', text });
  return element('span', { class: 'addr' }, element('mark', { class: 'addr-mark', text: text.slice(0, 7) }), text.slice(7, -5), element('mark', { class: 'addr-mark', text: text.slice(-5) }));
}
function showLookalikeCheck(address, known, proceed) {
  const who = (state?.contacts || []).find(c => c.address === known)?.name || (known === state?.profile?.address ? 'your own wallet' : 'an address you used before');
  const retype = field('Type the last 5 characters of the new address', { placeholder: '•••••' });
  const go = element('button', { class: 'primary-button', text: 'I checked with the recipient ↗', onclick: () => {
    if (retype.input.value.trim().toLowerCase() !== address.slice(-5).toLowerCase()) { toast('The last 5 characters don’t match the new address.'); return; }
    confirmedLookalikes.add(address); $('modal').close(); proceed();
  } });
  modal('Check this address', [
    element('p', { class: 'danger', text: `This address starts and ends like ${who}, but it is a different address. Scammers create look-alike addresses to catch copy-and-paste payments.` }),
    element('div', { class: 'review-row' }, element('span', { text: 'New' }), highlightedAddress(address)),
    element('div', { class: 'review-row' }, element('span', { text: 'Known' }), highlightedAddress(known)),
    element('p', { text: 'Only continue if the recipient confirmed this exact address another way. The payment review still follows.' }),
    retype.label, go, element('button', { class: 'text-button', text: 'Cancel', onclick: () => $('modal').close() })], 'SAFETY');
}

// ---- iOS 165 parity: several payments pending at once ----
// The node already reserves each pending payment's coins and output slots; show what is reserved and what is available.
function microNoid(value) { const [w, f = ''] = String(value || '0').split('.'); return BigInt(w || '0') * 1000000n + BigInt((f + '000000').slice(0, 6)); }
/** This wallet's own unsettled sends (iOS 221): a transfer between your own wallets is pending only on the sending one. */
function ownPendingSends() {
  const me = state?.profile?.address || '';
  return (state?.prepared_payments || []).filter(p => !p.gift_claim && !p.replaced_by && (!p.from || !me || p.from === me)
    && !(state.receipts || []).some(r => r.verified && r.txid === p.txid) && !(typeof needsNewApproval === 'function' && needsNewApproval(p.delivery_error)));
}
/** Home, under the balance (iOS 221): "Available" and "Pending · N transfers confirming · −X NOID" when anything is
 *  unsettled. With nothing pending, Home looks exactly as before. */
/** iOS 226/31 (owner: "take the whole balance, per transaction deduct pending, on finality drop it"): each send comes
 *  off the shown verified balance exactly once. It is subtracted unless its block (from a verified receipt, or our
 *  node's index) is at or below the balance's block, i.e. the balance already includes it. */
function pendingForBalance(wallet, height) {
  const me = wallet ?? (state?.profile?.address || '');
  const balanceHeight = Number(height ?? (state?.chain?.balance_height || state?.chain?.height || 0));
  // For another wallet (Wallets page) only its own payments count; for the open one, unlabelled older ones too.
  return (state?.prepared_payments || []).filter(p => !p.gift_claim && !p.replaced_by && (wallet ? p.from === wallet : (!p.from || !me || p.from === me))
    && p.outcome !== 'spent' && p.outcome !== 'unspent'
    && !(typeof needsNewApproval === 'function' && needsNewApproval(p.delivery_error))).filter(p => {
    const receipt = (state.receipts || []).find(r => r.verified && r.txid === p.txid);
    const settled = Number(receipt?.height || p.indexed_height || 0);
    return !(settled > 0 && balanceHeight > 0 && settled <= balanceHeight);
  });
}
/** The node badge, the same four words everywhere (Home chip, Device node card). */
function nodeBadge(now = Date.now()) {
  if (state?.offline || state?.connection?.online === false) return 'Offline';
  const checked = Number(state?.chain?.checked_at_ms || 0);
  if (state?.chain?.height && checked > 0 && checked <= now + 60000 && now - checked < 5 * 60000) return 'Synced';
  if (state?.chain?.retrying || state?.node?.phase === 'error') return 'Needs attention';
  return 'Syncing';
}
/** Verified balance minus pending amounts and fees, as text, or null when nothing from this wallet is pending. */
function afterSendingBalance() {
  if (!state?.chain?.balance || state.watch_only) return null;
  const pending = pendingForBalance(); if (!pending.length) return null;
  const reserved = pending.reduce((sum, p) => sum + microNoid(p.amount) + microNoid(p.fee), 0n);
  const balance = microNoid(state.chain.balance);
  return formatMicronoid(balance > reserved ? balance - reserved : 0n);
}
/** The sum of verified coins not used by any pending payment, or null when the coin list isn't known. */
function spendableCoins(pending = pendingForBalance()) {
  const coins = state?.chain?.coins; if (!Array.isArray(coins)) return null;
  const used = new Set(); for (const p of pending) for (const c of p.coins_used || []) used.add(String(c));
  let sum = 0n; for (const c of coins) { try { if (!used.has(`${c[0]}:${c[2]}`)) sum += BigInt(c[1]); } catch { } }
  return sum;
}
/** Payments to this wallet that arrived in a chat (over the internet or Bluetooth) and aren't confirmed yet.
 *  They are never counted in the balance: until the chain accepts one, its sender can still spend those coins another
 *  way, or it can run out of time. Only the outputs paid to this wallet's own address count. */
function incomingUnconfirmed() {
  const me = state?.profile?.address || ''; if (!me || state?.watch_only) return [];
  const tip = Number(state?.chain?.height || 0), seen = new Set(), out = [];
  for (const item of state?.messages || []) {
    const pay = item?.payment, txid = pay?.txid;
    if (item?.message?.type !== 'transaction' || !txid || seen.has(txid) || item.sender?.id === state?.profile?.id) continue;
    seen.add(txid);
    if ((state.receipts || []).some(r => r.verified && r.txid === txid)) continue;
    if (needsNewApproval(item.broadcast_error || '')) continue;
    if (pay.valid_through_height && tip && tip > Number(pay.valid_through_height)) continue;
    let amount = 0n; for (const o of pay.outputs || []) if (o.address === me) { try { amount += BigInt(o.amount_micronoid); } catch { } }
    if (amount > 0n) out.push({ txid, amount, bluetooth: !!item.via_nearby, from: item.sender?.name || '' });
  }
  // Tap to pay: payments handed to this phone over Bluetooth, until a receipt or a network "included" report.
  const included = new Set((state?.observations || []).filter(o => o?.message?.stage === 'included').map(o => o.message.txid));
  for (const entry of state?.tap_received || []) {
    if (!entry?.txid || seen.has(entry.txid) || included.has(entry.txid)) continue; seen.add(entry.txid);
    if (entry.status === 'failed' || entry.status === 'confirmed') continue; // iOS 69: finished (listed on Get paid by tap)
    if ((state.receipts || []).some(r => r.verified && r.txid === entry.txid)) continue;
    if (entry.valid_through_height && tip && tip > Number(entry.valid_through_height)) continue;
    if (Date.now() - Number(entry.received_ms || 0) > 3 * 3600000) continue;
    try { out.push({ txid: entry.txid, amount: BigInt(entry.amount_micronoid), bluetooth: true, from: '' }); } catch { }
  }
  return out;
}
/** The sender's side: whether a pending payment was handed to another phone over Bluetooth. */
function carriedOverBluetooth(txid) {
  return (state?.messages || []).some(m => m?.message?.type === 'transaction' && m.payment?.txid === txid && m.nearby_delivered);
}
function renderIncoming() {
  let line = $('incoming-line');
  if (!line) { line = element('div', { id: 'incoming-line', class: 'incoming-line' }); ($('reserved-line') || $('balance-description'))?.after(line); }
  const incoming = incomingUnconfirmed();
  if (!incoming.length) { line.replaceChildren(); line.hidden = true; return; }
  const total = incoming.reduce((sum, p) => sum + p.amount, 0n), bluetooth = incoming.some(p => p.bluetooth);
  line.hidden = false;
  line.replaceChildren(
    element('div', { class: 'incoming-row' },
      element('span', { class: 'incoming-label' }, ...(bluetooth ? [icon('nearby')] : []), document.createTextNode(bluetooth ? 'Incoming by Bluetooth' : 'Incoming')),
      element('strong', { text: hideBalances ? '••••' : `+${formatMicronoid(total)} NOID` })),
    element('small', { text: 'Not confirmed · not in your balance until the network confirms it. Don’t treat it as paid yet.' }));
}
function renderReserved() {
  let line = $('reserved-line');
  if (!line) { line = element('div', { id: 'reserved-line', class: 'reserved-line' }); $('balance-description')?.after(line); }
  const pending = pendingForBalance();
  if (!pending.length || !state.chain?.balance) { line.replaceChildren(); line.hidden = true; return; }
  const reserved = pending.reduce((sum, p) => sum + microNoid(p.amount) + microNoid(p.fee), 0n);
  const balance = microNoid(state.chain.balance);
  // iOS 38/237 #18: with the verified coin list, Available is the coins no pending payment uses (a pending payment's
  // change isn't spendable until mined). Without it, the amount plus fee of each pending send comes off as before.
  const coinsAvailable = spendableCoins(pending);
  const available = coinsAvailable != null ? coinsAvailable : balance > reserved ? balance - reserved : 0n;
  const amount = text => hideBalances ? '••••' : text;
  line.hidden = false;
  line.replaceChildren(
    element('div', { class: 'reserved-row', id: 'available-row' }, element('span', { text: 'Available' }), element('strong', { text: amount(`${formatMicronoid(available)} NOID`) })),
    element('button', { class: 'reserved-row pending', id: 'pending-row', type: 'button', 'aria-label': `Pending: ${pending.length} transfer${pending.length === 1 ? '' : 's'} sending. Show them.`,
      onclick: () => $('pending-payments')?.scrollIntoView({ behavior: 'smooth', block: 'center' }) },
      element('span', { text: 'Pending' }), element('small', { text: `${pending.length} transfer${pending.length === 1 ? '' : 's'} sending` }), element('strong', { text: amount(`−${formatMicronoid(reserved)} NOID`) })),
    element('p', { class: 'reserved-note', text: 'Pending includes network fees and is released when each transfer confirms.' }));
  const carried = pending.filter(p => carriedOverBluetooth(p.txid) || p.tap_delivered).length;
  if (carried) line.append(element('p', { class: 'incoming-note', id: 'pending-bluetooth' }, icon('nearby'),
    document.createTextNode(`${carried === pending.length ? (carried === 1 ? 'Handed' : 'All handed') : `${carried} handed`} to their phone by Bluetooth · not confirmed until it reaches the network`)));
}

// ---- NOID/USD price (iOS 179–182 PriceFeed): one price for every screen, used while at most 30 minutes old ----
let usdQuote = null, usdTimer = 0;
const MAX_QUOTE_AGE = 30 * 60 * 1000;
function priceFresh() {
  return !!usdQuote && state?.prefs?.live_prices !== false && Number(usdQuote.usd) > 0
    && Date.now() - usdQuote.updated_ms <= MAX_QUOTE_AGE && usdQuote.updated_ms - Date.now() <= 60000;
}
function usdValue(noid) {
  if (!priceFresh()) return null;
  const value = Number(noid) * Number(usdQuote.usd);
  if (!Number.isFinite(value)) return null;
  if (value > 0 && value < 0.01) return '< $0.01';
  return value.toLocaleString('en-US', { style: 'currency', currency: 'USD', maximumFractionDigits: 2 });
}
/**
 * 15 Dec (owner, iOS/website kit 0100): a small NOID | USD switch on the Send amount. In USD the person types dollars and
 * sees the NOID it makes; the NOID amount (6 decimals) is always what goes to review and is signed. No price, no USD.
 */
function priceText() { const p = Number(usdQuote?.usd); return p >= 1 ? `$${p.toFixed(2)}` : `$${Number(p.toPrecision(4))}`; }
function usdToNoid(dollars) {
  if (!priceFresh() || !/^\d+(\.\d{1,2})?$/.test(String(dollars).trim())) return '';
  const micro = Math.round(Number(dollars) / Number(usdQuote.usd) * 1e6);
  if (!Number.isFinite(micro) || micro <= 0) return '';
  return formatMicronoid(BigInt(micro)).replace(/,/g, '').replace(/\.?0+$/, '');
}
function sendUnitSwitch(input, changed) {
  let unit = 'NOID';
  const line = element('small', { class: 'card-note send-usd-line', id: 'send-usd-line' });
  const buttons = ['NOID', 'USD'].map(u => element('button', { class: `unit-chip${u === 'NOID' ? ' active' : ''}`, type: 'button', id: `send-unit-${u.toLowerCase()}`, 'aria-pressed': String(u === 'NOID'), text: u, onclick: () => set(u) }));
  const node = element('div', { class: 'send-unit-switch', role: 'group', 'aria-label': 'Amount in' }, ...buttons);
  function noid() { return unit === 'USD' ? usdToNoid(input.value) : input.value.trim(); }
  function paint() {
    buttons.forEach(b => { const on = b.textContent === unit; b.classList.toggle('active', on); b.setAttribute('aria-pressed', String(on)); });
    input.placeholder = unit === 'USD' ? '0.00' : '0';
    const typed = input.value.trim();
    if (unit === 'USD') {
      if (!priceFresh()) line.textContent = 'No USD price right now: switch to NOID';
      else { const n = usdToNoid(typed); line.textContent = n ? `= ${n} NOID at ${priceText()} per NOID · the NOID amount is what is sent` : `Type dollars · ${priceText()} per NOID`; }
    } else { const est = typed ? usdValue(typed.replace(/,/g, '')) : null; line.textContent = est && priceFresh() ? `≈ ${est} at ${priceText()} per NOID` : ''; }
    line.hidden = !line.textContent;
  }
  function set(u) {
    if (u === unit) return;
    // Switching converts what's typed, so the amount means the same thing in the other unit.
    const typed = input.value.trim();
    if (u === 'USD' && typed && priceFresh()) { const v = Number(typed.replace(/,/g, '')) * Number(usdQuote.usd); input.value = Number.isFinite(v) ? v.toFixed(2) : ''; }
    else if (u === 'NOID' && typed) input.value = usdToNoid(typed);
    unit = u; paint(); changed?.();
  }
  input.addEventListener('input', paint);
  paint();
  return { node, line, noid, unit: () => unit, toNoid() { if (unit === 'USD') set('NOID'); }, paint };
}
async function refreshUsd(force) {
  clearTimeout(usdTimer); usdTimer = setTimeout(() => refreshUsd(), 60000);
  if (!state?.profile || state?.prefs?.live_prices === false || document.hidden) return;
  if (!force && usdQuote && Date.now() - usdQuote.fetched < 55000) return;
  try { usdQuote = { ...(await native('usd_quote')), fetched: Date.now() }; renderWallet(); } catch { /* the estimate simply stays hidden */ }
}
async function showCrashReports() {
  const reports = (await native('crash_reports')).reports || [];
  const rows = reports.map(r => element('details', { class: 'crash-report' }, element('summary', {}, element('strong', { text: new Date(r.created_ms).toLocaleString((window.P1WI18N?.lang || 'en')) }), element('small', { text: r.headline })),
    element('pre', { class: 'report-preview', text: r.text }),
    element('div', { class: 'modal-actions' }, element('button', { class: 'outline-button', text: 'Email to support', onclick: () => run(null, () => native('crash_email', { id: r.id })) }),
      element('button', { class: 'outline-button', text: 'Copy', onclick: () => copy(r.text) }),
      element('button', { class: 'outline-button danger', text: 'Delete', onclick: () => run(null, async () => { await native('crash_delete', { id: r.id }); showCrashReports(); }) }))));
  modal('Crash reports', [element('p', { text: 'If Parano1d crashes, details are saved on this phone. Nothing is sent unless you choose to email a report. Reports contain the app version, phone model and the error trace, never your keys, messages or addresses.' }),
    ...(rows.length ? rows : [element('p', { class: 'card-note', text: 'No crash reports on this phone.' })]),
    rows.length ? element('button', { class: 'outline-button danger', text: 'Delete all crash reports', onclick: () => run(null, async () => { await native('crash_delete', { id: 'all' }); showCrashReports(); }) }) : element('span')], 'SETTINGS');
}

// ---- Privacy (matches iOS PrivacyView; every line must stay true for this Android build) ----
function showPrivacy() {
  const panel = (title, text) => element('section', { class: 'connection-card' }, element('strong', { text: title }), element('p', { text }));
  modal('Privacy', [
    panel('Your keys stay on this phone', 'Your master key is created on this phone and saved encrypted with an Android Keystore key, behind your wallet PIN or fingerprint. It is never sent to us. We cannot recover it, so keep your backup safe. The watch holds no keys.'),
    panel('No accounts, no analytics', 'There is no sign-up and no tracking or advertising. The app does not collect analytics. Crash details are saved on this phone and reach us only if you choose to email one.'),
    panel('Public blockchain', 'NOID transactions are public. Amounts and addresses are visible on the chain to anyone; this app cannot hide on-chain activity.'),
    panel('Network requests', `The on-device node talks directly to Parano1d peers. In Fast mode (the default), balance and payment lookups use the Parano1d World node (and the public node as a backup), which see your public address and IP address; this phone checks what they return. Parano1d mode uses peers only. If “Update in background” is on, the node also updates while charging on Wi-Fi. ${STORE_EDITION ? 'If you turn on Show artwork and names, token' : 'Token'} and NFT artwork and prices come from tradedata.parano1d.org, and the USD price from public price services (in Parano1d mode, only the Parano1d World feed); they see what is requested and your IP address. My VPN sends the wallet’s traffic through your own VPN provider instead of your normal connection; Parano1d runs no VPN server.`),
    typeof MiningUI !== 'undefined' ? panel('Mining', 'Mining runs on your own computers; this phone never mines. To show status and send Start or Stop, the phone talks to your computers through parano1dworld.com, signed with a key that stays on this phone. Mining alerts check your computers about every 15 minutes while the app is closed, only if you turn them on. None of this runs in Offline mode, and it pauses in the background while My VPN is on.') : '',
    panel('Private messages', `Messages are end-to-end encrypted between connected contacts. The chat relay (chat.parano1d.org) holds encrypted packets until delivery and sees sender and recipient chat identities and IP addresses, not message text. Alerts are created on this phone and never include message text. Posts in the public #parano1d room are not encrypted and anyone can read them. Bluetooth messaging is off unless you turn it on.`),
    panel('Permissions', 'Camera: scanning QR codes. Bluetooth: Bluetooth messaging, only when you turn it on. Notifications: payment, receipt and message alerts. Wallpaper: only when you choose Set as wallpaper.'),
    element('button', { class: 'primary-button', text: 'Read the full privacy policy', onclick: () => run(null, () => native('open_link', { url: 'https://parano1dworld.com/privacy' })) }),
  ], 'SETTINGS');
}

// ---- Network check (iOS 166): a plain-language checklist with what to do for each item ----
function networkChecks() {
  const ago = ms => { if (!ms) return 'not yet'; const m = Math.round((Date.now() - ms) / 60000); return m < 1 ? 'just now' : m < 60 ? `${m} min ago` : `${Math.round(m / 60)} h ago`; };
  const height = Number(state?.chain?.balance_height || state?.chain?.height || 0);
  const vpn = state?.protection || {}, assets = assetState.data, mod = state?.moderation || {};
  const assetHeight = Number(assets?.holdings?.height || 0);
  return [
    ['Internet', state?.connection?.online ? ['green', 'Online.'] : ['red', 'Offline. Payments can be prepared from your saved balance and are sent when you reconnect.'], state?.connection?.online ? null : ['Connections', showConnections]],
    ['My VPN', !vpn.enabled && !state?.protected_route ? ['green', 'Off. Wallet and chat use your normal connection.'] : vpn.connected ? ['green', 'Connected. The wallet’s traffic goes through your VPN.'] : vpn.system_vpn ? ['green', 'VPN active: your phone’s own VPN carries the wallet’s traffic.'] : vpn.direct ? ['orange', 'Your VPN is down. The wallet is connecting directly until it’s back.'] : vpn.blocked ? ['orange', 'Your VPN is down. Wallet traffic is blocked until it reconnects.'] : ['orange', 'Connecting. Traffic waits for your VPN instead of leaking outside it.'], vpn.connected || !vpn.enabled ? null : ['Connections', showConnections]],
    ['On-device node', height ? ['green', `Verified · block ${height.toLocaleString()} · checked ${ago(state?.chain?.checked_at_ms)}.`] : state?.chain?.running ? ['orange', 'Verifying the chain now. The first check takes a few minutes.'] : ['red', 'Not verified yet.'], height ? null : ['Verify now', () => run(null, async () => { state = await native('sync'); render(); showNetworkCheck(); })]],
    ['Peers and chain', state?.paranoid_mode ? (height ? ['green', 'Direct P2P: your wallet talks to Parano1d peers.'] : ['orange', 'Direct P2P: waiting for peers.']) : ['green', 'Fast data from your endpoint; your phone still verifies every balance.'], null],
    ['Tokens and NFTs', assets?.installed ? (height && assetHeight + 2 < height ? ['orange', `Verified at block ${assetHeight.toLocaleString()}, behind the chain.`] : ['green', `Verified at block ${assetHeight.toLocaleString()}.`]) : ['orange', 'Not set up on this phone yet.'], assets?.installed && !(height && assetHeight + 2 < height) ? null : ['Update tokens and NFTs', () => run(null, async () => { await native('asset_sync'); assetState.data = null; await loadAssets(); showNetworkCheck(); })]],
    ['Public-chat safety list', !mod.enabled ? ['orange', 'Not configured in this build.'] : state?.community_paused ? ['green', 'Private-only chat is on; the public room is off.'] : mod.sequence ? (mod.stale ? ['orange', `List #${mod.sequence} is older than 7 days; its decisions still apply until they expire.`] : ['green', `Signed list #${mod.sequence} verified.`]) : ['orange', 'Not downloaded yet. It loads while #parano1d is open.'], mod.enabled && !state?.community_paused && !mod.sequence ? ['Open #parano1d', () => { $('modal').close(); selectTab('groups'); }] : null],
  ];
}
function showNetworkCheck() {
  const rows = networkChecks().map(([title, [color, text], fix]) => element('div', { class: 'check-row' },
    element('span', { class: `check-dot ${color}` }), element('span', {}, element('strong', { text: title }), element('small', { text })),
    fix ? element('button', { class: 'outline-button', text: fix[0], onclick: fix[1] }) : element('span')));
  const again = element('button', { class: 'primary-button', text: 'Run check now', onclick: () => run(again, async () => {
    if (state?.connection?.online) { try { state = await native('sync'); } catch { } ChatSafety.refreshModeration(); assetState.data = null; await loadAssets(); }
    render(); showNetworkCheck();
  }, 'Checking…') });
  modal('Network check', [...rows, again], 'SETTINGS');
}

// ---- Tokens and NFTs from this phone's verified Native State (same library as iOS) ----
const assetState = { loading: false, syncing: false, data: null, error: '', media: new Map(), pending: new Set(), queue: [], active: 0, collection: null };
// Floors read like iOS: 1,999 NOID / 31 NOID / 9.5 NOID (no trailing zeros).
function shortNoid(micro) { const [w, f = ''] = formatMicronoid(BigInt(micro)).split('.'); const frac = f.replace(/0+$/, ''); return Number(w).toLocaleString('en-US') + (frac ? '.' + frac : ''); }
function micro(units) { try { return formatMicronoid(BigInt(units)); } catch { return String(units || '—'); } }
async function loadAssets() {
  if (assetState.loading || !state?.profile) return;
  assetState.loading = true; renderAssets();
  try { assetState.data = await native('assets'); assetState.error = ''; assetState.updating = false; try { OwnListings.remember(assetState.data); } catch { } }
  catch (error) {
    // iOS 43 #39: normal catch-up (the State is behind or a check is running) is shown grey with the last saved list,
    // not as an error.
    const catchingUp = /behind|synchroni|catch|running|wait for|busy|loading artwork/i.test(String(error.message));
    if (catchingUp) { assetState.updating = true; assetState.error = assetState.data ? '' : 'Updating NFTs and tokens.'; }
    else { assetState.updating = false; assetState.error = explainError(error.message); }
  }
  finally { assetState.loading = false; renderAssets(); }
}
async function syncAssets(button) {
  if (assetState.syncing) return;
  assetState.syncing = true; renderAssets();
  try { await native('asset_sync'); toast('Tokens and NFTs verified on this phone.'); assetState.data = null; await loadAssets(); }
  catch (error) { toast(explainError(error.message)); }
  finally { assetState.syncing = false; renderAssets(); }
}
// Store edition (like the App Store edition): names and artwork load from tradedata.parano1d.org only after
// the person taps "Show artwork". Holdings themselves are always verified on the phone.
// the design notes (owner, 23 Nov 19:10): on by default in every edition. The only switch is
// Settings → NFTs; a saved "off" stays off and unset means on. Being offline always blocks it.
/** Token and NFT names and pictures (tradedata.parano1d.org). Privacy level (iOS 68): off in Private and Parano1d unless turned on. */
function externalMedia() {
  const allowed = state?.privacy?.effective ? state.privacy.effective.external_media !== false && state.privacy.effective.server_lookups !== false : state?.prefs?.external_media !== false;
  return allowed && state?.connection?.online !== false;
}
async function setArtwork(on) { state = await native('prefs_set', { external_media: !!on }); assetState.media.clear?.(); assetState.pending.clear?.(); render(); renderAssets(); }
function showArtworkButton() { return element('p', { class: 'card-note artwork-off-note', text: state?.connection?.online === false ? 'Artwork doesn’t load while offline.' : 'Artwork is off. You can turn it on in Settings → NFTs.' }); }
function mediaFor(hash) {
  if (!hash || !externalMedia()) return null;
  if (assetState.media.has(hash)) return assetState.media.get(hash);
  if (!assetState.pending.has(hash)) { assetState.pending.add(hash); assetState.queue.push(hash); pumpMedia(); }
  return null;
}
/** iOS 63/259: every screen shows token and collection names through TokenSafety. A symbol that reads like NOID is
 *  marked too, since token rows show the symbol first. */
function safeMedia(m) {
  if (!m || typeof m !== 'object') return m;
  const out = { ...m };
  if (m.name != null) out.name = TokenSafety.displayName(m.name);
  if (m.symbol != null && String(m.symbol) !== '') {
    const c = TokenSafety.cleaned(m.symbol); let symbol = c.text.trim() || '?';
    if (TokenSafety.imitatesNOID(m.symbol) || TokenSafety.imitatesNOID(m.name)) symbol += ' · Not NOID';
    out.symbol = symbol;
  }
  return out;
}
function pumpMedia() {
  while (assetState.active < 4 && assetState.queue.length) { // four artwork loads at a time, like iOS 163
    const hash = assetState.queue.shift(); assetState.active++;
    native('asset_media', { hash }).then(m => assetState.media.set(hash, safeMedia(m))).catch(e => assetState.media.set(hash, { error: e.message }))
      .finally(() => { assetState.active--; assetState.pending.delete(hash); scheduleAssetRender(); pumpMedia(); });
  }
}
let assetRenderTimer = 0;
function scheduleAssetRender() { clearTimeout(assetRenderTimer); assetRenderTimer = setTimeout(() => { renderAssets(); if (historyView.open) renderHistory(); }, 120); } // 17 Dec: History shows sold NFTs' art too
function assetView() {
  const d = assetState.data;
  if (!d?.installed) return null;
  const items = (d.holdings?.items || []).filter(i => !(i.type === 'nft' && RETIRED_NAMES_COLLECTIONS.has(i.collection_id)));
  const nfts = items.filter(i => i.type === 'nft'), tokens = items.filter(i => i.type === 'token');
  const collections = new Map();
  for (const c of d.holdings?.collections || []) if (!RETIRED_NAMES_COLLECTIONS.has(c.collection_id)) collections.set(c.collection_id, { ...c, items: [] });
  // This wallet's own listed NFTs: by number among the others with a "For sale" badge (internal edition, iOS 216); the
  // Play edition keeps them below the wallet's NFTs, view-only, with "LISTED" (the design notes §3).
  const me = state?.profile?.address || '';
  const held = new Set(nfts.map(n => `${n.collection_id}#${n.serial}`));
  const listed = me ? (d.listings?.items || []).filter(l => l.seller === me && l.collection_id && !RETIRED_NAMES_COLLECTIONS.has(l.collection_id) && !held.has(`${l.collection_id}#${l.serial}`)).map(l => ({ ...l, type: 'nft', owner: me, listed: true })) : [];
  for (const n of [...nfts, ...listed]) { if (!collections.has(n.collection_id)) collections.set(n.collection_id, { collection_id: n.collection_id, items: [] }); collections.get(n.collection_id).items.push(n); }
  const bySerial = (a, b) => { const x = BigInt(a.serial || '0'), y = BigInt(b.serial || '0'); return x < y ? -1 : x > y ? 1 : 0; };
  for (const c of collections.values()) c.items.sort((a, b) => (STORE_EDITION ? !!a.listed - !!b.listed : 0) || bySerial(a, b));
  const floors = new Map();
  for (const l of d.listings?.items || []) { const ask = BigInt(l.ask_micronoid || '0'); const now = floors.get(l.collection_id); if (now == null || ask < now) floors.set(l.collection_id, ask); }
  const prices = new Map();
  if (!STORE_EDITION) for (const m of d.markets?.items || []) if (m.asset_id && m.price_denominator && m.price_denominator !== '0') prices.set(m.asset_id, m);
  const tokenTotals = new Map();
  // ONE staking (13 Dec): an output with unlock_height above the verified height is locked. It counts in the total, never
  // in what can be sent; it opens by itself at that block.
  const tip = BigInt(d.holdings?.height || 0);
  for (const t of tokens) {
    const prev = tokenTotals.get(t.asset_id), u = BigInt(t.units || '0');
    let unlock = 0n; try { unlock = BigInt(t.unlock_height || '0'); } catch { }
    const locked = unlock > tip, next = locked && (!prev?.next_unlock || unlock < BigInt(prev.next_unlock)) ? String(unlock) : prev?.next_unlock || '';
    tokenTotals.set(t.asset_id, { ...t, units: String(BigInt(prev?.units || '0') + u), available: String(BigInt(prev?.available ?? '0') + (locked ? 0n : u)),
      locked: String(BigInt(prev?.locked || '0') + (locked ? u : 0n)), next_unlock: next,
      lock_heights: locked ? [...new Set([...(prev?.lock_heights || []), String(unlock)])] : prev?.lock_heights || [] });
  }
  return { nfts, listed, tokens: [...tokenTotals.values()], collections: [...collections.values()], floors, prices, height: d.holdings?.height };
}
/** "12.5 locked until block 652,433 (about 3 Mar)": blocks are about 30 s apart (ONE staking, 13 Dec). */
function lockedLine(t, height) {
  // 15 Dec (owner): short, so the row doesn't wrap to three lines: "230 locked · unlocks ~Dec 21". The block is on the token screen.
  const at = Number(t.next_unlock || 0), left = Math.max(0, at - Number(height || 0));
  const when = new Date(Date.now() + left * 30000).toLocaleDateString((window.P1WI18N?.lang || 'en'), { day: 'numeric', month: 'short' });
  // 15 Dec (iOS 104): several stakes show the total and the NEXT unlock: "680 locked in 3 stakes · next ~Dec 22".
  const count = (t.lock_heights || []).length;
  if (count > 1) return hideBalances ? `Part locked · next unlock ~${when}` : `${shortUnits(t.locked)} locked in ${count} stakes · next ~${when}`;
  return hideBalances ? `Part locked · unlocks ~${when}` : `${shortUnits(t.locked)} locked · unlocks ~${when}`;
}
/** Whole tokens without trailing zeros ("230", "12.5"), for short lines. */
function shortUnits(units) { return micro(units).replace(/,/g, '').replace(/\.?0+$/, '') || '0'; }
/** At most 4 significant digits for small estimates ("0.08493"), so a row's second line fits. */
function fourDigits(text) {
  const n = Number(String(text).replace(/,/g, '')); if (!Number.isFinite(n) || n === 0) return String(text);
  return n >= 1000 ? Math.round(n).toLocaleString('en-US') : String(Number(n.toPrecision(4)));
}
function tokenValueNoid(token, market) {
  if (!market) return null;
  const units = BigInt(token.units || '0'), num = BigInt(market.price_numerator), den = BigInt(market.price_denominator);
  return formatMicronoid(units * num / den);
}
function assetTile(item, onclick) {
  const media = mediaFor(item.metadata_hash);
  // iOS 169: the art keeps its own shape and sits centred in the square, with its own rounded corners.
  const art = media?.thumbnail ? element('span', { class: 'nft-art framed' }, element('img', { class: 'nft-pic', src: media.thumbnail, alt: media.name || 'NFT' })) : element('span', { class: 'nft-art placeholder', text: media?.error ? '!' : '' });
  const locked = item.type === 'nft' && AssetSendUI.lockedNft(item.collection_id, item.serial);
  const caption = locked ? 'Pending transfer · locked' : item.serial ? `No. ${item.serial}` : '';
  return element('button', { class: `nft-tile${locked ? ' locked' : ''}${item.listed ? ' listed' : ''}`, onclick }, art, element('strong', { text: media?.name || `#${item.serial || ''}` }),
    item.listed ? element('span', { class: 'nft-tile-line' }, element('small', { text: caption }), listedBadge(item)) : element('small', { text: caption }));
}
/** A listed NFT (the listing holds it, so it can't be sent while listed). Internal edition: "FOR SALE · 33 NOID" (iOS 216);
 *  Play edition: "LISTED", with no price (view-only). */
function listedBadge(item, large = false) {
  if (STORE_EDITION) return element('span', { class: 'listed-badge', 'aria-label': 'Listed', text: 'LISTED' });
  let price = null; try { if (item?.ask_micronoid) price = shortNoid(item.ask_micronoid); } catch { }
  return element('span', { class: `listed-badge for-sale${large ? ' large' : ''}`, 'aria-label': price ? `For sale, ${price} NOID` : 'For sale' },
    icon('tag'), 'FOR SALE', price ? element('span', { class: 'for-sale-price', text: `${price} NOID` }) : '');
}
/** iOS 59: hide a token, an NFT or a whole collection (touch and hold). Display only, on this phone. */
const HiddenAssets = (() => {
  const KEY = 'hidden-assets.v1';
  const load = () => { try { const v = JSON.parse(localStorage.getItem(KEY) || '{}'); return { token: v.token || {}, nft: v.nft || {}, collection: v.collection || {} }; } catch { return { token: {}, nft: {}, collection: {} }; } };
  const save = v => { try { localStorage.setItem(KEY, JSON.stringify(v)); } catch { } };
  const nftKey = item => `${item.collection_id}#${item.serial}`;
  return Object.freeze({
    token: id => !!load().token[id],
    nft: item => { const v = load(); return !!v.nft[nftKey(item)] || !!v.collection[item.collection_id]; },
    collection: id => !!load().collection[id],
    hide(kind, id, label) { const v = load(); v[kind][id] = label || ''; save(v); },
    show(kind, id) { const v = load(); delete v[kind][id]; save(v); renderAssets(); },
    showAll() { save({ token: {}, nft: {}, collection: {} }); renderAssets(); },
    count() { const v = load(); return Object.keys(v.token).length + Object.keys(v.nft).length + Object.keys(v.collection).length; },
    list() { const v = load(); return ['collection', 'nft', 'token'].flatMap(kind => Object.entries(v[kind]).map(([id, label]) => ({ kind, id, label }))); },
    nftKey,
  });
})();
/** Long press (touch and hold) on a token, NFT or collection offers Hide. */
function hideOnHold(node, kind, id, label) {
  node.addEventListener('contextmenu', event => {
    event.preventDefault();
    const word = kind === 'collection' ? 'collection' : kind === 'nft' ? 'NFT' : 'token';
    modal(label || 'Hide', [element('button', { class: 'outline-button', id: 'hide-asset', text: `Hide ${word}`, onclick: () => { HiddenAssets.hide(kind, id, label); $('modal').close(); renderAssets(); toast(`Hidden. Settings › NFTs › Hidden assets shows it again.`); } }),
      element('p', { class: 'card-note', text: kind === 'collection' ? 'Also hides NFTs from this collection that arrive later. It still counts as held.' : 'It still counts as held and can still be chosen in Send.' })], 'HIDE');
  });
  return node;
}
function renderAssets() {
  AssetSendUI.refreshPending();
  const view = assetView();
  // Home: tokens under NOID, collections with their floor
  const rows = $('token-rows');
  if (rows) {
    rows.replaceChildren();
    for (const t of view?.tokens || []) {
      if (HiddenAssets.token(t.asset_id)) continue;
      const m = mediaFor(t.metadata_hash); const market = view.prices.get(t.asset_id);
      const badge = m?.thumbnail ? element('img', { src: m.thumbnail, alt: '' }) : ((m?.symbol || m?.name) ? element('span', { class: 'round small', text: (m.symbol || m.name).slice(0, 1) }) : element('span', { class: 'round small' }, icon('cube')));  // 13 Dec: was named icon, which hid icon() (a token row without artwork or a name threw)
      const price = market ? `1 = ${fourDigits(formatMicronoid(BigInt(market.price_numerator) * 1000000n / BigInt(market.price_denominator)))} NOID` : STORE_EDITION ? 'Token' : 'No NOID pool';
      const value = tokenValueNoid(t, market);
      rows.append(hideOnHold(element('button', { class: 'asset-row token-row', onclick: () => AssetSendUI.show({ type: 'token', asset_id: t.asset_id, units: t.available ?? t.units, locked: t.locked }, m) }, badge, element('span', {}, element('strong', { text: m?.symbol || m?.name || 'Token' }), element('small', { text: price })),
        element('span', { class: 'asset-amount' }, hideBalances ? '••••' : micro(t.units), element('small', { class: 'asset-value', text: value && !hideBalances ? `≈ ${fourDigits(value)} NOID${usdValue(value) ? ' · ' + usdValue(value) : ''}` : '' }),
          t.locked && t.locked !== '0' ? element('small', { class: 'asset-locked', text: lockedLine(t, view.height) }) : '')), 'token', t.asset_id, m?.symbol || m?.name || 'Token'));
    }
  }
  const home = $('collections-card'), list = $('collection-rows');
  if (home && list) {
    list.replaceChildren();
    const visibleCollections = (view?.collections || []).filter(c => !HiddenAssets.collection(c.collection_id));
    for (const c of visibleCollections) {
      const m = mediaFor(c.metadata_hash); const floor = view.floors.get(c.collection_id);
      list.append(hideOnHold(element('button', { class: 'asset-row collection-row', onclick: () => { assetState.collection = c.collection_id; selectTab('nfts'); } },
        m?.thumbnail ? element('img', { src: m.thumbnail, alt: '' }) : element('span', { class: 'round small', text: (m?.name || 'C').slice(0, 1) }),
        element('span', {}, element('strong', { text: m?.name || 'Collection' }), element('small', { text: ((n, l) => l ? `${n} owned · ${l} listed` : `${n} owned`)(c.items.filter(i => !i.listed).length, c.items.filter(i => i.listed).length) })),
        element('span', { class: 'asset-amount' }, element('small', { class: 'eyebrow', text: 'FLOOR' }), floor != null ? `From ${shortNoid(floor)} NOID` : 'No listings')), 'collection', c.collection_id, m?.name || 'Collection'));
    }
    home.hidden = !visibleCollections.length;
  }
  // NFTs tab
  const panel = $('nft-view'); if (!panel || $('nfts-panel').hidden) return;
  const nodes = [];
  if (!assetState.data && !assetState.loading && !assetState.error) { loadAssets(); }
  if (assetState.loading && !assetState.data) nodes.push(element('div', { class: 'home-card empty-page' }, element('strong', { text: 'Reading your verified holdings…' })));
  else if (assetState.error && assetState.updating) nodes.push(element('div', { class: 'home-card empty-page' }, element('p', { class: 'card-note', id: 'nft-updating', text: 'Updating NFTs and tokens. Check back in a moment.' }), element('button', { class: 'outline-button', text: 'Try again', onclick: loadAssets })));
  else if (assetState.error) nodes.push(element('div', { class: 'home-card empty-page' }, element('strong', { text: 'NFTs are unavailable right now' }), element('p', { text: assetState.error }), element('button', { class: 'outline-button', text: 'Try again', onclick: loadAssets })));
  else if (assetState.data && !assetState.data.installed) {
    const go = element('button', { class: 'primary-button', text: assetState.syncing ? 'Verifying…' : 'Verify tokens and NFTs ↗', onclick: () => syncAssets(go) }); go.disabled = assetState.syncing;
    nodes.push(element('div', { class: 'home-card empty-page' }, element('span', { class: 'round big' }), element('strong', { text: 'Set up tokens and NFTs on this phone' }),
      element('p', { text: 'Your phone downloads and verifies the asset State from mainnet peers, the same way it checks NOID. This takes a few minutes the first time. Nothing is trusted from a server.' }), go));
  } else if (view) {
    const top = element('div', { class: 'nft-top' }, element('small', { text: `Verified · block ${Number(view.height || 0).toLocaleString()}` }),
      element('button', { class: 'text-button', text: assetState.syncing ? 'Updating…' : 'Update', onclick: () => syncAssets() }));
    nodes.push(top);
    if (assetState.updating) nodes.push(element('p', { class: 'card-note', id: 'nft-updating', text: 'Updating NFTs and tokens. Showing your last saved list.' }));
    // Internal edition only (internal-extras.js, left out of the Play edition): its link-out card.
    const extraCard = window.InternalExtras?.linkCard?.(); if (extraCard) nodes.push(extraCard);
    if (!view.nfts.length && !view.listed.length) nodes.push(element('div', { class: 'home-card empty-page' }, element('strong', { text: 'No NFTs in this wallet yet' }), element('p', { text: 'NFTs you receive appear here after your phone verifies them.' })));
    const shown = (assetState.collection ? view.collections.filter(c => c.collection_id === assetState.collection) : view.collections).filter(c => !HiddenAssets.collection(c.collection_id));
    if (assetState.collection) nodes.push(element('button', { class: 'text-button', text: '‹ All collections', onclick: () => { assetState.collection = null; renderAssets(); } }));
    for (const c of shown) {
      const visible = c.items.filter(n => !HiddenAssets.nft(n));
      if (!visible.length) continue;
      const m = mediaFor(c.metadata_hash); const floor = view.floors.get(c.collection_id);
      const grid = element('div', { class: 'nft-grid' }, ...visible.map(n => hideOnHold(assetTile(n, () => showNft(n, m?.name)), 'nft', HiddenAssets.nftKey(n), mediaFor(n.metadata_hash)?.name || `NFT No. ${n.serial || ''}`)));
      nodes.push(element('section', { class: 'home-card' }, element('div', { class: 'section-heading' }, element('h2', { text: m?.name || 'Collection' }),
        element('span', { class: 'floor-chip', text: floor != null ? `From ${shortNoid(floor)} NOID${usdValue(shortNoid(floor).replace(/,/g, '')) ? ' ≈ ' + usdValue(shortNoid(floor).replace(/,/g, '')) : ''}` : 'No listings' })), grid));
    }
  }
  if (view) nodes.push(element('p', { class: 'card-note market-note', text: STORE_EDITION ? 'Prices from the Parano1d network.' : `Prices from the Parano1d network. Market data is information only, not advice. ${APP_NAME} doesn’t operate an exchange.` }));
  panel.replaceChildren(...nodes);
}
/** Internal edition only (internal-extras.js). The Play edition has no such link (update 199 §5c). */
function internalLink() { return window.InternalExtras?.linkButton?.() || element('span'); }
function showNft(item, collectionName) {
  // iOS 169 layout: art, Full screen, one line with collection and serial, the actions, then one card with the IDs.
  const media = mediaFor(item.metadata_hash) || {};
  const show = externalMedia();
  const owned = !item.owner || item.owner === state.profile?.address;
  const listed = !!item.listed;
  const image = element('img', { class: 'nft-pic', src: media.thumbnail || '', alt: media.name || 'NFT' });
  const full = { src: media.thumbnail || '' };
  if (show) native('asset_image', { hash: item.metadata_hash }).then(r => { image.src = r.data_url; full.src = r.data_url; }).catch(() => {});
  const action = (label, op, done) => { const b = element('button', { class: 'outline-button', text: label, onclick: () => run(b, async () => { await native(op, { hash: item.metadata_hash, name: media.name || 'NFT' }); toast(done); }) }); return b; };
  const open = () => showNftFullScreen(item, media, full.src || image.src, owned);
  const art = element('button', { class: 'nft-art framed nft-hero', 'aria-label': 'Open the artwork full screen', onclick: open }, image);
  const idRow = (title, value) => value ? element('div', { class: 'id-row' }, element('small', { text: title }),
    element('button', { class: 'id-value', title: value, text: middle(value), onclick: () => run(null, async () => { await native('copy', { text: value }); toast(`${title} copied.`); }) })) : element('span');
  const serial = item.serial ? ` · Serial #${item.serial}` : '';
  modal(media.name || `NFT #${item.serial}`, [
    show ? art : showArtworkButton(),
    show ? element('button', { class: 'text-button full-link', text: owned ? '⤢ Full screen · save to Photos or wallpaper' : '⤢ View full screen', onclick: open }) : element('span'),
    element('p', { class: 'nft-subline', text: `${collectionName || 'Collection'}${serial}` }, listed && STORE_EDITION ? listedBadge(item) : ''),
    listed && !STORE_EDITION ? element('div', { class: 'for-sale-row' }, listedBadge(item, true)) : element('span'),
    listed ? element('p', { class: 'card-note listed-note', text: 'You listed this NFT. It can’t be sent while it’s listed.' }) : element('span'),
    // Owner, 29 Nov (iOS 217): no buying, selling or listing in the apps; a listing made elsewhere is shown, not hidden.
    listed && !STORE_EDITION ? element('p', { class: 'card-note', id: 'nft-view-only-note', text: 'Listed for sale outside the app. Buying, selling and listing aren’t available in Parano1d.' }) : element('span'),
    internalLink(),
    media.description ? element('p', { class: 'card-note', text: media.description }) : element('span'),
    AssetSendUI.lockedNft(item.collection_id, item.serial) ? element('p', { class: 'card-note', text: 'Pending transfer · locked until the network’s verified receipt or the transfer’s verified expiry.' })
      : owned && !listed ? element('button', { class: 'primary-button', text: 'Send this NFT ↗', onclick: () => AssetSendUI.show({ type: 'nft', collection_id: item.collection_id, serial: item.serial }, media) }) : element('span'),
    show && owned ? element('div', { class: 'modal-actions' }, action('Save to Photos', 'asset_save', 'Saved to Photos › Parano1d.'), action('Save as profile picture', 'asset_profile_picture', 'Saved a 400 × 400 square to Photos › Parano1d.'), action('Set as wallpaper', 'asset_wallpaper', 'Wallpaper set.'), action('Share', 'asset_share', 'Choose where to share it.')) : element('span'),
    element('div', { class: 'home-card id-card' }, idRow('Collection ID', item.collection_id), idRow('Owner', item.owner || state.profile?.address || ''), idRow('Metadata hash', item.metadata_hash)),
    element('p', { class: 'card-note', text: 'Artwork is checked against the hash recorded on-chain. Tap an ID to copy it.' })], 'NFT');
}
/** One line each end, shortened in the middle (iOS truncationMode(.middle)). */
/** Shrinks one line of text to fit its box, down to `floor` of its normal size, then the CSS ellipsis takes over. */
function fitText(node, floor) {
  if (!node || !node.isConnected) return;
  node.style.fontSize = '';
  const base = parseFloat(getComputedStyle(node).fontSize); if (!base) return;
  let size = base;
  while (node.scrollWidth > node.clientWidth + 1 && size > base * floor) { size = Math.max(base * floor, size - base * 0.04); node.style.fontSize = `${size}px`; }
}
function middle(value, keep = 12) { value = String(value || ''); return value.length <= keep * 2 + 1 ? value : `${value.slice(0, keep)}…${value.slice(-keep)}`; }
/** Full-screen artwork: whole picture, double-tap to zoom, and the owner's actions (iOS NFTFullScreenView). */
function showNftFullScreen(item, media, src, owned) {
  const img = element('img', { class: 'fullscreen-art', src, alt: media.name || 'NFT' });
  let zoomed = false;
  img.addEventListener('dblclick', () => { zoomed = !zoomed; img.style.transform = zoomed ? 'scale(2.5)' : ''; });
  const close = element('button', { class: 'fullscreen-close', 'aria-label': 'Close', text: '✕' });
  const layer = element('div', { class: 'fullscreen-layer', role: 'dialog', 'aria-label': media.name || 'NFT' }, img, close);
  if (owned && externalMedia()) {
    const act = (label, op, done) => element('button', { class: 'outline-button', text: label, onclick: () => run(null, async () => { await native(op, { hash: item.metadata_hash, name: media.name || 'NFT' }); toast(done); }) });
    layer.append(element('div', { class: 'fullscreen-actions' }, act('Save to Photos', 'asset_save', 'Saved to Photos › Parano1d.'), act('Save as profile picture', 'asset_profile_picture', 'Saved a 400 × 400 square to Photos › Parano1d.'), act('Set as wallpaper', 'asset_wallpaper', 'Wallpaper set.'), act('Share', 'asset_share', 'Choose where to share it.')));
  }
  close.onclick = () => layer.remove();
  document.body.append(layer);
}

// ---- Parano1d Home and Ecosystem (match iOS) ----
let hideBalances = false;
const STORE_EDITION = window.PARANO1D_EDITION === 'store';
// iOS 183: official logos stand in for the name where the logo carries it; each group says who runs its sites.
// look: ['logo', file, height] full logo · ['mark', icon, wordmark] small icon plus wordmark · undefined = letter badge.
// Play edition's name (owner, 22 Nov): "Parano1d World Wallet"; the internal build keeps its current wording.
const APP_NAME = STORE_EDITION ? 'Parano1d World Wallet' : 'Parano1d World';
const SITE = {
  world: { title: 'Parano1d World', detail: 'Explorer and NOID price', url: 'https://parano1dworld.com', look: ['logo', 'logos/world-full-light.png', STORE_EDITION ? 92 : 84, 'logos/world-full-dark.png'] },
  mining: { title: 'Parano1d World Mining', detail: 'Mine NOID and check mining status', url: 'https://parano1dworld.com/#Mining', look: ['logo', 'logos/mining-full.png', STORE_EDITION ? 92 : 84] },
  parano1d: { title: 'Parano1d', detail: STORE_EDITION ? 'The Parano1d team’s site' : 'Project home', url: 'https://parano1d.org', team: true },
  docs: { title: 'Documentation', detail: STORE_EDITION ? 'How the Parano1d chain works' : 'How the chain and wallet work', url: 'https://docs.parano1d.org', team: true },
  lab: { title: 'Lab', detail: STORE_EDITION ? 'The Parano1d team’s research and tools' : 'Research and tools', url: 'https://lab.parano1d.org', team: true },
  noOne: { title: 'NO ONE', detail: 'Social deduction game', url: 'https://noone.parano1d.org', look: ['logo', 'logos/no-one.png', 46], independent: true },
};
// Store edition (iOS public edition): Parano1d World, the Parano1d project, then Independent services; every link shows a leaving notice.
// Internal edition (iOS TestFlight): Parano1d World and Parano1d, the directory, then games.
const ECOSYSTEM_GROUPS = STORE_EDITION ? [
  [null, null, [SITE.world, SITE.mining]],
  ['Parano1d project', `Run by the Parano1d team. ${APP_NAME} is a separate wallet and isn’t run by them.`, [SITE.parano1d, SITE.docs, SITE.lab]],
  ['Independent services', `Third-party sites and games. They aren’t run by or affiliated with ${APP_NAME}.`, [SITE.noOne]],
] : (window.InternalExtras?.ecosystemGroups?.(SITE) || [
  [null, null, [SITE.world, SITE.mining, SITE.parano1d, SITE.docs, SITE.lab, SITE.noOne]],
]);
const ECOSYSTEM = ECOSYSTEM_GROUPS.flatMap(([, , links]) => links);
function hostOf(url) { try { return new URL(url).host; } catch { return ''; } }
function openSite(site) {
  const open = () => run(null, () => native('open_link', { url: site.url }));
  if (!STORE_EDITION) { open(); return; }
  const host = hostOf(site.url);
  const message = site.independent
    ? `${site.title} is an independent service, not affiliated with ${APP_NAME}. The wallet doesn’t run it, hold your funds or see your keys. It opens in your browser.`
    : site.team ? `${host} is run by the Parano1d team, not by ${APP_NAME}. It opens in your browser; your wallet isn’t connected or shared.`
    : `${host} opens in your browser. Your wallet isn’t connected or shared.`;
  modal(`You’re leaving ${APP_NAME}`, [element('p', { text: message }),
    element('button', { class: 'primary-button', text: `Open ${host}`, onclick: () => { $('modal').close(); open(); } }),
    element('button', { class: 'outline-button', text: 'Stay', onclick: () => $('modal').close() })], 'LEAVING');
}
function siteRow(site) {
  const host = hostOf(site.url);
  const [kind, a, b, dark] = site.look || [];
  const label = [site.title, site.detail, host].filter(Boolean).join(', ');
  const hint = site.independent ? 'Independent service. Opens in your browser' : site.team ? 'Parano1d team site. Opens in your browser' : 'Opens in your browser';
  let body;
  // iOS 184: a logo with light and dark versions shows the one for the current theme.
  if (kind === 'logo') body = [element('span', { class: 'site-logo' }, element('img', { class: dark ? 'logo-light' : '', src: a, alt: '', style: `height:${b}px` }),
    dark ? element('img', { class: 'logo-dark', src: dark, alt: '', style: `height:${b}px` }) : element('span'), element('small', { text: host }))];
  else if (kind === 'mark') body = [element('img', { class: 'site-mark', src: a, alt: '' }),
    element('span', {}, element('img', { class: 'wordmark-img', src: b, alt: site.title }), element('small', { text: site.detail }), element('small', { class: 'site-host', text: host }))];
  else body = [element('span', { class: 'round small', text: site.title.slice(0, 1) }), element('span', {}, element('strong', { text: site.title }), site.detail ? element('small', { text: site.detail }) : element('span'), element('small', { class: 'site-host', text: host }))];
  return element('button', { class: `ecosystem-row${kind ? ' has-' + kind : ''}`, 'aria-label': label, title: hint, onclick: () => openSite(site) }, ...body, element('span', { class: 'chevron', text: '↗' }));
}
function renderEcosystem() {
  const list = $('ecosystem-list'); if (!list || list.dataset.built === '1') return;
  list.dataset.built = '1';
  const nodes = [];
  for (const [title, note, links] of ECOSYSTEM_GROUPS) {
    if (title) nodes.push(element('div', { class: 'ecosystem-group' }, element('h2', { text: title }), note ? element('small', { text: note }) : element('span')));
    nodes.push(element('div', { class: 'ecosystem-list' }, ...links.map(siteRow)));
  }
  list.replaceChildren(...nodes);
}
function connectionToggle(label, on, action) {
  const button = element('button', { class: 'connection-toggle', role: 'switch', 'aria-label': label, 'aria-checked': String(on), onclick: () => run(button, action) }, element('span', { text: on ? 'On' : 'Off' }), element('span', { class: 'toggle-track', 'aria-hidden': 'true' }));
  return button;
}
function renderCaptureSetting() {
  const panel = $('capture-setting'); if (!panel) return;
  const enabled = !!state.allow_screenshots;
  const toggle = connectionToggle('Allow screenshots', enabled, async () => { state = await native('allow_screenshots', { enabled: !enabled }); render(); });
  panel.replaceChildren(element('section', { class: 'connection-card' }, element('div', { class: 'connection-card-heading' }, cardTitle('photo', 'Allow screenshots'), toggle), element('p', { text: 'Save screenshots or record the app screen on this phone. Off by default.' })));
}
function renderBackgroundSetting() {
  const panel = $('background-setting'); if (!panel) return;
  const on = !!state.background_delivery;
  const toggle = connectionToggle('Receive with screen off', on, async () => { state = await native(on ? 'background_disable' : 'background_enable'); render(); });
  toggle.disabled = !!state.protection?.enabled;
  const card = element('section', { class: 'connection-card' }, element('div', { class: 'connection-card-heading' }, cardTitle('bell', 'Background messages'), toggle), element('p', { text: state.protection?.enabled ? 'Kept on while My VPN is enabled.' : 'Keep receiving with the screen off. Shows a notification while on.' }));
  if (on && state.notifications_enabled === false) card.append(element('button', { class: 'outline-button', text: 'Allow notifications', onclick: () => run(null, () => native('notification_settings')) }));
  panel.replaceChildren(card);
}
function showConnections() {
  modal('Connections', [element('div', { id: 'nearby-panel' })], 'CONNECTIONS'); renderNearbyPanel();
}
function renderNearbyPanel() {
  const panel = $('nearby-panel'); if (!panel) return;
  const scroll = $('modal').scrollTop;
  const nearby = state?.nearby || {}, peers = nearby.peers || [];
  const online = !!state.connection?.online, protection = state.protection || {};
  const trying = !!protection.checking || !!state.connection?.checking;
  const title = online ? 'You are online' : peers.length ? 'Connected by Bluetooth' : trying ? 'Connecting to the internet…' : 'You are offline';
  const summary = online ? 'Messages send now.' : peers.length ? 'Messages travel through nearby phones.' : 'Messages stay saved until you connect.';
  const overview = element('div', { class: 'connection-overview', 'data-online': String(online) }, element('strong', { text: title }), element('p', { text: summary }));
  const internet = element('section', { class: 'connection-card' }, element('div', { class: 'connection-card-heading' }, element('strong', { text: 'Internet' }), element('span', { class: 'connection-badge', 'data-active': String(online), text: online ? 'Connected' : trying ? 'Checking…' : 'Not connected' })), element('p', { text: online ? protection.connected ? 'Connected through My VPN.' : 'Using your normal phone connection.' : 'If your phone has internet but this app cannot connect, turn on My VPN below.' }));
  if (!online) {
    const retry = element('button', { class: 'outline-button', text: trying ? 'Checking connection…' : 'Try again', onclick: () => run(retry, async () => {
      if (!(state.settings?.relays || []).length) state = await native('settings', { relays: ['https://chat.parano1d.org'], rpc: state.settings?.rpc || '' });
      await poll();
    }) });
    retry.disabled = trying; internet.append(retry);
  }
  const vpn = MyVpn.card(protection, online);
  if (state.chain?.running && !state.chain?.automatic) vpn.append(element('p', { text: 'Available after the current wallet check finishes.' }));
  const bluetooth = element('section', { class: 'connection-card' }, element('div', { class: 'connection-card-heading' }, element('strong', { text: 'Bluetooth' }), connectionToggle('Bluetooth messaging', !!nearby.enabled, async () => { state = await native(nearby.enabled ? 'nearby_stop' : 'nearby_start'); render(); })), element('p', { class: 'connection-detail', text: nearby.enabled ? peers.length ? `On · ${peers.length} phone${peers.length === 1 ? '' : 's'} connected` : 'On · no phone connected yet' : 'Off' }), element('p', { text: 'No internet needed. Enable on both phones.' }));
  if (nearby.enabled) {
    for (const peer of peers) bluetooth.append(element('button', { class: 'nearby-device connected', onclick: async () => { $('modal').close(); await openChat(`d:${peer.id}`); } }, personAvatar(peer.name), element('span', {}, element('strong', { text: peer.name }), element('small', { text: 'Connected · open chat' })), icon('direct')));
    const controls = peers.length ? element('details', {}, element('summary', { text: 'Connect another phone' })) : bluetooth;
    const search = element('button', { class: 'outline-button', text: nearby.scanning ? 'Looking for phones…' : 'Find a phone', onclick: () => run(search, async () => { state = await native('nearby_scan'); render(); }) });
    search.disabled = !!nearby.scanning;
    controls.append(search, element('button', { class: 'outline-button', text: 'Make this phone visible', onclick: () => run(null, () => native('nearby_visible')) }));
    for (const device of nearby.devices || []) {
      const connect = element('button', { class: 'nearby-device', onclick: () => run(connect, async () => { await native('nearby_connect', { address: device.address }); toast('Connecting to the nearby phone…'); }) }, icon('nearby'), element('span', {}, element('strong', { text: device.name }), element('small', { text: 'Tap to connect' })));
      controls.append(connect);
    }
    if (peers.length) bluetooth.append(controls);
    if (nearby.problem) bluetooth.append(element('p', { class: 'danger', text: nearby.problem }));
    // iOS NearbyTransport (BLE): iPhones and Android phones find each other by themselves, no pairing step.
    const ble = nearby.ble;
    if (ble) bluetooth.append(element('div', { class: 'nearby-ble', id: 'nearby-ble' },
      element('strong', { text: `Links: ${Number(ble.links || 0) + Number(ble.incoming || 0)} · ${ble.links ? 'connected' : 'searching…'}` }),
      element('small', { class: 'card-note', text: `${ble.diagnostic || ''} · sent ${ble.written || 0} · received ${ble.received || 0}` }),
      ble.status && !ble.links ? element('small', { class: 'card-note', text: ble.status }) : ''));
  }
  const wallet = element('section', { class: 'connection-card' }, element('div', { class: 'connection-card-heading' }, element('strong', { text: 'Wallet' }), element('span', { class: 'connection-badge', 'data-active': String(!!state.paranoid_mode), text: state.paranoid_mode ? 'Direct P2P' : 'Fast data' })), element('p', { text: state.paranoid_mode ? 'Parano1d mode is on. Your wallet gets data and sends payments directly through Parano1d peers. Chat keeps its usual connections; the public room has its own setting (Private-only chat).' : 'Your phone verifies the blockchain. A configurable data service helps find coins and deliver payments. Turn on Parano1d mode in the header for direct P2P.' }));
  panel.replaceChildren(overview, internet, wallet, vpn, bluetooth);
  $('modal').scrollTop = scroll;
}

function showBackup() {
  const password = field('Backup password · at least 12 characters', { type: 'password', autocomplete: 'new-password' });
  const confirm = field('Repeat password', { type: 'password', autocomplete: 'new-password' });
  const save = element('button', { class: 'primary-button', text: 'Save encrypted backup ↗', onclick: () => run(save, async () => {
    if (password.input.value.length < 12 || password.input.value !== confirm.input.value) throw new Error('Use matching passwords with at least 12 characters.');
    await native('backup_export', { password: password.input.value }); password.input.value = ''; confirm.input.value = ''; $('modal').close();
  }) });
  modal('Save a backup', [element('p', { text: 'Restore your wallet and chats if you lose this phone. Choose a password for this backup file and keep it separately.' }), password.label, confirm.label, save], 'BACKUP');
}

function showRestore() {
  const backup = field('Encrypted backup', { multiline: true, placeholder: 'Paste your encrypted backup JSON' });
  const password = field('Backup password', { type: 'password', autocomplete: 'current-password' });
  const restore = element('button', { class: 'primary-button', text: 'Restore identity ↗', onclick: () => run(restore, async () => {
    state = await native('backup_restore', { backup: backup.input.value, password: password.input.value }); password.input.value = ''; backup.input.value = ''; $('modal').close(); render(); await poll();
  }) });
  const file = element('button', { class: 'outline-button', text: 'Choose a backup file ↗', onclick: () => run(file, async () => { await native('backup_restore_file', { password: password.input.value }); password.input.value = ''; }) });
  modal('Restore from a backup', [element('p', { text: 'Enter the password you chose for your backup, then choose the saved file.' }), password.label, file, element('details', { class: 'advanced-settings' }, element('summary', { text: 'Paste backup text instead' }), backup.label, restore)], 'RESTORE');
}

function showInvoice() {
  if (!chat?.startsWith('d:')) return;
  // iOS 75: the Send-style amount (receive: the USD estimate, no percent row) with a Note field below.
  const entry = AmountEntry.create({ mode: 'receive', label: 'Amount to request', id: 'invoice-amount', note: { limit: 60, id: 'invoice-note' } });
  const send = element('button', { class: 'primary-button', text: 'Send payment request ↗', onclick: () => run(send, async () => {
    state = await native('invoice', { contact_id: chat.slice(2), amount: paymentAmount(entry.input.value), memo: entry.note.value }); $('modal').close(); render(); await poll();
  }) });
  modal('Request a payment.', [element('section', { class: 'quick-panel tap-panel' }, entry.node), send], 'NOID / REQUEST');
}

function showDeleteConversation(scope) {
  const peer = scope.startsWith('d:') ? contact(scope.slice(2)) : null;
  if (!peer) return;
  const remove = element('button', { class: 'primary-button destructive-button', text: 'Delete chat', onclick: () => run(remove, async () => {
    state = await native('delete_conversation', { chat: scope, confirmed: true });
    ChatUI.conversationDeleted(scope);
    if (chat === scope) { chat = ''; tab = 'direct'; }
    $('modal').close(); render(); toast('Chat and contact deleted. New messages can still arrive.');
  }, 'Deleting…') });
  const content = [element('p', { text: `Delete your conversation with ${peer.name} and remove this contact from your list?` }),
    element('p', { text: 'This deletes the message history on this phone. A new message from this person will start a new chat.' })];
  if (chatMessages(scope).some(message => message.status === 'queued')) content.push(element('p', { text: 'Already queued messages will still be delivered.' }));
  content.push(element('button', { class: 'outline-button', text: 'Cancel', onclick: () => $('modal').close() }), remove);
  modal('Delete chat and contact?', content, 'DELETE CHAT');
}

function showActions() {
  if (!chat?.startsWith('d:')) {
    modal('Chat actions', [element('div', { class: 'modal-actions' }, element('button', { class: 'outline-button', text: 'Help send a saved payment', onclick: showBroadcastHelp }), element('button', { class: 'outline-button', text: 'Share my contact', onclick: showInvite }), element('button', { class: 'outline-button', text: 'Add a contact', onclick: () => showAddContact() }))], 'COMMUNITY'); return;
  }
  modal('Payments', [element('div', { class: 'modal-actions' }, element('button', { class: 'outline-button', text: 'Send NOID', onclick: showSend }), element('button', { class: 'outline-button', text: 'Request NOID', onclick: showInvoice }), element('button', { class: 'outline-button', text: 'Share a payment receipt', onclick: showAttachReceipt }))], 'MESSAGES');
}

function showBroadcastHelp() {
  if(state?.community_paused) return;
  const payments = (state.prepared_payments || []).filter(p => !p.replaced_by && !needsNewApproval(p.delivery_error) && !(state.receipts || []).some(r => r.verified && r.txid === p.txid));
  const items = [element('p', { text: 'Choose a saved payment. Someone with internet can help send it to the network.' })];
  for (const payment of payments.slice(-20).reverse()) items.push(element('button', { class: 'saved-payment-choice', onclick: () => sharePrepared(payment.txid) }, element('strong', { text: `${payment.amount} NOID` }), element('small', { text: `To ${short(payment.to)} · fee ${payment.fee} NOID` }), element('span', { text: 'Ask the community to help' })));
  if (!payments.length) items.push(element('p', { text: 'No payments waiting to send.' }), element('button', { class: 'primary-button', text: 'Open wallet', onclick: () => { $('modal').close(); selectTab('wallet'); } }));
  const packet = field('Payment data', { multiline: true, placeholder: 'Paste exported payment data' });
  const send = element('button', { class: 'outline-button', text: 'Share imported payment', onclick: () => run(send, async () => { state = await native('send', { chat: 'g:parano1d', message: { type: 'transaction', intent_hex: packet.input.value.trim() } }); $('modal').close(); render(); }) });
  items.push(element('details', { class: 'advanced-settings' }, element('summary', { text: 'Import payment data' }), packet.label, send));
  modal('Ask for help sending a payment', items, 'COMMUNITY');
}

// "Why is this unavailable?" notices with a fix button (like iOS): never a silently disabled control.
function whyBlocked() {
  const notes = [], reconnecting = !!state?.protection?.checking;
  if (reconnecting) notes.push(['Waiting for My VPN', 'Wallet traffic waits for the tunnel instead of leaking outside it.', 'Connections', showConnections]);
  else if (!state?.connection?.online) notes.push(['You are offline', 'You can prepare a payment from the balance last verified on this phone; it is delivered when you reconnect or by a nearby phone.', 'Connections', showConnections]);
  if (state?.chain?.running && !state?.chain?.automatic) notes.push(['Wallet check in progress', 'Sending opens when the current check finishes. This usually takes under a minute.', '', null]);
  else if (!state?.chain?.height && !state?.chain?.balance_height) notes.push(['Balance not verified yet', 'Your phone must verify your balance once before it can sign a payment.', 'Update balance', () => { $('modal').close(); run(null, async () => { state = await native('sync'); render(); }); }]);
  if (!state?.backup_saved) notes.push(['No backup yet', 'Save an encrypted backup so you keep access to these funds if you lose this phone.', 'Save backup', showBackup]);
  return notes;
}
function blockedNotices() {
  return whyBlocked().map(([title, detail, label, fix]) => element('section', { class: 'why-blocked' }, element('strong', { text: title }), element('p', { text: detail }),
    fix ? element('button', { class: 'outline-button', text: label, onclick: fix }) : element('span')));
}

function showSend(prefill) {
  if (state?.watch_only) { toast('This is a watch-only address, so it can’t send. Add its master key to use it fully.'); return; }
  // iOS 229 (owner liked the mockup): Quick is the default for everyone; the key moved to v2, so an earlier choice
  // resets once. Standard stays one tap away in the Send screen.
  let layout = 'quick'; try { layout = localStorage.getItem('send.layout.v2') === 'standard' ? 'standard' : 'quick'; } catch { }
  if (layout === 'quick') { showQuickSend(prefill); return; }
  const peer = chat?.startsWith('d:') ? contact(chat.slice(2)) : null;
  const link = prefill && typeof prefill === 'object' && prefill.paymentLink ? prefill : null;
  const address = field('Recipient NOID address', { value: link?.to || peer?.address || '', placeholder: 'o1…' });
  const preset = link ? link.amount : prefill;
  const amount = field('Amount', { placeholder: '0.00', ...(typeof preset === 'string' && preset ? { value: preset } : {}) }); amount.input.inputMode = 'decimal';
  const unitSwitch = sendUnitSwitch(amount.input, () => QuietPlan.schedule(address.input.value.trim(), unitSwitch.noid(), false));
  const button = element('button', { class: 'primary-button', text: 'Review payment ↗', onclick: () => {
    if (unitSwitch.unit() === 'USD' && !unitSwitch.noid()) { toast(priceFresh() ? 'Type a dollar amount (up to 2 decimals).' : 'No USD price right now: switch to NOID'); return; }
    reviewPayment(address.input.value.trim(), unitSwitch.noid(), '', button); } });
  for (const input of [address.input, amount.input]) input.addEventListener('input', () => QuietPlan.schedule(address.input.value.trim(), unitSwitch.noid(), false));
  const book = element('button', { class: 'text-button', id: 'send-address-book', text: 'Address book', onclick: () => AddressBook.show((to) => showSend({ paymentLink: true, to, amount: unitSwitch.noid() })) });
  const quickLayout = element('button', { class: 'text-button', id: 'send-quick-layout', text: 'Quick layout', onclick: () => { try { localStorage.setItem('send.layout.v2', 'quick'); } catch { } $('modal').close(); showSend({ paymentLink: true, to: address.input.value.trim(), amount: unitSwitch.noid() }); } });
  modal('Send NOID.', [element('button', { class: 'text-button', id: 'send-tap-standard', text: 'Tap to pay ↗', onclick: showTapPay }), ...blockedNotices(), scannedField('address', address, null, null, amount.input), NoidNameUI.panel(address.input, (holder) => { address.input.value = holder; address.input.dispatchEvent(new Event('input')); }), book, element('div', { class: 'send-amount-row' }, amount.label, unitSwitch.node), unitSwitch.line, element('p', { text: state.connection?.online ? 'Exact fee shown before you approve.' : 'Use the balance last checked on this phone. A nearby person can carry your payment to the network.' }), button, quickLayout], 'NOID / SEND');
}

/** iOS Quick Send: choose a person, then an amount. Same review and confirmation as Standard Send (reviewPayment). */
async function showQuickSend(prefill) {
  await AddressBook.ensure();
  const book = AddressBook.cached();
  const peer = chat?.startsWith('d:') ? contact(chat.slice(2)) : null;
  const link = prefill && typeof prefill === 'object' && prefill.paymentLink ? prefill : null;
  const preset = link ? link.amount : typeof prefill === 'string' ? prefill : '';
  const own = state.profile?.address;
  const valid = (a) => /^o1[0-9a-z]{20,126}$/.test(a || '') && a !== own;
  const people = new Map();
  for (const c of state.contacts || []) if (valid(c.address)) people.set(c.address, { name: c.name, id: c.id });
  const recent = [];
  for (const p of [...(state.prepared_payments || [])].reverse()) if (valid(p.to) && !recent.includes(p.to)) recent.push(p.to);
  const saved = new Map((book.entries || []).filter(e => valid(e.address)).map(e => [e.address, e]));
  const nameOf = (a) => people.get(a)?.name || saved.get(a)?.name || `${a.slice(0, 9)}…${a.slice(-6)}`;
  const avatarOf = (a) => { const c = people.get(a); if (c) return WarriorAvatar.node(c.id, c.name); const e = saved.get(a); return e ? contactIconView(e.name, e.icon, 46) : personAvatar(''); };
  const address = field('Enter a receiving address', { value: link?.to || peer?.address || '', placeholder: 'o1…' });
  address.input.autocapitalize = 'off'; address.input.spellcheck = false; address.input.classList.add('mono-input');
  const chosen = element('div', { class: 'quick-chosen', id: 'quick-chosen' });
  const strips = [];
  const strip = (list) => { const row = element('div', { class: 'quick-people', role: 'list' }, ...list.slice(0, 20).map((a) => element('button', { class: 'quick-person', role: 'listitem', 'data-address': a, 'aria-label': `Send to ${nameOf(a)}, ${a}`, onclick: () => { address.input.value = a; update(); } }, avatarOf(a), element('small', { text: nameOf(a) })))); strips.push(row); return row; };
  let editing = false;
  function update() {
    const a = address.input.value.trim();
    for (const row of strips) for (const b of row.children) b.classList.toggle('active', b.dataset.address === a);
    // iOS 229: a compact card (name, the address's start and end, a check and Change). Review shows the full address.
    if (valid(a) && !editing) chosen.replaceChildren(avatarOf(a), element('span', { class: 'row-text' }, element('strong', { text: nameOf(a) }), element('small', { class: 'mono', id: 'quick-short-address', text: `${a.slice(0, 9)}…${a.slice(-6)}` })),
      element('button', { class: 'text-button', id: 'quick-change', text: 'Change', onclick: () => { editing = true; update(); address.input.focus(); } }),
      element('span', { class: 'quick-check', 'aria-hidden': 'true' }, icon('check')),
      element('button', { class: 'text-button', id: 'quick-save', text: 'Save', onclick: () => AddressBook.save(a, people.get(a)?.id || '', () => showQuickSend({ paymentLink: true, to: a, amount: unitSwitch.noid() })) }));
    else chosen.replaceChildren(a && !valid(a) && !NoidNameUI.typedName(a) ? element('small', { class: 'orange', text: 'Enter a valid o1… address.' }) : a && NoidNameUI.typedName(a) ? element('small', { text: 'A NOID name: look it up below.' }) : editing ? element('small', { text: 'Edit the address, then tap Done.' }) : element('small', { text: 'Choose a person below, scan a QR code or paste an address.' }),
      editing && valid(a) ? element('button', { class: 'text-button', id: 'quick-done', text: 'Done', onclick: () => { editing = false; update(); } }) : '');
    address.label.hidden = valid(a) && !editing;
  }
  address.input.addEventListener('input', update);
  address.input.addEventListener('change', () => { if (valid(address.input.value.trim())) { editing = false; update(); } });
  const scanField = scannedField('address', address, null, null, () => amount.input), scan = scanField.querySelector('.scan-trigger');
  scan.classList.add('outline-button', 'quick-scan'); scan.setAttribute('aria-label', 'Scan a NOID address');
  const paste = element('button', { class: 'outline-button quick-paste', type: 'button', onclick: () => run(paste, async () => { const pasted = await native('paste_address'); if (pasted.amount) unitSwitch.toNoid(); address.input.value = pasted.address; if (pasted.amount && /^\d+(\.\d{1,6})?$/.test(pasted.amount)) amount.input.value = pasted.amount; update(); }) }, icon('copy'), 'Paste');
  const amount = field('Amount', { placeholder: '0', ...(preset ? { value: preset } : {}) }); amount.input.inputMode = 'decimal'; amount.input.classList.add('quick-amount');
  const unitSwitch = sendUnitSwitch(amount.input, () => planQuietly());
  // iOS 38/237 #18: percentages are of what's available now (coins no pending payment uses).
  const spendable = spendableCoins();
  const balance = state.chain?.height ? (spendable != null && pendingForBalance().length ? formatMicronoid(spendable).replace(/,/g, '') : state.chain.balance) : '';
  // iOS 229: one row of 25% / 50% / 75% / Max. Max reads as what it sends: everything spendable minus the fee.
  let sendMax = false;
  const maxView = element('div', { class: 'quick-max', id: 'quick-max', hidden: true }, element('strong', { text: 'Max' }),
    element('small', { text: 'Everything spendable minus the fee · tap to type an amount' }));
  maxView.addEventListener('click', () => setMax(false));
  const percentButtons = [];
  function setMax(on) {
    sendMax = on; maxView.hidden = !on; amount.label.hidden = on;
    percentButtons.forEach(b => b.classList.toggle('active', on && b.dataset.max === '1'));
    if (on) unitSwitch.toNoid(); // Max is in NOID
    if (!on) { amount.input.value = ''; amount.input.focus(); }
    QuietPlan.schedule(address.input.value.trim(), unitSwitch.noid(), sendMax);
  }
  const percent = (p) => { const b = element('button', { class: 'outline-button', text: `${p}%`, onclick: () => {
    setMax(false); unitSwitch.toNoid();
    const [whole, fraction = ''] = String(balance).replace(/,/g, '').split('.');
    try { amount.input.value = formatMicronoid(BigInt(whole + fraction.padEnd(6, '0').slice(0, 6)) * BigInt(p) / 100n).replace(/,/g, ''); } catch { }
  } }); b.disabled = !balance; percentButtons.push(b); return b; };
  const maxButton = element('button', { class: 'outline-button', id: 'quick-max-button', 'data-max': '1', text: 'Max', onclick: () => setMax(true) }); maxButton.disabled = !balance; percentButtons.push(maxButton);
  const button = element('button', { class: 'primary-button', text: 'Review payment ↗', onclick: () => {
    if (!sendMax && unitSwitch.unit() === 'USD' && !unitSwitch.noid()) { toast(priceFresh() ? 'Type a dollar amount (up to 2 decimals).' : 'No USD price right now: switch to NOID'); return; }
    reviewPayment(address.input.value.trim(), unitSwitch.noid(), '', button, undefined, '', sendMax); } });
  function planQuietly() { QuietPlan.schedule(address.input.value.trim(), unitSwitch.noid(), sendMax); }
  address.input.addEventListener('input', planQuietly); amount.input.addEventListener('input', planQuietly);
  for (const b of percentButtons) b.addEventListener('click', planQuietly);
  // One "Confirming · N" list above Review: Available to send, then one line per transfer (iOS 229).
  const confirming = pendingForBalance();
  const confirmingList = confirming.length ? element('section', { class: 'quick-panel', id: 'quick-confirming' }, element('strong', { text: `Confirming · ${confirming.length}` }),
    element('div', { class: 'review-row' }, element('span', { text: 'Available to send' }), element('strong', { text: $('available-row')?.querySelector('strong')?.textContent || `${balance} NOID` })),
    ...confirming.slice(0, 6).map(p => element('div', { class: 'review-row' }, element('span', { text: `To ${p.to ? `${p.to.slice(0, 9)}…${p.to.slice(-6)}` : '—'}` }), element('strong', { text: `−${p.amount} NOID` })))) : '';
  const nodes = [...blockedNotices(), element('div', { class: 'quick-entry' }, scan, paste)];
  if (recent.length) nodes.push(element('h3', { class: 'quick-title', text: 'Recent recipients' }), strip(recent));
  // iOS Quick Send: favourites first, then categories (when grouped), then saved addresses.
  const grouped = AddressBook.groupInSend(), categoryNames = new Set((book.categories || []).map(c => c.name));
  const inCategory = (a) => grouped && categoryNames.has(saved.get(a)?.category || '');
  const pick = (address) => { $('modal').close(); showQuickSend({ paymentLink: true, to: address, amount: unitSwitch.noid() }); };
  nodes.push(element('div', { class: 'quick-head' }, element('h3', { class: 'quick-title', text: 'Connected contacts' }),
    element('button', { class: 'text-button', id: 'quick-all-contacts', text: 'All contacts', onclick: () => showConnectedContacts((c) => pick(c.address)) })));
  const contactList = Favorites.sort((state.contacts || []).filter(c => valid(c.address) && !inCategory(c.address)));
  nodes.push(contactList.length ? strip(contactList.map(c => c.address)) : element('p', { class: 'card-note', text: 'Your connected chat contacts appear here.' }));
  if (grouped) for (const c of book.categories || []) {
    const list = [...saved.values()].filter(e => e.category === c.name).map(e => e.address);
    if (list.length) nodes.push(element('div', { class: 'quick-head' }, contactIconView(c.name, c.icon, 27), element('h3', { class: 'quick-title', text: c.name })), strip(list));
  }
  if (saved.size) {
    nodes.push(element('div', { class: 'quick-head' }, element('h3', { class: 'quick-title', text: 'Saved addresses' }),
      element('button', { class: 'text-button', id: 'quick-categories', text: grouped ? 'Categories on' : 'Categories off', onclick: () => { try { localStorage.setItem('send.contactCategoriesVisible', grouped ? '0' : '1'); } catch { } $('modal').close(); showQuickSend({ paymentLink: true, to: address.input.value.trim(), amount: unitSwitch.noid() }); } }),
      element('button', { class: 'text-button', id: 'quick-address-book', text: 'Address book', onclick: () => AddressBook.show(pick) })));
    nodes.push(strip([...saved.values()].filter(e => !inCategory(e.address)).map(e => e.address)));
  }
  const standard = element('button', { class: 'text-button', id: 'quick-standard', text: 'Standard layout', onclick: () => { try { localStorage.setItem('send.layout.v2', 'standard'); } catch { } $('modal').close(); showSend({ paymentLink: true, to: address.input.value.trim(), amount: unitSwitch.noid() }); } });
  const namePanel = NoidNameUI.panel(address.input, (holder) => { address.input.value = holder; editing = false; address.input.dispatchEvent(new Event('input')); });
  nodes.push(element('section', { class: 'quick-panel' }, element('strong', { text: 'To' }), chosen, address.label, namePanel),
    element('section', { class: 'quick-panel quick-amount-panel' }, element('div', { class: 'send-amount-row' }, amount.label, unitSwitch.node), unitSwitch.line, maxView,
      element('div', { class: 'quick-percent' }, percent(25), percent(50), percent(75), maxButton),
      element('small', { class: 'card-note', text: balance ? `${balance} NOID verified on this phone` : 'Balance awaiting verification' }),
      element('small', { class: 'card-note', id: 'quick-fee', text: 'Network fee: shown exactly on Review, before you approve.' })),
    confirmingList,
    element('p', { class: 'card-note', text: 'To send tokens or NFTs, open them in the NFTs tab.' }), button, standard);
  nodes.push(element('button', { class: 'text-button', id: 'send-tap', text: 'Tap to pay ↗', onclick: showTapPay }));
  modal('Send', nodes, 'SEND');
  update();
}

/** iOS 230 "plan quietly while typing": 0.7 s after the last change on Send, plan once from this phone's saved verified
 *  data only (use_cached). Never while a chain check runs (it is never paused or cancelled for this) and no step text.
 *  Review reuses the plan only if wallet, recipient, amount or Max, pending count and verified block all match and it
 *  is under 20 s old. The final check before signing is unchanged. */
const QuietPlan = (() => {
  let cached = null, inflight = null, timer = 0;
  const pending = () => (state?.prepared_payments || []).filter(p => { try { return sendOutcome(p).tag === 'pending'; } catch { return false; } }).length;
  const keyOf = (address, amount, max) => JSON.stringify([state?.profile?.address || '', address, max ? 'max' : String(amount).trim().replace(',', '.'), pending(), Number(state?.chain?.height || 0)]);
  const ready = () => !!state?.chain?.height && !state.chain.running && state?.connection?.online !== false && !state.watch_only && !state.offline;
  function schedule(address, amount, max) {
    clearTimeout(timer);
    timer = setTimeout(() => {
      if (!ready() || inflight || !/^o1[0-9a-z]{20,126}$/.test(address)) return;
      let args;
      try { args = { address, ...(max ? { send_max: true } : { amount: paymentAmount(amount) }), allow_max: true, invoice_id: '', chat: chat?.startsWith('d:') ? chat : '', use_cached: true, replaces_txid: '' }; } catch { return; }
      const key = keyOf(address, amount, max);
      if (cached?.key === key && Date.now() - cached.at < 20000) return;
      const run = native('payment_preview', args).then(review => { cached = { key, review, at: Date.now() }; }).catch(() => { }).finally(() => { inflight = null; });
      inflight = { key, run };
    }, 700);
  }
  /** The matching quiet plan, or null. Waits for one in flight first, so Review never collides with it. */
  async function take(address, amount, max) {
    clearTimeout(timer);
    if (inflight) await inflight.run;
    const hit = cached && cached.key === keyOf(address, amount, max) && Date.now() - cached.at < 20000 ? cached.review : null;
    cached = null;
    return hit;
  }
  return { schedule, take, clear: () => { clearTimeout(timer); cached = null; } };
})();

/** Mesh chain refresh (iOS 68): an offline phone whose saved balance is from an earlier payment period asks a nearby
 *  online phone for a newer verified chain point and fresh proofs of its coins, over Bluetooth. This phone checks it all
 *  with the same verifier as a peer download and keeps its old data if anything is wrong. */
const MeshUI = (() => {
  let asked = false;
  const offers = (message = '') => /too old for an offline payment|earlier payment period/i.test(String(message)) && !state?.paranoid_mode && !state?.watch_only && state?.cold?.role !== 'signer';
  function draw() {
    const mesh = state?.mesh || {}, done = !!mesh.refreshed_height && !mesh.requesting;
    const stop = () => run(null, async () => { asked = false; $('modal').close(); state = await native('mesh_request_stop'); render(); });
    const nodes = [];
    if (state?.paranoid_mode) nodes.push(element('p', { class: 'mining-note orange', text: 'Off in Parano1d mode: the nearby phone would look up this wallet’s coins through a server.' }));
    else if (!asked && !mesh.requesting && !done) {
      nodes.push(settingsRow({ icon: 'shield-check', title: 'Checked on this phone', detail: 'The nearby phone only carries the data. This phone verifies it exactly like a download from mainnet peers, and keeps its old data if anything is wrong.' }),
        settingsRow({ icon: 'eye', title: 'What the nearby phone learns', detail: 'This wallet’s public address. It looks up the coins through Parano1d World nodes, which also see the address. No keys leave this phone.' }),
        element('button', { class: 'primary-button', id: 'mesh-ask', text: 'Ask a nearby phone ↗', onclick: e => run(e.currentTarget, async () => { asked = true; state = await native('mesh_request_start'); render(); draw(); }) }),
        element('p', { class: 'card-note', text: 'The other phone needs internet, this app, and “Help nearby phones refresh” turned on. Bluetooth can stay on in Airplane Mode.' }));
    } else {
      const progress = Math.max(0, Math.min(100, Number(mesh.progress) || 0));
      nodes.push(element('div', { class: 'mesh-hero', id: 'mesh-status' }, icon(done ? 'check' : 'nearby'), element('strong', { text: mesh.state || 'Starting Bluetooth…' }),
          progress > 0 && !done ? element('div', { class: 'mesh-progress', role: 'progressbar', 'aria-valuenow': String(progress) }, element('span', { style: `width:${progress}%` })) : '',
          done ? element('small', { id: 'mesh-done', text: `Verified block ${Number(mesh.refreshed_height).toLocaleString()}. You can send offline again.` }) : '',
          mesh.failure ? element('small', { class: 'orange', id: 'mesh-failure', text: mesh.failure }) : ''),
        element('button', { class: done ? 'primary-button' : 'outline-button', id: 'mesh-stop', text: done ? 'Done' : 'Stop', onclick: stop }));
    }
    modal('Refresh through a nearby phone.', nodes, 'NEARBY REFRESH');
  }
  function show() { asked = !!state?.mesh?.requesting; draw(); }
  return Object.freeze({ offers, show, draw });
})();

/** Tap to pay over Bluetooth (owner, 5 Dec). The receiver offers a request; the payer holds the phones together, reviews
 *  and approves as usual. Bluetooth hands the signed payment over; it is "not confirmed" until it reaches the network.
 *  iOS 73 (owner, 7 Dec: "tap to pay and get paid by tap should live together under separate tabs … make them look
 *  really nice"): one Tap to pay screen with a Pay / Get paid switch; only one side runs at a time, so Bluetooth never
 *  scans and advertises together. iOS 75: Send-style amount entry, an optional amount on Pay ("Approve and tap" holds a
 *  fresh approval for 60 seconds), "any amount" requests on Get paid, and calmer wording. */
let tapView = null;
function tapStatus(e) { return e?.status || (e?.submitted ? 'sent' : 'waiting'); }
/** Owner 20:31 CT: online, a tap payment gets 1 minute to reach the network; offline it says so at once. */
function tapLabel(e) {
  const status = tapStatus(e), online = !state?.offline_mode && !!state?.connection?.online;
  if (status === 'confirmed') return e.note && /refund/.test(e.note) ? e.note : 'Confirmed';
  if (status === 'failed') return 'Not accepted. Ask the payer to pay again.';
  if (status === 'sent') return 'Sent to the network · not confirmed yet';
  return online ? 'Sending to the network… (about a minute at most)' : 'Offline: not sent yet. It keeps trying for 3 hours. Don’t hand over goods until it’s sent.';
}
const TAP_PILL = { sent: 'Sent', confirmed: 'Confirmed', failed: 'Not accepted' };
function tapPill(status) { return element('span', { class: `tap-pill ${status}`, 'data-status': status, text: TAP_PILL[status] || 'Waiting' }); }
/** iOS 69/73: tap payments this phone received in the last 3 days, each with a state pill. */
function tapHistory() {
  const list = (state?.tap_received || []).filter(e => e?.txid).slice(-10).reverse();
  if (!list.length) return '';
  return element('div', { class: 'tap-history', id: 'tap-history' }, element('strong', { text: 'Recent tap payments' }), ...list.map(e => {
    const status = tapStatus(e);
    let amount = ''; try { amount = `${formatMicronoid(BigInt(e.amount_micronoid))} NOID`; } catch { }
    const time = e.received_ms ? new Date(Number(e.received_ms)).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }) : '';
    return element('div', { class: `tap-history-row ${status}`, 'data-status': status }, icon(status === 'confirmed' ? 'check' : status === 'failed' ? 'close' : 'clock'),
      element('span', { class: 'row-text' }, element('strong', { text: amount }), tapPill(status), element('small', { text: tapLabel(e) }), e.note ? element('small', { class: status === 'confirmed' ? 'mint' : 'red', text: e.note }) : ''),
      element('small', { class: 'tap-history-time', text: time }));
  }));
}
/** Soft rings spreading from the Bluetooth mark while this phone looks for the other one (still with Reduce Motion). */
function tapPulse(active) {
  return element('div', { class: `tap-pulse${active ? ' active' : ''}`, 'aria-hidden': 'true' }, element('span'), element('span'), element('span'), element('div', { class: 'tap-pulse-core' }, icon('nearby')));
}
/** The 4-digit match code, one large box per digit. */
function tapCode(code) {
  const digits = String(code || '').split('');
  return element('div', { class: 'tap-code', id: 'tap-code', role: 'group', 'aria-label': `Match this code ${digits.join(' ')}` }, element('small', { text: 'Match this code' }),
    element('div', { class: 'tap-code-boxes', 'aria-hidden': 'true' }, ...digits.map(d => element('span', { text: d }))));
}
/** Received → Sent → Confirmed; the last step turns into a red "Not accepted" on failure. */
function tapSteps(status) {
  const failed = status === 'failed', reached = { sent: 2, confirmed: 3 }[status] || 1;
  const step = (title, done, bad) => element('div', { class: `tap-step${done ? ' done' : ''}${bad ? ' bad' : ''}` }, icon(bad ? 'close' : 'check'), element('small', { text: title }));
  const line = (on) => element('span', { class: `tap-step-line${on ? ' on' : ''}` });
  return element('div', { class: 'tap-steps', id: 'tap-steps', 'data-status': status }, step('Received', true, false), line(reached >= 2),
    step('Sent', reached >= 2, false), line(reached >= 3 || failed), step(failed ? 'Not accepted' : 'Confirmed', reached >= 3, failed));
}
/** The amount a request leaves to the payer is sent as "0" ("any amount"). */
function tapAnyAmount(request) { try { return microNoid(String(request?.amount || '')) === 0n; } catch { return false; } }

/** Opens Tap to pay on one side ('pay' or 'receive'). */
function showTapHub(side = 'pay') {
  if (state?.watch_only) { toast('This is a watch-only address, so it can’t send or receive by tap.'); return; }
  const hub = { side, approvalTimer: 0, tipTimer: 0, showTip: false };
  const body = element('div', { class: 'tap-body', id: 'tap-body' });
  const seg = (value, label) => element('button', { type: 'button', 'data-side': value, id: `tap-side-${value}`, text: label, onclick: () => { if (hub.side !== value) switchTo(value); } });
  const picker = element('div', { class: 'segmented tap-sides', id: 'tap-sides', role: 'group', 'aria-label': 'Tap to pay' }, seg('pay', 'Pay'), seg('receive', 'Get paid'));
  const paintPicker = () => { for (const b of picker.children) { const on = b.dataset.side === hub.side; b.classList.toggle('active', on); b.setAttribute('aria-pressed', String(on)); } };
  function close() {
    clearInterval(hub.approvalTimer); clearTimeout(hub.tipTimer); tapView = null;
    native('tap_approval_cancel').catch(() => { }); native('tap_stop').then(s => { state = s; render(); }).catch(() => { });
  }
  async function switchTo(value) {
    hub.side = value; paintPicker(); clearInterval(hub.approvalTimer); clearTimeout(hub.tipTimer);
    try { state = await native('tap_approval_cancel'); } catch { }
    try { state = await native('tap_stop'); } catch { }
    if (value === 'pay') payScreen(); else receiveScreen();
  }

  // ---- Get paid
  function receiveScreen() {
    const entry = AmountEntry.create({ mode: 'receive', placeholder: 'Any', label: 'Amount to receive', id: 'tap-receive-amount', note: { limit: 40, id: 'tap-receive-note' } });
    const foot = element('p', { class: 'card-note', id: 'tap-receive-foot' });
    const paintFoot = () => { foot.textContent = entry.input.value.trim() ? 'Works without internet. The other phone pays over Bluetooth; the payment counts once it’s in a block.' : 'Leave the amount empty to receive any amount: the payer chooses it. Works without internet; the payment counts once it’s in a block.'; };
    entry.input.addEventListener('input', paintFoot); paintFoot();
    const ask = element('button', { class: 'primary-button', id: 'tap-receive-start', text: 'Ask to be paid', onclick: () => run(ask, async () => {
      const typed = entry.input.value.trim();
      let amount = '0';
      if (typed) { amount = paymentAmount(typed); if (microNoid(amount) <= 0n) throw new Error('Enter an amount above zero, or leave it empty for any amount.'); }
      state = await native('tap_receive_start', { amount, note: entry.note.value.trim() }); render(); receiveActive();
    }) });
    body.replaceChildren(element('section', { class: 'quick-panel tap-panel' }, entry.node, ask, foot), tapHistory());
    tapView = null;
  }
  function receiveActive() {
    const parts = { pulse: tapPulse(true), amount: element('strong', { class: 'tap-amount', id: 'tap-amount' }), note: element('small', { class: 'tap-note-line' }),
      code: element('div'), status: element('p', { class: 'tap-status', id: 'tap-status' }), live: element('div', { class: 'tap-live', id: 'tap-live' }) };
    const done = element('button', { class: 'outline-button', id: 'tap-receive-stop', text: 'Cancel', onclick: () => run(null, async () => { state = await native('tap_stop'); render(); receiveScreen(); }) });
    body.replaceChildren(element('section', { class: 'quick-panel tap-panel tap-hero' }, parts.pulse, parts.amount, parts.note, parts.code, parts.status, parts.live),
      element('p', { class: 'card-note', text: 'Ask the other person to check that this code matches their screen before they approve.' }), done);
    let drawnCode = '';
    const draw = () => {
      const tap = state?.tap || {}, request = tap.request || {};
      if (tap.mode !== 'receive' && !tap.received) return;
      const got = !!tap.received, last = (state?.tap_received || []).filter(e => e?.txid).at(-1);
      const entryNow = got && last ? last : null, status = entryNow ? tapStatus(entryNow) : 'waiting';
      parts.pulse.hidden = got;
      let paid = ''; try { if (entryNow) paid = `${formatMicronoid(BigInt(entryNow.amount_micronoid)).replace(/\.?0+$/, '')} NOID`; } catch { }
      parts.amount.textContent = tapAnyAmount(request) ? (paid || 'Ready to receive any amount') : `${request.amount || ''} NOID`;
      parts.amount.classList.toggle('long', parts.amount.textContent.length > 14);
      parts.note.textContent = request.name || ''; parts.note.hidden = !request.name;
      if (tap.code && tap.code !== drawnCode) { drawnCode = tap.code; parts.code.replaceChildren(tapCode(tap.code)); }
      parts.status.hidden = got; parts.status.replaceChildren(icon('nearby'), document.createTextNode(tap.status || 'Starting Bluetooth…'));
      if (got) {
        const offline = !!state?.offline_mode || !state?.connection?.online;
        const bad = status === 'failed' || status === 'waiting' && offline;
        parts.live.replaceChildren(tapSteps(status), element('p', { class: `tap-now ${status}${bad ? ' bad' : ''}`, id: 'tap-now', 'data-status': status, text: entryNow ? tapLabel(entryNow) : 'Received over Bluetooth · not confirmed.' }),
          element('small', { class: 'card-note', text: 'Not in your balance until the network confirms it.' }));
        done.textContent = 'Done'; done.className = 'primary-button';
        $('modal-title').textContent = status === 'failed' ? 'Not accepted.' : 'Paid by tap.';
      } else { parts.live.replaceChildren(); done.textContent = 'Cancel'; done.className = 'outline-button'; $('modal-title').textContent = 'Tap to pay'; }
      done.onclick = () => run(null, async () => { state = await native('tap_stop'); render(); receiveScreen(); });
    };
    tapView = draw; draw();
  }

  // ---- Pay
  function payScreen() {
    const entry = AmountEntry.create({ mode: 'pay', label: 'Amount to pay', id: 'tap-pay-amount' });
    const approveRow = element('div', { class: 'tap-approval', id: 'tap-approval' });
    const top = element('section', { class: 'quick-panel tap-panel', id: 'tap-pay-entry' }, entry.node, approveRow,
      element('p', { class: 'card-note', text: 'Optional. Leave it empty to pay what they ask. Approving holds this amount for 60 seconds; you still match the code and tap Send.' }));
    const pulse = tapPulse(true), headline = element('p', { class: 'tap-lead', id: 'tap-status' }), tip = element('p', { class: 'card-note', id: 'tap-tip', text: 'If AirDrop opens, hold the phones back to back.' });
    const scan = element('section', { class: 'quick-panel tap-panel tap-hero' }, pulse, headline, tip);
    const found = element('div', { id: 'tap-found' });
    const cancel = element('button', { class: 'outline-button', id: 'tap-pay-stop', text: 'Cancel', onclick: () => { close(); $('modal').close(); } });
    body.replaceChildren(top, scan, found, cancel);
    tip.hidden = true; hub.showTip = false; clearTimeout(hub.tipTimer);
    hub.tipTimer = setTimeout(() => { hub.showTip = true; draw(); }, 8000);
    const typedMicro = () => { try { const m = microNoid(paymentAmount(entry.input.value)); return m > 0n ? m : null; } catch { return null; } };
    const approval = () => { const a = state?.tap_approval; return a && Number(a.expires_ms) > Date.now() ? a : null; };
    function paintApproval() {
      const a = approval();
      entry.input.disabled = !!a;
      if (a) {
        const left = Math.max(0, Math.ceil((Number(a.expires_ms) - Date.now()) / 1000));
        approveRow.replaceChildren(element('p', { class: 'tap-approved mint', id: 'tap-approved' }, icon('check'), document.createTextNode(`Approved for ${left} seconds · hold the phones close together`)),
          element('button', { class: 'text-button', id: 'tap-approval-cancel', text: 'Cancel approval', onclick: () => run(null, async () => { state = await native('tap_approval_cancel'); render(); paintApproval(); }) }));
      } else {
        const approve = element('button', { class: 'primary-button', id: 'tap-approve', text: 'Approve and tap', onclick: () => run(approve, async () => {
          const m = typedMicro(); if (!m) throw new Error('Enter an amount to approve.');
          state = await native('tap_approve', { amount: formatMicronoid(m) }); render(); paintApproval();
        }) });
        approve.disabled = !typedMicro();
        entry.input.oninput = () => { approve.disabled = !typedMicro(); };
        approveRow.replaceChildren(approve);
      }
    }
    clearInterval(hub.approvalTimer);
    hub.approvalTimer = setInterval(() => { if (!$('modal').open || hub.side !== 'pay') return; const had = state?.tap_approval; paintApproval(); if (had && !approval()) native('tap_approval_cancel').then(s => { state = s; }).catch(() => { }); }, 1000);
    paintApproval();
    let drawnRequest = '', inline = null;
    /** What this payment sends: the request's amount, or the payer's own when the request leaves it open. */
    const payAmount = (request) => {
      if (!tapAnyAmount(request)) return request.amount;
      const m = typedMicro() || (inline ? (() => { try { const v = microNoid(paymentAmount(inline.input.value)); return v > 0n ? v : null; } catch { return null; } })() : null);
      return m ? formatMicronoid(m).replace(/\.?0+$/, '') : null;
    };
    const covered = (request) => { const a = approval(), shown = payAmount(request); try { return !!(a && shown && microNoid(shown).toString() === String(a.amount_micronoid)); } catch { return false; } };
    function draw() {
      const tap = state?.tap || {}, request = tap.found;
      const delivered = !!tap.delivered;
      top.hidden = !!request || delivered;
      pulse.classList.toggle('active', !request && !delivered);
      if (delivered) pulse.replaceChildren(element('div', { class: 'sheet-done' }, Payments.drawnCheck()));
      headline.textContent = tap.status || 'Starting Bluetooth…';
      tip.hidden = !(hub.showTip && !request && !delivered);
      if (!request || delivered) { found.replaceChildren(); drawnRequest = ''; inline = null; return; }
      const key = `${request.request_id}|${request.amount}|${!!approval()}`;
      if (key === drawnRequest) return;
      drawnRequest = key;
      const shown = payAmount(request);
      if (tapAnyAmount(request) && !shown) inline = AmountEntry.create({ mode: 'pay', label: 'Amount to pay', id: 'tap-pay-inline' });
      const review = element('button', { class: 'primary-button', id: 'tap-review' });
      const paintReview = () => { const ok = !!payAmount(request); review.disabled = !ok; review.textContent = covered(request) ? 'Send' : 'Review payment'; };
      if (inline) inline.input.addEventListener('input', paintReview);
      const mismatch = approval() && !covered(request) && !tapAnyAmount(request)
        ? element('p', { class: 'card-note orange', id: 'tap-mismatch', text: `They asked for ${request.amount} NOID, not the amount you approved. Review it before paying.` }) : '';
      review.onclick = () => {
        const amount = payAmount(request); if (!amount) return;
        tapView = tapPayAfterApproval; $('modal').close();
        reviewPayment(request.address, amount, '', null, undefined, '', false, { name: request.name, code: tap.code, approved: covered(request) });
      };
      paintReview();
      found.replaceChildren(element('section', { class: 'quick-panel tap-panel tap-hero', id: 'tap-request' }, element('small', { class: 'eyebrow', text: 'Payment request' }),
        shown ? element('strong', { class: 'tap-amount', id: 'tap-amount', text: `${shown} NOID` }) : element('strong', { class: 'tap-any', text: 'They didn’t set an amount' }),
        inline ? inline.node : '', request.name ? element('small', { class: 'tap-note-line', text: `To ${request.name}` }) : '', tapCode(tap.code),
        element('small', { class: 'mono tap-address', text: request.address }), mismatch, review,
        element('p', { class: 'card-note', text: covered(request) ? 'Check the code matches their screen. Send shows the fee; your earlier approval covers it.' : 'Check the code matches their screen. You’ll see the fee and approve with your fingerprint or app code.' })));
    }
    tapView = draw;
    run(null, async () => { state = await native('tap_pay_start'); render(); draw(); });
    draw();
  }

  modal('Tap to pay', [picker, body], 'TAP TO PAY');
  paintPicker();
  $('modal').addEventListener('close', function onClose() { $('modal').removeEventListener('close', onClose); if (tapView !== tapPayAfterApproval) close(); });
  if (side === 'pay') payScreen(); else receiveScreen();
}
function showTapPay() { showTapHub('pay'); }
function showTapReceive() { showTapHub('receive'); }
/** After approval: the hand-over status, then back to Home. */
function tapPayAfterApproval() {
  const tap = state?.tap || {}, status = $('tap-status'); if (!status) return;
  status.replaceChildren(icon('nearby'), document.createTextNode(tap.status || ''));
  if (tap.delivered) { tapView = null; native('tap_stop').catch(() => { }); }
}
/** 18 Dec (Parano1d Names, called NOID Names until 20 Dec; as iOS 116/122): send to a typed @name. The website's resolver is only a pointer; the phone fills in
 *  the address only after its own verified State shows the holder holding that name's NFT. Never sells names. */
var NoidNameUI = (() => {
  // 20 Dec (Parano1d Names, new collection): names checked in the retired NOID Names collection are forgotten once.
  const VERIFIED = 'names.verified.v2', PAID = 'names.paid.v2';
  try { localStorage.removeItem('names.verified.v1'); localStorage.removeItem('names.paid.v1'); } catch { }
  const read = (k) => { try { const v = JSON.parse(localStorage.getItem(k) || '{}'); return v && typeof v === 'object' ? v : {}; } catch { return {}; } };
  const write = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch { } };
  let lastUsed = null;
  function normalize(input) {
    let t = String(input || '').trim().toLowerCase();
    if (t.startsWith('@')) t = t.slice(1);
    return /^[a-z0-9_]{3,20}$/.test(t) && !t.startsWith('_') && !t.endsWith('_') && !t.includes('__') ? t : null;
  }
  function typedName(input) {
    const t = String(input || '').trim();
    if (/^o1[0-9a-z]{58}$/.test(t)) return null;
    if (!t.startsWith('@') && t.toLowerCase().startsWith('o1')) return null;
    return normalize(t);
  }
  function fold(name) {
    return String(name).toLowerCase().replace(/rn/g, 'm').replace(/vv/g, 'w').replace(/cl/g, 'd')
      .replace(/0/g, 'o').replace(/[1i]/g, 'l').replace(/5/g, 's').replace(/8/g, 'b').replace(/_/g, '');
  }
  function remember(name, address) {
    const map = read(VERIFIED);
    for (const k of Object.keys(map)) if (map[k] === name && k !== address) delete map[k]; // the name moved
    map[address] = name;
    const keys = Object.keys(map); if (keys.length > 500) for (const k of keys.slice(0, keys.length - 400)) delete map[k];
    write(VERIFIED, map);
  }
  const nameFor = (address) => (state?.paranoid_mode ? null : read(VERIFIED)[address]) || null;
  const lookalike = (name) => Object.keys(read(PAID)).sort().find(k => k !== name && fold(k) === fold(name)) || null;
  const changedHands = (r) => { const last = read(PAID)[r.name]; return !!last && last !== r.holder; };
  /** After a payment to an address that came from a checked name. */
  function paid(address) {
    if (!lastUsed || lastUsed.holder !== address) return;
    const map = read(PAID); map[lastUsed.name] = address; write(PAID, map);
  }
  /** The panel under the recipient box: "Look up @name", then the confirm card. `use(holder)` fills in the address. */
  function panel(input, use) {
    const box = element('div', { class: 'name-lookup', id: 'name-lookup', hidden: true });
    let result = null, checking = false, problem = '';
    function draw() {
      const name = typedName(input.value);
      box.hidden = !name;
      if (!name) { box.replaceChildren(); return; }
      if (result && result.name === name) { box.replaceChildren(...card(result)); return; }
      const nodes = [];
      if (state?.paranoid_mode) nodes.push(element('small', { class: 'orange', id: 'name-problem', text: 'Name lookups are off in Parano1d mode. Use the address instead.' }));
      else if (checking) nodes.push(element('small', { id: 'name-checking', text: `Checking @${name} on the chain…` }));
      else {
        const go = element('button', { class: 'outline-button', id: 'name-lookup-button', type: 'button', text: `Look up @${name}`, onclick: () => check(name) });
        nodes.push(go, element('small', { class: 'card-note', text: 'Asks parano1dworld.com who holds this name, then this phone checks the chain itself.' }));
      }
      if (problem) nodes.push(element('small', { class: 'orange', id: 'name-problem', text: problem }));
      box.replaceChildren(...nodes);
    }
    async function check(name) {
      checking = true; problem = ''; draw();
      try {
        const r = await native('name_lookup', { name });
        if (typedName(input.value) !== name) return;
        if (r?.checked && r.name === name && /^o1[0-9a-z]{58}$/.test(r.holder || '')) { result = r; remember(r.name, r.holder); }
        else problem = 'Names can’t be looked up right now. Try again shortly.';
      } catch (error) { problem = error.message || String(error); }
      finally { checking = false; draw(); }
    }
    function card(r) {
      const look = lookalike(r.name), own = r.holder === state?.profile?.address;
      const picture = r.picture && /^data:image\/png;base64,/.test(r.picture) ? element('img', { src: r.picture, alt: '' }) : icon('person');
      const out = [element('div', { class: 'name-card', id: 'name-card' },
        withClass(element('span', { class: 'name-art', 'aria-hidden': 'true' }, picture), r.picture ? 'has-art' : 'no-art'),
        element('span', { class: 'row-text' },
          element('strong', { id: 'name-title' }, `@${r.name} `, element('span', { class: 'name-check', 'aria-label': 'Checked on the chain', role: 'img' }, icon('check'))),
          element('small', { class: 'mono', id: 'name-address', text: `${r.holder.slice(0, 9)}…${r.holder.slice(-6)}` }),
          element('small', { id: 'name-since', text: `Name held since block ${Number(r.since_height) > 0 ? Number(r.since_height).toLocaleString('en-US') : '—'}` })))];
      if (look) out.push(element('p', { class: 'danger', id: 'name-lookalike', text: `Careful: this looks like @${look}, a name you paid before. Check every letter.` }));
      if (changedHands(r)) out.push(element('p', { class: 'orange', id: 'name-moved', text: 'This name changed hands since your last payment to it.' }));
      if (own) out.push(element('small', { class: 'orange', id: 'name-own', text: 'This name belongs to this wallet.' }));
      else out.push(element('button', { class: `primary-button${look ? ' danger-fill' : ''}`, id: 'name-use', type: 'button', text: look ? 'It’s the right name, use it' : `Send to @${r.name}`,
        onclick: () => { lastUsed = { name: r.name, holder: r.holder }; use(r.holder); } }));
      return out;
    }
    input.addEventListener('input', () => { problem = ''; draw(); });
    draw();
    return box;
  }
  return { typedName, normalize, fold, panel, nameFor, paid, lookalike, remember };
})();
async function reviewPayment(address, amount, invoiceId, button, useCached = !!state?.chain?.height || !state?.connection?.online, replacesTxid = '', max = false, tap = null) {
  if (NoidNameUI.typedName(address)) { toast('Look up the name first, then tap Send to it.'); return; }
  const twin = address && lookalikeAddress(address);
  if (twin && !confirmedLookalikes.has(address)) { showLookalikeCheck(address, twin, () => reviewPayment(address, amount, invoiceId, null, useCached, replacesTxid, max, tap)); return; }
  if (!max && !replacesTxid) {
    let micro = null; try { micro = microNoid(paymentAmount(amount)).toString(); } catch { }
    const hit = micro && DuplicateSend.match(address, micro);
    if (hit) { DuplicateSend.ask(hit, () => reviewPayment(address, amount, invoiceId, null, useCached, replacesTxid, max, tap)); return; }
  }
  await run(button, async () => {
    if (!max) amount = paymentAmount(amount);
    if (!address) throw new Error('Enter the recipient’s NOID address.');
    // A verified balance of 0 can't pay: say so at once instead of preparing (which can take minutes).
    if (state?.chain?.height && !state.chain.running && /^0(\.0+)?$/.test(String(state.chain.balance ?? ''))) throw new Error('Your verified balance is 0 NOID. After you receive NOID, tap Update balance and try again.');
    toast(useCached ? 'Preparing from your saved balance…' : 'Updating your wallet and preparing the payment…');
    // iOS 229 Max rule: Max sends every coin not held by a pending transfer, minus the fee. From Send, an amount the
    // wallet covers but not together with the fee is planned as Max (Review says so); payment requests pay exactly.
    const quiet = useCached && !invoiceId && !replacesTxid ? await QuietPlan.take(address, amount, max) : (QuietPlan.clear(), null);
    const review = quiet || await native('payment_preview', { address, ...(max ? { send_max: true } : { amount }), allow_max: !invoiceId, invoice_id: invoiceId, chat: chat?.startsWith('d:') ? chat : '', use_cached: useCached, replaces_txid: replacesTxid });
    if (typeof AmountEntry !== 'undefined') AmountEntry.rememberFee(review.fee);
    const maxNote = review.send_max ? element('p', { class: 'card-note', id: 'review-max-note', text: 'Max sends every coin not held by a pending transfer, minus the fee above.' })
      : review.adjusted_to_max ? element('p', { class: 'card-note mint', id: 'review-max-note', text: 'Your amount plus the network fee was more than this wallet can send right now, so this sends the maximum: everything spendable minus the fee.' }) : '';
    // iOS 166: the fee is read from the exact transaction being signed, with ≈ USD and a note when the network is busy.
    // 27 Nov: shown as one step-by-step sheet (website / Desktop Wallet design); same review, wording and approval.
    const validity = element('p', { text: 'Send it soon. If the payment expires before reaching the network, you will need to approve a new one.' });
    if (review.valid_through_height) validity.append(element('details', { class: 'payment-validity-details' }, element('summary', { text: 'Payment timing' }), element('small', { text: `The network can accept this payment through block ${Number(review.valid_through_height).toLocaleString()}.` })));
    // iOS 43/242 #37: a new block between Review and Confirm ("State advanced; synchronize and retry") re-plans at the
    // new block and shows the payment again for confirmation. Nothing is signed without that second confirmation.
    const sendSigned = () => native('payment_send', { review_id: review.review_id }).then(sent => {
      if (!review.send_max) { try { DuplicateSend.record(address, microNoid(review.amount || amount).toString()); } catch { } }
      NoidNameUI?.paid(address);
      return sent;
    }).catch(error => {
      if (/state advanced|synchroni[sz]e and retry|payment epoch changed/i.test(String(error.message))) {
        setTimeout(() => reviewPayment(address, review.send_max ? '' : amount, invoiceId, null, false, replacesTxid, !!review.send_max), 0);
        throw new Error('A new block arrived. Showing the payment again at the new block; nothing was signed.');
      }
      // iOS 68: a saved balance from an earlier payment period can be refreshed through a nearby phone.
      if (MeshUI.offers(error.message)) setTimeout(() => MeshUI.show(), 0);
      throw error;
    });
    // Tap to pay: once approved and signed, the payment is handed to the phone whose request was read.
    const send = !tap ? sendSigned : async () => {
      const sent = await sendSigned();
      try { await native('tap_pay_deliver', { txid: sent.txid }); } catch (error) { sent.tap_error = String(error.message || error); }
      return sent;
    };
    const tapNote = tap ? element('p', { class: 'tap-note' }, icon('nearby'), document.createTextNode(`Paying ${tap.name || 'their phone'} by tap · code ${tap.code}. Check it matches their screen.`)) : '';
    const inChat = !tap && chat?.startsWith('d:');
    const doneItems = (sent) => [
      element('p', { text: sent.offline_saved ? `Payment saved. It sends when you're back online, or over Bluetooth in chat.${Number(sent.send_by_ms) > Date.now() ? ` It has about ${Math.max(1, Math.floor((Number(sent.send_by_ms) - Date.now()) / 60000))} min to reach the network; after that it's cancelled and the coins stay yours.` : ''}` : sent.submitted ? 'Waiting for confirmation. Follow the payment in your wallet or chat.' : sent.delivery_queued ? 'Your payment is saved and is being sent to the network. Follow its status in your wallet or chat.' : state.paranoid_mode ? 'It will confirm after reaching the network. You can share it privately with a connected contact.' : 'It will need to reach the network to confirm. Ask the community to help send it.' }),
      element('button', { class: 'primary-button', text: 'View in wallet', onclick: () => { $('modal').close(); selectTab('wallet'); } }),
      !state.community_paused ? element('button', { class: 'primary-button', text: 'Ask the community to help ↗', onclick: () => sharePrepared(sent.txid) }) : '',
      element('details', { class: 'advanced-settings' }, element('summary', { text: 'Payment details' }), element('div', { class: 'detail', text: sent.txid }))];
    Payments.showSheet(review, { extra: [tapNote, maxNote, validity], send, done: doneItems, home: !tap && !inChat, chat: inChat, tap: !!tap });
  }, 'Preparing…');
}

/** 17 Dec (handoff-all-1217-walletlink-native-apps-and-noid-send §2): a linked site or desktop app asks for a plain NOID
 *  payment (transfer_noid). The wallet's own Send review: who is asking, the full recipient with its name and the
 *  look-alike warning, amount, fee and total; then the recipient's last 4 characters (or the key passphrase), the
 *  per-site limit's own confirmation above 500 NOID, and the fingerprint, screen lock or app code. The phone checks all
 *  of it again before signing, and the site only gets a transaction this phone signed for exactly what it asked. */
const SITE_LIMIT_MICRO = 500000000n;
async function siteNoidReview(request, site, done) {
  let finished = false;
  const finish = txid => { if (finished) return; finished = true; done(txid || null); };
  try {
    if (state?.watch_only) throw new Error('This wallet can’t sign. Import a signing wallet first.');
    if (!state?.backup_saved) throw new Error('Save a backup first, then ask the site again.');
    const to = String(request.recipient || ''), want = BigInt(request.amount_micronoid);
    if (to === state.profile?.address) throw new Error('That is this wallet’s own address.');
    toast('Preparing the payment…');
    const review = await native('payment_preview', { address: to, amount: formatMicronoid(want), allow_max: false, use_cached: !!state?.chain?.height || !state?.connection?.online });
    if (review.to !== to || review.send_max || review.adjusted_to_max || microNoid(review.amount) !== want) throw new Error('The prepared payment differs from the request. Nothing was signed.');
    const need4 = !state?.key_passphrase, over = want > SITE_LIMIT_MICRO, app = /^app:/.test(site.origin || '');
    const last4 = element('input', { type: 'text', id: 'noid-site-last4', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', 'aria-label': 'Last 4 characters of the address' });
    const limit = element('input', { type: 'checkbox', id: 'noid-site-limit' });
    const name = whoName(to), twin = typeof lookalikeAddress === 'function' ? lookalikeAddress(to) : null;
    const send = async () => {
      if (need4 && last4.value.trim().toLowerCase() !== to.slice(-4).toLowerCase()) throw new Error('Type the last 4 characters of the address it goes to.');
      if (over && !limit.checked) throw new Error('This is above the site’s limit of 500 NOID. Confirm the amount first.');
      const sent = await native('payment_send', { review_id: review.review_id, typed_last4: last4.value.trim(), over_limit_confirmed: over && limit.checked });
      finish(sent.txid);
      return sent;
    };
    Payments.showSheet(review, {
      title: 'Check this payment request',
      extra: [
        element('div', { class: 'review-row', id: 'noid-site' }, element('span', { text: 'Requested by' }), element('strong', { text: site.host })),
        element('p', { class: 'card-note danger', id: 'noid-site-warning', text: app ? 'A desktop app asked for this payment. Its name comes from the app itself and isn’t checked by a browser. Only approve if you opened this app yourself and asked for it just now.'
          : 'A website asked for this payment. Only approve if you asked for it on that site yourself, just now. A link someone sent you can show any site’s name.' }),
        name && name !== shortAddr(to) ? element('div', { class: 'review-row', id: 'noid-site-name' }, element('span', { text: 'Recipient' }), element('strong', { text: name })) : '',
        element('div', { class: 'review-row column', id: 'noid-site-to' }, element('span', { text: 'Full address' }), element('span', { class: 'addr' }, highlightedAddress(to))),
        twin ? element('p', { class: 'card-note danger', id: 'noid-site-lookalike', text: `This address looks like ${whoName(twin)} but is different. Check every character.` }) : '',
        need4 ? element('label', { class: 'review-row column', for: 'noid-site-last4' }, element('span', { text: 'Type the last 4 characters of the address it goes to' }), last4)
          : element('p', { class: 'card-note', text: 'You’ll enter your key passphrase to approve.' }),
        over ? element('label', { class: 'confirm-row', for: 'noid-site-limit', id: 'noid-site-limit-row' }, limit, element('span', { text: `This is more than this site’s limit of 500 NOID. I want to send ${review.amount} NOID.` })) : ''],
      send,
      done: () => [element('p', { text: `${site.host} has the transaction id.` })],
    });
    $('modal').addEventListener('close', () => finish(null), { once: true });
  } catch (error) { toast(explainError(error.message)); finish(null); }
}
/** iOS 227 Combine coins: a Max payment to this wallet's own address. It merges up to 504 coins (largest first) into
 *  one, minus the network fee, so later payments need fewer pieces. The usual review and approval; nothing else moves. */
/** 16 Dec (iOS 107/108, owner: "a live map" instead of combining blindly): the network's coin space from the verified
 *  header, its sections from this phone's own verified State (shown only when they add up to the header), and this
 *  wallet's coins by what the plan does with them. Read-only; the coin choice is the planner's, unchanged. */
let combineSpaceRead = null; // the last verified section read, kept for this app session
function combineSectionsOf(coins, segments) {
  const fold = Math.max(1, Math.ceil(segments / 256));
  return [...new Set(coins.map(c => Math.floor(Number(c.segment) / fold)))].sort((a, b) => a - b);
}
function combineListText(items) {
  if (items.length === 1) return String(items[0]);
  return `${items.slice(0, -1).join(', ')} ${window.P1WI18N?.t ? window.P1WI18N.t('and') : 'and'} ${items.at(-1)}`;
}
function combineSpaceView(space) {
  if (!space) return '';
  const taken = Number(space.active_slot_count || 0), capacity = Number(space.capacity || 0);
  if (!(capacity > 0)) return '';
  const pct = Math.min(100, Number(space.occupancy_bps || 0) / 100);
  const bar = element('div', { class: 'combine-bar', role: 'img', 'aria-label': `Network coin table: ${`${pct.toFixed(1)}%`} full` }, element('span', { class: 'combine-bar-fill', style: `width:${pct}%` }),
    ...[[50, 'mark-50'], [75, 'mark-75'], [90, 'mark-90']].map(([at, cls]) => element('span', { class: `combine-mark ${cls}`, style: `left:${at}%` })));
  return element('section', { class: 'combine-space', id: 'combine-space' },
    element('div', { class: 'combine-head' }, element('span', { class: 'eyebrow combine-caps', text: 'Network coin space' }), element('span', { class: 'combine-live', text: 'Live' })),
    element('strong', { id: 'combine-taken', text: `${taken.toLocaleString('en-US')} of ${capacity.toLocaleString('en-US')} slots taken` }),
    element('small', { class: 'card-note', id: 'combine-available', text: `${Math.max(0, capacity - taken).toLocaleString('en-US')} available · verified at block ${Number(space.height || 0).toLocaleString('en-US')}` }),
    bar,
    element('p', { class: 'card-note', text: 'New coins cost 2× the growth fee once the table is 50% full, 4× at 75% and 8× at 90%. Combining adds no coins, so it never pays it.' }));
}
function combineGridView(read, coins, pending) {
  if (!read && pending) return element('p', { class: 'card-note', id: 'combine-grid-checking', text: 'Checking the sections…' });
  if (!read || read.installed === false || !Array.isArray(read.segments)) return element('p', { class: 'card-note', id: 'combine-grid-off', text: 'The section map appears once this phone has installed the verified State (Device node).' });
  const segments = read.segments.map(Number), fold = Math.max(1, Math.ceil(segments.length / 256)), size = Number(read.segment_size || 65536);
  const cells = []; for (let i = 0; i < segments.length; i += fold) cells.push(segments.slice(i, i + fold).reduce((a, b) => a + b, 0) / (size * Math.min(fold, segments.length - i)));
  const mine = new Set(combineSectionsOf(coins, segments.length));
  const grid = element('div', { class: 'combine-grid', id: 'combine-grid' }, ...cells.map((fill, n) => element('span', { class: `combine-cell${mine.has(n) ? ' mine' : ''}`, title: `${n}`, style: `--fill:${Math.min(1, fill).toFixed(3)}` })));
  const sections = [...mine];
  return element('section', { class: 'combine-sections' },
    grid,
    element('small', { class: 'card-note', text: `The network’s coin table in ${cells.length} sections. Darker is fuller; outlined sections hold your coins.` }),
    sections.length ? element('small', { class: 'card-note', id: 'combine-your-sections' },
      element('span', { text: sections.length === 1 ? `Your ${coins.length} coins are in section ${sections[0]}.` : `Your ${coins.length} coins are in sections ${combineListText(sections)}.` }), ' ',
      element('span', { text: `Each section holds ${(size * fold).toLocaleString('en-US')} slots.` })) : '');
}
function combineCoinsView(plan) {
  const coins = plan?.coins || [], count = Number(plan?.coin_count ?? coins.length);
  const used = coins.filter(c => c.state === 'used').length, confirming = coins.filter(c => c.state === 'confirming').length, later = Math.max(0, count - used - confirming);
  const amounts = coins.map(c => Number(c.amount) || 0), top = Math.max(...amounts, 0.000001);
  const shown = coins.slice(0, 48).map(c => element('span', { class: `combine-coin ${c.state === 'used' ? 'will' : c.state === 'confirming' ? 'confirming' : 'later'}`,
    style: `--d:${Math.max(10, Math.round(34 * Math.sqrt((Number(c.amount) || 0) / top)))}px`, title: hideBalances ? '' : `${c.amount} NOID` }));
  const lines = [];
  if (used) lines.push(element('li', { id: 'combine-merge', text: used === 1 ? '1 coin is already one coin' : `${used} coins become 1 · frees ${used - 1} slots` }));
  if (confirming) lines.push(element('li', { id: 'combine-confirming', text: `${confirming} in a transfer that’s still confirming (left out)` }));
  if (later) lines.push(element('li', { id: 'combine-later', text: `${later} wait for the next combine (504 per transfer)` }));
  if (plan?.fee) lines.push(element('li', { id: 'combine-fee', text: `Network fee ${plan.fee} NOID` }));
  return element('section', { class: 'combine-coins', id: 'combine-coins' },
    element('span', { class: 'eyebrow combine-caps', text: 'Your coins' }),
    element('div', { class: 'combine-coin-row' }, ...shown, count > 48 ? element('small', { class: 'combine-more', text: `+${count - 48} more` }) : ''),
    element('div', { class: 'combine-legend' }, ...[['will', 'Will combine'], ['confirming', 'Confirming'], ['later', 'Next round']].map(([kind, text]) => { const key = element('span', { class: 'combine-key', text }); key.classList.add(kind); return key; })),
    element('ul', { class: 'combine-summary' }, ...lines));
}
function showCombineCoins() {
  if (state?.watch_only) return;
  const go = element('button', { class: 'primary-button', id: 'combine-review', text: 'Review ↗', onclick: () => { $('modal').close(); reviewPayment(state.profile.address, '', '', null, undefined, '', true); } });
  const live = element('div', { id: 'combine-live' }, element('p', { class: 'card-note', id: 'combine-loading', text: 'Shown once the wallet has checked its coins.' }));
  modal('Combine coins', [element('p', { text: 'Your NOID is held as separate coins. A payment can use at most 504 of them, and each one adds to the fee. Combining merges up to 504 coins, largest first, into one coin in this same wallet.' }),
    live,
    element('p', { class: 'card-note', text: 'It is a normal payment to your own address: you review the exact fee and approve it. Coins held by a pending transfer are left alone. Run it again for more than 504 coins.' }), go], 'WALLET');
  let plan = null, read = combineSpaceRead, planned = 0, spaced = 0, stopped = false;
  const draw = () => {
    if (!live.isConnected) return;
    const coins = plan?.coins || [];
    live.replaceChildren(...[plan ? combineSpaceView({ ...plan.space, height: plan.height }) : '', combineGridView(read, coins, !spaced), plan ? combineCoinsView(plan) : element('p', { class: 'card-note', id: 'combine-loading', text: 'Shown once the wallet has checked its coins.' })].filter(Boolean));
  };
  const replan = quiet => native('payment_preview', { address: state.profile.address, send_max: true, allow_max: false, use_cached: !!quiet })
    .then(p => { plan = p; planned = Date.now(); draw(); })
    .catch(error => { if (!plan && live.isConnected) live.replaceChildren(element('p', { class: 'card-note', id: 'combine-error', text: String(error?.message || error) })); });
  const reread = () => native('state_space', {}).then(r => { if (r && (r.verified || r.installed === false)) { read = r; if (r.verified) combineSpaceRead = r; } spaced = Date.now(); draw(); }).catch(() => { spaced = Date.now(); });
  draw(); replan(false); reread();
  // Coins every 30 s (a quiet re-plan from verified data) and sections every 60 s, only while this screen is open.
  const tick = setInterval(() => {
    if (stopped || !live.isConnected || !$('modal').open) { stopped = true; clearInterval(tick); return; }
    if (Date.now() - planned >= 30000) replan(true);
    if (Date.now() - spaced >= 60000) reread();
  }, 5000);
}

function showAttachReceipt() {
  const invoice = chatMessages(chat).filter(m => m.message.type === 'invoice' && m.sender.id !== state.profile.id).at(-1)?.message;
  if (!invoice) { toast('Ask this contact to send a payment request first.'); return; }
  const items = [element('p', { text: 'Choose a checked payment receipt to send to this contact.' })];
  const receipts = (state.receipts || []).filter(r => r.verified);
  for (const receipt of receipts.slice(-20).reverse()) items.push(element('button', { class: 'saved-payment-choice', onclick: () => run(null, async () => { state = await native('share_receipt', { chat, txid: receipt.txid, invoice_id: invoice.invoice_id }); $('modal').close(); render(); }) }, element('strong', { text: receipt.amount ? `${receipt.amount} NOID` : 'Checked payment' }), element('small', { text: short(receipt.txid) }), element('span', { text: 'Send receipt' })));
  if (!receipts.length) items.push(element('p', { text: 'No checked receipts yet. Check a payment first, then its receipt will appear here.' }));
  const receipt = field('Receipt data', { multiline: true, placeholder: 'Paste exported receipt data' });
  const send = element('button', { class: 'outline-button', text: 'Send imported receipt', onclick: () => run(send, async () => { state = await native('send', { chat, message: { type: 'receipt', invoice_id: invoice.invoice_id, receipt_hex: receipt.input.value.trim() } }); $('modal').close(); render(); }) });
  items.push(element('details', { class: 'advanced-settings' }, element('summary', { text: 'Import receipt data' }), receipt.label, send));
  modal('Share a payment receipt', items, 'PAYMENTS');
}

async function verifyMessageReceipt(item) {
  const invoice = chatMessages(item.chat).find((m) => m.message.type === 'invoice' && m.message.invoice_id === item.message.invoice_id)?.message;
  if (!invoice) { toast('The original payment request is needed to check this receipt.'); return; }
  await run(null, async () => {
    toast('Checking the receipt against the verified chain…');
    const result = await native('receipt_verify', { receipt_hex: item.message.receipt_hex, invoice_id: invoice.invoice_id, address: invoice.address, amount: invoice.amount, message_id: item.id });
    state = result.state; render(); showReceipt(result.receipt);
  });
}

function showReceipt(receipt) {
  const amount = receipt.amount || (state.prepared_payments || []).find(p => p.txid === receipt.txid)?.amount;
  // iOS SaveableAddress: the recipient of a payment you sent can be named and saved to the address book.
  const to = receipt.to || (state.prepared_payments || []).find(p => p.txid === receipt.txid)?.to;
  const save = /^o1[0-9a-z]{20,126}$/.test(to || '') ? element('button', { class: 'text-button receipt-save', id: 'receipt-save-address', onclick: () => AddressBook.save(to, '', () => showReceipt(receipt)) }, icon('person'), `To ${AddressBook.nameFor(to) || shortAddr(to)} · Save address`) : '';
  // 14 Dec (owner, iOS 101): the tile ("You sent" / "You received" and the quantity), then amount, fee and total.
  const sentPacket = (state.prepared_payments || []).find(p => p.txid === receipt.txid);
  const direction = sentPacket || receipt.direction === 'sent' ? 'sent' : 'received';
  const fee = sentPacket?.fee;
  let total = ''; try { if (direction === 'sent' && amount && fee) total = formatMicronoid(microNoid(amount) + microNoid(fee)); } catch { }
  const lines = amount ? [element('div', { class: 'review-row' }, element('span', { text: direction === 'sent' ? 'Amount sent' : 'Amount received' }), element('strong', { text: hideBalances ? '••••' : `${amount} NOID` })),
    fee ? element('div', { class: 'review-row' }, element('span', { text: 'Network fee' }), element('span', { text: `${fee} NOID` })) : '',
    total && !hideBalances ? element('div', { class: 'review-row' }, element('span', { text: 'Total' }), element('strong', { text: `${total} NOID` })) : ''] : [element('strong', { class: 'receipt-amount', text: 'Payment included in the blockchain' })];
  const combine = direction === 'sent' && !!to && to === state?.profile?.address;
  const reward = direction === 'received' && (state?.staking_rewards || []).includes(receipt.txid);
  const sentence = explainSentence(combine ? 'combine' : direction === 'sent' ? 'sent' : reward ? 'reward' : 'received', { amount, fee });
  modal('Payment verified.', [amount ? txTile(direction, amount) : '', explainLine(sentence), ...lines, save, element('p', { text: `Checked on this phone. ${receipt.finalized ? 'Final confirmation reached.' : `${receipt.confirmations || 1} confirmations when checked.`}` }), element('details', { class: 'advanced-settings' }, element('summary', { text: 'Payment details' }), element('p', { text: `Block ${receipt.height}` }), element('div', { class: 'detail', text: receipt.txid }), element('button', { class: 'outline-button', text: 'Copy transaction ID', onclick: () => copy(receipt.txid) }), explorerButton(receipt.txid), explainButton(receipt.txid, () => showReceipt(receipt)))], 'PAYMENT RECEIPT');
}
/** iOS TransactionExplorerLink: Parano1d World's explorer when it answers its status check, NOID Scan otherwise. */
function explorerButton(txid) {
  if (!/^[0-9a-f]{64}$/i.test(String(txid || ''))) return element('span');
  const button = element('button', { class: 'outline-button', text: 'Look up transaction in explorer ↗', onclick: () => run(button, () => native('explorer_tx', { txid })) });
  return button;
}

function showImportReceipt() {
  const receipt = field('Payment receipt', { multiline: true });
  const amount = field('Expected amount · NOID', { placeholder: '0.00' });
  const button = element('button', { class: 'primary-button', text: 'Verify receipt ↗', onclick: () => run(button, async () => {
    const result = await native('receipt_verify', { receipt_hex: receipt.input.value.trim(), address: state.profile.address, amount: amount.input.value, invoice_id: '', message_id: '' });
    state = result.state; render(); showReceipt(result.receipt);
  }) });
  modal('Check a payment.', [receipt.label, amount.label, button], 'IMPORT RECEIPT');
}

async function copy(text) { await run(null, async () => { await native('copy', { text }); toast('Copied.'); }); }
async function poll() {
  if (polling || !state?.profile || document.hidden) return;
  polling = true;
  try { state = await native('poll'); render(); }
  catch (error) { state.connection = { online: false }; renderConnection(); }
  finally { polling = false; }
}
window.paramo1dBack = () => {
  if ($('modal').open) { $('modal').close(); return true; }
  if (!$('onboarding').hidden) return WalletSetup.back();
  if (ChatUI.back()) return true;
  if (chat?.startsWith('d:')) { ChatUI.beforeSwitch(); chat = null; render(); return true; }
  const home='wallet';
  if (tab !== home) { selectTab(home); return true; }
  return false;
};
function selectTab(value) { if (state?.watch_only && ['chat', 'groups', 'direct'].includes(value)) { toast('Chat needs a wallet on this phone. Add the master key to use it.'); return; } if (['chat', 'groups', 'direct'].includes(value) && ChatName.needed()) { ChatName.ask(() => selectTab(value)); return; } if (value === 'chat') { value = lastChatTab; ChatSafety.requireRules(); } if (value === 'groups') ChatSafety.refreshModeration(); if(state?.community_paused && value==='groups') value='direct'; if (value === 'groups' || value === 'direct') lastChatTab = value; ChatUI.beforeSwitch(); tab = value; chat = value === 'groups' ? 'g:parano1d' : null; $('search').value = ''; render(); }

ChatUI.setup();
if (typeof GiftCardsUI !== 'undefined') GiftCardsUI.setup();
$('compose').addEventListener('keydown', (event) => { if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && matchMedia('(min-width:761px)').matches) { event.preventDefault(); $('compose-form').requestSubmit(); } });
document.querySelectorAll('[data-tab]').forEach((button) => button.addEventListener('click', () => selectTab(button.dataset.tab)));
document.querySelectorAll('[data-chat]').forEach((button) => button.addEventListener('click', () => selectTab(button.dataset.chat)));
if (typeof SocialUI !== 'undefined') SocialUI.setup(); // after the [data-tab] wiring: the extra tab has its own handler
// Paranoid mode, My VPN and the connection status live in the Home "Connection" card, like iOS settings rows.
['connection', 'vpn-switch', 'vpn-description', 'paranoid-description'].forEach((id) => { const node = $(id); if (node) $('connection-strip').append(node); });
document.querySelector('.masthead').prepend($('paranoid-switch'));
$('lock-button').addEventListener('click', () => run(null, () => native('lock_now')));
$('nft-shortcut').addEventListener('click', () => selectTab('nfts'));
$('more-button').addEventListener('click', showHomeMore);
$('hide-balance').addEventListener('click', () => run(null, async () => { const next = !hideBalances; await native('watch_settings_set', { hide_balances: next }); hideBalances = next; renderWallet(); }));
native('watch_settings').then((w) => { hideBalances = !!w?.hide_balances; renderWallet(); }).catch(() => {});
$('search').addEventListener('input', renderConversations);
$('vpn-switch').addEventListener('click', async () => {
  const button = $('vpn-switch');
  if (button.disabled) return;
  if (!state?.profile) { toast('Create or restore your identity first.'); return; }
  const on = !!(state.protection?.enabled || state.protection?.checking || state.protection?.connected);
  if (!on && !state.my_vpn?.saved) { MyVpn.show(); return; } // bring your own VPN: import its configuration first
  button.switching = true; button.disabled = true;
  try {
    state = await native(on ? 'protection_disable' : 'protection_enable');
    render();
    toast(on ? 'My VPN off. Using your normal connection.' : MyVpn.toastText());
  } catch (error) { toast(explainError(error.message)); }
  finally { button.switching = false; render(); }
});
$('paranoid-switch').addEventListener('click', async () => {
  const button = $('paranoid-switch');
  if (button.disabled) return;
  if (!state?.profile) { toast('Create or restore your identity first.'); return; }
  const enabled = !state.paranoid_mode;
  button.disabled = true;
  try {
    state = await native('paranoid_mode', { enabled });
    render();
    if (!matchMedia('(prefers-reduced-motion: reduce)').matches) {
      document.body.classList.remove('mode-shift');
      void document.body.offsetWidth;
      document.body.classList.add('mode-shift');
      clearTimeout(button.animationTimer);
      button.animationTimer = setTimeout(() => document.body.classList.remove('mode-shift'), 380);
    }
    toast(enabled ? 'Parano1d mode on. Wallet via direct P2P, no endpoint.' : 'Parano1d mode off. Fast wallet data from your endpoint is on.');
  } catch (error) { toast(explainError(error.message)); }
  finally { button.disabled = false; }
});
$('back-button').addEventListener('click', () => { ChatUI.beforeSwitch(); chat = null; render(); });
$('new-button').addEventListener('click', () => showAddContact());
$('settings-button').addEventListener('click', () => state?.profile ? showSettings() : toast('Create or restore your identity first.'));
$('connection').addEventListener('click', () => state?.profile ? showConnections() : toast('Create or restore your identity first.'));
$('identity-button').addEventListener('click', showInvite);
$('invite-button').addEventListener('click', showInvite);
$('welcome-group').addEventListener('click', () => openChat('g:parano1d'));
$('close-modal').addEventListener('click', () => { if (!$('modal').classList.contains('locked-modal')) $('modal').close(); });
$('modal').addEventListener('cancel', event => { if ($('modal').classList.contains('locked-modal')) event.preventDefault(); });
$('modal').addEventListener('close', () => $('modal').classList.remove('locked-modal'));
$('modal').addEventListener('close', render);
$('message-scroll').addEventListener('scroll', () => { const s = $('message-scroll'); if (s.scrollHeight - s.scrollTop - s.clientHeight < 100) markCurrentRead(); }, { passive: true });
$('payment-button').addEventListener('click', showSend);
$('request-button').addEventListener('click', showInvoice);
$('attachment-button').addEventListener('click', showActions);
$('chat-options-button').addEventListener('click', () => showChatOptions());
$('chat-profile').addEventListener('click', () => { if (chat?.startsWith('d:')) showContact(contact(chat.slice(2))); });
$('wallet-address').addEventListener('click', () => copy(state.profile.address));
$('receive-button').addEventListener('click', () => {
  const children = [element('p', { text: 'Scan this code or copy the address to receive NOID.' })];
  if (window.qrcode) {
    const code = qrcode(0, 'M'); code.addData(state.profile.address); code.make();
    const box = element('div', { class: 'qr' });
    const svg = new DOMParser().parseFromString(code.createSvgTag({ scalable: true, margin: 4 }), 'image/svg+xml').documentElement;
    box.append(document.importNode(svg, true)); children.push(box);
  }
  children.push(element('div', { class: 'detail', text: state.profile.address }), element('button', { class: 'primary-button', text: 'Copy address ↗', onclick: () => copy(state.profile.address) }),
    element('button', { class: 'outline-button', id: 'receive-tap', text: 'Get paid by tap ↗', onclick: () => showTapHub('receive') }),
    element('button', { class: 'outline-button', id: 'receive-get-paid', text: 'Get paid: charge an exact amount ↗', onclick: () => Payments.open() }),
    element('button', { class: 'outline-button', id: 'receive-claim-gift', text: 'Claim a gift card ↗', onclick: () => Payments.showGift() }),
    element('p', { class: 'card-note orange', id: 'receive-check-note', text: 'Check the full address before sharing it.' }),
    element('p', { class: 'card-note', text: 'Only your public address is shared. Your key stays on this phone.' }));
  modal('Receive NOID.', children, 'RECEIVE');
});
$('send-button').addEventListener('click', showSend);
$('import-receipt-button').addEventListener('click', showImportReceipt);
$('sync-button').addEventListener('click', () => run(null, async () => {
  if (walletBusy) return;
  walletBusy = true; renderWallet();
  try { const before = state.chain?.balance; state = await native('sync'); render(); toast(state.chain?.running || state.protection?.checking ? 'Your wallet is updating in the background.' : state.chain?.balance === before ? 'No new payments.' : 'Balance updated.'); }
  finally { walletBusy = false; renderWallet(); }
}));
// Auto-lock counts time without use: taps and typing restart the period (reported at most every 5 seconds).
let lastUseReport = 0;
for (const type of ['pointerdown', 'keydown']) document.addEventListener(type, () => {
  const now = Date.now(); if (now - lastUseReport < 5000) return; lastUseReport = now;
  try { window.Paramo1d?.used?.(); } catch { }
}, { capture: true, passive: true });
document.addEventListener('visibilitychange', () => { reportVisibleChat(); clearInterval(pollTimer); if (!document.hidden) { poll(); pollTimer = setInterval(poll, 10000); } });
window.paramo1dOpenContact = (uri) => run(null, async () => { state = await native('import_contact', { uri }); render(); toast('Contact added.'); });
// Watch hand-off: open the contact's chat with Send NOID prefilled.
// Payment links (iOS 181): fill in Send only. The normal review, lookalike check and PIN still apply.
window.parano1dOpenPay = (to, amount) => {
  if (!/^o1[0-9a-z]{20,126}$/.test(to) || (amount && !/^\d+(\.\d{1,6})?$/.test(amount))) return;
  if (!state?.profile) { toast('Create or restore your wallet first.'); return; }
  $('modal').close(); selectTab('wallet'); showSend({ paymentLink: true, to, amount: amount || '' });
};
window.parano1dOpenSend = async (key, amount) => { if (/^d:[0-9a-f]{64}$/.test(key)) { $('modal').close(); await openChat(key); showSend(String(amount)); } };
window.paramo1dOpenChat = (key) => { if (/^d:[0-9a-f]{64}$/.test(key)) { $('modal').close(); return openChat(key); } };

(async () => {
  try { state = await native('boot'); render(); }
  catch (error) { WalletSetup.show(); if (window.Paramo1d) toast(error.message); }
  finally { window.Paramo1d?.ready?.(); }
  await poll(); pollTimer = setInterval(poll, 10000);
})();
