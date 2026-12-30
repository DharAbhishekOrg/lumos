<!--
  Lumos - docs/privacy / DRAFT of the next Privacy Notice, for the owner's G-09 legal review. Not shipped.
  Author: dhar.abhishek.email@gmail.com
  Implements: SRS-ONB-002, SRS-NFR-PRI-001
  ADRs: ADR-003, ADR-015, ADR-016, ADR-018, ADR-019, ADR-020
  Threading: n/a
  Notes: Drafted 2026-12-30 (owner ruling on S10, point 8). It lives here, not
  under docs/legal, because Android ships the whole docs/legal folder as app
  assets: a draft there would reach users. The shipped notice
  (docs/legal/privacy-notice.md, version 2026-08-19.1) changes only after
  G-09. The change becomes a new document version, which asks everyone to
  accept it again. Every statement below is checked against
  docs/privacy/data-map.md, with the section named in the review table at
  the end. This is engineering's description of what the software does. It
  is not legal advice and has had no legal review.
-->

# Privacy Notice (DRAFT for legal review)

**Proposed document version: to be set at G-09**

## The short version

Your profile, your messages, your photos and your voice notes stay on your
phone. When you message a match, the message goes to them encrypted, and we
cannot read it. We cannot hand over what we do not have.

## What stays on your phone

All of it, in an encrypted store that only your phone can open:

- your profile: your name, age, pronouns, gender identity, orientation,
  relationship intent, interests, bio and photos, and who can see each one
- who you have hidden and who you have blocked
- who you have matched with, your conversations, and which chats you have
  marked Verified
- your settings: whether you are visible to people nearby, and whether you
  send read receipts
- the fact that you passed the age gate, and which version of each document you
  accepted

## What leaves your phone, and why

**To people near you, only while you are visible.** When you turn on Visible
Nearby, your phone sends a short, rotating Nearby ID over Bluetooth, or over
the Wi-Fi network you are on. A new ID is made for every session, and it
changes during the session. It does not contain your name, your photos or
anything else from your profile. When you tap Interested, the answers you
chose for "people you show interest in" go, encrypted, to that one phone only.
They go directly, never through the internet.

**To your matches.** Your messages, encrypted end to end, to the person you
sent them to. Nobody in the middle can read them, including us.

**To the Lumos relay, so a message can reach a match who is not nearby.** The
relay is the server that holds a message until your match's phone collects it.
It receives:

- an address for your phone's mailbox, your phone's public key, and a check
  value for its password, so that only your phone can collect your messages
- your public encryption keys, so that a match can start an encrypted chat with
  you
- proof that a sender is one of your matches, stored only as a one-way hash
- a push token from Apple or Google, so the relay can wake your phone when a
  message arrives. The push itself carries no message, no name and no preview.
- each encrypted message, with its size and the time it was sent, until your
  match's phone collects it, for at most 30 days

The relay never receives your profile, your photos, your previews, your name
or the words of your messages. It never learns whether you are typing.

**Nothing else.** No profile, photo, voice note or message text is uploaded
anywhere.

## What we never collect

We do not collect your exact location. Lumos notices that another phone
running Lumos is *near* you. It does not work out where either of you is, and
it sends no position anywhere.

We do not use advertising identifiers. The permission is not in the app.

We do not put your messages, your photos, your orientation, your gender
identity or your social graph into analytics, logs or crash reports. They are
not there in any form, truncated, hashed or "anonymised".

## The camera

Lumos uses the camera only when you tap "Scan their code" or "Scan a code", to
read another person's Lumos code. It asks for the camera at that moment and
not before. Each camera frame is looked at once, on your phone, and then
dropped. No frame is stored or sent, and codes that are not Lumos codes are
ignored.

## Checking it is really them

The safety number, and the safety code you can scan, are made on your phone
from your public key and your match's public key. They are shown on your
screen and are not stored or sent. If the code matches, your phone marks that
chat Verified, and that mark stays on your phone.

## Your age and your consent

