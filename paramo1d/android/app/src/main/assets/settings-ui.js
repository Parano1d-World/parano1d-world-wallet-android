'use strict';
// the design notes §2 and §4: Settings and More, rebuilt as a home page with category pages.
// Settings home: Parano1d mode, the wallet card, category rows, then Help and legal.
// Each category page opens with a header card (larger icon in a soft accent circle, the name in the
// editorial font, one line). Rows carry an icon; standard looks use an outline icon in the accent colour,
// Cyber uses pixel-panel icon tiles and Parano1d World uses the game's icons (or a riveted socket).
// The existing cards (App lock, Background messages, watch and so on) are filled by their render*Setting
// functions in app.js, which find their containers by id.

// Parano1d World: the game's icon for a row icon where one exists; anything else sits in a riveted socket.
const WORLD_ICON_ART = {
  lock: 'icon-privacy', shield: 'icon-privacy', 'shield-check': 'icon-privacy', wallet: 'icon-dome', chat: 'icon-comms', bell: 'icon-alliance', photo: 'icon-nfts', globe: 'icon-network',
  palette: 'icon-build', info: 'icon-support', help: 'icon-support', history: 'icon-receipts', receipt: 'icon-receipts', refresh: 'icon-sync',
  nearby: 'icon-nearby', users: 'icon-squad', community: 'icon-squad', mining: 'icon-mining', home: 'icon-home', send: 'icon-send',
  receive: 'icon-receive', more: 'icon-more', settings: 'icon-more', cube: 'icon-node',
};
// Order (owner, 27 Nov): System, Light, Dark, Terminal, Parano1d World, Cyber, in both editions.
const SETTINGS_LOOKS = [
  ['system', 'System', 'Follows your phone’s light or dark setting', 'monitor'],
  ['light', 'Light', 'Always light', 'sun'],
  ['dark', 'Dark', 'Always dark', 'moon'],
  ['terminal', 'Terminal', 'Mint on deep green, with flowing code on the lock screen', 'terminal'],
  ['world', 'Parano1d World', 'Lime on black, like the game', 'gamepad'],
  ['cyber', 'Cyber', 'Pixel headings and outlined panels', 'grid'],
];
let settingsPage = 'home';

function settingsIcon(name, danger = false) {
  const art = WORLD_ICON_ART[name];
  return element('span', { class: `row-icon${danger ? ' danger' : ''}${art ? ' has-art' : ''}`, 'aria-hidden': 'true' },
    art ? element('img', { class: 'world-art', src: `world/${art}.png`, alt: '' }) : '', icon(name));
}
/** One settings row: an icon, a title, an optional one-line description, and a chevron or a control. */
function settingsRow({ icon: name, title, detail = '', onclick, control, danger = false, check, id }) {
  const text = element('span', { class: 'row-text' }, element('strong', { text: title }), detail ? element('small', { text: detail }) : '');
  if (control) return element('div', { class: 'settings-line icon-row', ...(id ? { id } : {}) }, settingsIcon(name, danger), text, control);
  const trailing = check !== undefined ? element('span', { class: `row-check${check ? ' on' : ''}`, 'aria-hidden': 'true' }, check ? icon('check') : '')
    : element('span', { class: 'settings-chevron', 'aria-hidden': 'true', text: '›' });
  const attrs = { class: `settings-row icon-row${danger ? ' danger-row' : ''}`, onclick, ...(id ? { id } : {}) };
  if (check !== undefined) { attrs.role = 'radio'; attrs['aria-checked'] = String(!!check); }
  return element('button', attrs, settingsIcon(name, danger), text, trailing);
}
function settingsSection(title, ...nodes) {
  return element('section', { class: 'settings-group' }, title ? element('h3', { class: 'settings-group-title', text: title }) : '', element('div', { class: 'settings-group-body' }, ...nodes));
}
/** iOS 50/246 #59: settings pages no longer repeat their title in a big card; only the one-line note stays. */
function settingsHero(name, title, line) {
  return line ? element('p', { class: 'card-note settings-lead', 'data-page': title, text: line }) : '';
}
function settingsBack(label = 'Settings', to = showSettings) {
  return element('button', { class: 'settings-back', onclick: () => to() }, icon('back'), label);
}
function settingsToggle(label, on, action) { return connectionToggle(label, on, async () => { await action(); render(); refreshSettings(); }); }
function refreshSettings() { if ($('modal').open && $('modal').dataset.kind === 'SETTINGS') openSettingsPage(settingsPage); }

function showSettings() { openSettingsPage('home'); }
function openSettingsPage(page) {
  settingsPage = page;
  const pages = { hidden: settingsHiddenAssets, home: settingsHome, wallet: settingsWallet, autolock: settingsAutoLock, accounts: () => settingsAccounts(false), accountsmanage: () => settingsAccounts(true), chat: settingsChat, nearby: settingsNearby, notifications: settingsNotifications, miningalerts: settingsMiningAlerts, voice: settingsVoice, nfts: settingsNfts, network: settingsNetwork, appearance: settingsAppearance, about: settingsAbout,
    security: settingsSecurity, privacynet: settingsPrivacyNetwork, look: settingsLook, privacy: settingsPrivacy, passphrase: settingsPassphrase, meshrefresh: settingsMeshRefresh,
    ...(window.WalletLinkUI ? { walletlink: () => window.WalletLinkUI.page() } : {}),
    ...(typeof ExtraTab !== 'undefined' ? { extratab: () => ExtraTab.page() } : {}) };
  const [title, nodes, after] = (pages[page] || settingsHome)();
  const scroll = $('modal-content').scrollTop;
  const same = $('modal').open && $('modal').dataset.page === page;
  modal(title, nodes, 'SETTINGS');
  $('modal').dataset.page = page;
  $('modal').addEventListener('close', () => { $('modal').dataset.page = ''; }, { once: true });
  if (same) $('modal-content').scrollTop = scroll;
  after?.();
}

function settingsHome() {
  const paranoidOn = !!state.paranoid_mode;
  const mode = settingsRow({ icon: paranoidOn ? 'shield-check' : 'shield', title: 'Parano1d mode', detail: paranoidOn ? 'On: blockchain peers only' : 'Most private. Blockchain peers only.',
    control: settingsToggle('Parano1d mode', paranoidOn, async () => {
      if (!state?.profile) { toast('Create or restore your identity first.'); return; }
      // Turning Parano1d mode on or off recolours the whole page at once (applyTheme runs in render()).
      state = await native('paranoid_mode', { enabled: !paranoidOn });
    }) });
  const status = state.watch_only ? 'Watch-only' : state.locked ? 'Locked' : 'Unlocked on this phone';
  const address = state.profile?.address || '';
  const card = element('button', { class: 'settings-wallet-card', onclick: () => openSettingsPage('wallet') }, ownAvatar(),
    element('span', { class: 'row-text' }, element('strong', { text: state.watch_only ? 'Watch-only' : state.wallet_name || 'Main wallet' }),
      element('small', { class: 'addr', text: address ? `${address.slice(0, 10)}…${address.slice(-6)}` : 'No address yet' }),
      element('small', { class: `wallet-status${state.watch_only ? ' watch' : ''}`, text: status })), element('span', { class: 'settings-chevron', 'aria-hidden': 'true', text: '›' }));
  const mining = typeof MiningUI !== 'undefined';
  // iOS 68 / 264: the Parano1d switch, then "Privacy level", the wallet card, and five groups.
  const nodes = [
    element('div', { class: 'settings-group parano1d-mode' }, element('div', { class: 'settings-group-body' }, mode,
      settingsRow({ icon: 'sliders', title: 'Privacy level', id: 'privacy-level-row', detail: privacyLevelLine(), onclick: () => openSettingsPage('privacy') }))),
    element('div', { class: 'settings-group' }, card),
    settingsSection('',
      settingsRow({ icon: 'lock', title: 'Security', id: 'settings-security', detail: state.watch_only ? 'Lock and auto-lock' : 'Lock, app code, key passphrase, backup', onclick: () => openSettingsPage('security') }),
      settingsRow({ icon: 'globe', title: 'Privacy and network', id: 'settings-privacynet', detail: 'Privacy level, My VPN, offline, node', onclick: () => openSettingsPage('privacynet') }),
      settingsRow({ icon: 'wallet', title: 'Wallet', id: 'settings-wallet', detail: 'Accounts, send, watch, alerts, NFTs', onclick: () => openSettingsPage('wallet') }),
      state.watch_only ? '' : settingsRow({ icon: 'chat', title: 'Chat', id: 'settings-chat', detail: 'Requests, delivery, nearby, avatar', onclick: () => openSettingsPage('chat') }),
      settingsRow({ icon: 'phone', title: 'Move or sync devices', id: 'settings-move', detail: 'Move to a new device, or sync the ones you use', onclick: () => window.DeviceMoveUI?.open('settings') }),
      settingsRow({ icon: 'palette', title: 'Look and device', id: 'settings-look', detail: mining && !state.watch_only ? 'Appearance, voice & car, about' : 'Appearance, about', onclick: () => openSettingsPage('look') })),
    settingsSection('Help and legal',
      settingsRow({ icon: 'flag', title: 'Report a problem', detail: 'Email support@koajent.com', onclick: () => run(null, () => native('report_email', { subject: 'Parano1d Android — problem report', body: `App: Parano1d Android ${state.app_version || ''}\nDescribe what happened:\n\n(Never include your recovery key or PIN.)` })) }),
      settingsRow({ icon: 'globe', title: 'Support', onclick: () => run(null, () => native('open_link', { url: 'https://parano1dworld.com/support' })) }),
      settingsRow({ icon: 'shield', title: 'Privacy policy', onclick: () => run(null, () => native('open_link', { url: 'https://parano1dworld.com/privacy' })) }),
      settingsRow({ icon: 'layers', title: 'Documentation', onclick: () => run(null, () => native('open_link', { url: 'https://docs.parano1d.org' })) })),
  ];
  if (state.storage_full) nodes.unshift(element('section', { class: 'wallet-reminder' }, element('strong', { text: 'Storage is full' }), element('p', { text: 'Choose the chats to clear so new messages can arrive.' }), element('button', { class: 'outline-button', text: 'Choose chats', onclick: () => void ChatStorageUI.open() })));
  return ['Settings', nodes];
}

/** iOS 68 Settings › Security: wallet access, key passphrase, local key erase, large payments and backups. */
function settingsSecurity() {
  return ['Security', [settingsBack(), settingsHero('lock', 'Security', ''),
    settingsSection('Wallet access', element('div', { id: 'security-setting' }), element('div', { id: 'capture-setting' }),
      state.watch_only ? '' : settingsRow({ icon: 'key', id: 'app-code-row', title: state.app_code?.set ? `Change app ${codeLabel(state.app_code.kind)}` : 'Set app PIN or password', onclick: () => AppCodeSetup.open(false) }),
      state.watch_only ? '' : settingsRow({ icon: 'key', id: 'master-key-row', title: 'Master key and backup', onclick: () => { $('modal').close(); WalletSetup.open('backup'); } }),
      state.vault?.in_use ? settingsRow({ icon: 'lock', id: 'key-storage-row', title: 'Key storage', detail: `Opens only with ${[state.vault.screen_lock ? 'your screen lock' : '', state.vault.app_code ? 'your app code' : ''].filter(Boolean).join(' or ') || 'an unlock'}. Locked away while the wallet is locked.` }) : '',
      state.watch_only ? '' : settingsRow({ icon: 'shield-check', id: 'key-passphrase-row', title: 'Key passphrase', detail: state.key_passphrase ? 'On: a second seal on your key' : 'Off: optional second seal on your key', onclick: () => openSettingsPage('passphrase') }),
      state.watch_only || !(state.security?.enabled || state.app_code?.set) ? '' : settingsRow({ icon: 'lock', title: 'Lock wallet now', id: 'lock-now', onclick: () => run(null, async () => { $('modal').close(); await native('lock_now'); }) }),
      settingsRow({ icon: 'clock', title: 'Auto-lock', detail: autoLockLabel(state.auto_lock_seconds ?? 60), id: 'auto-lock-row', onclick: () => openSettingsPage('autolock') })),
    state.watch_only || !state.accounts ? '' : settingsSection('Local key erase',
      settingsRow({ icon: 'trash', danger: true, id: 'erase-ten-row', title: 'Erase local wallet key after 10 wrong app-code entries',
        control: (() => { const t = settingsToggle('Erase local wallet key after 10 wrong app-code entries', !!state.app_code?.erase_on_ten, async () => {
          if (state.app_code?.erase_on_ten) { state = await native('app_code_erase', { enabled: false }); return; }
          confirmEraseOnTen();
        }); if (!state.app_code?.set) t.disabled = true; return t; })() }),
      element('details', { class: 'advanced-settings' }, element('summary', { text: 'About local key erase' }),
        element('p', { class: 'card-note', text: 'Off by default. Only wrong app PIN/password entries count, not fingerprint or phone-PIN failures. A thief can intentionally trigger this erase. Funds remain on-chain and anyone with the original master key can restore them. Pending signed payments may still settle.' }))),
    state.watch_only ? '' : settingsSection('Large payments', largePaymentsSetting()),
    // Owner 7 Dec: delete everything this app keeps on this phone (no account exists anywhere else).
    settingsSection('Delete data',
      settingsRow({ icon: 'trash', danger: true, id: 'erase-everything-row', title: 'Delete everything from this phone', detail: 'Wallets, keys, chats, contacts and settings', onclick: confirmEraseEverything })),
    state.watch_only ? '' : settingsSection('Backup',
      settingsRow({ icon: 'key', title: 'Save an encrypted backup', detail: state.backup_saved ? 'Saved on this phone' : 'Recommended', onclick: showBackup }))],
  () => { renderSecuritySetting(); renderCaptureSetting(); }];
}

