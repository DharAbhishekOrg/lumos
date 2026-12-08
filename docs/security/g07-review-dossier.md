# G-07 review dossier: what to look at, and where

**For:** the owner and the external reviewer(s) engaged for gate G-07 (cryptographic review and penetration test, EDP §8).
**Status:** an index assembled by the implementing agent on 2026-12-08. It adds **no new analysis**.
- Every judgement in the documents it points to was reached by the party that wrote the code. That is exactly the conflict G-07 exists to resolve (threat model RR-7).
- Nothing here advances G-07. The gate stays `unproven_owner` until the owner records the review.

**What G-07 unblocks**, as the decision records say:
- relaying messages for other people (the mesh help switch; `MeshGate.RELAY_FOR_OTHERS_CLEARED` stays `false`, owner ruling 2026-12-07);
- any build that sends profile previews or interest requests beyond the owner's own phones (ADR-015, ADR-016, CR-011).

## How to read this

**The Go code under `protocol/` is the reference.** The Java (`android-app/protocol-java`, `android-app/app`) and Swift (`ios-app/protocol-conformance`, `ios-app/shell`) implementations are held to it in three ways:
- **Committed known-answer vectors** under `test-vectors/`, listed with the requirements they serve in `test-vectors/manifest.json`. Every file listed in the table below is replayed by the Go, Java and Swift test suites.
- **The suite** is ADR-001's (libsodium X25519, Ed25519, ChaCha20-Poly1305, HKDF-SHA-256), plus Argon2id for the recovery record (ADR-003). Keeping to it is a review matter. No lint rule enforces the choice of primitive.
- **Randomness and TLS.** `lumoslint`'s crypto-hygiene rule refuses weak randomness and any TLS-trust bypass in shipped code, on every change (TRS-CRY-012, SRS-NFR-SEC-009).
- **Header provenance.** Each source file's header names the requirements it implements.

## 1. The constructions

