//! ONE staking approvals (13 Dec 2026; owner: "no staking on phone it is only approvals").
//! Ported from the website engine (engine-src/src/lib.rs, SHA-256 ba50af9d…, the 11:30 CT version):
//! `plan_lock`, `verify_lock` and the hidden-lock refusal, with iOS's strict lock-terms parsing and its
//! "the locked balance is the first output" check (Native/src/stake_lock.rs, build 287/89).
//!
//! A stake is an ordinary `TransferToken` to the wallet's own address whose first native output carries an unlock
//! block (consensus refuses to spend it before that block). The node plans the transfer to self; `plan_lock` checks
//! that plan in full with the SDK, sets the unlock block on that one output and re-derives the intent's ids exactly as
//! the node does. `verify_lock` re-checks the result from the intent bytes alone, at review and again before signing.
//! A native plan reviewed or signed without lock terms is refused if any new token or NFT output is time-locked, so a
//! node can never lock what the person sends or keeps.
use noid_poseidon2b::primitives::Address;
use noid_tx::native_assets::{transition::NativeOperation, wire::NativeIntent, AssetId, NativeOpening};
use parano1d_authorization::native::types::{NativeClientIntentKind, NativeWalletRequest};
use parano1d_authorization::native::NativeOperationPlan;
use parano1d_authorization::WalletOperation;
use serde_json::{json, Value};

/// Longest lock the wallet will sign: the longest published period (90 days at 2,880 blocks) plus the website's margin.
pub const MAX_LOCK_BLOCKS: u64 = 90 * 2880 + 64;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ExpectedLock {
    pub asset_hex: String,
    pub units: u64,
    pub unlock_height: u64,
}

fn hash32(text: &str) -> Result<[u8; 32], String> {
    if text.len() != 64 || !text.bytes().all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b)) {
        return Err("Invalid 32-byte identity".into());
    }
    let mut out = [0u8; 32];
    hex::decode_to_slice(text, &mut out).map_err(|_| "Invalid identity")?;
    Ok(out)
}

fn canonical_units(text: &str) -> Result<u64, String> {
    if text.is_empty() || text.len() > 20 || !text.bytes().all(|b| b.is_ascii_digit()) || (text.len() > 1 && text.starts_with('0')) {
        return Err("Invalid lock amount".into());
    }
    let n: u64 = text.parse().map_err(|_| "Invalid lock amount")?;
    if n == 0 { return Err("Invalid lock amount".into()); }
    Ok(n)
}

impl ExpectedLock {
    /// `{ "asset_id": 64 lowercase hex, "units": "decimal", "unlock_height": number }`, nothing else.
    pub fn parse(value: &Value) -> Result<Self, String> {
        let object = value.as_object().ok_or("Invalid lock terms")?;
        if object.len() != 3 || !object.keys().all(|k| ["asset_id", "units", "unlock_height"].contains(&k.as_str())) {
            return Err("Invalid lock terms".into());
        }
        let asset_hex = value["asset_id"].as_str().ok_or("Invalid asset id")?;
        hash32(asset_hex).map_err(|_| "Invalid asset id")?;
        let units = canonical_units(value["units"].as_str().ok_or("Invalid lock amount")?)?;
        let unlock_height = value["unlock_height"].as_u64().filter(|h| *h > 0 && *h < (1 << 53)).ok_or("Invalid unlock block")?;
        Ok(Self { asset_hex: asset_hex.to_string(), units, unlock_height })
    }
}

/// The unlock block must be after the block this transaction goes into, and no further out than the longest lock.
pub fn height_in_range(candidate_height: u64, unlock_height: u64) -> bool {
    unlock_height > candidate_height && unlock_height <= candidate_height.saturating_add(MAX_LOCK_BLOCKS)
}