/** iOS 68 Settings › Wallet: accounts, send screen, watch, alerts and NFTs. */
function settingsWallet() {
  return ['Wallet', [settingsBack(), settingsHero('wallet', 'Wallet', ''),
    state.watch_only ? settingsSection('Watch-only address', watchAddressEditor()) : '',
    state.watch_only || !state.accounts ? '' : settingsSection('Wallet management',
      settingsRow({ icon: 'person', title: 'Your wallets', detail: state.wallet_name || '', id: 'accounts-row', onclick: () => openSettingsPage('accounts') })),
    state.watch_only ? '' : settingsSection('Send screen', sendLayoutRow()),
    settingsSection('Alerts and NFTs',
      settingsRow({ icon: 'bell', title: 'Notifications', detail: 'What you’re alerted about', onclick: () => openSettingsPage('notifications') }),
      settingsRow({ icon: 'photo', title: 'NFTs', detail: 'NFT pictures and hidden assets', onclick: () => openSettingsPage('nfts') })),
    settingsSection('Receipts', settingsRow({ icon: 'download', title: 'Import a payment receipt', onclick: showImportReceipt })),
    settingsSection('Wear OS watch', element('div', { id: 'watch-setting' }))],
  () => { renderWatchSetting(); }];
}

/** iOS 68 Settings › Privacy and network. */
function settingsPrivacyNetwork() {
  return ['Privacy and network', [settingsBack(), settingsHero('globe', 'Privacy and network', ''),
    settingsSection('Privacy',
      settingsRow({ icon: 'sliders', title: 'Privacy level', id: 'privacynet-level', detail: privacyLevelLine(), onclick: () => openSettingsPage('privacy') }),
      // iOS 71: the VPN row shows the live state.
      settingsRow({ icon: 'shield', title: 'Use a VPN', id: 'privacynet-vpn-guide', detail: vpnOn() ? 'VPN on' : 'VPN off: your IP address is visible', onclick: showVpnGuide })),
    settingsSection('Network',
      settingsRow({ icon: 'globe', title: 'Network', detail: 'Connection and offline mode', onclick: () => openSettingsPage('network') }),
      settingsRow({ icon: 'nearby', title: 'My VPN and connections', detail: 'My VPN, peers and nearby', onclick: showConnections })),
    state.watch_only ? '' : settingsSection('Nearby',
      settingsRow({ icon: 'nearby', title: 'Nearby refresh', id: 'privacynet-mesh', detail: state.mesh_help ? 'Helping nearby phones: on' : 'Refresh through a nearby phone', onclick: () => openSettingsPage('meshrefresh') })),
    // Wallet Link (both editions): like iOS Settings › Website sessions.
    window.WalletLinkUI && !state.watch_only ? settingsSection('Websites',
      settingsRow({ icon: 'globe', title: 'Website sessions', id: 'settings-walletlink', detail: (state.wallet_link?.links || []).length ? `${state.wallet_link.links.length} linked` : 'Connect a website with Wallet Link', onclick: () => openSettingsPage('walletlink') })) : '']];
}

/** iOS 68 Settings › Look and device. */
function settingsLook() {
  const mining = typeof MiningUI !== 'undefined';
  return ['Look and device', [settingsBack(), settingsHero('palette', 'Look and device', ''),
    settingsSection('Look', settingsRow({ icon: 'palette', title: 'Appearance', detail: !STORE_EDITION && mining ? 'Look, tabs and hidden balances' : 'Look and hidden balances', onclick: () => openSettingsPage('appearance') })),
    settingsSection('Device',
      mining && !state.watch_only ? settingsRow({ icon: 'mining', title: 'Voice & car', id: 'settings-voice', detail: 'Off until you allow it', onclick: () => openSettingsPage('voice') }) : '',
      settingsRow({ icon: 'info', title: 'About', detail: 'Version, privacy and help', onclick: () => openSettingsPage('about') }))]];
}

// ---- Privacy levels (iOS 68 / 264): Private (default for new installs), Fast (opt-in), Parano1d (strictest) ----
const PRIVACY_LEVELS = {
  private: { name: 'Private', icon: 'shield-check',
    lead: 'Wallet data comes from blockchain peers only. No address or asset lookups, and no token or NFT names or pictures. Live USD estimates stay on.',
    sees: ['Parano1d World nodes: no wallet data. Price requests never include an address.', 'Blockchain peers: your IP address and the chain data your phone asks for.', 'The picture server: nothing.'],
    vpn: 'A VPN hides your IP address from blockchain peers.' },
  fast: { name: 'Fast', icon: 'bolt',
    lead: 'Quicker balances, with full token and NFT details and pictures. Your phone still checks every answer.',
    sees: ['Parano1d World nodes: your IP address and the addresses you look up.', 'Blockchain peers: your IP address.', 'The picture server (tradedata.parano1d.org): your IP address and which pictures you view.'],
    vpn: 'A VPN is recommended in Fast. It hides your IP address from our Parano1d World nodes as well as from blockchain peers. It doesn’t hide the addresses you look up.' },
  parano1d: { name: 'Parano1d', icon: 'shield',
    lead: 'The strictest level. Blockchain peers only, no lookups and no pictures. Its switches are locked; pictures come back when you leave Parano1d.',
    sees: ['Parano1d World nodes: no wallet data.', 'Blockchain peers: your IP address and the chain data your phone asks for.', 'The picture server: nothing.'],
    vpn: 'A VPN hides your IP address from blockchain peers.' },
};
const PRIVACY_SWITCH_TEXT = [
  ['wallet_via_nodes', 'globe', 'Wallet data from Parano1d World nodes', 'Faster balances. The node sees your IP address and your address. Off: blockchain peers only.'],
  ['server_lookups', 'search', 'Address and asset lookups', 'Explorer estimates, Get paid, and token and NFT names. Our nodes see your IP address and what you look up.'],
  ['external_media', 'photo', 'Token and NFT pictures', 'From tradedata.parano1d.org, which sees your IP address and which pictures you view. Each one is checked against its on-chain hash.'],
  ['live_prices', 'receive', 'Live USD estimates', 'Price requests never include an address.'],
];
function privacyLevelLine() {
  const p = state?.privacy || {}, level = PRIVACY_LEVELS[p.level] ? p.level : 'fast';
  return PRIVACY_LEVELS[level].name + (p.custom ? ' · Custom' : level === 'private' ? ' · Recommended' : '');
}
function settingsPrivacy() {
  const p = state.privacy || { level: 'fast', switches: {}, effective: {} };
  const current = PRIVACY_LEVELS[p.level] ? p.level : 'fast', locked = !!p.locked;
  const pick = (level) => run(null, async () => {
    if (level === current) return;
    if (level === 'parano1d') { state = await native('paranoid_mode', { enabled: true }); render(); refreshSettings(); return; }
    if (level === 'fast') { const answer = await confirmFast(); if (answer !== 'yes') { if (answer === 'no') openSettingsPage('privacy'); return; } }
    if (locked) state = await native('paranoid_mode', { enabled: false });
    // Leaving Parano1d for the level you had keeps your switches; another level starts from its defaults.
    if (!locked || (state.privacy?.saved_level || state.privacy?.level) !== level) state = await native('prefs_set', { privacy_level: level });
    render(); openSettingsPage('privacy');
  });
  const cards = ['private', 'fast', 'parano1d'].map(level => {
    const l = PRIVACY_LEVELS[level], on = level === current;
    return element('button', { class: `privacy-level-card${on ? ' active' : ''}`, id: `privacy-${level}`, role: 'radio', 'aria-checked': String(on), onclick: () => pick(level) },
      element('span', { class: 'privacy-level-head' }, settingsIcon(l.icon), element('strong', { text: l.name + (level === 'private' ? ' · Recommended' : '') }), on ? element('span', { class: 'row-check on', 'aria-hidden': 'true' }, icon('check')) : ''),
      element('small', { class: 'privacy-level-lead', text: l.lead }),
      element('span', { class: 'privacy-level-sees' }, element('em', { text: 'Who sees what' }), ...l.sees.map(s => element('small', { text: s }))),
      element('small', { class: 'privacy-level-vpn', text: l.vpn }));
  });
  const switches = PRIVACY_SWITCH_TEXT.map(([key, name, title, detail]) => {
    const value = locked ? (key === 'live_prices' ? p.switches?.live_prices !== false : false) : p.switches?.[key] !== false;
    const toggle = settingsToggle(title, value, async () => {
      if (key === 'wallet_via_nodes' && !value) { const answer = await confirmFast('nodes'); if (answer !== 'yes') { if (answer === 'no') openSettingsPage('privacy'); return; } }
      state = await native('prefs_set', { [key]: !value });
      if (key === 'wallet_via_nodes') openSettingsPage('privacy');
      if (key === 'external_media' || key === 'server_lookups') { try { assetState.media.clear?.(); assetState.pending.clear?.(); renderAssets(); } catch { } }
      if (key === 'live_prices') { usdQuote = null; refreshUsd(true); }
    });
    if (locked) toggle.disabled = true;
    return settingsRow({ icon: name, title, detail, id: `privacy-switch-${key}`, control: toggle });
  });
  return ['Privacy level', [settingsBack('Privacy and network', () => openSettingsPage('privacynet')), settingsHero('sliders', 'Privacy level', 'What each level sends, and who sees it.'),
    element('div', { class: 'privacy-levels', role: 'radiogroup', 'aria-label': 'Privacy level' }, ...cards),
    settingsSection(locked ? 'Switches (locked in Parano1d)' : `Switches${p.custom ? ' · Custom' : ''}`, ...switches,
      locked ? element('p', { class: 'card-note', text: 'Parano1d mode keeps these off. Leave Parano1d to change them.' })
        : element('button', { class: 'outline-button', id: 'privacy-reset', text: 'Reset to defaults', onclick: () => run(null, async () => { state = await native('prefs_set', { privacy_level: current }); render(); openSettingsPage('privacy'); }) }),
      locked ? '' : element('p', { class: 'card-note', text: 'Reset to defaults changes only these switches. It never touches keys, wallets, contacts or payments.' })),
    settingsSection('VPN', vpnStatusLine(), settingsRow({ icon: 'shield', title: 'Use a VPN', id: 'privacy-vpn-guide', detail: 'What a VPN hides and how to turn one on', onclick: showVpnGuide })),
    element('p', { class: 'card-note', text: 'Chat delivery, Mining and the explorer links you open have their own settings and say what they send.' })]];
}
/** Fast is opt-in: it names exactly what our nodes see. */
function confirmFast(kind = 'level') {
  return new Promise(resolve => {
    let answered = false; const answer = choice => { if (answered) return; answered = true; resolve(choice); };
    modal(kind === 'nodes' ? 'Use Parano1d World nodes?' : 'Use Fast?', [
      element('p', { id: 'fast-confirm-text', text: 'Our Parano1d World nodes will see your IP address and the addresses you look up. Your phone still checks every answer; a node can’t change your balance or move funds.' }),
      element('p', { class: 'card-note', text: 'A VPN is recommended: it hides your IP address from our Parano1d World nodes as well as from blockchain peers.' }),
      element('button', { class: 'primary-button', id: 'fast-confirm', text: kind === 'nodes' ? 'Turn on' : 'Use Fast', onclick: () => answer('yes') }),
      element('button', { class: 'outline-button', id: 'fast-vpn', text: 'Use a VPN', onclick: () => { answer('vpn'); showVpnGuide(); } }),
      element('button', { class: 'text-button', id: 'fast-cancel', text: 'Cancel', onclick: () => answer('no') })], 'PRIVACY');
    $('modal').addEventListener('close', () => answer('closed'), { once: true });
  });
}
/** iOS 70 (owner 21:02): a live "VPN on / VPN off" line, read from this phone's own network state, never sent anywhere. */
function vpnOn() { return !!state?.protection?.connected || !!state?.my_vpn?.system_vpn; }
function vpnStatusLine() {
  const myVpn = !!state?.protection?.connected, system = !!state?.my_vpn?.system_vpn, on = myVpn || system;
  const text = myVpn ? 'VPN on · My VPN carries the wallet’s traffic' : system ? 'VPN on · your phone’s VPN carries the wallet’s traffic' : 'VPN off · peers and our nodes see your IP address';
  return element('p', { class: `vpn-status ${on ? 'on' : 'off'}`, id: 'vpn-status', 'data-on': String(on) }, icon(on ? 'shield-check' : 'shield'), document.createTextNode(text));
}
/** "Use a VPN" guide: what a VPN hides, what it doesn't, and how to turn one on (Android links its own My VPN screen). */
function showVpnGuide() {
  modal('Use a VPN.', [
    vpnStatusLine(),
    settingsSection('What a VPN hides', element('p', { class: 'card-note', text: 'Your IP address. Parano1d World nodes, blockchain peers, the picture server and price sources see the VPN’s address instead of yours.' })),
    settingsSection('What it doesn’t hide', element('p', { class: 'card-note', text: 'The addresses you look up in Fast: our nodes still see those, from the VPN’s address. Bluetooth: nearby phones are reached directly, never through a VPN. And the VPN provider itself sees your traffic’s destinations.' })),
    settingsSection('How to turn one on', element('p', { class: 'card-note', text: 'Use your VPN provider’s Android app, or import your own WireGuard configuration in My VPN. Parano1d never runs a VPN server of its own.' }),
      element('button', { class: 'primary-button', id: 'vpn-guide-open', text: 'Open My VPN', onclick: () => { $('modal').close(); MyVpn.show(); } }))], 'PRIVACY');
}