| # | Construction | Decision record | Go reference | Vectors | Flag already recorded for G-07 |
| --- | --- | --- | --- | --- | --- |
| 1 | Identity: Ed25519 root of trust plus a separate X25519 identity-DH key, bound by signature | ADR-008 (accepted with 2 binding conditions) | `protocol/crypto/x3dh` | `crypto/identity_binding.json` | ADR-008 "Security note for review": the reduction to standard X3DH authentication holds only while the identity-DH signature is verified before use. The ADR calls this "the point most deserving" of G-07 |
| 2 | Asynchronous session start (X3DH-compatible), prekey bundles | ADR-001, ADR-008 | `protocol/crypto/x3dh` | `crypto/x3dh_kat.json` | Transcript binds both identity forms (ADR-008 consequences) |
| 3 | Double Ratchet for remote text | ADR-001 | `protocol/crypto/ratchet`, `protocol/chat/remote.go` | `crypto/ratchet_sequences.json`, `chat/remote_text.json` | n/a |
| 4 | AEAD with the full frame header as associated data; key derivation | ADR-001, TRS-PROTO-003 | `protocol/crypto/aead` | `crypto/aead_kat.json` | n/a |
| 5 | Safety number: 60 digits plus 6 emoji | ADR-005, ADR-009 | `protocol/crypto/safety` | `crypto/safety_number.json` | ADR-009: sanity-check the 64-emoji set for confusable pairs. Non-confusability was reasoned, not human-tested |
| 6 | Content-only recovery record (Argon2id-protected; identity keys never escrowed) | ADR-003 | `protocol/crypto/recovery` | `crypto/recovery_record.json` | n/a |
| 7 | HELLO v2 and the local link key: ephemeral X25519 per link, both identities bound, ChaCha20-Poly1305 with counter nonces per direction | ADR-013, ADR-014 (A), ADR-015 (C), CR-011 | `protocol/hello`, `protocol/link` | `session/hello_exchange.json`, `session/link_v2.json` | CR-011: "G-07 remains required before release". ADR-014 records the residual risk "a blocked person can tell she is near" |
| 8 | The consent link: a fresh keyed link per interest request | ADR-016 (B) | `protocol/match`, `protocol/link` | `matches/match_timelines.json` | ADR-016 decision 4: G-07 before previews go beyond the owner's phones |
| 9 | Match identifier (symmetric, unkeyed by design) and the 15-bit in-venue token | WP-04 | `protocol/match/id.go`, `protocol/match/token.go` | `matches/match_timelines.json` | WP-04 closeout §6: confirm nothing treats the match ID as a bearer credential. The token is a co-presence check, not authentication |
| 10 | Media objects: whole-object AEAD, chunk plan | ADR-001 | `protocol/media` | `media/object_pipeline.json` | n/a |
| 11 | Mesh envelope: hourly-rotating recipient tags (HKDF over the pair's static X25519 secret and the hour), per-hop hop byte, absolute expiry | ADR-017 (A), CR-013 | `protocol/transport/mesh.go` | `transport/mesh_relay.json` | Threat model §4a: "G-07 (owner) reviews the derivation". RR-8: a dishonest relay can reset hops left up to the sender's budget |
| 12 | Store-and-forward: commitment-checked hold acknowledgement, class-49 hold | ADR-017 (A), CR-013, CR-015 | `protocol/transport/storeforward.go` | `transport/store_forward.json` | Threat model §4a "What a holder learns": what the holder next to the recipient learns from the link-scoped ack, and a dishonest holder releasing with hop byte 1 |
| 13 | Signed configuration packages and vouchers | TRS-CFG-001, TRS-CRY-009 | `protocol/config` | `config/package_valid.json`, `config/package_invalid.json`, `voucher/voucher_tokens.json` | n/a |
| 14 | BLE advertisement hint (an unauthenticated routing hint only) | ADR-002 | `protocol/adv` | `adv/ble_advertisement.json` | n/a |

"n/a" means the decision records carry no G-07 flag of their own. It does not mean the item needs no review.

## 2. On the phone, outside the wire protocol

- **Key storage and the key root.**
  - ADR-010 (keystore authentication policy) and ADR-012 (app boot and key root).
  - Android: `android-app/app/src/main/java/com/lumos/app/identity`, `.../store`.
  - iPhone: `KeyRoot.swift`, `KekStore.swift`, `KeychainBlobStore.swift` in `ios-app/shell/Sources/LumosAppShell`.
  - Threat model §4.1 and §7.1.
- **Data at rest.**
  - Sealed records and blind-indexed peer keys: `SealedRecordCodec`, `PeerKeys`; threat model §4.2 and §7.2.
  - WP-04 closeout §6: peer-keyed rows deliberately use random row IDs, so a relationship cannot be confirmed without the key.
- **Wipe.** Threat model §7.3.
- **What never leaves the device.**
  - No plaintext in the backend, logs, analytics, push payloads or crash reports (TRS-BCK-002, TRS-OBS-002). The apps do not log at all, and `lumoslint` enforces no logging and no crash or analytics SDK.
  - Local-only media never reaches the internet relay (SRS-TRN-009). The relay refuses it, and so do both apps' relay clients.

## 3. Scope notes for the penetration test

- **The relay backend** (`backend/`) holds only sealed envelopes and capability tokens (TRS-BCK-002). The admin console is WP-09.
- **The local radio surfaces** (BLE discovery, consent link, mesh) are summarised in threat model §4a with the adversaries in §3.
- **The proposed Wi-Fi path** (ADR-018, proposed 2026-12-08) would reuse item 7 unchanged and add a network advertisement. Nothing of it is built.

## 4. What is deliberately not claimed

- **No item above is "reviewed".** Passing vectors show that the three implementations agree with the reference. They do not show that the reference is sound.
- **Hardware behaviour is a separate owner check:** StrongBox and Secure Enclave, backup and restore (threat model §7.7).