/// The intent's single locked output, checked from its bytes: same asset, the owner's own address, exact units, exact
/// unlock block, and it is the first native output; every other native output is the owner's and unlocked; the
/// operation is a transfer of that asset from this wallet, planned as a transfer to the same wallet.
pub fn verify_lock(op: &NativeOperationPlan, lock: &ExpectedLock) -> Result<(), String> {
    let p = &op.native_plan;
    if p.intent_kind != NativeClientIntentKind::Operation { return Err("Not a token transfer".into()); }
    let owner = Address::parse(&p.owner).map_err(|_| "Invalid owner")?;
    let asset = AssetId(hash32(&lock.asset_hex)?);
    let NativeWalletRequest::TransferToken { asset_id, units: req_units, recipient } = &op.expected_request else {
        return Err("A lock is planned as a transfer to the same wallet".into());
    };
    if asset_id != &lock.asset_hex || recipient != &p.owner || req_units != &lock.units.to_string() {
        return Err("The lock differs from the approved terms".into());
    }
    if !height_in_range(p.candidate_height, lock.unlock_height) { return Err("The unlock block is outside the allowed range".into()); }
    let bytes = hex::decode(&p.unsigned_intent_hex).map_err(|_| "Invalid native intent")?;
    let intent = NativeIntent::from_bytes(&bytes).map_err(|e| e.to_string())?;
    let facts = intent.validate_structure().map_err(|e| e.to_string())?;
    if facts.operation != (NativeOperation::TransferToken { asset }) || facts.authority != owner {
        return Err("Not a transfer of this token from this wallet".into());
    }
    let outputs: Vec<NativeOpening> = intent.output_openings.iter().flatten().copied().collect();
    let (mut locked, mut total) = (0usize, 0u64);
    for o in &outputs {
        let NativeOpening::TokenBalance(b) = o else { return Err("Unexpected native output in a stake".into()) };
        if b.asset != asset || b.owner != owner { return Err("A stake must stay at your own address".into()); }
        total = total.checked_add(b.units).ok_or("Overflow")?;
        if b.unlock_height != 0 {
            if b.unlock_height != lock.unlock_height || b.units != lock.units { return Err("The locked amount or block differs from the approval".into()); }
            locked += 1;
        }
    }
    if locked != 1 || total < lock.units { return Err("The plan must lock exactly one balance".into()); }
    match outputs.first() {
        Some(NativeOpening::TokenBalance(first)) if first.unlock_height == lock.unlock_height && first.units == lock.units => Ok(()),
        _ => Err("The locked balance must be the first output".into()),
    }
}

/// Any time-locked token or NFT output in a plan that is not a stake is refused (trade intents carry no openings).
pub fn refuse_hidden_lock(op: &NativeOperationPlan) -> Result<(), String> {
    if op.native_plan.intent_kind != NativeClientIntentKind::Operation { return Ok(()); }
    let bytes = hex::decode(&op.native_plan.unsigned_intent_hex).map_err(|_| "Invalid native intent")?;
    let intent = NativeIntent::from_bytes(&bytes).map_err(|e| e.to_string())?;
    if intent.output_openings.iter().flatten().any(|o| matches!(o, NativeOpening::TokenBalance(_) | NativeOpening::NftItem(_)) && o.unlock_height() != 0) {
        return Err("This transfer would lock tokens until a later block, which you did not ask for. Nothing was signed.".into());
    }
    Ok(())
}