/** iOS 68 key passphrase, optional on every wallet (required on a cold phone): a second seal on the wallet record. */
function settingsPassphrase() {
  const on = !!state.key_passphrase, signer = state.cold?.role === 'signer';
  const field = (id, placeholder) => element('input', { type: 'password', id, class: 'cold-passphrase', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', placeholder, 'aria-label': placeholder, maxlength: '1024' });
  const take = id => { const f = $(id); const v = f ? f.value : ''; if (f) f.value = ''; return v; };
  const nodes = [settingsBack('Security', () => openSettingsPage('security')), settingsHero('shield-check', 'Key passphrase', on ? 'On: your wallet is sealed a second time with your passphrase.' : 'Optional: a second seal on your wallet, with a passphrase only you know.')];
  nodes.push(settingsSection('How it works', element('p', { class: 'card-note', text: 'Your wallet record is already encrypted with a key kept in this phone’s secure hardware. A key passphrase seals it again with a key made from your passphrase (Argon2id). The passphrase is never stored.' }),
    element('p', { class: 'card-note', text: 'It’s asked every time the wallet unlocks. While the wallet is locked, its keys leave memory, so new messages, balance checks and nearby helping wait until you open it again.' }),
    element('p', { class: 'card-note orange', text: 'No one can recover a forgotten passphrase. If you forget it, this phone’s sealed copy can be removed and the same wallet restored from its recovery key; contacts and chat history on this phone are lost.' })));
  if (!on) {
    nodes.push(settingsSection('Turn on', field('passphrase-new', 'New key passphrase'), field('passphrase-again', 'Type it again'),
      element('button', { class: 'primary-button', id: 'passphrase-set', text: 'Set key passphrase', onclick: e => run(e.currentTarget, async () => {
        const passphrase = take('passphrase-new'), confirm = take('passphrase-again');
        state = await native('key_passphrase_set', { passphrase, confirm }); render(); openSettingsPage('passphrase'); toast('Key passphrase set.');
      }, 'Sealing… this takes a moment') }),
      element('p', { class: 'card-note', text: 'At least 8 characters. A few random words is strongest.' })));
  } else {
    nodes.push(settingsSection('Change', field('passphrase-old', 'Current key passphrase'), field('passphrase-new', 'New key passphrase'), field('passphrase-again', 'Type it again'),
      element('button', { class: 'outline-button', id: 'passphrase-change', text: 'Change key passphrase', onclick: e => run(e.currentTarget, async () => {
        const old_passphrase = take('passphrase-old'), passphrase = take('passphrase-new'), confirm = take('passphrase-again');
        state = await native('key_passphrase_change', { old_passphrase, passphrase, confirm }); render(); openSettingsPage('passphrase'); toast('Key passphrase changed.');
      }, 'Checking…') })));
    // iOS 69: optional, off by default; hidden on a cold signer (it always asks); turned off with the passphrase.
    if (!signer) nodes.push(settingsSection('Approvals', settingsRow({ icon: 'shield-check', id: 'passphrase-every-approval', title: 'Ask before every approval',
      control: settingsToggle('Ask before every approval', !!state.prefs?.passphrase_every_approval, async () => {
        state = await native('prefs_set', { passphrase_every_approval: !state.prefs?.passphrase_every_approval });
      }) }),
      element('p', { class: 'card-note', text: 'After your fingerprint or screen lock, also type your key passphrase before each payment, signature or other approval.' })));
    nodes.push(signer ? settingsSection('Turn off', element('p', { class: 'card-note', text: 'A cold phone keeps its key passphrase. Stop cold mode first.' }))
      : settingsSection('Turn off', field('passphrase-current', 'Current key passphrase'),
        element('button', { class: 'outline-button danger', id: 'passphrase-remove', text: 'Remove key passphrase', onclick: e => run(e.currentTarget, async () => {
          state = await native('key_passphrase_remove', { passphrase: take('passphrase-current') }); render(); openSettingsPage('passphrase'); toast('Key passphrase removed.');
        }, 'Checking…') }),
        element('p', { class: 'card-note', text: 'Removing it leaves the phone’s own encryption only.' })));
  }
  return ['Key passphrase', nodes];
}

/** Mesh chain refresh (iOS 68): refresh through a nearby phone, and helping nearby phones (off by default). */
function settingsMeshRefresh() {
  const paranoid = !!state.paranoid_mode, cold = state.cold?.role === 'signer';
  return ['Nearby refresh', [settingsBack('Privacy and network', () => openSettingsPage('privacynet')), settingsHero('nearby', 'Nearby refresh', 'When a phone has no internet and its saved balance is from an earlier payment period.'),
    settingsSection('This phone offline',
      settingsRow({ icon: 'nearby', title: 'Refresh through a nearby phone', id: 'mesh-refresh-open', detail: paranoid ? 'Off in Parano1d mode' : cold ? 'Off on a cold phone' : 'Ask a nearby phone that helps', onclick: () => { if (!paranoid && !cold) MeshUI.show(); } })),
    settingsSection('Helping others',
      settingsRow({ icon: 'users', title: 'Help nearby phones refresh', id: 'mesh-help-row', detail: paranoid ? 'Off in Parano1d mode' : 'Off by default. Only while this phone is online and unlocked, at most 3 times in 10 minutes.',
        control: (() => { const t = settingsToggle('Help nearby phones refresh', !!state.mesh_help && !paranoid, async () => { state = await native('mesh_help', { enabled: !state.mesh_help }); });
          if (paranoid || cold) t.disabled = true; return t; })() }),
      element('p', { class: 'card-note', text: 'Helping looks up the other phone’s coins through Parano1d World nodes, so this phone and that node learn one public address. No keys leave either phone, and the other phone checks everything itself.' }))]];
}


/** iOS 230 large-payment pause: off by default; from 1000 NOID; a zero or invalid amount never pauses. */
function largePaymentsSetting() {
  const p = state.prefs || {}, on = !!p.large_payments, threshold = p.large_payments_threshold ?? '1000';
  const valid = /^\d{1,12}(\.\d{1,6})?$/.test(threshold) && Number(threshold) > 0;
  const toggle = settingsRow({ icon: 'shield', id: 'large-payments-row', title: 'Pause before large payments',
    control: settingsToggle('Pause before large payments', on, async () => { state = await native('prefs_set', { large_payments: !on }); }) });
  const input = element('input', { id: 'large-payments-threshold', type: 'text', inputmode: 'decimal', value: threshold, 'aria-label': 'Large payment amount in NOID', class: 'inline-amount' });
  input.addEventListener('change', () => run(null, async () => { state = await native('prefs_set', { large_payments_threshold: input.value.trim() }); refreshSettings(); }));
  return element('div', {}, toggle,
    on ? element('label', { class: 'settings-row', id: 'large-payments-from' }, element('span', { text: 'From' }), input, element('span', { class: 'card-note', text: 'NOID' })) : '',
    on && !valid ? element('p', { class: 'card-note orange', id: 'large-payments-invalid', text: 'Enter an amount above zero.' }) : '',
    element('p', { class: 'card-note', text: 'After your fingerprint, screen lock or app code, payments of this size or more (amount plus fee) wait 10 seconds so you can cancel. Nothing is signed until the wait ends.' }));
}

function settingsChat() {
  return ['Chat', [settingsBack(), settingsHero('chat', 'Chat', ''),
    settingsSection('How messages travel',
      settingsRow({ icon: 'globe', title: 'Online message delivery', detail: 'Encrypted through chat.parano1d.org, which can’t read messages but sees which chat identities talk and when. Off: nearby phones only.',
        control: settingsToggle('Online message delivery', !!state.online_delivery, async () => { state = await native('online_delivery', { enabled: !state.online_delivery }); }) }),
      // iOS 58: on by default. Off drops messages from people who aren't contacts (answers to your own requests still arrive).
      settingsRow({ icon: 'inbox', title: 'Allow chat requests', detail: 'People in #parano1d can ask to chat privately. You accept or decline in Requests. Off: messages from people who aren’t contacts are dropped.',
        control: settingsToggle('Allow chat requests', state.allow_chat_requests !== false, async () => { state = await native('chat_requests_allow', { enabled: state.allow_chat_requests === false }); }) }),
      settingsRow({ icon: 'nearby', title: 'Nearby relay', detail: 'Pass messages to nearby phones over Bluetooth.', onclick: () => openSettingsPage('nearby') }),
      element('div', { id: 'public-chat-setting' })),
    settingsSection('Your avatar', element('button', { class: 'settings-row icon-row', id: 'personalize-avatar', onclick: () => Avatars.showSettings() },
      Avatars.own(element('span', { class: 'avatar row-avatar', 'data-own-avatar': '' })), element('span', { class: 'row-text' }, element('strong', { text: 'Personalize avatar' }), element('small', { text: 'A character, pixel art, symbol or monogram' })), element('span', { class: 'settings-chevron', 'aria-hidden': 'true', text: '›' }))),
    settingsSection('Your contacts',
      settingsRow({ icon: 'block', title: 'Blocked contacts', onclick: () => ChatSafety.blockedList() }),
      settingsRow({ icon: 'flag', title: 'Chat rules', onclick: () => ChatSafety.showRules() }),
      settingsRow({ icon: 'layers', title: 'Chat storage', onclick: () => void ChatStorageUI.open() }))],
  () => renderPublicChatSetting()];
}

function settingsNearby() {
  return ['Nearby relay', [settingsBack('Chat', () => openSettingsPage('chat')), settingsHero('nearby', 'Nearby relay', 'Messages and payments with nearby phones over Bluetooth.'), element('div', { id: 'nearby-panel' })], () => renderNearbyPanel()];
}

function settingsNotifications() {
  if (!miningAlertState) loadMiningAlerts().then(() => { if (settingsPage === 'notifications') refreshSettings(); });
  const a = state.alerts || {};
  const alert = (key, name, title) => settingsRow({ icon: name, title, id: `alert-${key}`, control: settingsToggle(title, !!a[key], async () => {
    if (!a[key] && a.allowed === false) { await native('notification_settings'); toast('Allow notifications for Parano1d, then turn this on.'); return; }
    state = await native('alerts_set', { [key]: !a[key] });
  }) });
  return ['Notifications', [settingsBack('Wallet', () => openSettingsPage('wallet')), settingsHero('bell', 'Notifications', 'Alerts show amounts and names, never full addresses or keys. Hide balances hides amounts too.'),
    // iOS 236: one switch per asset and direction. New switches start from the old combined ones.
    settingsSection('Received',
      alert('balance', 'receive', 'NOID'), alert('tokens_in', 'layers', 'Tokens'), alert('nfts_in', 'photo', 'NFTs'),
      element('p', { class: 'card-note', text: 'Each alert says what changed: the amount, the token or NFT and the block it was verified at. A NOID increase can include a transfer, a reward or returned change; review history to identify it.' })),
    settingsSection('Sent',
      alert('sends', 'outgoing', 'NOID'), alert('tokens_out', 'layers', 'Tokens'), alert('nft_changes', 'photo', 'NFTs'),
      element('p', { class: 'card-note', text: 'You\'re alerted when a send from this phone goes out and again when it confirms, with a shortened recipient and transaction ID. You\'re also alerted if anything leaves this wallet from somewhere else.' })),
    // iOS 71: tap payment notices. A refusal and a late confirmation are always posted; Confirmed follows NOID received.
    settingsSection('Tap payments', element('div', { id: 'tap-alerts' },
      settingsRow({ icon: 'close', title: 'Not accepted', detail: 'Always on' }),
      settingsRow({ icon: 'clock', title: 'Confirmed late', detail: 'Always on' }),
      settingsRow({ icon: 'check', title: 'Confirmed', detail: `Follows NOID received (${a.balance ? 'on' : 'off'})` })),
      element('p', { class: 'card-note', text: 'A tap payment that isn’t accepted, or that confirms after it was reported as not accepted, is always reported, so you never hand over goods for a payment that didn’t arrive.' })),
    settingsSection('Mining', settingsRow({ icon: 'mining', title: 'Mining alerts', id: 'notifications-mining-alerts', detail: miningAlertState?.any ? 'On' : 'Off',
      onclick: () => { miningAlertsFrom = 'notifications'; openSettingsPage('miningalerts'); } })),
    settingsSection('Private chat', alert('messages', 'chat', 'New private messages'),
      element('p', { class: 'card-note', text: 'Alerts say only that a new private message arrived. Message text is never shown in alerts. Tap an alert to open the conversation after unlocking.' })),
    settingsSection('Delivery', alert('foreground', 'bell', 'Show alerts while the app is open'), element('div', { id: 'background-setting' }),
      settingsRow({ icon: 'settings', title: 'Open Android notification settings', onclick: () => run(null, () => native('notification_settings')) }))], () => renderBackgroundSetting()];
}

// ---- Mining alerts (iOS 203 MiningAlertsSettingsView): every alert off by default; checks run on this phone only ----
let miningAlertState = null, miningAlertError = '', miningAlertsFrom = 'notifications';
async function loadMiningAlerts() { try { miningAlertState = await native('mining_alerts'); } catch { } return miningAlertState; }
function openMiningAlerts(from = 'mining') { miningAlertsFrom = from; miningAlertError = ''; openSettingsPage('miningalerts'); loadMiningAlerts().then(() => { if (settingsPage === 'miningalerts') refreshSettings(); }); }
function settingsMiningAlerts() {
  const a = miningAlertState || {};
  if (!miningAlertState) loadMiningAlerts().then(() => { if (settingsPage === 'miningalerts') refreshSettings(); });
  const save = async changes => {
    miningAlertError = '';
    try { miningAlertState = await native('mining_alerts_set', changes); }
    catch (error) { miningAlertError = explainError(error.message); } // refused: the switch stays off
    refreshSettings(); MiningUI.paintIfShown?.();
  };
  const sw = (key, name, title) => settingsRow({ icon: name, title, id: `mining-alert-${key}`, control: connectionToggle(title, !!a[key], () => save({ [key]: !a[key] })) });
  const margin = a.margin || 5;
  const stepper = a.hot ? element('div', { class: 'settings-line mining-margin', id: 'mining-alert-margin' }, element('span', { class: 'row-text' }, element('strong', { text: 'Warn me' }), element('small', { text: `${margin} °C before the limit` })),
    element('button', { class: 'outline-button', 'aria-label': 'Warn closer to the limit', ...(margin <= 1 ? { disabled: '' } : {}), text: '−', onclick: () => save({ margin: margin - 1 }) }),
    element('button', { class: 'outline-button', 'aria-label': 'Warn further from the limit', ...(margin >= 20 ? { disabled: '' } : {}), text: '+', onclick: () => save({ margin: margin + 1 }) })) : '';
  const back = miningAlertsFrom === 'mining' ? settingsBack('Mining', () => $('modal').close()) : settingsBack('Notifications', () => openSettingsPage('notifications'));
  return ['Mining alerts', [back, settingsHero('bell', 'Mining alerts', 'When a computer needs you. No addresses or amounts.'),
    settingsSection('Alert me when', sw('offline', 'globe', 'A computer goes offline'), sw('safety', 'shield', 'A safety stop or cooldown happens'),
      sw('hot', 'thermometer', 'A GPU runs hot'), stepper, sw('stopped', 'clock', 'Mining stops by itself'), sw('rejects', 'flag', 'Rejected shares go above 5%'),
      miningAlertError ? element('p', { class: 'mining-note orange', id: 'mining-alerts-error', text: miningAlertError }) : ''),
    settingsSection('How they arrive',
      element('details', { class: 'advanced-settings', id: 'mining-alerts-how' }, element('summary', { text: 'When you’ll get them' }),
        element('p', { class: 'card-note', text: 'While Parano1d is open, every computer is checked about once a minute, so alerts arrive within a minute or two.' }),
        element('p', { class: 'card-note', text: 'While it’s closed, Android decides when the app may check, about every 15 minutes or longer. Battery saver can delay checks.' }),
        element('p', { class: 'card-note', text: 'A computer counts as offline after two missed checks in a row, and you’re told when it’s back.' }),
        element('p', { class: 'card-note', text: 'Alerts come only from the signed status your own computers send this phone. Nothing is sent to a notification service.' }),
        a.background === false ? element('p', { class: 'card-note orange', text: 'This phone’s mining keys need you to unlock each time, so checks only run while Parano1d is open.' }) : ''),
      settingsRow({ icon: 'settings', title: 'Open Android notification settings', onclick: () => run(null, () => native('notification_settings')) }))]];
}

// ---- Voice & car (the design notes, Android): every car option is off until turned on; turning one on
// shows what it allows and asks for the fingerprint or screen lock. Android has no voice commands for apps yet. ----
let voiceState = null, voiceError = '';
async function loadVoice() { try { voiceState = await native('mining_voice'); } catch { } return voiceState; }
const VOICE_NOTICES = {
  mining_status: ['Mining status in the car', 'Your computers’ names and status will show on the car screen while your phone is connected and unlocked.'],
  mining_stop: ['Stop mining from the car', 'Anyone in the car with your unlocked phone connected could stop mining on your computers. Each Stop is confirmed on the car screen first.'],
  mining_start_stop: ['Start and stop mining from the car', 'Anyone in the car with your unlocked phone connected could start or stop mining on your computers. Only start mining if nothing else is mining on that computer’s GPUs.'],
  confirm_start_stop: ['Start and Stop without a fingerprint', 'Start and Stop in the Mining tab will work with a tap while your wallet is unlocked.'],
  chat_read: ['Read messages in the car', 'While Android Auto is connected and your wallet is unlocked, new private messages show on the car screen with the sender’s name, and Android Auto can read them aloud. Google’s Android Auto handles the text. Messages stay end-to-end encrypted on the relay.'],
  chat_send: ['Reply by voice in the car', 'Your spoken reply goes through Google’s speech recognition before it’s encrypted and sent. Replies go only to your saved contacts, and only while your wallet is unlocked.'],
};
function voiceNotice(key) {
  const [title, text] = VOICE_NOTICES[key];
  return new Promise(resolve => {
    let answered = false; const answer = yes => { if (answered) return; answered = true; resolve(yes); };
    modal(title, [element('p', { class: 'card-note', id: 'voice-notice', text }),
      element('button', { class: 'primary-button', id: 'voice-notice-go', text: key === 'confirm_start_stop' ? 'Turn off' : 'Turn on', onclick: () => answer(true) }),
      element('button', { class: 'outline-button', text: 'Cancel', onclick: () => { answer(false); $('modal').close(); } })], 'VOICE');
    $('modal').addEventListener('close', () => answer(false), { once: true });
  });
}
function settingsVoice() {
  const v = voiceState || {};
  if (!voiceState) loadVoice().then(() => { if (settingsPage === 'voice') refreshSettings(); });
  const loosening = key => key === 'confirm_start_stop' ? v[key] !== false : !v[key];
  const flip = async key => {
    voiceError = '';
    const next = key === 'confirm_start_stop' ? v[key] === false : !v[key];
    if (loosening(key) && !(await voiceNotice(key))) { openSettingsPage('voice'); return; }
    try { voiceState = await native('mining_voice_set', { [key]: next }); }
    catch (error) { voiceError = explainError(error.message); } // not confirmed: nothing changes
    openSettingsPage('voice');
  };
  const sw = (key, name, title, detail) => settingsRow({ icon: name, title, detail, id: `voice-${key}`, control: connectionToggle(title, key === 'confirm_start_stop' ? v[key] !== false : !!v[key], () => flip(key)) });
  const nodes = [settingsBack('Look and device', () => openSettingsPage('look')), settingsHero('mining', 'Voice & car', 'Everything here is off until you turn it on.')];
  if (v.car_available) nodes.push(settingsSection('Android Auto · mining',
    sw('mining_status', 'mining', 'Mining status in the car', 'Each computer: name, Mining, Idle or Offline, hashrate and hottest GPU. Never an address, pool, payout or amount.'),
    sw('mining_stop', 'shield', 'Stop mining from the car', 'One tap on a computer, then Stop to confirm.'),
    sw('mining_start_stop', 'bolt', 'Start and stop mining from the car', 'Only one of these two can be on.'),
    element('p', { class: 'card-note', text: 'The car screen needs your phone unlocked, and stays off while Offline mode or My VPN is on. A computer’s own “Allow control from a phone” switch always wins. Every Start or Stop from the car shows a notification on this phone.' })));
  if (v.car_available) nodes.push(settingsSection('Android Auto · messages', ...(v.paranoid
    ? [settingsRow({ icon: 'chat', title: 'Read messages in the car', id: 'voice-chat_read', detail: 'Off in Parano1d mode' }), settingsRow({ icon: 'send', title: 'Reply by voice in the car', id: 'voice-chat_send', detail: 'Off in Parano1d mode' }),
       element('p', { class: 'card-note', id: 'voice-chat-paranoid', text: 'Parano1d mode turns these off, because Android Auto handles speech and text through Google.' })]
    : [sw('chat_read', 'chat', 'Read messages in the car', 'Sender and text on the car screen, only while Android Auto is connected and your wallet is unlocked. Payment messages are never read out.'),
       sw('chat_send', 'send', 'Reply by voice in the car', 'Dictate a reply to a saved contact. Nothing is sent while the wallet is locked.')])));
  nodes.push(settingsSection('In the app',
    sw('confirm_start_stop', 'shield-check', 'Fingerprint or screen lock for Start and Stop', v.confirm_start_stop === false ? 'Off: Start and Stop work with a tap while your wallet is unlocked.' : 'Asked each time you start or stop mining.'),
    voiceError ? element('p', { class: 'mining-note orange', id: 'voice-error', text: voiceError }) : ''));
  nodes.push(settingsSection('Never in the car or by voice',
    element('p', { class: 'card-note', id: 'voice-never', text: 'Sending NOID, tokens or NFTs; approving payment requests; showing keys or the backup; pairing computers; changing mining power, temperature limit, safety stop or CPU threads. Payout, pool and miner programs can only be changed on the computer itself.' }),
    element('p', { class: 'card-note', text: 'Voice commands through Google Assistant or Gemini aren’t available on Android yet.' })));
  return ['Voice & car', nodes];
}

function settingsNfts() {
  return ['NFTs', [settingsBack('Wallet', () => openSettingsPage('wallet')), settingsHero('photo', 'NFTs', 'Every picture is checked against the blockchain.'),
    settingsSection('Pictures', settingsRow({ icon: 'photo', title: 'Show NFT and token artwork', detail: 'Pictures load from tradedata.parano1d.org, which can see your IP address and which images you view. Each image is checked against its on-chain metadata hash. On by default; turn it off here. Offline mode always blocks it.',
      control: settingsToggle('Show NFT and token artwork', state.prefs?.external_media !== false, async () => { await setArtwork(state.prefs?.external_media === false); }) })),
    settingsSection('Hidden', settingsRow({ icon: 'eye', title: 'Hidden assets', detail: HiddenAssets.count() ? `${HiddenAssets.count()} hidden` : 'None', id: 'hidden-assets-row', onclick: () => openSettingsPage('hidden') }))]];
}
/** iOS 59: tokens, NFTs and collections hidden with a long press. Display only, kept on this phone; they still count as held. */
function settingsHiddenAssets() {
  const list = HiddenAssets.list();
  const rows = list.map(h => settingsRow({ icon: h.kind === 'token' ? 'layers' : 'photo', title: h.label || (h.kind === 'collection' ? 'Collection' : h.kind === 'nft' ? 'NFT' : 'Token'), detail: h.kind === 'collection' ? 'Collection' : h.kind === 'nft' ? 'NFT' : 'Token',
    control: element('button', { class: 'text-button', text: 'Show', onclick: (e) => { e.stopPropagation(); HiddenAssets.show(h.kind, h.id); openSettingsPage('hidden'); } }) }));
  return ['Hidden assets', [settingsBack('NFTs', () => openSettingsPage('nfts')),
    settingsSection('', ...(rows.length ? rows : [element('p', { class: 'card-note', text: 'Nothing is hidden. Touch and hold a token, NFT or collection to hide it.' })])),
    rows.length ? element('button', { class: 'outline-button', id: 'hidden-show-all', text: 'Show all', onclick: () => { HiddenAssets.showAll(); openSettingsPage('hidden'); } }) : '',
    element('p', { class: 'card-note', text: 'Hidden assets still count as held and can still be chosen in Send. Hiding a collection also hides NFTs from it that arrive later.' })]];
}

function settingsNetwork() {
  const livePrices = state.prefs?.live_prices !== false;
  const backgroundNode = state.prefs?.background_node !== false;
  const relays = field('Delivery relays · one HTTPS address per line', { multiline: true, value: (state.settings?.relays || []).join('\n'), placeholder: 'https://your-relay.example' });
  const rpc = field('Your own node (optional) · tried first', { value: state.settings?.rpc || '', placeholder: 'https://your-node.example/rpc' });
  const backups = field('Backup nodes · up to three, one per line. Fast mode tries the Parano1d World node, your nodes, the public node chat.parano1d.org, then mainnet peers. Your phone verifies every answer. Parano1d mode always uses peers.', { multiline: true, value: (state.settings?.rpc_backups || []).join('\n'), placeholder: 'https://backup-node.example/rpc' });
  const save = element('button', { class: 'primary-button', text: 'Save connection settings ↗', onclick: () => run(save, async () => {
    state = await native('settings', { relays: relays.input.value.split('\n').map((s) => s.trim()).filter(Boolean), rpc: rpc.input.value.trim(), rpc_backups: backups.input.value.split('\n').map((s) => s.trim()).filter(Boolean) }); $('modal').close(); render(); await poll();
  }) });
  // iOS 229 (owner: "all wallets should work the same"): one Connection choice, Fast (default) or Parano1d.
  const paranoidOn = !!state.paranoid_mode;
  const pickMode = (on) => run(null, async () => { if (on === paranoidOn) return; state = await native('paranoid_mode', { enabled: on }); render(); refreshSettings(); });
  const modes = element('div', { class: 'segmented connection-mode', id: 'connection-mode', role: 'group', 'aria-label': 'Connection' },
    element('button', { type: 'button', 'data-mode': 'fast', class: paranoidOn ? '' : 'active', 'aria-pressed': String(!paranoidOn), text: 'Fast', onclick: () => pickMode(false) }),
    element('button', { type: 'button', 'data-mode': 'paranoid', class: paranoidOn ? 'active' : '', 'aria-pressed': String(paranoidOn), text: 'Parano1d', onclick: () => pickMode(true) }));
  return ['Network', [settingsBack('Privacy and network', () => openSettingsPage('privacynet')), settingsHero('globe', 'Network', ''),
    settingsSection('Connection', element('div', { class: 'settings-line-block' }, modes,
      element('p', { class: 'card-note', id: 'connection-mode-note', text: paranoidOn
        ? 'Parano1d: peers only. No server sees your address. Slower, especially the first check.'
        : 'Fast (default): data comes from the Parano1d World node, your backup nodes, the public node, then peers. Your phone checks every answer; a node can slow it down but never change an answer.' }))),
    settingsSection('Internet',
      settingsRow({ icon: 'globe', title: 'Offline mode', id: 'offline-row', detail: 'Pauses every internet request. Bluetooth keeps working. Turns on by itself when there’s no internet.',
        control: settingsToggle('Offline mode', !!state.offline, async () => { state = await native('offline_mode', { enabled: !state.offline }); }) }),
      settingsRow({ icon: 'receive', title: 'Live USD estimates', detail: `Price requests omit your wallet address. Estimates need a price at most 30 minutes old. Paused while My VPN is on.${priceFresh() ? ` Updated ${time(usdQuote.updated_ms)}.` : ''}`,
        control: settingsToggle('Live USD estimates', livePrices, async () => { state = await native('prefs_set', { live_prices: !livePrices }); usdQuote = null; refreshUsd(true); }) })),
    settingsSection('Verification', element('div', { id: 'node-setting' }),
      settingsRow({ icon: 'refresh', title: 'Update in background', detail: 'While charging on Wi-Fi, Android may run the on-device node with the app closed, so the chain, tokens and NFTs are close to current when you open it. Public chain data only: no keys, nothing is signed or sent.',
        control: settingsToggle('Update in background', backgroundNode, async () => { state = await native('prefs_set', { background_node: !backgroundNode }); }) }),
      settingsRow({ icon: 'check', title: 'Network check', detail: 'Internet, My VPN, node, peers, tokens and NFTs, chat safety list', onclick: showNetworkCheck })),
    element('details', { class: 'advanced-settings' }, element('summary', { text: 'Advanced' }), element('p', { text: 'Backup nodes and message relays. Your phone verifies every answer from them.' }), rpc.label, backups.label, relays.label, save,
      settingsRow({ icon: 'nearby', title: 'My VPN and connections', detail: 'Peers, My VPN and nearby', onclick: showConnections }), element('p', { text: 'Direct-message encryption: X25519 and XSalsa20-Poly1305. The community chat and NOID payments are public.' }))],
  () => renderNodeSetting()];
}

/** iOS AccountsView: master keys on this phone, then the accounts derived from the selected one. */
function settingsAccounts(manage = false) {
  const here = () => openSettingsPage(manage ? 'accountsmanage' : 'accounts');
  const a = state.accounts || { wallets: [] };
  const roots = a.wallets, current = roots.find((w) => w.root === a.selected_root) || roots[0];
  const call = (op, args = {}, done) => run(null, async () => { const next = await native(op, args); state = next; render(); refreshSettings(); done?.(next); });
  const ask = (title, label, value, save, note) => {
    const input = element('input', { value, maxlength: '40', 'aria-label': label });
    const go = element('button', { class: 'primary-button', text: 'Save', onclick: () => { const name = input.value.trim(); if (!name) return; $('modal').close(); save(name); } });
    modal(title, [note ? element('p', { class: 'rename-what', id: 'rename-what', text: note }) : '', element('label', { class: 'field' }, element('span', { text: label }), input),
      element('p', { class: 'card-note', text: 'The name is saved only on this device. Names never change addresses, keys or backups.' }), go,
      element('button', { class: 'outline-button', text: 'Cancel', onclick: here })], 'WALLETS');
  };
  // 19 Dec (owner: "make it clearer what you are naming"; handoff-all-1219-wallet-and-key-naming): a pencil by every
  // name, a sheet that says which level it renames and what it covers, and KEY / WALLET labels.
  const shortAddr = (address) => `${address.slice(0, 9)}…${address.slice(-6)}`;
  const DEFAULT_KEY_NAME = /^(Wallet \d+|Main wallet)$/;
  const renameKey = (w) => {
    const names = w.accounts.slice(0, 3).map(acc => `${acc.name} (${shortAddr(acc.address)})`).join(', ') + (w.accounts.length > 3 ? ', …' : '');
    ask('Rename master key', 'Master key name', w.name, (name) => call('accounts_rename_root', { root: w.root, name }, here),
      w.accounts.length === 1 ? `This key holds 1 wallet: ${names}. The key's backup is unchanged.` : `This key holds ${w.accounts.length} wallets: ${names}. The key's backup is unchanged.`);
  };
  const renameWallet = (w, acc) => ask('Rename wallet', 'Wallet name', acc.name, (name) => call('accounts_rename', { root: w.root, index: acc.index, name }, () => {
    // When the key holds only this wallet and still has its default name, offer to name both (never silently).
    if (w.accounts.length === 1 && DEFAULT_KEY_NAME.test(w.name) && name !== w.name) modal('Name the key too?', [
      element('p', { text: `Also call the key "${name}"? It is now called "${w.name}".` }),
      element('button', { class: 'primary-button', id: 'rename-key-too', text: 'Yes', onclick: () => { $('modal').close(); call('accounts_rename_root', { root: w.root, name }, here); } }),
      element('button', { class: 'outline-button', id: 'rename-key-keep', text: `Keep "${w.name}"`, onclick: here })], 'WALLETS');
    else here();
  }), `This address: ${shortAddr(acc.address)}, under the key ${w.name}.`);
  const pencil = (label, onclick, id) => element('button', { class: 'icon-button rename-pencil', id, 'aria-label': label, onclick }, icon('pencil'));
  const levelChip = (text) => element('small', { class: 'account-tag level-tag', text });
  const confirmRemove = (title, text, action) => modal(title, [element('p', { text }),
    element('button', { class: 'primary-button danger-fill', text: 'Remove from this device', onclick: action }),
    element('button', { class: 'outline-button', text: 'Cancel', onclick: here })], 'WALLETS');
  const rootMenu = (w, i) => modal(w.name, [element('div', { class: 'modal-actions' },
    w.root === current?.root ? '' : element('button', { id: 'key-open', text: 'Open this key', onclick: () => { $('modal').close(); call('accounts_select', { root: w.root }, here); } }),
    element('button', { id: 'key-rename', text: 'Rename key', onclick: () => renameKey(w) }),
    w.root === a.default_root ? '' : element('button', { id: 'key-default', text: 'Open at launch if the last wallet is gone', onclick: () => { $('modal').close(); call('accounts_default', { root: w.root }, here); } }),
    roots.length > 1 ? element('button', { text: 'Reorder wallets', onclick: reorderWallets }) : '',
    element('button', { text: w.hidden ? 'Show in the main list' : 'Hide from the main list', onclick: () => { $('modal').close(); call('accounts_hide', { root: w.root, hidden: !w.hidden }, here); } }),
    w.origin ? '' : element('button', { class: 'danger', text: 'Remove from this device', onclick: () => confirmRemove(`Remove ${w.name}?`, 'This deletes its local key and saved account list from this phone. It does not move or erase on-chain funds. Confirm you have its master key backup. Pending payments block removal.', () => { $('modal').close(); call('accounts_remove_root', { root: w.root }, here); }) }))], 'WALLET');
  // iOS 200: drag to reorder. The wallet order is saved in the encrypted store (Save / Cancel);
  // the account order is how this phone lists them, saved as each row is moved (as iOS's UserDefaults order).
  const reorderWallets = () => ReorderList.open({ title: 'Reorder wallets', eyebrow: 'WALLETS', mode: 'save',
    items: roots.map((w) => ({ id: w.root, title: w.name, subtitle: `${w.root.slice(0, 10)}…${w.root.slice(-6)}`, icon: 'wallet' })),
    onSave: async (order) => { const next = await native('accounts_order', { roots: order }); state = next; render(); refreshSettings(); here(); },
    onCancel: here });
  const orderKey = (root) => `accounts-order:${root}`;
  const orderedAccounts = (w) => {
    let saved = []; try { saved = JSON.parse(localStorage.getItem(orderKey(w.root)) || '[]'); } catch { }
    const rank = new Map(saved.map((index, at) => [index, at]));
    return w.accounts.slice().sort((x, y) => (rank.has(x.index) ? rank.get(x.index) : 1e6 + x.index) - (rank.has(y.index) ? rank.get(y.index) : 1e6 + y.index));
  };
  const reorderAccounts = () => ReorderList.open({ title: 'Reorder accounts', eyebrow: 'ACCOUNTS', mode: 'live',
    items: orderedAccounts(current).map((acc) => ({ id: String(acc.index), title: acc.name, subtitle: `${acc.address.slice(0, 10)}…${acc.address.slice(-6)} · #${acc.index}`, icon: 'person' })),
    onSave: async (order) => { try { localStorage.setItem(orderKey(current.root), JSON.stringify(order.map(Number))); } catch { } },
    onDone: here });
  const walletRow = (w, i) => element('div', { class: `account-root${w.root === current?.root ? ' selected' : ''}`, 'data-root': w.root },
    element('button', { class: 'settings-row icon-row', 'aria-pressed': String(w.root === current?.root), onclick: () => { if (w.root !== current?.root) call('accounts_select', { root: w.root }, here); } },
      settingsIcon('wallet'), element('span', { class: 'row-text' }, element('strong', { text: w.name }), levelChip('KEY'),
        element('small', { class: 'addr', text: `${w.root.slice(0, 10)}…${w.root.slice(-6)}` }),
        w.root === a.default_root ? element('small', { class: 'account-tag', text: 'DEFAULT' }) : '', w.hidden ? element('small', { class: 'account-tag muted', text: 'HIDDEN FROM MAIN LIST' }) : ''),
      w.root === current?.root ? element('span', { class: 'row-check on', 'aria-hidden': 'true' }, icon('check')) : element('span')),
    element('button', { class: 'icon-button', 'aria-label': `Options for ${w.name}`, onclick: () => rootMenu(w, i) }, icon('more')));
  const accountRow = (acc) => element('div', { class: `account-row${acc.index === current.selected ? ' selected' : ''}`, 'data-index': String(acc.index) },
    element('button', { class: 'settings-row icon-row', role: 'radio', 'aria-checked': String(acc.index === current.selected), onclick: () => { if (acc.index !== current.selected) call('accounts_select', { root: current.root, index: acc.index }, here); } },
      settingsIcon('person'), element('span', { class: 'row-text' }, element('strong', { text: acc.name }), element('small', { class: 'addr', text: `${acc.address.slice(0, 10)}…${acc.address.slice(-6)} · #${acc.index}${acc.used ? ' · used' : ''}` })),
      acc.index === current.selected ? element('span', { class: 'row-check on', 'aria-hidden': 'true' }, icon('check')) : element('span')),
    element('button', { class: 'icon-button', 'aria-label': `Options for ${acc.name}`, onclick: () => modal(acc.name, [element('div', { class: 'modal-actions' },
      element('button', { text: 'Rename', onclick: () => renameWallet(current, acc) }),
      current.accounts.length > 1 ? element('button', { class: 'danger', text: 'Remove account', onclick: () => confirmRemove(`Remove ${acc.name}?`, 'This removes the account from the list, not its funds or master key. You can derive it again with its account index.', () => { $('modal').close(); call('accounts_remove', { root: current.root, index: acc.index }, here); }) }) : '',
      element('button', { text: 'Cancel', onclick: here }))], 'ACCOUNT') }, icon('more')));
  const scanFrom = current?.scan_next || 0;
  const separate = (mode) => { $('modal').close(); WalletSetup.open(mode, { separate: true }); };
  // iOS 41–43 (#29, #32, #34, #35): a total card for the open key, one balance card per wallet (name with a pencil,
  // balance, short address with copy / share / QR, "Verified · block N", Open / Default, trash), then Add, Import / New,
  // View master key backup and Organize and manage. Other master keys are collapsible cards.
  const saved = (address) => WalletBalances.get(address);
  const short = (address) => `${address.slice(0, 9)}…${address.slice(-6)}`;
  const openAddress = state.profile?.address || '';
  const card = (w, acc) => {
    const open = acc.address === openAddress, known = open && state.chain?.balance ? WalletBalances.afterSending(acc.address, { balance: state.chain.balance, height: state.chain.balance_height || state.chain.height }) : saved(acc.address);
    const pick = () => { if (!open) call('accounts_select', { root: w.root, index: acc.index }, here); };
    return element('div', { class: `wallet-card${open ? ' open' : ''}`, 'data-address': acc.address, 'data-index': String(acc.index) },
      element('div', { class: 'wallet-card-top' },
        element('button', { class: 'wallet-card-name', 'aria-label': `Rename wallet ${acc.name}`, onclick: () => renameWallet(w, acc) },
          element('strong', { text: acc.name }), icon('pencil')), levelChip('WALLET'),
        open ? element('small', { class: 'account-tag', text: 'OPEN' }) : '', w.root === a.default_root && acc.index === 0 ? element('small', { class: 'account-tag muted', text: 'DEFAULT' }) : '',
        acc.index === 0 || w.accounts.length < 2 ? '' : element('button', { class: 'icon-button wallet-card-trash', 'aria-label': `Remove ${acc.name}`, onclick: () => confirmRemove(`Remove ${acc.name}?`, 'This removes the wallet from this list, not its funds or master key. You can add it again from the same key.', () => { $('modal').close(); call('accounts_remove', { root: w.root, index: acc.index }, here); }) }, icon('trash'))),
      // The card content opens the wallet; the icons are real buttons of their own (iOS: a big button swallows inner taps).
      element('div', { class: 'wallet-card-body', role: 'button', tabindex: '0', onclick: pick, onkeydown: (e) => { if (e.key === 'Enter') pick(); } },
        element('strong', { class: 'wallet-card-balance', text: hideBalances ? '••••' : known ? `${known.balance} NOID` : 'Not checked yet' }),
        element('small', { class: 'card-note', text: known?.height ? (known.after_sending ? `After sending · block ${Number(known.height).toLocaleString()}` : `Verified · block ${Number(known.height).toLocaleString()}${open ? '' : ' · saved'}`) : open ? 'Checking…' : 'Open it to check' })),
      element('div', { class: 'wallet-card-address' }, element('small', { class: 'mono', text: short(acc.address) }),
        element('button', { class: 'icon-button', 'aria-label': `Copy ${acc.name} address`, onclick: () => run(null, async () => { await native('copy', { text: acc.address }); toast('Address copied.'); }) }, icon('copy')),
        element('button', { class: 'icon-button', 'aria-label': `Share ${acc.name} address`, onclick: () => run(null, () => native('share', { text: acc.address })) }, icon('share')),
        element('button', { class: 'icon-button', 'aria-label': `QR code for ${acc.name}`, onclick: () => showAddressQr(acc.name, acc.address) }, icon('scan'))));
  };
  const total = (w) => {
    let sum = 0n, all = true;
    for (const acc of w.accounts) { const k = (acc.address === openAddress && state.chain?.balance ? WalletBalances.afterSending(acc.address, { balance: state.chain.balance, height: state.chain.balance_height || state.chain.height }) : saved(acc.address))?.balance; if (k == null) { all = false; continue; } try { sum += microNoid(k); } catch { all = false; } }
    return element('div', { class: 'wallet-total' }, element('div', { class: 'wallet-key-head' }, levelChip('KEY'),
        element('small', { text: `${w.name} · ${w.accounts.length} wallet${w.accounts.length === 1 ? '' : 's'}` }), pencil(`Rename key ${w.name}`, () => renameKey(w), 'current-key-rename')),
      element('strong', { text: hideBalances ? '••••' : `${formatMicronoid(sum)} NOID` }), all ? '' : element('small', { class: 'card-note', text: 'Wallets not checked yet aren’t counted.' }));
  };
  const add = (w) => element('button', { class: 'primary-button', id: w === current ? 'accounts-add' : undefined, text: 'Add wallet under this key', onclick: () => call('accounts_add', { root: w.root }, (r) => { if (r.added_used) toast(`Found ${r.added_used} used wallet${r.added_used === 1 ? '' : 's'} from this key.`); }) });
  const otherKey = (w) => element('details', { class: 'wallet-key', 'data-root': w.root }, element('summary', {}, levelChip('KEY'), element('strong', { text: w.name }), element('small', { text: ` · ${w.accounts.length} wallet${w.accounts.length === 1 ? '' : 's'}` }),
      // 19 Dec (iOS 117): each other key has its own pencil and ⋯ menu (Open this key, Rename, Open at launch if the last wallet is gone).
      pencil(`Rename key ${w.name}`, (e) => { e.preventDefault(); renameKey(w); }),
      element('button', { class: 'icon-button', 'aria-label': `Options for key ${w.name}`, onclick: (e) => { e.preventDefault(); rootMenu(w); } }, icon('more'))),
    ...orderedAccounts(w).map(acc => card(w, acc)));
  const others = roots.filter(w => w !== current && !w.hidden);
  if (manage) return ['Organize wallets', [settingsBack('Your wallets', () => openSettingsPage('accounts')),
    settingsSection('Master keys', ...roots.map(walletRow),
      roots.length > 1 ? settingsRow({ icon: 'menu', title: 'Reorder wallets', id: 'accounts-reorder-wallets', onclick: reorderWallets }) : '',
      element('p', { class: 'card-note', text: 'Use each key’s menu to rename, choose which opens if the last one is gone, hide, or remove it. Reorder wallets lets you drag them into any order. The wallet you used last opens at the next unlock; the default opens only if that one is gone or hidden. Hiding changes only this list, not on-chain visibility.' }),
      ''),
    current ? settingsSection(`Wallets under ${current.name}`, ...orderedAccounts(current).map(accountRow),
      current.accounts.length > 1 ? settingsRow({ icon: 'menu', title: 'Reorder accounts', id: 'accounts-reorder', onclick: reorderAccounts }) : '') : '',
    current ? settingsSection('Find previously used accounts',
      element('p', { class: 'card-note', text: 'Scanning sends 20 derived public addresses to NOID Scan, never your key. Explorer history is incomplete: an empty result does not prove an account is unused.' }),
      element('button', { class: 'outline-button', id: 'accounts-scan', text: `Scan wallets ${scanFrom + 1}–${scanFrom + 20}`, onclick: () => call('accounts_scan', { root: current.root }, (r) => toast(r.scan_found ? `Found ${r.scan_found} used account${r.scan_found === 1 ? '' : 's'}.` : `No used accounts found in ${r.scan_range}.`)) })) : '',
    element('p', { class: 'card-note', text: 'Chat keeps the same identity whichever wallet you choose.' })]];
  return ['Your wallets', [settingsBack('Wallet', () => openSettingsPage('wallet')),
    current ? total(current) : '',
    current ? element('div', { class: 'wallet-cards', id: 'wallet-cards' }, ...orderedAccounts(current).map(acc => card(current, acc))) : '',
    current ? add(current) : '',
    element('p', { class: 'card-note', text: 'Add first looks for used wallets of this key (addresses only). A new one is made only if none are found.' }),
    element('div', { class: 'charge-actions' },
      element('button', { class: 'outline-button', id: 'accounts-import', text: 'Import key', onclick: () => separate('import') }),
      element('button', { class: 'outline-button', id: 'accounts-create', text: 'New separate key', onclick: () => separate('create') })),
    others.length ? settingsSection('Other master keys', ...others.map(otherKey)) : '',
    settingsSection('',
      state.watch_only ? '' : settingsRow({ icon: 'key', title: 'View master key backup', id: 'accounts-backup', onclick: () => { $('modal').close(); WalletSetup.open('backup'); } })),
    settingsRow({ icon: 'menu', title: 'Organize and manage', id: 'accounts-manage', onclick: () => openSettingsPage('accountsmanage') })]];
}

/** Last verified balance per wallet address, kept on this phone only, so the Wallets page can show other wallets
 *  as "saved" (iOS shows a light verified check; Android shows the last one this phone verified). */
const WalletBalances = {
  get(address) {
    const mine = this.stored(address);
    // iOS 233/237: the other wallets of this key, checked on this phone after the open one.
    const other = state?.other_balances?.[address];
    const found = other?.balance && (!mine || Number(other.height) >= Number(mine.height)) ? { balance: other.balance, height: other.height } : mine;
    return found ? this.afterSending(address, found) : found;
  },
  /** iOS 59–61: after a send between your own wallets, the sender's saved balance leaves out the pending send (amount
   *  and fee) until a newer check includes it, so the total never counts the same NOID twice. */
  afterSending(address, found) {
    let pending = 0n;
    // Same rule as Home's "after sending" (pendingForBalance in app.js), for this wallet at the height shown.
    const open = address === state?.profile?.address;
    for (const p of pendingForBalance(open ? undefined : address, found.height)) { try { pending += microNoid(p.amount) + microNoid(p.fee || '0'); } catch { } }
    if (!pending) return found;
    let total; try { total = microNoid(found.balance); } catch { return found; }
    return { ...found, balance: formatMicronoid(total > pending ? total - pending : 0n), after_sending: true };
  },
  /** Peer review 8 Dec (iOS AF-04): kept in the app's encrypted store (state.saved_balances, native SavedBalances), not
   *  WebView storage. Older copies in WebView storage are moved there once, then removed. */
  stored(address) {
    const s = state?.saved_balances?.[address];
    if (s?.balance) return { balance: s.balance, height: s.height };
    let old = null; try { old = JSON.parse(localStorage.getItem(`wallet-balance:${address}`) || 'null'); } catch { }
    return old?.balance ? old : null;
  },
  moved: false,
  moveOld() {
    if (this.moved || !state?.profile) return; this.moved = true;
    let keys = []; try { for (let i = 0; i < localStorage.length; i++) { const k = localStorage.key(i); if (k?.startsWith('wallet-balance:')) keys.push(k); } } catch { return; }
    for (const k of keys) {
      let v = null; try { v = JSON.parse(localStorage.getItem(k) || 'null'); } catch { }
      const address = k.slice('wallet-balance:'.length);
      const drop = () => { try { localStorage.removeItem(k); } catch { } };
      if (!v?.balance || !Number(v.height)) { drop(); continue; }
      native('wallet_balance_save', { address, balance: String(v.balance), height: Number(v.height) }).then(r => { if (r?.saved) this.keep(address, String(v.balance), Number(v.height)); drop(); }).catch(() => { this.moved = false; });
    }
  },
  keep(address, balance, height) { if (!state) return; const s = state.saved_balances?.[address]; if (s && Number(s.height) > height) return; state.saved_balances = { ...(state.saved_balances || {}), [address]: { balance, height } }; },
  save() {
    this.moveOld();
    const address = state?.profile?.address, c = state?.chain;
    if (!address || !c?.balance || !(c.balance_height || c.height)) return;
    const height = Number(c.balance_height || c.height), old = this.stored(address);
    if (old && Number(old.height) > height) return;
    if (old && old.balance === c.balance && Number(old.height) === height && state?.saved_balances?.[address]) return;
    const balance = String(c.balance);
    this.keep(address, balance, height);
    native('wallet_balance_save', { address, balance, height }).catch(() => { });
  },
};
function showAddressQr(name, address) {
  const box = element('div', { class: 'qr', id: 'wallet-qr' });
  if (window.qrcode) { const code = qrcode(0, 'M'); code.addData(address); code.make(); box.innerHTML = code.createSvgTag({ cellSize: 4, margin: 3, scalable: true }); }
  modal(name, [box, element('p', { class: 'mono card-note', text: address }),
    element('button', { class: 'outline-button', text: 'Back', onclick: () => openSettingsPage('accounts') })], 'WALLET');
}
function codeLabel(kind) { return kind === 'four' ? '4-digit PIN' : kind === 'password' ? 'password' : '6-digit PIN'; }
/** Owner 7 Dec: "Delete everything from this phone" — like clearing the app's storage, after a typed DELETE and a fresh approval. */
function confirmEraseEverything() {
  // iOS 73: also ask parano1dworld.com to hide this identity's public #parano1d posts (on by default).
  let forget = true;
  const forgetToggle = connectionToggle('Also ask to hide my public #parano1d posts', forget, async () => {
    forget = !forget; forgetToggle.setAttribute('aria-checked', String(forget)); forgetToggle.firstChild.textContent = forget ? 'On' : 'Off';
  });
  forgetToggle.id = 'erase-forget-toggle';
  const forgetSwitch = settingsRow({ icon: 'chat', title: 'Also ask to hide my public #parano1d posts', id: 'erase-forget-row', control: forgetToggle });
  const field = element('input', { id: 'erase-everything-confirm', class: 'cold-passphrase', autocomplete: 'off', autocapitalize: 'characters', spellcheck: 'false', placeholder: 'Type DELETE', 'aria-label': 'Type DELETE to confirm' });
  modal('Delete everything?', [
    element('p', { text: 'This removes every wallet and key, your chats, contacts, address book and settings from this phone. The app then closes and starts fresh.' }),
    element('p', { class: 'card-note orange', text: 'Your NOID and NFTs stay on the blockchain, but only your recovery key brings them back. Write it down or save a backup first. No one, including KoAjent, can recover it.' }),
    forgetSwitch,
    element('p', { class: 'card-note', text: 'Sends one signed request to parano1dworld.com before anything is deleted. It also removes this phone from instant alerts.' }),
    field,
    element('button', { class: 'primary-button danger-fill', id: 'erase-everything-go', text: 'Delete everything', onclick: e => run(e.currentTarget, async () => {
      const confirm = field.value.trim().toUpperCase(); field.value = '';
      if (confirm !== 'DELETE') throw new Error('Type DELETE to confirm.');
      await native('erase_everything', { confirm, forget });
    }, 'Deleting…') }),
    element('button', { class: 'outline-button', text: 'Cancel', onclick: () => openSettingsPage('security') })], 'DELETE DATA');
}
function confirmEraseOnTen() {
  modal('Enable local-key erase?', [element('p', { text: 'The tenth confirmed wrong app PIN/password entry deletes the local wallet key on this phone. This cannot be undone without the original master key. Anyone holding the phone can deliberately trigger it. Fingerprint and phone-PIN failures do not count.' }),
    element('button', { class: 'primary-button danger-fill', id: 'erase-ten-confirm', text: 'Enable erase after 10 wrong entries', onclick: () => run(null, async () => { state = await native('app_code_erase', { enabled: true }); render(); openSettingsPage('security'); }) }),
    element('button', { class: 'outline-button', text: 'Keep it off', onclick: () => openSettingsPage('security') })], 'APP LOCK');
}
/** iOS AppCodeSetupView: an app PIN or password, separate from the phone's screen lock. Required once a wallet exists, as on iOS. */
const AppCodeSetup = (() => {
  let kind = 'six', first = '', confirming = false, required = false, view = null;
  const PREDICTABLE = ['1234', '4321', '0123', '9876', '123456', '654321', '012345', '987654', '1212', '121212'];
  const digits = () => kind === 'four' ? 4 : kind === 'six' ? 6 : 0;
  function check(code) {
    const n = digits();
    if (n) { if (!new RegExp(`^[0-9]{${n}}$`).test(code)) throw new Error(`Enter exactly ${n} digits.`); if (new Set(code).size < 2 || PREDICTABLE.includes(code)) throw new Error('Choose a less predictable PIN.'); }
    else if (code.length < 12 || code.length > 128 || !code.trim()) throw new Error('Use a password of 12–128 characters.');
  }
  function paint(errorText = '') {
    const input = element('input', { id: 'app-code-input', type: 'password', autocomplete: 'off', 'aria-label': kind === 'password' ? 'Password' : 'PIN', inputmode: digits() ? 'numeric' : 'text', maxlength: digits() ? String(digits()) : '128', placeholder: digits() ? '•'.repeat(digits()) : 'Password' });
    const go = element('button', { class: 'primary-button', id: 'app-code-continue', text: confirming ? 'Save app lock' : 'Continue', onclick: () => advance(input) });
    input.addEventListener('keydown', (e) => { if (e.key === 'Enter') advance(input); });
    const kinds = element('div', { class: 'app-code-kinds', role: 'group', 'aria-label': 'App lock type' }, ...[['six', '6-digit PIN'], ['four', '4-digit PIN'], ['password', 'Password']].map(([k, label]) =>
      element('button', { class: kind === k ? 'active' : '', 'aria-pressed': String(kind === k), text: label, onclick: () => { kind = k; first = ''; confirming = false; paint(); } })));
    view.replaceChildren(element('div', { class: 'app-code-card' },
      element('img', { class: 'app-code-logo', src: 'brand.svg', alt: '' }),
      element('h1', { text: confirming ? 'Confirm your code.' : 'Make it personal.' }),
      element('p', { class: 'app-code-sub', text: confirming ? 'Enter the same code again.' : 'Create an app lock. This is separate from your phone’s screen lock.' }),
      errorText ? element('p', { class: 'app-code-error', role: 'alert', text: errorText }) : '',
      confirming ? '' : kinds,
      !confirming && kind === 'four' ? element('p', { class: 'card-note', text: 'A 4-digit PIN is easier to guess. Six digits is recommended.' }) : '',
      !confirming && kind === 'password' ? element('p', { class: 'card-note', text: 'Use 12–128 characters. This is not your wallet master key.' }) : '',
      input, go,
      confirming ? element('button', { class: 'text-button', text: 'Start again', onclick: () => { first = ''; confirming = false; paint(); } }) : '',
      required ? '' : element('button', { class: 'text-button', id: 'app-code-cancel', text: 'Cancel', onclick: close }),
      element('p', { class: 'card-note', text: 'Local to this phone. Ten incorrect attempts require a reset with your phone’s screen lock; funds are never erased unless you turn on local key erase.' })));
    setTimeout(() => input.focus(), 50);
  }
  async function advance(input) {
    const code = input.value; input.value = '';
    try {
      check(code);
      if (!confirming) { first = code; confirming = true; paint(); return; }
      if (code !== first) throw new Error('The codes did not match. Enter the same code again to confirm.');
      const saved = first; first = '';
      const firstSetup = !state.app_code?.set;
      $('app-code-continue').disabled = true; $('app-code-continue').textContent = 'Saving…';
      if (firstSetup) offerPending(true);
      try { state = await native('app_code_set', { kind, code: saved }); }
      catch (failed) { first = saved; if (firstSetup) offerPending(false); throw failed; }
      close(); render(); toast('App lock saved.'); offerUnlock();
    } catch (error) { paint(explainError(error.message)); }
  }
  function open(isRequired) {
    required = !!isRequired; kind = 'six'; first = ''; confirming = false;
    if (!view) { view = element('section', { id: 'app-code-setup', class: 'app-code-setup', role: 'dialog', 'aria-modal': 'true', 'aria-label': 'App lock' }); document.body.append(view); }
    try { $('modal').open && $('modal').close(); } catch { }
    view.hidden = false; paint();
  }
  function close() { first = ''; confirming = false; if (view) { view.hidden = true; view.replaceChildren(); } }
  // iOS 201: right after a new or restored wallet gets its app code, offer the phone's own unlock once.
  // The offer is remembered until answered, so it still shows if the app closes in between.
  const OFFER = 'biometricOfferPending.v1';
  function offerPending(on) { try { on ? localStorage.setItem(OFFER, '1') : localStorage.removeItem(OFFER); } catch { } }
  function offerUnlock() {
    let pending = false; try { pending = localStorage.getItem(OFFER) === '1'; } catch { }
    if (!pending || !state?.app_code?.set || state.locked) return;
    const security = state.security || {};
    if (!security.available || security.enabled) { offerPending(false); return; }
    if ($('modal').open) return;
    offerPending(false); // one time: closing the sheet any way counts as Not now
    const yes = element('button', { class: 'primary-button', id: 'unlock-offer-yes', text: 'Use fingerprint or screen lock', onclick: () => run(yes, async () => {
      state = await native('app_lock', { enabled: true }); $('modal').close(); render();
    }) });
    modal('Unlock with fingerprint or screen lock?', [element('p', { text: 'Open your wallet with your fingerprint or phone screen lock instead of typing your app code. You can change this anytime in Settings → Wallet.' }),
      yes, element('button', { class: 'outline-button', id: 'unlock-offer-no', text: 'Not now', onclick: () => { offerPending(false); $('modal').close(); } })], 'APP LOCK');
  }
  /** Like iOS: once a wallet exists on this phone, an app code must be set before the wallet opens. */
  function enforce() {
    const needed = !!state?.app_code && !state.app_code.set && !!state.profile && !state.watch_only && !state.locked && !WalletSetup.active();
    if (needed && (!view || view.hidden)) open(true);
    else if (!needed && required && view && !view.hidden) close();
    else if (!needed && (!view || view.hidden)) offerUnlock();
  }
  // Leaving the app clears anything typed, like iOS.
  document.addEventListener('visibilitychange', () => { if (document.hidden && view && !view.hidden) { first = ''; confirming = false; paint(); } });
  return { open, close, enforce, active: () => !!view && !view.hidden };
})();
const AUTO_LOCK = [[0, 'Off while app is open'], [30, '30 seconds'], [60, '1 minute'], [300, '5 minutes'], [900, '15 minutes']];
function autoLockLabel(seconds) { return (AUTO_LOCK.find(([s]) => s === seconds) || [, `${seconds} seconds`])[1]; }
function settingsAutoLock() {
  const current = state.auto_lock_seconds ?? 60;
  return ['Auto-lock', [settingsBack('Security', () => openSettingsPage('security')), settingsHero('clock', 'Auto-lock', ''),
    settingsSection('Inactivity period', ...AUTO_LOCK.map(([seconds, title]) => settingsRow({ icon: 'clock', title, check: seconds === current, id: `auto-lock-${seconds}`,
      onclick: () => run(null, async () => { state = await native('auto_lock', { seconds }); render(); refreshSettings(); }) }))),
    element('p', { class: 'card-note', text: 'Off keeps the wallet open until you lock it or leave the app; it locks as soon as the app leaves the screen. Other periods include time away from the app.' })]];
}
/** Watch-only: change the watched address (iOS "Watch-only address"). Watching never enables sending. */
function watchAddressEditor() {
  const input = element('input', { id: 'watch-address-input', value: state.watch_address || '', autocapitalize: 'off', autocomplete: 'off', spellcheck: 'false', placeholder: 'o1…', 'aria-label': 'Watched address' });
  const save = element('button', { class: 'outline-button', text: 'Change watched address', id: 'watch-address-save', onclick: () => run(save, async () => {
    state = await native('watch_start', { address: input.value.trim() }); render(); toast('Now watching this address.'); refreshSettings();
  }) });
  return element('div', { class: 'watch-address-editor' }, input, save, element('p', { class: 'card-note', text: 'Watch-only never enables sending. Create or import a wallet to use local signing.' }));
}
/** Send screen layout (iOS SendLayout): Standard or Quick. Both use the same review and confirmation. */
function sendLayoutRow() {
  let value = 'quick'; try { value = localStorage.getItem('send.layout.v2') === 'standard' ? 'standard' : 'quick'; } catch { }
  const select = element('select', { class: 'avatar-select', id: 'send-layout', 'aria-label': 'Preferred layout' }, element('option', { value: 'standard', text: 'Standard Send' }), element('option', { value: 'quick', text: 'Quick Send' }));
  select.value = value; select.addEventListener('change', () => { try { localStorage.setItem('send.layout.v2', select.value); } catch { } });
  return element('label', { class: 'settings-line icon-row avatar-option' }, settingsIcon('send'), element('span', { class: 'row-text' }, element('strong', { text: 'Preferred layout' }), element('small', { text: 'Both layouts use the same review and confirmation.' })), select);
}
function settingsAppearance() {
  const current = state.settings?.theme || 'system';
  // Tapping a look applies it at once; the page stays open and redraws in the new look.
  const looks = SETTINGS_LOOKS.map(([value, title, detail, name]) => settingsRow({ icon: name, title, detail, check: value === current, id: `look-${value}`,
    onclick: () => run(null, async () => { if ((state.settings?.theme || 'system') === value) return; state = await native('theme', { value }); render(); refreshSettings(); }) }));
  const mining = typeof MiningUI !== 'undefined';
  // Order (update 194 §2): header card, Main tabs, the looks, then Balances.
  return ['Appearance', [settingsBack('Look and device', () => openSettingsPage('look')), settingsHero('palette', 'Appearance', 'Looks only. Everything works the same in every look.'),
    (mining || typeof GiftCardsUI !== 'undefined' || typeof ExtraTab !== 'undefined') ? settingsSection('Main tabs',
      mining ? settingsRow({ icon: 'mining', title: 'Mining tab', detail: 'Show Mining in the tab bar to check and start or stop your own mining computers. This phone never mines.',
        control: settingsToggle('Mining tab', MiningUI.tabOn(), async () => { const on = !MiningUI.tabOn(); MiningUI.setTab(on); if (!on && tab === 'mining') selectTab('wallet'); }) }) : '',
      typeof GiftCardsUI !== 'undefined' ? settingsRow({ icon: 'gift', title: 'Gift Cards tab', id: 'giftcards-tab-row', detail: 'Show Gift Cards in the tab bar: make gift cards and paper wallets, check merch cards and claim.',
        control: settingsToggle('Gift Cards tab', GiftCardsUI.tabOn(), async () => { const on = !GiftCardsUI.tabOn(); GiftCardsUI.setTab(on); if (!on && tab === 'giftcards') selectTab('wallet'); }) }) : '',
      typeof ExtraTab !== 'undefined' ? ExtraTab.settingsRow() : '') : '',
    settingsSection('Look', ...looks),
    settingsSection('Balances',
      settingsRow({ icon: 'eye-off', title: 'Hide balances', detail: 'Shows dots instead of amounts on Home and on your watch.',
        control: settingsToggle('Hide balances', hideBalances, async () => { const next = !hideBalances; await native('watch_settings_set', { hide_balances: next }); hideBalances = next; }) }))]];
}

function settingsAbout() {
  return ['About', [settingsBack('Look and device', () => openSettingsPage('look')), settingsHero('info', 'About', ''),
    settingsSection('This app', element('div', { class: 'settings-line icon-row' }, settingsIcon('cube'), element('span', { class: 'row-text' }, element('strong', { text: 'Version' })), element('span', { class: 'row-value', text: state.app_version || '—' }))),
    settingsSection('Privacy and help',
      settingsRow({ icon: 'shield', title: 'Privacy', detail: 'What stays on this phone and what the network sees', onclick: showPrivacy }),
      settingsRow({ icon: 'flag', title: 'Crash reports', detail: 'Review and share saved crash details', onclick: showCrashReports }),
      settingsRow({ icon: 'layers', title: 'Open-source licenses', onclick: () => run(null, () => native('open_link', { url: 'https://github.com/ignotusnemo/paramo1d' })) }))]];
}

/** More (Home), iOS 51/247 #63: ordered by use, no header card. Get paid (Android, both editions) follows Claim a gift card,
 *  as on the internal iOS app. */
function showHomeMore() {
  const go = (work) => () => { $('modal').close(); work(); };
  const watch = !!state?.watch_only;
  modal('More', [settingsSection('',
    settingsRow({ icon: 'history', title: 'Activity', id: 'more-activity', onclick: showHistory }),
    watch || !state?.accounts ? '' : settingsRow({ icon: 'wallet', title: 'Your wallets', id: 'more-wallets', onclick: () => openSettingsPage('accounts') }),
    watch ? '' : settingsRow({ icon: 'layers', title: 'Combine coins', id: 'more-combine', onclick: go(showCombineCoins) }),
    settingsRow({ icon: 'book', title: 'Address book', id: 'more-address-book', onclick: () => AddressBook.show() }),
    watch ? '' : settingsRow({ icon: 'users', title: 'Connected contacts', id: 'more-connected', onclick: () => showConnectedContacts() }),
    typeof GiftCardsUI === 'undefined' || watch ? '' : settingsRow({ icon: 'gift', title: 'Gift cards', id: 'more-giftcards', onclick: go(() => selectTab('giftcards')) }),
    settingsRow({ icon: 'key', title: 'Cold wallet', detail: 'Air-gapped signing by QR code', id: 'more-cold', onclick: () => ColdWalletUI.show() }),
    watch ? '' : settingsRow({ icon: 'download', title: 'Claim a gift card', id: 'more-gift', onclick: () => Payments.showGift() }),
    // iOS 73: one Tap to pay entry with a Pay / Get paid switch.
    watch ? '' : settingsRow({ icon: 'nearby', title: 'Tap to pay', detail: 'Pay or get paid by holding phones together · works without internet', id: 'more-tap', onclick: () => showTapHub('pay') }),
    settingsRow({ icon: 'receive', title: 'Get paid', id: 'more-get-paid', onclick: () => Payments.open() }),
    settingsRow({ icon: 'photo', title: 'NFT gallery', id: 'more-gallery', onclick: () => showNftGallery() }),
    watch ? '' : settingsRow({ icon: 'users', title: 'A contact’s NFTs', id: 'more-contact-nfts', onclick: () => showContactNfts() }),
    settingsRow({ icon: 'settings', title: 'Settings', id: 'more-settings', onclick: go(showSettings) }))], 'WALLET');
}

/** Conversation options: the same icon rows; destructive rows are red. */
function showChatOptions(scope = chat) {
  if (!scope) return;
  const peer = scope.startsWith('d:') ? contact(scope.slice(2)) : null;
  const rows = [];
  if (peer) rows.push(settingsRow({ icon: 'users', title: 'View contact', onclick: () => showContact(peer) }));
  const keys = [...document.querySelectorAll('#conversation-list [data-chat-key]')].map(n => n.dataset.chatKey).filter((k, i, a) => a.indexOf(k) === i);
  if (keys.length > 1 && keys.includes(scope)) rows.push(settingsRow({ icon: 'up', title: 'Move to top', onclick: () => run(null, async () => { await ChatSafety.move(keys, scope, -keys.length); $('modal').close(); }) }));
  rows.push(settingsRow({ icon: 'person', title: peer ? 'Share my selected avatar' : 'Share my selected avatar publicly', onclick: () => Avatars.share(scope), id: 'share-avatar' }));
  rows.push(settingsRow({ icon: 'layers', title: 'Manage chat storage', onclick: () => void ChatStorageUI.open() }), settingsRow({ icon: 'block', title: 'Blocked contacts', onclick: () => ChatSafety.blockedList() }));
  const danger = [settingsRow({ icon: 'trash', title: 'Clear history', danger: true, onclick: () => void ChatStorageUI.open(scope) })];
  if (peer) {
    const blocked = ChatSafety.isBlocked(peer.id);
    danger.push(settingsRow({ icon: 'block', title: blocked ? 'Unblock contact' : 'Block contact', danger: !blocked, onclick: (event) => run(event.currentTarget, async () => { blocked ? await ChatSafety.unblock(peer.id) : await ChatSafety.block(peer.id); $('modal').close(); toast(blocked ? 'Contact unblocked.' : 'Contact blocked on this device. No report was sent.'); }) }));
    danger.push(settingsRow({ icon: 'trash', title: 'Delete chat', danger: true, onclick: () => showDeleteConversation(scope) }));
  }
  modal(peer?.name || 'Community', [settingsSection('Conversation', ...rows), settingsSection('', ...danger)], 'CHAT OPTIONS');
}
