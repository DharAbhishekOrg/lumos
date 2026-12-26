# Change requests

TRS-CONST-003 and SRS §evolution require an **approved change request** before
any frozen constant, accepted behaviour or pinned specification value moves.
This directory is the register of those approvals. An ADR records *why a design
is what it is*; a CR records *an owner's authority to change something already
frozen*, and names the slice that executes it.

| CR | Status | Executes | Subject |
| --- | --- | --- | --- |
| [001](CR-001.md) | **Accepted** | WP-02 S4c (done) | `RECOVERY_ARGON2ID.parallelism` becomes a fixed 1; `parallelism_min`/`_max` removed |
| [002](CR-002.md) | **Accepted** | WP-02 S5 (done) | TRS §5.3 toolchain Java 17 → Java 21 LTS, to adopt Lazysodium 5.2.0 (16 KB alignment, G-06 blocker) |
| [003](CR-003.md) | **Accepted** | WP-07 | Share a one-shot location in a matched chat; accepted 2026-11-22, route (b): nearby and over the relay, end-to-end encrypted |
| [004](CR-004.md) | **Accepted** | WP-05 CR-004 slice (done) | New register value `RELAY_SEND_RATE_PER_MIN` (default 120, 30–600) and error `ERR_RELAY_RATE_LIMITED`, completing TRS-BCK-004 |
| [005](CR-005.md) | **Accepted** | WP-05 S7e1 | New post-match, nearby-only class `RELAY_ROUTE` (0x07) for swapping relay addresses; receipt payload on 0x11/0x12 and `RECEIPT_IDS_PER_ENVELOPE` (default 32, 1–64) |
| [006](CR-006.md) | **Accepted** | After WP-05 | Mutual-compatibility visibility in discovery (gender + seeking set, checked in-session, yes/no only) and rules-first offline free-text intent matching |
| [007](CR-007.md) | **Accepted** | After WP-05, with CR-006 | Encounter-proven abuse reports, automatic quiet limits and temporary suspension (no automatic permanent ban), signed offline denylist, store-compliant minor protection |
| [008](CR-008.md) | **Accepted**, values and font superseded by CR-016 | The chat surface, slice CS1 first | The design language: Midnight Aurora token values in two themes (Midnight and Daylight), glass on navigation only, M3 Expressive on Android, safety one tap away, Sora (OFL 1.1) for display text |
| [009](CR-009.md) | **Accepted** | After CS2c | Quoted replies: a fifth AMD-005 event kind REPLY (0x04), target + body like EDIT; the quote is drawn locally, never sent |
| [010](CR-010.md) | **Accepted** | NB-1 step 2f (done) | The GATT link's two characteristic UUIDs and `HELLO_HANDSHAKE_TIMEOUT_SEC` (default 10, 5–30), per ADR-013 |
| [011](CR-011.md) | **Accepted** (2026-11-29) | ADR-015 slice (after acceptance) | HELLO v2 with a signed ephemeral X25519 key; the link-key and transcript labels; the per-direction AEAD nonce from the frame sequence |
| [012](CR-012.md) | **Accepted** (2026-11-29) | WP-01..05 closure, batch 4 (done) | No typing or presence indicator in v1: nothing about typing is sent; the relay refuses `TYPING`; no register change |
| [013](CR-013.md) | **Accepted** (2026-12-01) | WP-06 S2, S3, S5, S6 | Per-path send timeouts and the fast-path health test (both missing from TRS §23.4); the route class of every message class; the ADR-017 mesh envelope values |
| [014](CR-014.md) | **Accepted** (2026-12-04) | WP-06 S5b | Per-neighbour and per-phone mesh forward limits per fixed 60 s window, the constrained share under low battery or heat, and the neighbour table (SRS-MSH-010) |
| [015](CR-015.md) | **Accepted** (2026-12-06) | WP-06 S6 | Store-and-forward: the tag cap `STORE_FORWARD_TAGS_MAX`, the quota counted per mesh tag, the hold window (send time + `STORE_FORWARD_TTL_SEC`), the hold's hop byte, and what pausing keeps (SRS-MSH-006/008) |
| [016](CR-016.md) | **Accepted** (2026-12-10/11) | The Champagne slice | Champagne colours (warm near-black, champagne accent, sage, rose) replacing Midnight Aurora's navy and violet; tokens renamed by role; Fraunces (OFL 1.1) replacing Sora for display text |
| [017](CR-017.md) | **Accepted** (2026-12-18) | WP-06 S9 | The Wi-Fi link's register values: `LAN_SERVICE_TYPE` `_lumos._tcp` and `LAN_INSTANCE_NAME_BYTES` 16 (ADR-018) |
| [018](CR-018.md) | **Accepted** (2026-12-18) | WP-06 S11 | The QR handoff: `QR_BOOTSTRAP_TTL_SEC` 180 s (60..600), `QR_TOKEN_BYTES` 16, and the 38-byte "meet by code" payload (ADR-019) |
| [019](CR-019.md) | **Accepted** (2026-12-19) | WP-06 S11b | The meet-by-code token frame: a new message class `QR_RENDEZVOUS` (code 8, control, never queued or meshed), 16-byte token payload (ADR-019 decision 3) |
| [020](CR-020.md) | **Accepted** (2026-12-27; verified mark: option A, kept per chat) | WP-06 S11d2 | The safety-code scan: a 42-byte kind-2 QR (nonce + HMAC tag of the pair's safety digest + expiry), `SAFETY_CODE_TAG_INFO` and `SAFETY_CODE_TAG_BYTES`; and whether a chat keeps a "verified" mark |

A CR is applied in exactly one slice. Applying one that moves `constants_hash`
also regenerates every golden vector that embeds it and reruns the full
protocol-conformance suite in the same commit (TRS-CONST-003).

**The CI gate.** The CR that moves `constants_hash` records the new value in its
header as ``- **Register hash after:** `sha256:…` ``. The constantsgen test
`TestTheRegisterHashIsCarriedByAnAcceptedChangeRequest` fails CI unless the
register's current hash is recorded by exactly one CR whose status is
**ACCEPTED**, so a register edit cannot merge without the CR behind it. That CR
must also have a `## Versioning and compatibility` section: which versions
move (frame, message, register schema), why, and how old and new phones meet
(TRS-PROTO-016). The
gate started with CR-011; earlier register hashes are superseded and are not
recorded retroactively.