/// Turn the node's checked plan "transfer `units` of `asset` to myself" into the same transfer with that output
/// locked until `unlock_height`. Returns the new operation (sign it with `expected_lock`) and its review.
pub fn plan_lock(v: &Value) -> Result<Value, String> {
    let mut op: NativeOperationPlan = serde_json::from_value(v["operation"].clone()).map_err(|_| "Invalid operation")?;
    let lock = ExpectedLock::parse(&json!({"asset_id": v["asset_id"], "units": v["units"], "unlock_height": v["unlock_height"]}))?;
    WalletOperation::Native(op.clone()).review()?; // the node's plan, checked in full first
    let owner = Address::parse(&op.native_plan.owner).map_err(|_| "Invalid owner")?;
    let NativeWalletRequest::TransferToken { asset_id, units: req_units, recipient } = &op.expected_request else {
        return Err("Expected a transfer to this wallet".into());
    };
    if asset_id != &lock.asset_hex || recipient != &op.native_plan.owner || req_units != &lock.units.to_string() {
        return Err("The plan differs from the requested lock".into());
    }
    if !height_in_range(op.native_plan.candidate_height, lock.unlock_height) { return Err("The unlock block is outside the allowed range".into()); }
    let mut intent = NativeIntent::from_bytes(&hex::decode(&op.native_plan.unsigned_intent_hex).map_err(|_| "Invalid native intent")?).map_err(|e| e.to_string())?;
    // the recipient output: the first native output (the SDK's transfer check pins it to the recipient and the units)
    let slot = intent.output_openings.iter_mut().flatten().next().ok_or("No token output")?;
    let NativeOpening::TokenBalance(b) = slot else { return Err("Unexpected native output".into()) };
    if b.owner != owner || b.units != lock.units || b.unlock_height != 0 || hex::encode(b.asset.0) != lock.asset_hex {
        return Err("The plan differs from the requested lock".into());
    }
    let old_root = NativeOpening::TokenBalance(*b).root();
    b.unlock_height = lock.unlock_height;
    let new_root = NativeOpening::TokenBalance(*b).root();
    let mut hits = 0;
    for page in intent.pages.iter_mut() { for out in page.body.outputs.iter_mut() { if out.owner == old_root { out.owner = new_root; hits += 1; } } }
    if hits != 1 { return Err("Could not place the lock in the transfer".into()); }
    let bytes = intent.to_bytes().map_err(|e| e.to_string())?;
    let facts = NativeIntent::from_bytes(&bytes).map_err(|e| e.to_string())?.validate_structure().map_err(|e| e.to_string())?;
    let p = &mut op.native_plan;
    p.intent_id = hex::encode(facts.canonical_auth().tx_body_hash.0);
    p.unsigned_intent_hex = hex::encode(&bytes);
    // plan id, the same way the node derives it (authorization native.rs context())
    let parent = hex::decode(&p.parent_header_hex).map_err(|_| "Invalid parent header")?;
    let request = serde_json::to_vec(&op.expected_request).map_err(|e| e.to_string())?;
    let mut h = blake3::Hasher::new();
    h.update(b"NOIDNativeClientPlan1"); h.update(&parent); h.update(&owner.0); h.update(&hash32(&p.epoch_anchor)?);
    h.update(&(request.len() as u32).to_le_bytes()); h.update(&request); h.update(&bytes);
    p.plan_id = hex::encode(h.finalize().as_bytes());
    let review = WalletOperation::Native(op.clone()).review()?; // the locked plan passes the SDK's full check too
    verify_lock(&op, &lock)?;
    Ok(json!({ "operation": op, "review": review, "lock": { "asset_id": lock.asset_hex, "units": lock.units.to_string(), "unlock_height": lock.unlock_height } }))
}

#[cfg(test)]
mod tests {
    //! The website's tests (engine-src/tests/lock.rs, SHA-256 13c99bc9…) on this crate's own review and signing,
    //! plus its shared vector (lock-plan.json, SHA-256 1d693bd0…) and iOS's term-parsing cases.
    use super::*;
    use noid_tx::native_assets::{transition::{NativeContext, NativeInputClaim, NativeOutputClaim}, TokenBalance};
    use noid_tx::{TxInput, TxOutput};

