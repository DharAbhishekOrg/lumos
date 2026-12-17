# ADR-018: The Wi-Fi local link: who it is for, what goes on the network, and the stream layout

- **Status:** **Decided (B)** by the owner on 2026-12-17 for decision 1: everyone on the same network. Decisions 2 and 3 stand as proposed. Raised by the agent 2026-12-08, for WP-06 S9. The register value (the service type) arrives as a CR, which the owner accepts separately; S9 code starts after that.
- **Relates to:** ADR-002 (trust only at the authenticated HELLO), ADR-013 (GATT link), ADR-014 (both sides say HELLO on open), ADR-015 / CR-011 (sealed link frames), ADR-016 (consent link), TRS-TRN-003/006/007, TRS-IOS-004, SRS-TRN-003/006, SRS-NBY-005..007, SRS-NFR-PRI-002, G-07

## Context

S9 adds a second local path: two phones on the same Wi-Fi network talk over TCP instead of Bluetooth. It is faster and reaches further (SRS-TRN-003), but it is optional: Lumos must work fully without it.

TRS-TRN-007 asks for "a common Bonjour/NSD service type and authenticated application protocol". TRS-TRN-006 and TRS-IOS-004 say the iPhone uses the Network framework with Bonjour, never Multipeer.

Three things are not yet decided, and both apps must agree on them.

1. **Who the Wi-Fi path is for.** A venue or hotel network can span many floors. Anyone on it would see a Lumos phone, far beyond Bluetooth range.
2. **What goes on the network.** A Bonjour advertisement is visible to every device on the network. It needs a name, and it says "a Lumos phone is here".
3. **How frames cross a TCP stream,** which has no message boundaries the way a GATT write does.

**Already settled by the frame format:** every frame header carries its own header length and payload length, and each message class has a payload limit (`OBJECT_CHUNK` is `LAN_CHUNK_PAYLOAD_BYTES`, 65,536). So a reader always knows how many bytes the next frame needs before it reads them, and the stream needs no extra framing.

## Decision 1: who the Wi-Fi path is for (owner's choice)

**A. Only people this phone has already met over Bluetooth (recommended).**
- A Wi-Fi connection is accepted only when its HELLO proves an identity that already has a fresh Nearby card from Bluetooth, or that is a match.
- Nearby cards keep meaning "physically near" (SRS-NBY-005).
- Wi-Fi only makes the link faster and lets messages and media move while both phones are on the same network.

**B. Everyone on the same network.**
- A Wi-Fi HELLO creates a Nearby card like a Bluetooth one.
- More people would be seen in large venues.
- But "nearby" would then mean "on the same network", which can be a whole building. That changes what the person agreed to see and to be seen by.

**C. Matches only.**
- The most private option, but it loses fast preview and interest exchange with someone you have seen but not yet matched.

## Decision 2: what goes on the network (agent's proposal; the owner may change it)

1. **One service type:** `_lumos._tcp`. It becomes a register value.
2. **No advertisement unless Visible Nearby is on and the phone is on Wi-Fi.** It stops the moment Visible Nearby turns off, the same as the Bluetooth advertisement.
3. **The instance name is random:** 16 random bytes, hex-encoded, made fresh each time Visible Nearby turns on.
   - It is never the device name, the alias or any stored identifier (SRS-NFR-PRI-002, extended to the network).
   - The OS default instance name (often the device name) is never used.
4. **No TXT record content.** The protocol version is learnt from HELLO, as on Bluetooth.
5. **The residual risk:** anyone on the same network can see that a Lumos phone is there. This is the same as the Bluetooth service UUID (ADR-002), but over a larger area. Under decision 1 A it reveals nothing else, because nothing is shown to a stranger who connects.

## Decision 3: the stream layout (agent's proposal)