To use Lumos you give your date of birth. Lumos checks it against the minimum
age and then **discards it**. What is kept is the fact that you passed, the
date you passed, and the minimum you were checked against. Your date of birth
is not saved on your phone and is not sent anywhere.

If the date given is under the minimum age, Lumos keeps one thing on that
phone: an empty marker saying the age check said no, so that Lumos stays closed
when it is opened again. It holds no date and nothing about you, never leaves
the phone, and is removed when Lumos is removed.

## Your photos

When you add a photo, Lumos removes the hidden data that cameras add to image
files: the GPS position, the camera make and model, and the time. This happens
on your phone when you add the photo, before it is stored. Photos are for your
matches only, unless you choose otherwise.

## What you can do

You can see exactly what someone nearby, someone you show interest in, or a
match would see, from inside the app. The app works it out the same way it
does for them.

You can change who sees each answer, hide anyone nearby, unmatch or block a
match, turn read receipts off, or wipe everything. Unmatching or blocking
someone is never told to them. A wipe destroys the keys first,
so whatever is left on your phone's storage afterwards cannot be read, even by
us or by someone holding your phone.

## Backups

Your Lumos data is left out of your phone's automatic cloud backup. Your
keys, your messages and your profile are not in your iCloud or Google backup,
by design.

## Where this document stands

This text describes what the software does today. It has **not yet had the
jurisdiction-specific legal review** that SRS-NFR-COM-009 requires before
release. That review is owner-executed and tracked as gate G-09. The notice
does not yet name a data controller or a supervisory authority, because those
are decisions for that review. The engineering record behind every statement
above is `docs/privacy/data-map.md`.

---

## For the reviewer (not part of the notice)

### What changed from the shipped version 2026-08-19.1, and why

| Change | Why | Data map |
|---|---|---|
| "What leaves your phone" now lists the relay, the push token and the local Nearby ID | The shipped notice says nothing else leaves the phone. Since WP-05 the app registers a device, its public prekeys and a push token with the relay, and since WP-03 it sends a rotating Nearby ID while visible. The old sentence is no longer true. | §2.6, §2.6a, §2.7, §2.8 |
| Interest previews go phone to phone, never via the internet | ADR-015/016: sealed on a fresh local link. | §2.6 |
| New "The camera" section | Meet by code and the safety-code scan (ADR-019, CR-020) use the camera. | §2.6a |
| New "Checking it is really them" section | Safety number (ADR-005) and safety code with the kept Verified mark (CR-020). | §2.6a, §2.7 |
| Read receipts, hide and block named | They are stored choices (SRS-RMT-014, SRS-NBY-012, SRS-SAF-002). | §2.4, §2.6, §2.7 |
| Relay retention "at most 30 days" | `RELAY_ENVELOPE_TTL_DAYS`. | §2.8 |
| **Removed** "the app's recovery setup makes one you control" | No screen in either app opens the recovery setup yet (the format is built and tested, the screen is not). The shipped sentence promises a feature a user cannot find. Put it back when the screen ships. | §2.5 |
| **Removed** "delete your profile, reset your identity"; unmatch and block named | Neither app has a separate profile delete or identity reset: the emergency wipe does both. Unmatch and block exist, and the person is not told (the chat's safety sheet). | §2.4 |
| The age-gate refusal marker | Owner ruling Q1 (2026-12-30): an empty file, kept on the phone only, until Lumos is removed. | §2.3 |
| "Wi-Fi network you are on" added to Nearby | S9, ADR-018: same-Wi-Fi discovery and links. | §2.6 |

### To add when S10 ships (owner ruling 2026-12-29)

- **Android 13 and newer:** "Nearby devices" for Wi-Fi Aware. It is declared never to be used for location.
- **iPhone:** iPhone-to-iPhone Wi-Fi (Apple's peer-to-peer). Same rule: while visible only, and nothing from the profile.

### Decisions this review must make (unchanged from the shipped version)

1. The data controller and supervisory authority to name.
2. The lawful bases. The data map's "working position" column is engineering's suggestion, not a decision.
3. Whether the store listings' privacy answers (Play Data safety, App Store privacy labels) need anything this notice does not say.
