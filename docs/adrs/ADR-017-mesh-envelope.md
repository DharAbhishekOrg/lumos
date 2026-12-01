# ADR-017: The mesh envelope: hop count, expiry, addressing and store-and-forward

- **Status:** **Accepted: option A, with the package** (owner, 2026-12-01, at WP-06 kickoff). Raised by the agent the same day. Its register values arrive as CR-013, which the owner accepts separately. G-07 reviews the tag and ack derivations before any build that relays for other people goes beyond the owner's phones.
- **Relates to:** ADR-001 (crypto suite), ADR-002, ADR-015 (sealed link frames), ADR-016 (consent link), TRS §11.3, TRS-PROTO-003/004/012, TRS-TRN-001/010/013, SRS-MSH-001..008/010/011, SRS-SAF-002, SRS-MED-017, G-07

## Context

WP-06 lets a phone pass an encrypted message on for two people who are not in Bluetooth range of each other (the "mesh"), and hold one for a while until its recipient comes near (store-and-forward). The spec asks for four things the frame format does not yet say how to do.

**1. The hop counter contradicts the header rule.** SRS-MSH-004 and TRS §11.3 say each relay must lower the hop limit. TRS-PROTO-003 and TRS-PROTO-012 say the whole frame header, hop limit included, is authenticated, and that no relay may raise it. The header schema then says *any* change by a relay breaks authentication. As written, a relay can neither lower the counter nor leave it unchanged and still obey the spec.

**2. Expiry has no clock.** The header's `expiry_seconds` is "relative or canonical". A relative value means nothing once a message has sat on three phones for an unknown time.

**3. A relay cannot tell where a message goes without learning who is talking.** The header's `session_id` is readable by relays. If it stays the same for a whole conversation, anyone running a relay can see that the same two people talk every day, and when.

**4. Store-and-forward needs a safe "you can delete this now".** SRS-MSH-008 says held envelopes are deleted after acknowledgement. If anyone can send that acknowledgement, anyone can wipe messages held for others. And SRS-MSH-011 says relays must not get receipts that reveal more than routing needs.

None of this changes who can read a message: the content is end-to-end encrypted to the recipient (ratchet for matched text), and relays only ever see opaque bytes (SRS-MED-017).

## Options for the hop counter (the part with real choices)

**A. Two headers: the original frame stays untouched inside a per-hop envelope (recommended).**
- The original frame travels unchanged inside a MESH_RELAY frame.
  - It keeps its own authenticated header, end to end.
  - That header's `hop_limit` is the sender's hop budget, never more than the ceiling of 5.
- Between two neighbouring phones, the envelope's own header carries the hops still left.
  - Each relay sets it to one less than it received.
  - That header is sealed on every hop by the link key both phones already share (ADR-015), so it is authenticated hop by hop.
- Every relay checks four things and drops the message when any fails:
  - hops left > 0;
  - hops left ≤ the sender's budget ≤ 5;
  - not expired;
  - not seen before.
- The recipient checks the original frame end to end, so a relay that changed the original fails at the recipient.
- **Honest limit:** a dishonest relay can reset "hops left" back up to the sender's own budget. It still can't go above the sender's budget or the hard ceiling of 5. It can't extend the expiry or change the message id. Every honest relay drops a message it has already seen, so the copy can't loop.
- **Cost:** about 60 extra bytes per hop and no new cryptography.

**B. A hash chain that makes "lower only" provable.**
- The sender picks a random seed, puts its 5th hash in the authenticated part, and each relay hashes the token once more.
- Raising the count would mean reversing SHA-256, so even a dishonest relay cannot add hops.
- **Cost:**
  - 32 more bytes;
  - the end-to-end frame must authenticate the anchor, which changes the frame format;
  - extra G-07 review surface.
- **What it buys:** against a dishonest relay, the bound tightens from "sender's budget, at most 5" to "hops actually left". Dedup already stops the repeat-relaying.

**C. Don't count hops; only cap them.** Relays forward while the sender's budget is above zero and rely on dedup. This doesn't lower the counter at all, so it breaks SRS-MSH-004. Rejected.

## The rest of the package (one design, recommended with A)

- **Expiry:**
  - For a frame that may cross the mesh, `expiry_seconds` is an **absolute time**: whole seconds since 1970 by the sender's clock.
  - It is authenticated in the untouched original, so no relay can extend it.
  - Relays allow a small clock difference (new constant `MESH_CLOCK_SKEW_SEC`, proposed 120 s).
  - A sender may never set an expiry later than now + `MESH_FRAME_TTL_SEC` (300 s by default).
- **Addressing that does not reveal the pair:**
  - For a mesh frame, the original's `session_id` is a **mesh tag** that only the two matched people can work out.
  - It is computed as HKDF-SHA-256 over the static X25519 secret of their two identity-DH keys (ADR-008), the label `"lumos mesh tag v1"`, and the time window number.
  - The window is `MESH_TAG_EPOCH_SEC`, proposed 3600 s.
  - It changes every window, so a relay sees a new, unlinkable tag each hour.
  - A phone recognises frames for itself by computing the current and previous window's tag for each of its matches.
- **Forwarding:**
  - A relay passes a frame to the neighbours it already has keyed links with, except the one it came from.
  - It stays within the connection limits and duty cycles TRS §11 and SRS-MSH-010 require.
  - It never forwards for a blocked identity (SRS-SAF-002).
  - It never forwards a class that is not mesh-eligible. Previews and profiles are never mesh-eligible (SRS-MSH-005).
- **Store-and-forward acknowledgement:**
  - The sender adds a 32-byte commitment `C = SHA-256(ack secret)`, where the ack secret is HKDF over the same pair secret with the label `"lumos mesh ack v1"` and the message id.
  - When the recipient gets the message, it sends out the ack secret.
  - A relay deletes the held envelope only if hashing what it received gives `C`.
  - Nobody else can make that ack, and it reveals nothing beyond the message id, which relays could already read.
  - Without an ack, envelopes go at `STORE_FORWARD_TTL_SEC`.
  - Per-recipient quotas use `STORE_FORWARD_QUOTA`, counted per tag.

## Recommendation

**Option A, with the package above.**
- It meets SRS-MSH-004 and TRS-PROTO-012 as they can be met without reversing a hash.
- It changes no existing frame, so every vector stays valid.
- It adds no cryptography beyond what is already approved.
- It keeps relays from learning who talks to whom.

B's extra guarantee matters only against a dishonest relay re-forwarding within a 5-hop budget, and dedup already limits that.

If accepted, the register values arrive as a change request (CR-013):
- the per-class route table;
- the MESH_RELAY and STORE_FORWARD payload layouts;
- `MESH_CLOCK_SKEW_SEC` and `MESH_TAG_EPOCH_SEC`;
- the two HKDF labels.

Next comes a Go reference with known-answer vectors, then Java and Swift checked against them, as in every earlier wire change. **G-07** reviews the tag and ack derivations before any build that relays for other people goes beyond the owner's phones.

## Consequences (A accepted)

- S5 builds the relay rules and a three-phone mesh simulation over loopback links.
  - Its tests cover the four drop rules, the ceiling, expiry and skew, dedup, block, quota and the class policy.
  - A dishonest-relay test shows the bound holds at the sender's budget.
- S6 builds the held-envelope store, with the quota, TTL and commitment-checked ack.
- On real phones, AT-010 (three devices) stays owner-executed and is marked unproven until run.
- The residual risk in option A is written into the threat model.
