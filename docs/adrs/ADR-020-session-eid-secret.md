# ADR-020: Where the rotating EID's secret comes from: a fresh one every Visible Nearby session

- **Status:** **Decided** by the owner on 2026-12-25: **A** (a new secret each session, in memory only). Raised by the agent the same day, for WP-06 S11c2.
- **Relates to:** ADR-002 (asymmetric advertising, trust only at HELLO), ADR-003 (backups carry no cryptographic state), ADR-019 decision 2 (the meet-by-code QR carries the current EID), SRS-IDN-004, SRS-NBY-004, SRS-NFR-PRI-002, TRS-PROTO-009, TRS-PROTO-017, `EID_ROTATION_SEC` (600 s, 300..900), `adv/ble_advertisement.json`

## Context

Every Lumos phone has a rotating ephemeral identifier, the EID. The shared derivation is fixed and vector-proven: `K_adv = HKDF(secret, ADV_KEY_KDF_INFO)`, and each `EID_ROTATION_SEC` epoch's EID is `HKDF(K_adv, ADV_EID_KDF_INFO | epoch)`. Android may put it on air in the adv_v1 hint; the iPhone never does (ADR-002). TRS 9.3 says the EID is "(re)established inside HELLO/HELLO_ACK" on every phone (TRS-PROTO-017).

Until WP-06 S11c2 neither app had a secret, so every HELLO carried an all-zero EID ("zeros when hintless"), and Android advertised UUID-only. That was harmless while nothing read the EID. ADR-019's meet-by-code is the first reader: the QR carries the current EID, and the scanner knows it has reached the right phone when that phone's HELLO carries the same one. With zeros, every phone looks the same.

The documents say what derives from the secret (`DeriveKAdv`: "a device's long-term advertisement secret ... K_adv never leaves the device"), not where the secret is made, kept or wiped. That is the open question.

## Decision (owner's choice)

**A. A fresh secret each session, in memory only (recommended, chosen).**
- When Visible Nearby turns on, the phone draws 32 random bytes, derives `K_adv` and wipes the bytes. When it turns off, `K_adv` is wiped and the EID is zeros again. While it is off the phone sends no HELLO, so nothing reads that zero EID.
- Within a session the EID rotates on the register's schedule (SRS-IDN-004). Across sessions the EIDs share nothing, even with themselves: a passive observer cannot link two evenings, and the phone itself cannot either.
- Nothing is stored, so there is nothing to back up, migrate or wipe. ADR-003's "backups exclude all cryptographic state" holds by construction, and the keys-first wipe has nothing new to erase.
- Cost: an EID cannot be recognised across sessions. Nothing in Lumos needs that. Presence, dedup, blocking (SRS-NBY-013) and matches (SRS-MAT-007) all key on the authenticated identity, never on the EID.

**B. One long-term secret per install, stored encrypted with the identity keys.** Wiped by the emergency wipe and excluded from backups. Needs a storage change on both phones (a schema step), gives no feature today, and lets anyone holding `K_adv` link every session.

The `DeriveKAdv` comment's "long-term" describes the derivation's input, not a requirement; the vectors pin `K_adv`, not the secret. Moving to B later changes only where the 32 bytes come from: the derivation, the HELLO layout and the QR stay as they are.

## Consequences

- `NearbyEid` (Android `com.lumos.app.ble`, iPhone `LumosAppShell`) holds `K_adv` for the session and gives the current EID and when its epoch ends. `NearbyIdentity` builds every HELLO at link time with that moment's EID (`Hello.Fields.withEid` / `withEID`). Discovery starts and ends the session together with Visible Nearby, before the first HELLO and after the last.
- The meet-by-code QR shows the same EID. A shown code is refreshed before its epoch ends, so the EID it carries is the one the phone's HELLO carries when the scanner connects.
- Android's hint-mode advertising (adv_v1 on air) will take its `K_adv` from the same session object when it lands; until then Android stays UUID-only, as today.