    const ONE: &str = "d39e112bd3b6fb5bc3d26e9a32676a888850d11de25c8390cd8b5a18e7de4eb8";
    fn h32(t: &str) -> [u8; 32] { hash32(t).unwrap() }
    fn call(v: Value, secret: Option<&[u8]>) -> Result<Value, String> { crate::run_for_tests(&serde_json::to_vec(&v).unwrap(), secret) }
    fn address(master: &[u8; 32]) -> String { call(json!({"op":"address"}), Some(master)).unwrap()["address"].as_str().unwrap().to_string() }
    fn parent_id(b: &[u8]) -> [u8; 32] { parano1d_authorization::native::header::block_id(&parano1d_authorization::native::header::BlockHeader::from_bytes(b).unwrap()) }

    /// A node-style plan, exactly like the website's: `units` of ONE from a 5,000-ONE balance to `recipient`,
    /// token change back to the owner, then NOID change.
    fn plan(master: &[u8; 32], recipient_self: bool, units: u64) -> (Value, String) {
        let owner_s = address(master);
        let owner = Address::parse(&owner_s).unwrap();
        let recipient = if recipient_self { owner } else { Address::parse(&address(&[9; 32])).unwrap() };
        let asset = AssetId(h32(ONE));
        let chain = [7u8; 32]; let epoch = [5u8; 32]; let height = 400_001u64; let fee = 9000u64;
        let have = NativeOpening::TokenBalance(TokenBalance { asset, owner, units: 5_000_000_000, unlock_height: 0 });
        let inputs = vec![
            NativeInputClaim { input: TxInput { slot_index: 21, amount: 0, creation_id: noid_tx::native_assets::native_creation_id(77).unwrap() }, root: have.root(), opening: Some(have) },
            NativeInputClaim { input: TxInput { slot_index: 22, amount: 50_000, creation_id: 78 }, root: owner, opening: None },
        ];
        let to = NativeOpening::TokenBalance(TokenBalance { asset, owner: recipient, units, unlock_height: 0 });
        let change = NativeOpening::TokenBalance(TokenBalance { asset, owner, units: 5_000_000_000 - units, unlock_height: 0 });
        let outputs = vec![
            NativeOutputClaim { output: TxOutput { slot_index: 31, amount: 0, owner: to.root() }, opening: Some(to) },
            NativeOutputClaim { output: TxOutput { slot_index: 32, amount: 0, owner: change.root() }, opening: Some(change) },
            NativeOutputClaim { output: TxOutput { slot_index: 33, amount: 50_000 - fee, owner }, opening: None },
        ];
        let ctx = NativeContext { chain, height, authority: owner, fee };
        let intent = NativeIntent::from_claims(&ctx, epoch, NativeOperation::TransferToken { asset }, inputs, outputs).expect("intent");
        let bytes = intent.to_bytes().unwrap();
        let facts = intent.validate_structure().unwrap();
        let mut parent = vec![0u8; 212]; parent[104..112].copy_from_slice(&(height - 1).to_le_bytes());
        let parent_hash = hex::encode(parent_id(&parent));
        let request = json!({"action":"transfer_token","asset_id":ONE,"units":units.to_string(),"recipient":recipient.to_string()});
        let req_bytes = serde_json::to_vec(&serde_json::from_value::<NativeWalletRequest>(request.clone()).unwrap()).unwrap();
        let mut h = blake3::Hasher::new(); h.update(b"NOIDNativeClientPlan1"); h.update(&parent); h.update(&owner.0); h.update(&epoch);
        h.update(&(req_bytes.len() as u32).to_le_bytes()); h.update(&req_bytes); h.update(&bytes);
        let np = json!({"schema_version":1,"plan_id":hex::encode(h.finalize().as_bytes()),"intent_id":hex::encode(facts.canonical_auth().tx_body_hash.0),"owner":owner_s,"candidate_height":height,
            "parent_header_hex":hex::encode(&parent),"chain_id":hex::encode(chain),"epoch_anchor":hex::encode(epoch),"owner_authorization_version":4,"intent_kind":"operation","unsigned_intent_hex":hex::encode(&bytes),
            "review":{"parent_hash":parent_hash,"state_root":hex::encode([0u8;32]),"request":request,"fee_micronoid":fee.to_string(),"fee_limit_micronoid":null,"noid_debit_micronoid":fee.to_string(),"noid_credit_micronoid":"0",
              "reserve_deposit_micronoid":null,"initial_buy_cost_micronoid":null,"redemption_micronoid":null,"quoted_output":null,"minimum_output":null,"valid_until":null,"asset_id":ONE,"collection_id":null,"serial":null,"last_serial":null,
              "input_count":2,"output_count":3,"pending_quote":null}});
        (json!({"native_plan":np,"expected_request":request,"expected_chain":hex::encode(chain),"expected_parent_hash":parent_hash,"maximum_fee_micronoid":"1000000"}), owner_s)
    }
    struct Dir(std::path::PathBuf);
    impl Drop for Dir { fn drop(&mut self) { let _ = std::fs::remove_dir_all(&self.0); } }
    fn journal() -> Dir {
        let p = std::env::temp_dir().join(format!("p1w-stake-{}-{}", std::process::id(), std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos()));
        std::fs::create_dir_all(&p).unwrap(); Dir(p)
    }
    /// Review, then sign with the approved review hash, the way the app does.
    fn sign(op: &Value, lock: Option<&Value>, master: &[u8; 32]) -> Result<Value, String> {
        let mut r = json!({"op":"review","operation":op}); if let Some(l) = lock { r["expected_lock"] = l.clone(); }
        let reviewed = call(r, None)?;
        let dir = journal();
        let mut a = json!({"op":"authorize","operation":op,"approved_review_hash":reviewed["review_hash"],"journal_directory":dir.0.to_str().unwrap()});
        if let Some(l) = lock { a["expected_lock"] = l.clone(); }
        call(a, Some(master))
    }

