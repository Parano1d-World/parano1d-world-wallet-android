'use strict';
// Token and NFT sends (iOS 165 planner + wallet core, see AssetSend.java). Same steps as iPhone:
// recipient → verified plan and canonical review → confirm the full address and amount → approve
// within 60 seconds → signed → submitted. Pending transfers stay reserved until verified settlement.
const AssetSendUI = (() => {
  let pending = { entries: [], loaded: 0 }, reconcileAt = 0;
  const lockedNft = (collection, serial) => pending.entries.some(e => e.state === 'authorized' || e.state === 'preparing'
    ? e.request?.action === 'transfer_nft' && e.request?.collection_id === collection && String(e.request?.serial) === String(serial) : false);
  const pendingToken = asset => pending.entries.some(e => (e.state === 'authorized' || e.state === 'preparing') && e.request?.asset_id === asset);
  async function refreshPending(force) {
    if (!state?.profile || (!force && Date.now() - pending.loaded < 15000)) return;
    pending.loaded = Date.now();
    try { pending = { ...(await native('asset_pending')), loaded: Date.now() }; scheduleAssetRender(); } catch { }
    // Release reservations only on verified evidence (finalized receipt or verified expiry), at most every 2 minutes.
    if (pending.entries.some(e => e.state === 'authorized') && state?.connection?.online && Date.now() > reconcileAt) {
      reconcileAt = Date.now() + 120000;
      native('asset_reconcile').then(r => { if (r?.pending) { pending = { ...r.pending, loaded: Date.now() }; scheduleAssetRender(); } }).catch(() => {});
    }
  }
  function toUnits(text) {
    const value = String(text).trim().replace(',', '.');
    if (!/^\d+(?:\.\d{1,6})?$/.test(value) || !/[1-9]/.test(value)) throw new Error('Enter an amount greater than zero, with up to six decimal places.');
    const [whole, frac = ''] = value.split('.');
    return (BigInt(whole) * 1000000n + BigInt(frac.padEnd(6, '0'))).toString();
  }

  /** item: {type:'nft', collection_id, serial} or {type:'token', asset_id, units}; media from AssetIndex. */
  function show(item, media) {
    if (!state?.backup_saved) { modal('Save a backup first', [...blockedNotices()], 'SEND'); return; }
    const nft = item.type === 'nft';
    if (nft && lockedNft(item.collection_id, item.serial)) { toast('This NFT has a pending transfer and is locked until it settles.'); return; }
    const address = field('Recipient NOID address', { placeholder: 'o1…' });
    const amount = nft ? null : field(item.locked && item.locked !== '0' ? `Amount · ${media?.symbol || media?.name || 'token'} (${micro(item.units)} can be sent; ${micro(item.locked)} locked)` : `Amount · ${media?.symbol || media?.name || 'token'} (you have ${micro(item.units)})`, { placeholder: '0.00' });
    if (amount) amount.input.inputMode = 'decimal';
    const go = element('button', { class: 'primary-button', text: 'Review transfer ↗', onclick: () => review(item, media, address.input.value.trim(), amount?.input.value, go) });
    // iOS 166: bring token/NFT data up to the verified block straight away, instead of at review time.
    const ready = element('p', { class: 'card-note', text: 'Getting tokens and NFTs ready…' });
    if (state?.connection?.online) native('asset_sync').then(() => { ready.textContent = 'Tokens and NFTs are up to date with the verified block.'; }).catch(() => { ready.textContent = 'Couldn’t update tokens and NFTs yet. Open Settings → Network check.'; ready.onclick = showNetworkCheck; });
    else ready.textContent = 'Offline: transfers can be reviewed once you reconnect.';
    const art = media?.thumbnail ? element('img', { class: 'send-asset-art', src: media.thumbnail, alt: '' }) : element('span');
    modal(nft ? 'Send NFT' : `Send ${media?.symbol || media?.name || 'token'}`, [...blockedNotices().slice(0, 2),
      element('div', { class: 'send-asset-head' }, art, element('span', {}, element('strong', { text: media?.name || (nft ? `NFT #${item.serial}` : 'Token') }), element('small', { text: nft ? `No. ${item.serial}` : 'Token transfer' }))),
      scannedField('address', address), amount ? amount.label : element('span'), ready,
      nft ? '' : stakedSection(item.asset_id),
      element('p', { class: 'card-note', text: 'Your phone plans this transfer from its own verified State, checks peers’ pending transactions, and shows the exact review before anything is signed.' }), go], 'SEND');
  }

  /** 15 Dec (iOS 103/104): the token's "Staked" section: one card per stake from this phone's verified holdings (outputs
   *  with the same unlock block add up), soonest first: amount, lock period, % done with a bar, start and unlock blocks,
   *  and time left. A start this phone didn't sign is taken from the program's 7/30/90-day terms and marked "(about)".
   *  For ONE, the fund's payouts and the estimated reward follow. Blocks are about 30 s apart. */
  function stakedSection(assetId) {
    const { tip, locks } = stakeLocks(assetId);
    if (!locks.length) return '';
    const name = assetId === ONE_ASSET ? 'No One' : '';
    const cards = locks.map(({ at, units, from, about }) => {
      const left = Math.max(0, at - tip), days = Math.round(left * 30 / 86400);
      const when = new Date(Date.now() + left * 30000).toLocaleDateString((window.P1WI18N?.lang || 'en'), { day: 'numeric', month: 'short' });
      const share = from && at > from ? Math.min(1, Math.max(0, (tip - from) / (at - from))) : null;
      const amount = `${micro(String(units))}${name ? ` ${name}` : ''}`;
      return element('div', { class: 'staked-row stake-card', 'data-unlock': String(at) },
        element('div', { class: 'stake-head' }, element('span', { class: 'stake-icon', 'aria-hidden': 'true' }, icon('lock')),
          element('strong', { text: hideBalances ? 'Staked' : `${amount} staked` })),
        from ? element('small', { class: 'card-note stake-period', text: about ? `${lockPeriod(at - from)} (about)` : lockPeriod(at - from) }) : '',
        share == null ? '' : element('small', { class: 'card-note stake-pct', text: `${Math.round(share * 100)}% done` }),
        share == null ? '' : stakeBar(share),
        element('div', { class: 'stake-blocks' },
          element('span', { text: from ? (about ? `Started #${from.toLocaleString('en-US')} (about)` : `Started #${from.toLocaleString('en-US')}`) : '' }),
          element('span', { text: `Unlocks #${at.toLocaleString('en-US')}` })),
        element('small', { class: 'card-note', text: days === 1 ? `About 1 day left · unlocks about ${when}` : days > 1 ? `About ${days} days left · unlocks about ${when}` : `Unlocks about ${when}` }));
    });
    const note = element('p', { class: 'card-note', id: 'stake-auto-unlock', text: 'Unlocks by itself at its unlock block. Nothing to claim.' });
    // 15 Dec (handoff-all-1215-staking-estimate-big-number): each stake's estimate, a total card after the last one,
    // then the fund's payouts; filled in once the explorer answers.
    fillStakeRewards(cards, cards[cards.length - 1], assetId, true);
    return element('section', { class: 'staked-section', id: 'staked-section' }, element('span', { class: 'eyebrow', text: 'STAKED' }), ...cards, note);
  }

  let reviewButton = null;
  window.parano1dReviewStep = text => { if (reviewButton && typeof text === 'string') reviewButton.textContent = text; };
  async function review(item, media, to, amountText, button) {
    const twin = to && lookalikeAddress(to);
    if (twin && !confirmedLookalikes.has(to)) { showLookalikeCheck(to, twin, () => review(item, media, to, amountText, null)); return; }
    await run(button, async () => {
      if (!/^o1[0-9a-z]{20,126}$/.test(to)) throw new Error('Enter the recipient’s full NOID address.');
      if (to === state.profile.address) throw new Error('That is this wallet’s own address.');
      const request = item.type === 'nft' ? { action: 'transfer_nft', collection_id: item.collection_id, serial: String(item.serial), recipient: to }
        : { action: 'transfer_token', asset_id: item.asset_id, units: toUnits(amountText), recipient: to };
      if (request.units && BigInt(request.units) > BigInt(item.units || '0')) throw new Error(item.locked && item.locked !== '0' ? 'That is more than you can send now. Locked tokens can’t be sent until their unlock block.' : 'That is more than this wallet holds.');
      // iOS 178: the button says which step the review is on; each review still checks the chain before signing.
      reviewButton = button;
      if (button && state.chain?.running) button.textContent = 'Waiting for the node’s current chain check to finish…';
      // iOS 229: if the asset State only needs its holdings refreshed at the verified block, do that here and continue
      // instead of stopping at "Refresh holdings at verified block N". The review still checks everything again.
      const prepare = () => native('asset_send_prepare', request);
      let reviewed;
      try { reviewed = await prepare(); }
      catch (error) {
        if (!/refresh holdings|holdings at verified block|update (your )?tokens and nfts/i.test(String(error?.message || ''))) throw error;
        if (button) button.textContent = 'Refreshing holdings at the verified block…';
        await native('asset_sync'); assetState.data = null;
        reviewed = await prepare();
      }
      try { confirmStep(item, media, request, reviewed); }
      finally { reviewButton = null; }
    }, state.chain?.running ? 'Waiting for the node’s current chain check to finish…' : 'Checking the latest block…');
  }

  /** Wallet Link (internal edition): a linked site asked for this exact transfer. Same plan, review and fresh approval as
   *  sending it yourself; the site gets back only the transaction id, or a rejection if the review is closed. */
  async function siteReview(request, site, done) {
    let finished = false;
    const finish = (txid, extra) => { if (finished) return; finished = true; done(txid || null, extra); };
    try {
      if (!state?.backup_saved) throw new Error('Save a backup first, then ask the site again.');
      if (request.action === 'lock_token') { await stakeReview(request, site, finish); return; }
      if (request.action === 'burn_nft') { await burnReview(request, site, finish); return; }
      if (request.recipient === state.profile?.address) throw new Error('That is this wallet’s own address.');
      if (request.action === 'transfer_nft' && lockedNft(request.collection_id, request.serial)) throw new Error('This NFT has a pending transfer and is locked until it settles.');
      if (request.action === 'transfer_token' && typeof assetView === 'function') { // 13 Dec: locked (staked) tokens never go to a site's transfer
        const held = (assetView()?.tokens || []).find(t => t.asset_id === request.asset_id);
        if (held?.available != null && BigInt(request.units) > BigInt(held.available)) throw new Error('That is more than this wallet can send now. Locked tokens can’t be sent until their unlock block. Nothing was signed.');
      }
      const prepare = () => native('asset_send_prepare', request);
      let reviewed;
      try { reviewed = await prepare(); }
      catch (error) {
        if (!/refresh holdings|holdings at verified block|update (your )?tokens and nfts/i.test(String(error?.message || ''))) throw error;
        await native('asset_sync'); reviewed = await prepare();
      }
      const item = request.action === 'transfer_nft' ? { type: 'nft', collection_id: request.collection_id, serial: request.serial } : { type: 'token', asset_id: request.asset_id };
      confirmStep(item, null, request, reviewed, { site, finish });
    } catch (error) { toast(explainError(error.message)); finish(null); }
  }

  /** ONE staking (13 Dec; internal edition until checked on a phone). A site asks to lock tokens at this wallet's own
   *  address until a block. The phone checks the terms, the node plans the transfer to itself, the wallet core locks it
   *  (the website's recipe) and checks it again at review and at signing. Nothing is sent anywhere else. */
  const ONE_ASSET = 'd39e112bd3b6fb5bc3d26e9a32676a888850d11de25c8390cd8b5a18e7de4eb8';
  const MAX_LOCK_BLOCKS = 90 * 2880 + 64;
  async function stakeReview(request, site, finish, renewed) {
    const me = state.profile?.address || '';
    const held = typeof assetView === 'function' ? (assetView()?.tokens || []).find(t => t.asset_id === request.asset_id) : null;
    if (!held || BigInt(request.units) > BigInt(held.available ?? held.units ?? '0')) throw new Error('That is more than this wallet holds unlocked. Nothing was signed.');
    const tip = Number(state.chain?.height || 0), at = Number(request.unlock_height);
    if (!tip || at <= tip || at > tip + MAX_LOCK_BLOCKS) throw new Error('The unlock block is outside the allowed range. Nothing was signed.');
    let reviewed = renewed;
    if (!reviewed) try { reviewed = await native('asset_send_prepare', request); }
    catch (error) {
      if (!/refresh holdings|holdings at verified block|update (your )?tokens and nfts/i.test(String(error?.message || ''))) throw error;
      await native('asset_sync'); reviewed = await native('asset_send_prepare', request);
    }
    const lock = reviewed.lock;
    if (!lock || lock.asset_id !== request.asset_id || lock.units !== request.units || Number(lock.unlock_height) !== at) throw new Error('The prepared lock differs from the request. Nothing was signed.');
    const media = typeof mediaFor === 'function' ? mediaFor(held.metadata_hash) : null;
    const name = request.asset_id === ONE_ASSET ? 'No One' : (media?.symbol || media?.name || `token ${request.asset_id.slice(0, 6)}…`);
    const what = `${micro(request.units)} ${name}`;
    const blocksLeft = Math.max(0, at - Number(reviewed.candidate_height || tip));
    const when = new Date(Date.now() + blocksLeft * 30000).toLocaleDateString((window.P1WI18N?.lang || 'en'), { day: 'numeric', month: 'short', year: 'numeric' });
    const fee = reviewed.review?.fee_micronoid;
    const deadline = Date.now() + (reviewed.expires_in_ms || 60000);
    // 15 Dec (website handoff): the estimated reward for this lock, when the explorer can give one; nothing otherwise.
    const preview = element('div', { id: 'stake-preview-estimate', hidden: true });
    if (request.asset_id === ONE_ASSET && !hideBalances) native('staking_info', { preview_units: String(request.units) })
      .then(info => { const shown = stakeEstimate(info?.preview_est_daily_micro, info?.preview_share_pct, info?.avg_daily_micro, 'stake-preview-value', info?.avg_over_days); if (shown) { preview.replaceChildren(shown); preview.hidden = false; } }).catch(() => { });
    const check = element('input', { type: 'checkbox', id: 'stake-confirm' });
    // 15 Dec (owner, as iOS 104): staked tokens never leave the wallet, so no last-4 step; the switch plus the screen
    // lock approve it, and the key passphrase is still asked when one is set.
    const need4 = false;
    const last4 = element('input', { type: 'text', id: 'stake-last4', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', 'aria-label': 'Last 4 characters of your address' });
    const ready = () => check.checked && (!need4 || last4.value.trim().toLowerCase() === me.slice(-4).toLowerCase());
    const timer = element('small', { class: 'card-note' });
    const approve = element('button', { class: 'primary-button', id: 'stake-approve', text: 'Approve and lock', onclick: () => run(approve, async () => {
      if (!ready()) throw new Error(check.checked ? 'Type the last 4 characters of your address.' : 'Confirm the lock first.');
      if (Date.now() > deadline) throw new Error('Review expired. Review again before approving.');
      const sent = await native('asset_send_approve', { review_hash: reviewed.review_hash, confirmed_to: me, site_request: true, typed_last4: last4.value.trim(), display_amount: `Staked ${what}`, display_fee: fee ? `${micro(fee)} NOID` : '', display_kind: 'stake', site_host: site.host });
      // 14 Dec: a new block changed the terms while approving. Nothing was signed; show the new review to approve again.
      if (sent.needs_approval) { toast('A new block changed the terms. Nothing was signed. Check the new review.'); await stakeReview(request, site, finish, sent); return; }
      finish(sent.txid);
      $('modal').close();
      toast(sent.submitted ? `Staked ${what} · confirming. ${site.host} has the transaction id.` : 'Signed and saved. It will be resubmitted unchanged.');
      refreshPending(true);
    }, 'Signing…') });
    approve.disabled = true;
    check.addEventListener('change', () => { approve.disabled = !ready(); });
    last4.addEventListener('input', () => { approve.disabled = !ready(); });
    const tick = () => { const left = Math.max(0, Math.ceil((deadline - Date.now()) / 1000)); timer.textContent = left ? `Review valid for ${left} s` : 'Review expired. Close and review again.'; if (!left) approve.disabled = true; else if ($('modal').open) setTimeout(tick, 1000); };
    modal('Stake ONE (lock tokens)', [
      element('div', { class: 'review-row', id: 'stake-site' }, element('span', { text: 'Requested by' }), element('strong', { text: site.host })),
      element('p', { class: 'card-note danger', text: 'A website asked for this lock. Only approve if you asked for it on that site yourself, just now. A link someone sent you can show any site’s name.' }),
      element('div', { class: 'review-row' }, element('span', { text: 'Lock' }), element('strong', { id: 'stake-what', text: what })),
      element('div', { class: 'review-row column' }, element('span', { text: 'Unlocks at block' }), element('span', { id: 'stake-block', text: `${at.toLocaleString('en-US')} · about ${when}` })),
      element('div', { class: 'review-row column' }, element('span', { text: 'Stays at' }), element('span', { id: 'stake-owner', text: 'Your own address' }), element('span', { class: 'addr' }, highlightedAddress(me))),
      element('div', { class: 'review-row' }, element('span', { text: 'Early unlock' }), element('strong', { id: 'stake-early', text: 'Not possible' })),
      preview,
      element('div', { class: 'review-row' }, element('span', { text: 'Network fee' }), element('span', { text: fee ? `${micro(fee)} NOID` : '—' })),
      // 14 Dec (as iOS 98/295): only what the person decides on stays in view; the checked IDs are folded away.
      element('details', { class: 'advanced-settings', id: 'stake-technical' }, element('summary', { text: 'Technical details' }),
        element('div', { class: 'review-row column' }, element('span', { text: 'Token ID' }), element('span', { class: 'code', text: request.asset_id })),
        element('div', { class: 'review-row column' }, element('span', { text: 'Transaction' }), element('span', { class: 'code', text: String(reviewed.review?.txid || '') }))),
      state?.key_passphrase ? element('p', { class: 'card-note', text: 'You’ll enter your key passphrase to approve.' }) : '',
      element('label', { class: 'confirm-row', for: 'stake-confirm' }, check, element('span', { id: 'stake-confirm-text', text: `I understand this ${name} can’t be sent or traded until block ${at.toLocaleString('en-US')}.` })),
      timer, approve,
      element('p', { class: 'card-note', text: 'Checked against your phone’s verified chain: exactly this amount, locked at your own address until that block, and nothing else.' })], 'STAKE');
    const onClose = () => { if ($('modal').open) { $('modal').addEventListener('close', onClose, { once: true }); return; } finish(null); };
    $('modal').addEventListener('close', onClose, { once: true });
    tick();
  }

  /** 20 Dec (handoff-all-1220-parano1d-names-live §5, as iOS 122): the names page asks to burn a Parano1d Name NFT
   *  this wallet holds. There is no burn button in the app. The phone (WalletLinkHub/SiteRequests) accepts only the
   *  Parano1d Names collection or a retired names collection; the review shows the website's warning and needs the
   *  "can't be undone" tick before the screen lock. */
  const NAMES_COLLECTIONS = ['abf6b83f460d38388ebb04499c82d081aba79f6d6aa97d089eb0ff569449ec23',
    '9226462e7c871481368f5679458d437514fe67b369ce7f76ab3a2cdec2a5d73c', '212640a5fa1d36102074c4410cbb70017d411ac8337a3fdb06cf84655091849b'];
  async function burnReview(request, site, finish, renewed) {
    if (!NAMES_COLLECTIONS.includes(request.collection_id)) throw new Error('Only Parano1d Names NFTs can be burned from a site. Nothing was signed.');
    if (lockedNft(request.collection_id, request.serial)) throw new Error('This NFT has a pending transfer and is locked until it settles.');
    // 24 Dec: read the verified holdings directly. The gallery hides the retired names collections, but a site may still
    // ask to burn one of them (the website's "burn old NOID Names" flow).
    const held = (typeof assetState !== 'undefined' && assetState?.data?.installed ? assetState.data.holdings?.items || [] : []).find(n => n.type === 'nft' && n.collection_id === request.collection_id && String(n.serial) === String(request.serial)) || null;
    if (!held) throw new Error('This wallet doesn’t hold that name NFT. Nothing was signed.');
    let reviewed = renewed;
    if (!reviewed) try { reviewed = await native('asset_send_prepare', request); }
    catch (error) {
      if (!/refresh holdings|holdings at verified block|update (your )?tokens and nfts/i.test(String(error?.message || ''))) throw error;
      await native('asset_sync'); reviewed = await native('asset_send_prepare', request);
    }
    const media = typeof mediaFor === 'function' ? mediaFor(held.metadata_hash) : null;
    const name = typeof NoidNameUI !== 'undefined' ? NoidNameUI.normalize(media?.name || '') : null;
    const what = name ? `@${name}` : `name NFT No. ${request.serial}`;
    const retired = request.collection_id !== NAMES_COLLECTIONS[0];
    const fee = reviewed.review?.fee_micronoid;
    const deadline = Date.now() + (reviewed.expires_in_ms || 60000);
    const check = element('input', { type: 'checkbox', id: 'burn-confirm' });
    const timer = element('small', { class: 'card-note' });
    const approve = element('button', { class: 'primary-button danger-fill', id: 'burn-approve', text: 'Burn it', onclick: () => run(approve, async () => {
      if (!check.checked) throw new Error('Tick that you understand this can’t be undone.');
      if (Date.now() > deadline) throw new Error('Review expired. Review again before approving.');
      const sent = await native('asset_send_approve', { review_hash: reviewed.review_hash, confirmed_burn: true, confirmed_nft: `${request.collection_id}:${request.serial}`, site_request: true, display_amount: `Burn ${what}`, display_fee: fee ? `${micro(fee)} NOID` : '', display_kind: 'burn', site_host: site.host });
      if (sent.needs_approval) { toast('A new block changed the terms. Nothing was signed. Check the new review.'); await burnReview(request, site, finish, sent); return; }
      finish(sent.txid, name ? { burn_name: name } : null);
      $('modal').close();
      toast(sent.submitted ? `Burned ${what} · confirming. ${site.host} has the transaction id.` : 'Signed and saved. It will be resubmitted unchanged.');
      refreshPending(true);
    }, 'Signing…') });
    approve.disabled = true;
    check.addEventListener('change', () => { approve.disabled = !check.checked; });
    const tick = () => { const left = Math.max(0, Math.ceil((deadline - Date.now()) / 1000)); timer.textContent = left ? `Review valid for ${left} s` : 'Review expired. Close and review again.'; if (!left) approve.disabled = true; else if ($('modal').open) setTimeout(tick, 1000); };
    const art = media?.thumbnail ? element('img', { src: media.thumbnail, alt: '' }) : icon('photo');
    modal(`Burn ${what}?`, [
      element('div', { class: 'review-row', id: 'burn-site' }, element('span', { text: 'Requested by' }), element('strong', { text: site.host })),
      element('p', { class: 'danger burn-warning', id: 'burn-warning', text: name ? `This permanently destroys @${name}. Anyone can register it after this.` : 'This permanently destroys this name NFT. Anyone can register its name after this.' }),
      element('div', { class: 'tx-tile', id: 'burn-tile' }, element('span', { class: 'nft-sale-art', 'aria-hidden': 'true' }, art),
        element('span', {}, element('small', { text: retired ? 'Old NOID Names NFT' : 'Parano1d Name' }), element('strong', { id: 'burn-what', text: what }))),
      element('div', { class: 'review-row' }, element('span', { text: 'NFT' }), element('span', { id: 'burn-serial', text: `No. ${request.serial}` })),
      element('div', { class: 'review-row' }, element('span', { text: 'Goes to' }), element('strong', { id: 'burn-to', text: 'No one: it’s destroyed' })),
      element('div', { class: 'review-row' }, element('span', { text: 'Network fee' }), element('span', { text: fee ? `${micro(fee)} NOID` : '—' })),
      element('p', { class: 'card-note danger', id: 'burn-site-warning', text: /^app:/.test(site.origin || '') ? 'A desktop app asked for this. Its name comes from the app itself and isn’t checked by a browser. Only approve if you opened this app yourself and asked for it just now.'
        : 'A website asked for this. Only approve if you asked for it on that site yourself, just now. A link someone sent you can show any site’s name.' }),
      element('details', { class: 'advanced-settings', id: 'burn-technical' }, element('summary', { text: 'Technical details' }),
        element('div', { class: 'review-row column' }, element('span', { text: 'Collection' }), element('span', { class: 'code', text: request.collection_id })),
        element('div', { class: 'review-row column' }, element('span', { text: 'Transaction' }), element('span', { class: 'code', text: String(reviewed.review?.txid || '') }))),
      state?.key_passphrase ? element('p', { class: 'card-note', text: 'You’ll enter your key passphrase to approve.' }) : '',
      element('label', { class: 'confirm-row', for: 'burn-confirm' }, check, element('span', { id: 'burn-confirm-text', text: 'I understand this can’t be undone.' })),
      timer, approve], 'BURN');
    const onClose = () => { if ($('modal').open) { $('modal').addEventListener('close', onClose, { once: true }); return; } finish(null); };
    $('modal').addEventListener('close', onClose, { once: true });
    tick();
  }

  function confirmStep(item, media, request, reviewed, siteOpts) {
    const deadline = Date.now() + (reviewed.expires_in_ms || 60000);
    const fee = reviewed.review?.fee_micronoid;
    const what = request.action === 'transfer_nft' ? `${media?.name || 'NFT'} · No. ${request.serial}` : `${micro(request.units)} ${media?.symbol || media?.name || 'tokens'}`;
    const check = element('input', { type: 'checkbox', id: 'asset-confirm' });
    // Rule 4 (11 Dec): a site's transfer needs one more step: the key passphrase (asked by the phone) or, without one,
    // the last 4 characters of the recipient typed here.
    // 15 Dec (as iOS 104): a site moving tokens to this same wallet skips it too; transfers to anyone else keep it.
    const own = state.profile?.address || '';
    const need4 = !!siteOpts && !state?.key_passphrase && !(own && request.recipient === own);
    const last4 = element('input', { type: 'text', id: 'asset-last4', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false', 'aria-label': 'Last 4 characters of the address' });
    const ready = () => check.checked && (!need4 || last4.value.trim().toLowerCase() === String(request.recipient).slice(-4).toLowerCase());
    const timer = element('small', { class: 'card-note' });
    const approve = element('button', { class: 'primary-button', text: 'Approve and send', onclick: () => run(approve, async () => {
      if (!ready()) throw new Error(check.checked ? 'Type the last 4 characters of the address it goes to.' : 'Confirm the address and amount first.');
      if (Date.now() > deadline) throw new Error('Review expired. Review again before approving.');
      const sent = await native('asset_send_approve', { review_hash: reviewed.review_hash, confirmed_to: request.recipient, display_amount: what, display_fee: fee ? `${micro(fee)} NOID` : '', display_kind: request.action === 'transfer_nft' ? 'nft' : 'token', ...(siteOpts ? { site_request: true, typed_last4: last4.value.trim() } : {}) });
      if (sent.needs_approval) { toast('A new block changed the terms. Nothing was signed. Check the new review.'); confirmStep(item, media, request, sent, siteOpts); return; }
      if (siteOpts) siteOpts.finish(sent.txid);
      $('modal').close();
      if (siteOpts) { toast(sent.submitted ? `Sent. ${siteOpts.site.host} has the transaction id.` : 'Signed and saved. It will be resubmitted unchanged.'); refreshPending(true); return; }
      if (sent.submitted) { selectTab(request.action === 'transfer_nft' ? 'nfts' : 'wallet'); sentBanner(what); }
      else modal('Signed and saved', [element('p', { text: sent.error || 'The transfer is signed and reserved. It will be resubmitted unchanged.' })], 'SEND');
      refreshPending(true);
    }, 'Signing…') });
    approve.disabled = true;
    check.addEventListener('change', () => { approve.disabled = !ready(); });
    last4.addEventListener('input', () => { approve.disabled = !ready(); });
    const tick = () => { const left = Math.max(0, Math.ceil((deadline - Date.now()) / 1000)); timer.textContent = left ? `Review valid for ${left} s` : 'Review expired. Close and review again.'; if (!left) approve.disabled = true; else if ($('modal').open) setTimeout(tick, 1000); };
    modal('Check before you send', [
      siteOpts ? element('div', { class: 'review-row', id: 'asset-site' }, element('span', { text: 'Requested by' }), element('strong', { text: siteOpts.site.host })) : '',
      siteOpts ? element('p', { class: 'card-note danger', id: 'asset-site-warning', text: /^app:/.test(siteOpts.site.origin || '') ? 'A desktop app asked for this transfer. Its name comes from the app itself and isn’t checked by a browser. Only approve if you opened this app yourself and asked for it just now.'
        : 'A website asked for this transfer. Only approve if you asked for it on that site yourself, just now. A link someone sent you can show any site’s name.' }) : '',
      need4 ? element('label', { class: 'review-row column', for: 'asset-last4' }, element('span', { text: 'Type the last 4 characters of the address it goes to' }), last4) : '',
      siteOpts && !need4 ? element('p', { class: 'card-note', text: 'You’ll enter your key passphrase to approve.' }) : '',
      element('div', { class: 'review-row' }, element('span', { text: 'Sending' }), element('span', { text: what })),
      element('div', { class: 'review-row column' }, element('span', { text: 'To' }), element('span', { class: 'addr' }, highlightedAddress(request.recipient))),
      element('div', { class: 'review-row' }, element('span', { text: 'Network fee' }), element('span', { text: fee ? `${micro(fee)} NOID${usdValue(micro(fee)) ? ' · ≈ ' + usdValue(micro(fee)) : ''}` : '—' })),
      element('div', { class: 'review-row' }, element('span', { text: 'Transaction' }), element('span', { class: 'code', text: `${String(reviewed.review?.txid || '').slice(0, 12)}…` })),
      element('label', { class: 'confirm-row', for: 'asset-confirm' }, check, element('span', { text: 'The full address and amount are correct.' })),
      timer, approve,
      element('p', { class: 'card-note', text: 'Checked against your phone’s verified chain. Once signed, it stays reserved until the network’s verified receipt or the transfer’s verified expiry.' })], 'REVIEW');
    tick();
    // A dialog's close event arrives a moment after close(): the window this review replaced can deliver its late
    // close here while the review is already showing. Only a close that leaves the dialog shut answers the site "no".
    if (siteOpts) { const onClose = () => { if ($('modal').open) { $('modal').addEventListener('close', onClose, { once: true }); return; } siteOpts.finish(null); }; $('modal').addEventListener('close', onClose, { once: true }); }
  }
  return { show, refreshPending, lockedNft, pendingToken, siteReview };
})();
