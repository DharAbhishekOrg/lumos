# ADR-016: How an interest request reaches someone nearby (the consent link)

- **Status:** **Accepted: option B** (owner, 2026-11-29). Raised by the agent the same day.
- **Relates to:** ADR-002 (trust only at the authenticated HELLO), ADR-013 (GATT link), ADR-015 / CR-011 (sealed link frames), TRS-PROTO-017, SRS-MAT-001/002/004/011, SRS-NBY-005, SRS-SAF-002, SRS-NFR-PRI-002, G-07

## Context

Discovery links are short on purpose. Each phone connects, both sides say HELLO (now v2 and keyed), the card appears, and the link closes at once (`DiscoveryEngine.settle`). That keeps at most four links open (`MAX_CONCURRENT_GATT_LINKS`), so a busy venue can be scanned.

The next screens need more than a card. When Asha taps **Interested** on Ravi's card, her phone must send Ravi a sealed INTEREST_REQUEST with her preview, Ravi must see it, and if he also taps Interested, both phones need the match moment. But by then the discovery link is already closed. Nothing today says how a request reaches him.

## Options

**A. Keep every keyed link open while both people are on Nearby.**
- Simple to send on.
- But only four links fit, so in a room of twenty people most cards could never receive a request. It also keeps radios busy and drains batteries.
- Not recommended.

**B. Open a fresh "consent link" for each request (recommended).**
- Discovery stays as it is: connect, HELLO v2, card, close.
- Tapping Interested queues the request. The engine reconnects to that person's last-seen radio address and runs a new HELLO v2 (fresh ephemeral keys, so forward secrecy holds per request).
- It sends one sealed INTEREST_REQUEST, waits for a sealed delivery reply, and closes.
- Accepting works the same way in the other direction (a sealed INTEREST_RESPONSE).
- The receiving phone accepts sealed class 3/4 frames only after its own HELLO v2 on that link verified the sender, and only from someone it does not block.
- If the person has walked away or turned Visible Nearby off, the request stays queued for at most `PRESENCE_AGEOUT_SEC` (90 s), then the sender sees "Couldn't reach them. They may have left."
- The existing rate limits (`INTEREST_RATE_LIMIT_PER_HOUR` 20, `INTEREST_COOLDOWN_SEC`) apply before any radio work.
- Costs: one extra connection per request, and new engine states (queued, sending, delivered, unreachable).

**C. Send over the internet relay.**
- Previews are local by design (SRS-MAT-002 and SRS-NFR-PRI-002 forbid previews on the relay), and two people in the same room are not matched yet. Not allowed.

## Recommendation

**B.** It keeps discovery scalable, gives every request its own fresh keys, and never sends a preview anywhere but the one phone it was meant for.

## Consequences (B accepted)

1. Android first, then iPhone (alternating), each one slice:
   - the engine's consent-link states;
   - LinkSession accepting sealed class 3/4 frames after DONE on a consent link;
   - the receiver's incoming-request queue (in memory only, dropped at age-out and on Visible Nearby off).
2. Then the screens:
   - a preview sheet on the card with Interested / Not now;
   - an incoming request sheet;
   - the match moment with the verification code (SRS-MAT-008).
3. No register change is needed: every value used (class bounds, age-out, rate limits, link timeout) is already in the register. If one turns out to be missing, a CR comes first.
4. G-07 (the owner's cryptographic review) is still required before a build sending previews goes beyond the owner's own phones.

## Safety, privacy and legal impact

- **Women's safety and harassment:** requests are rate-limited before any radio work. A blocked person's phone is never answered, so they cannot even reach the request stage. "Not now" sends nothing at all (SRS-MAT-004), so a decline is never revealed.
- **Privacy (GDPR Article 9):** a preview is sealed under fresh per-request keys and goes to exactly one phone. Nothing is stored on the receiver until it chooses to accept.
- **Minors:** no change; the age gate at onboarding still decides who can use Nearby at all.

## Implementation notes (both engines, 2026-11-29)

- "Waits for a sealed delivery reply" is done without a new payload: the sender writes the sealed frame and keeps the link up until the receiver hangs up (it does, right after opening the frame) or the handshake timeout passes, so its own disconnect never cuts the write off. "Delivered" means sealed and written to the verified person's phone.
- A person's radio address is learnt only from a link this phone dialled that verified them, and it is the address dialled, not the scan key (an Android phone's key is its rotating EID). If the address now answers as someone else, nothing is sent.
- An old v1 phone cannot read a v2 HELLO at all, so it never becomes a card for a v2 phone and nothing can be queued for it.
- A dial that fails reports "unreachable" at once; an item that cannot be dialled in time gives up at PRESENCE_AGEOUT_SEC. Stop forgets every item and address.
- **2026-12-31, from the two-person journey:** a person can become a card because their phone dialled this one. This phone then has their card but no address for them. Until now the item was refused, so Interested said "couldn't reach them" while the person was right there. Now the item waits, undialled and spending no link budget, until this phone's own verified link to them teaches the address. It then goes as usual, or it gives up at PRESENCE_AGEOUT_SEC as any waiting item does. Nothing about who can be sent an item changes: they must still be on a card now (SRS-MAT-001), and addresses are still learnt only from this phone's own verified links. Both engines.
- **2026-01-01, from the two-person journey:** the receiver's waiting request aged out 90 s after it arrived, so it vanished while the asker was still right there and the person was still deciding. It now ages out PRESENCE_AGEOUT_SEC after the asker was last on a card: a person who has left is dropped as before, and a person still here keeps their request however long the answer takes. Both phones.

## Decision

The owner chose **option B** on 2026-11-29: a fresh keyed consent link per request.