    #[test]
    fn lock_plan_is_checked_built_and_signed() {
        let m = [7u8; 32];
        let (op, owner) = plan(&m, true, 1_000_000_000);
        assert!(call(json!({"op":"review","operation":op}), None).is_ok(), "the node-style self transfer passes the SDK check");
        let unlock = 400_001u64 + 30 * 2880 + 32;
        let l = call(json!({"op":"plan_lock","operation":op,"asset_id":ONE,"units":"1000000000","unlock_height":unlock}), None).unwrap();
        let bytes = hex::decode(l["operation"]["native_plan"]["unsigned_intent_hex"].as_str().unwrap()).unwrap();
        let intent = NativeIntent::from_bytes(&bytes).unwrap();
        let locked: Vec<_> = intent.output_openings.iter().flatten().filter_map(|o| if let NativeOpening::TokenBalance(b) = o { Some(*b) } else { None }).collect();
        assert_eq!(locked[0].unlock_height, unlock); assert_eq!(locked[0].units, 1_000_000_000); assert_eq!(locked[0].owner.to_string(), owner); assert_eq!(locked[1].unlock_height, 0);
        intent.checked([7u8; 32], 400_001).expect("the locked transfer is a valid native transition");
        let lock = json!({"asset_id":ONE,"units":"1000000000","unlock_height":unlock});
        let signed = sign(&l["operation"], Some(&lock), &m).unwrap();
        assert_eq!(signed["txid"], l["operation"]["native_plan"]["intent_id"]);
        let other_block = json!({"asset_id":ONE,"units":"1000000000","unlock_height":unlock + 1});
        assert!(sign(&l["operation"], Some(&other_block), &m).is_err(), "a different unlock block is refused before signing");
        assert!(sign(&op, Some(&lock), &m).is_err(), "an unlocked plan can't be signed as a lock");
        // a lock can't be reviewed or signed as a plain transfer; a plain transfer still signs
        assert!(call(json!({"op":"review","operation":l["operation"]}), None).is_err(), "a locked plan reviewed as a plain transfer is refused");
        let reviewed = call(json!({"op":"review","operation":l["operation"],"expected_lock":lock}), None).unwrap();
        let dir = journal();
        assert!(call(json!({"op":"authorize","operation":l["operation"],"approved_review_hash":reviewed["review_hash"],"journal_directory":dir.0.to_str().unwrap()}), Some(&m)).is_err(), "a locked plan signed as a plain transfer is refused");
        assert!(sign(&op, None, &m).is_ok(), "a plain transfer still signs normally");
    }

