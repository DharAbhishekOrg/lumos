# ADR-019: The QR handoff: what it is for, what the code carries, and how phones read it

- **Status:** **Decided** by the owner on 2026-12-17: decision 1 **A** (meet by code and safety-code checking now, venues with WP-08) and decision 4 **A** (Android reads with CameraX and ZXing core). Decisions 2 and 3 stand as proposed. Raised by the agent 2026-12-17, for WP-06 S11. `QR_BOOTSTRAP_TTL_SEC` arrives as a CR, which the owner accepts separately; S11 code starts after that. Any library is named with its version and licence in the pull request that adds it, as the plan requires.
- **Relates to:** ADR-002 (trust only at the authenticated HELLO), ADR-005 / ADR-009 (the safety number), ADR-008 (identity keys), ADR-015 / CR-011 (sealed link frames), ADR-016 (consent link), SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002, `QR_BOOTSTRAP_MAX_BYTES` (1,228 bytes, TRS 23.4), G-07

## Context

SRS-TRN-014 (P0) asks for "a manual QR handoff ... as the final user-controlled fallback for peer verification, venue entry or small session bootstrap data". TRS-TRN-014 (P1) limits it to "small signed or encrypted session/venue data within practical QR capacity", and the register caps the payload at 1,228 bytes.

The documents say what the QR is for in general, not what the code contains, who may scan it, or how either phone reads it. Both apps must agree before anything is built. Four things are open.

1. **Which uses WP-06 builds.** The requirement names three.
2. **What a bootstrap code reveals.** Anyone who can see the screen can photograph the code. A stable identifier in it would let a stranger recognise the person later, which Lumos avoids everywhere else (SRS-NFR-PRI-002, the rotating EID).
3. **How the code ties to a real connection,** so that whoever answers is the person whose screen was scanned.
4. **How the phones draw and read a QR.** The iPhone has everything built in. Android needs a library, and reading needs the camera, a permission Lumos does not ask for today.

## Decision 1: which uses WP-06 builds (owner's choice)

**A. Two uses now; venues with WP-08 (recommended).**
- **Meet by code:** two people standing together whose phones cannot find each other over Bluetooth (an iPhone in the background, an OEM Bluetooth fault) scan one code to connect.
- **Check the safety code:** inside a match's chat, scanning the other person's code compares the safety number (ADR-005) instead of reading 60 digits aloud.
- **Venue entry** belongs to WP-08 with the signed venue package (SRS-VEN-001). It is a different payload, signed by the owner's venue key, not by a person.

**B. Meet by code only.** Safety-code checking stays read-aloud for now.

**C. Safety-code checking only.** Meeting by code waits.

## Decision 2: what a "meet by code" QR carries (agent's proposal; the owner may change it)

1. **No lasting identifier.** The code never contains the identity keys, the alias, the photo or any stored ID.
2. **The code holds only fresh, short-lived values:**
   - a version byte and a kind byte;
   - the phone's current rotating EID (12 bytes), so the scanner connects to that one phone over Bluetooth without waiting for discovery;
   - a fresh random 16-byte rendezvous token;
   - an absolute expiry, a few minutes ahead (a new register value, `QR_BOOTSTRAP_TTL_SEC`, by CR).
   
   That is under 40 bytes, far inside `QR_BOOTSTRAP_MAX_BYTES`, so the code stays small and easy to scan in a dim venue.
3. **It is shown only on request and only while Visible Nearby is on.** It is a new code each time it is shown, and it disappears when Visible Nearby turns off.
4. **The residual risk:** someone who photographs the code within its few minutes can connect as if they had scanned it. They still learn nothing until the HELLO, and the HELLO shows them only what a nearby stranger would see.

**Why not sign the code with the identity key, as TRS-TRN-014's "signed" might suggest:** a signature is only useful if the code also carries the public key, and that key is a lasting identifier. Under this proposal the code is a pointer. The proof of identity is the authenticated HELLO (ADR-002), bound to the token as decision 3 describes. TRS-TRN-014 limits what may be encoded; it does not require an identity signature. The owner may rule otherwise.

## Decision 3: how the code ties to the connection (agent's proposal)

1. The scanner connects to the advertised EID and runs the normal HELLO v2 and CR-011 sealed link. Nothing about the handshake changes.
2. **The first sealed frame from the scanner carries the token.** The shown phone accepts the link only if the token matches one it is showing and has not expired. A token is used once.
3. **The token is never sent in clear.** It travels only inside the sealed link, after both HELLOs are verified, so a radio listener cannot learn it.
4. A wrong or expired token closes the link with the existing link error, and the person sees "That code has expired. Show a new one."
5. **What happens after:** the two phones are exactly as if Bluetooth had found them. Interest still goes through the consent link (ADR-016); the code skips nothing.
6. **Cross-language vectors** for the payload codec and the token check are added under `test-vectors/transport/`, replayed by Go, Java and Swift, as for every WP-06 slice.

## Decision 4: how the phones draw and read a code (owner's choice for Android)

**iPhone:** no dependency. Core Image draws the code; AVFoundation reads it. The camera prompt text is a copy decision for the owner.

**Android, drawing:** ZXing core (Apache-2.0) draws codes. It is a plain Java library with no network and no analytics.

**Android, reading. Choose one:**
- **A. CameraX with ZXing core decoding (recommended).** Apache-2.0, no Google Play dependency, works on every supported phone. It needs the camera permission, asked only when the person taps "Scan a code", never at start-up.
- **B. Google's code scanner (Play services).** It needs no camera permission, because the scan runs in Google's own UI. But it is closed-source, needs Google Play services, and fails on phones without them.

## Consequences

- S11 builds on the existing link and HELLO. It adds one codec, one token check and two screens per phone.
- New permission on both phones (decision 4 A): camera, asked only on a tap, with the reason in plain words.
- New register value `QR_BOOTSTRAP_TTL_SEC` by CR. `QR_BOOTSTRAP_MAX_BYTES` stays the ceiling.
- The safety-code scan (decision 1 A) needs the safety-number screen itself, which does not exist on either phone yet. It is built with or before S11.
- The token check is new security-relevant code: it joins the G-07 dossier.
