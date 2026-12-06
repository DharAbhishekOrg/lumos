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
  - It stays within the connection limits and duty cycles TRS §11 and SRS-MSH-010 require: S5b's `MeshLimiter` (CR-014) allows at most `MESH_RELAY_PER_NEIGHBOUR_PER_WINDOW` forwards of envelopes from one neighbour and `MESH_RELAY_TOTAL_PER_WINDOW` in all per `MESH_RELAY_WINDOW_SEC`, halved under low battery or heat and none while mesh is paused; deliveries to the phone itself are never limited.
  - It never forwards for a blocked identity (SRS-SAF-002).
  - It never forwards a class that is not mesh-eligible. Previews and profiles are never mesh-eligible (SRS-MSH-005).
- **Store-and-forward acknowledgement:**
  - The sender adds a 32-byte commitment `C = SHA-256(ack secret)`, where the ack secret is HKDF over the same pair secret with the label `"lumos mesh ack v1"` and the message id.
  - When the recipient gets the message, it sends out the ack secret.
  - A relay deletes the held envelope only if hashing what it received gives `C`.
  - Nobody else can make that ack, and it reveals nothing beyond the message id, which relays could already read.
  - Without an ack, envelopes go at `STORE_FORWARD_TTL_SEC`.
  - Quotas use `STORE_FORWARD_QUOTA`, counted per tag (a holder never learns the recipient; CR-015 corrected the register's earlier "per recipient" note), and a phone holds for at most `STORE_FORWARD_TAGS_MAX` tags (CR-015).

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

## Owner rulings and a correction (2026-12-02, after S5)

The S5 simulation (`protocol/transport/mesh_sim_test.go`) showed the residual risk more plainly than this ADR first stated it. A dishonest relay can reset hops left to the sender's budget. **Two or more colluding relays** can therefore carry a message further than the budget's reach, for as long as it is unexpired: at most `MESH_FRAME_TTL_SEC` plus `MESH_CLOCK_SKEW_SEC`, about seven minutes. They still cannot read it, change its id, extend its expiry or make it loop.

The recommendation above said B's extra guarantee "matters only against a dishonest relay re-forwarding within a 5-hop budget". That is corrected here rather than silently edited: B does not close the colluding case either, because the first colluder can hand its hash token to the second out of band, which resets the count the same way. B only stops a relay acting alone. What bounds the cost is dedup, since an honest phone relays any one message at most once, together with the SRS-MSH-010 relay limits. The threat model records this as RR-8.

The owner's rulings, on the agent's recommendations:

1. **Option A stays.** B is not adopted, because it narrows RR-8 without closing it, at the cost of a frame-format change and more G-07 surface.
2. **Per-neighbour relay limits are added** (SRS-MSH-010) as the S5b slice. They bound how many envelopes a phone relays per neighbour per window, so a dishonest relay cannot turn honest phones into an amplifier. Delivered in S5b (2026-12-04) with the CR-014 values.
3. **TRS-PROTO-012 is read as:** a relay cannot raise TTL or the message id at all, and cannot raise the hop count **above the sender's authenticated budget** or the absolute ceiling. Every honest relay enforces this, and S5 implements and tests it. Resetting within the budget is the accepted residual risk RR-8, not a violation of TRS-PROTO-012 under this reading.

## Owner rulings before S6 (2026-12-06)

The S6 exploration found the documents disagreeing on how long a held envelope lives and what the quota counts, and two gaps nothing had decided. The owner ruled (chat, with the S6 plan; recorded in CR-015):

1. **The hold window is the sender's send time + `STORE_FORWARD_TTL_SEC`.** A held original's expiry is the mesh expiry (send time + `MESH_FRAME_TTL_SEC`), so the 1800 s hold value could never have bound against `MeshCheck`'s expiry rule. The hold deadline is `(original.expiry_seconds - MESH_FRAME_TTL_SEC) + STORE_FORWARD_TTL_SEC`, a pure function of the authenticated expiry, so no hop can lengthen a hold; a holder keeps, and a recipient accepts, while `now <= deadline + MESH_CLOCK_SKEW_SEC`. Live relaying still uses the mesh expiry exactly as S5 checks it.
2. **The quota is per mesh tag, and the tags are capped.** `STORE_FORWARD_QUOTA` counts envelopes and stored payload bytes per tag; `STORE_FORWARD_TAGS_MAX` (32, 8..128) bounds the tags a phone holds for, the tag least recently touched (a hold admitted or an ack accepted) losing every hold it has.
3. **The hold's hop byte.** A STORE_FORWARD hold (kind 1) repeats the original's message id and expiry, carries a zero session id, and hop byte 1 when the sender hands it to a keyed neighbour, 0 when a holder releases it. A receiver that is not the recipient drops a 0 as `drop_spent` and anything above 1 as `drop_hop`. Holders are therefore the sender's direct keyed neighbours only; a held copy never becomes a second hold; class 49 is never mesh-forwarded. An ack (kind 2) carries hop byte 0 and expiry 0.
4. **Who deletes on the ack.** Only a holder adjacent to the recipient sees the ack (class 49 is link-scoped); the others keep their copy to the deadline. The recipient derives the ack from its own pair secret and never trusts the carried commitment (the hold is sealed hop by hop, not end to end); a holder whose stored commitment does not match keeps the envelope. Dedup gates the delivery only: a phone that relayed the text live may still hold it, since relaying it does not mean the recipient got it.
5. **Paused keeps holds.** A paused phone admits no new hold and offers none; what it already holds stays to its deadline or an ack. Offers are forwards, each gated by the S5b relay limits under the neighbour the hold came from.
6. **The "may arrive later" wording (SRS-MSH-007) is S7/S8's**, written with the mesh wiring; a hold never raises the sender's message past Queued.

## Consequences (A accepted)

- S5 builds the relay rules and a three-phone mesh simulation over loopback links.
  - Its tests cover the four drop rules, the ceiling, expiry and skew, dedup, block, quota and the class policy.
  - A dishonest-relay test shows the bound holds at the sender's budget.
- S6 builds the held-envelope store, with the quota, TTL and commitment-checked ack. Delivered 2026-12-06 (CR-015, then the slice): the class-49 codec and checks, the store with the per-tag quotas, the tag cap, the ack, the sweep and limiter-gated offers, the `transport/store_forward.json` family on three platforms, and simulation scenes where a message sent while its recipient is away is held past the mesh expiry, delivered once when the recipient appears and deleted on its ack.
- On real phones, AT-010 (three devices) stays owner-executed and is marked unproven until run.
- The residual risk in option A is written into the threat model.