    #[test]
    fn refuses_what_is_not_a_lock() {
        let m = [7u8; 32];
        let (op, _) = plan(&m, false, 1_000_000_000);
        assert!(call(json!({"op":"plan_lock","operation":op,"asset_id":ONE,"units":"1000000000","unlock_height":500000}), None).is_err(), "a transfer to someone else never becomes a lock");
        let (op, _) = plan(&m, true, 1_000_000_000);
        for (units, unlock) in [("999", 450_000u64), ("1000000000", 400_001), ("1000000000", 400_001 + 91 * 2880)] {
            assert!(call(json!({"op":"plan_lock","operation":op,"asset_id":ONE,"units":units,"unlock_height":unlock}), None).is_err(), "wrong units or an unlock block out of range: {units} {unlock}");
        }
        let mut tampered = op.clone(); tampered["expected_request"]["units"] = json!("2000000000");
        assert!(call(json!({"op":"plan_lock","operation":tampered,"asset_id":ONE,"units":"2000000000","unlock_height":450000}), None).is_err(), "a plan that doesn't match its request");
    }

    #[test]
    fn the_website_vector_locks_the_same_bytes() {
        // lock-plan.json from the website (SHA-256 1d693bd0…): same plan in, same locked intent and ids out.
        let vector: Value = serde_json::from_str(include_str!("../tests/lock-plan.json")).unwrap();
        let op: Value = if vector["operation"].is_string() { serde_json::from_str(vector["operation"].as_str().unwrap()).unwrap() } else { vector["operation"].clone() };
        let (mine, owner) = plan(&[7u8; 32], true, 1_000_000_000);
        assert_eq!(owner, vector["owner"].as_str().unwrap());
        assert_eq!(mine, op, "this crate builds the website's plan byte for byte");
        let l = call(json!({"op":"plan_lock","operation":op,"asset_id":vector["asset_id"],"units":vector["units"],"unlock_height":vector["unlock_height"]}), None).unwrap();
        verify_lock(&serde_json::from_value(l["operation"].clone()).unwrap(), &ExpectedLock::parse(&l["lock"]).unwrap()).unwrap();
    }

    #[test]
    fn lock_terms_parse_exactly() {
        let ok = json!({"asset_id": ONE, "units": "12500000", "unlock_height": 652433});
        assert_eq!(ExpectedLock::parse(&ok).unwrap().units, 12_500_000);
        for bad in [
            json!({"asset_id": ONE, "units": "12500000"}),
            json!({"asset_id": ONE, "units": "12500000", "unlock_height": 652433, "recipient": "o1x"}),
            json!({"asset_id": ONE.to_uppercase(), "units": "12500000", "unlock_height": 652433}),
            json!({"asset_id": ONE, "units": "0", "unlock_height": 652433}),
            json!({"asset_id": ONE, "units": "012", "unlock_height": 652433}),
            json!({"asset_id": ONE, "units": 12500000, "unlock_height": 652433}),
            json!({"asset_id": ONE, "units": "12500000", "unlock_height": 0}),
            json!({"asset_id": ONE, "units": "12500000", "unlock_height": "652433"}),
        ] { assert!(ExpectedLock::parse(&bad).is_err(), "{bad}"); }
        assert!(!height_in_range(1000, 1000)); assert!(height_in_range(1000, 1001));
        assert!(height_in_range(1000, 1000 + MAX_LOCK_BLOCKS)); assert!(!height_in_range(1000, 1001 + MAX_LOCK_BLOCKS));
        assert!(!height_in_range(u64::MAX - 1, 5));
    }
}