1. **Frames back to back on one TCP connection,** exactly as the frame codec encodes them. There is no fragmenter (that exists only for the GATT MTU) and no length prefix.
   - A reader takes the fixed header first, checks the header length and the per-class payload limit, then reads exactly `payload_length` more bytes.
   - A frame over its class limit, or a header that does not parse, ends the connection (the existing framing errors).
2. **The same handshake as Bluetooth.** Both sides send HELLO v2 the moment the connection opens (ADR-014 A).
   - Each side answers with HELLO_ACK and derives the CR-011 link key, unchanged.
   - Every later frame is sealed. HELLO and HELLO_ACK stay the only plaintext frames.
3. **The same budgets as Bluetooth.**
   - The handshake must finish within `HELLO_HANDSHAKE_TIMEOUT_SEC`, or the connection closes.
   - At most `MAX_CONCURRENT_GATT_LINKS` Wi-Fi links at once, counted separately from Bluetooth.
   - A connection whose HELLO fails, or (under 1 A) whose identity is unknown, is closed after the handshake, and nothing is sent on it.
4. **Same network only.**
   - Connect only to addresses Bonjour/NSD resolved on the Wi-Fi interface.
   - On Android, bind sockets to the Wi-Fi `Network`. On iOS, require the Wi-Fi interface type in the Network framework parameters.
   - The listener accepts only on the Wi-Fi interface, never cellular.
5. **The orchestrator decides.** The Wi-Fi link is one more adapter. It reports events to the route book and never promotes itself (the plan's guardrail). Dedup across Bluetooth and Wi-Fi is the existing S4 rule.

## Platform consequences the owner should know

- **iPhone:** the first Bonjour use shows Apple's "find devices on your local network" prompt. The app needs:
  - `NSLocalNetworkUsageDescription` (the wording is a copy decision);
  - `NSBonjourServices` listing `_lumos._tcp`.

  **Proposed:** ask only the first time Visible Nearby turns on while on Wi-Fi. If the person declines, Lumos works over Bluetooth exactly as today.
- **Android:** NSD itself needs no runtime permission on the versions this app targets today. A local-network permission on newer Android versions would be checked when S9 is built, and no permission is added without saying so first.
- **No new dependencies:** NSD, `java.net`, the Network framework and Bonjour are all OS APIs.

## Recommendation

Decision 1 **A**, with decisions 2 and 3 as proposed. Then the build order:

1. A CR with `_lumos._tcp` (and any other register value S9 needs).
2. A stream reader and writer in the Go reference, with vectors for back-to-back and split reads.
3. Java and Swift checked against those vectors, then loopback tests on both apps.
4. The NSD and Bonjour adapters.
5. G-07 already covers the CR-011 key, and this path reuses it unchanged.

## Consequences

- **With A,** Nearby cards stay Bluetooth-only, and the Wi-Fi path cannot be used to see people who are not physically near.
- **A new advertisement on the network** while Visible Nearby is on. This is recorded in the threat model when accepted.
- **Alternatives rejected:**
  - Multipeer Connectivity: prohibited (AMD-006).
  - A length-prefixed or fragmented stream: redundant, because the frame header already delimits frames.
  - A device-name instance name: it identifies the person.

## Owner ruling (2026-12-17)

**Decision 1: B, everyone on the same network.** Recorded as given. What it means for S9:

1. A HELLO verified over Wi-Fi creates a Nearby card exactly as a Bluetooth one does.
2. **"Nearby" can then mean "on the same Wi-Fi",** which in a venue or hotel can be a whole building. The Nearby screen must not claim physical closeness for a person found only over Wi-Fi. How such a card is worded is a copy decision for the owner when S9 is built.
3. **Decision 2's residual risk grows accordingly.** Anyone on the network who connects sees what a nearby stranger sees over Bluetooth (the preview), from anywhere on that network.
4. Everything else in decisions 2 and 3 stands: a random Bonjour name only while Visible Nearby is on, no TXT content, the same HELLO v2 and sealed link, the same budgets, same-network interfaces only.

