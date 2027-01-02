<!--
  Lumos - docs/privacy / DRAFT store paperwork for WP-06 S10's fast Wi-Fi paths. Not shipped.
  Author: dhar.abhishek.email@gmail.com
  Implements: SRS-ONB-002, SRS-ONB-004, SRS-NFR-COM-003, SRS-NFR-PRI-001
  ADRs: ADR-018
  Threading: n/a
  Notes: The owner ruling on S10 (2026-12-29, point 6) asks for the store
  paperwork to ship with the slice. This file holds it as a draft: the
  permission texts, the new section of the local-radio disclosure, and the
  answers the fast Wi-Fi paths add to Google Play's Data safety form and
  Apple's App Privacy answers. It lives here, not under docs/legal, because
  Android ships docs/legal as app assets. Each part moves to its shipped home
  when S10 ships, and the disclosure's new version then asks everyone to
  accept it again. Every statement is checked against the owner ruling, the
  code and docs/privacy/data-map.md. It is engineering's description of the
  software, not legal advice, and it goes to the G-09 legal review with the
  privacy notice draft (privacy-notice-draft.md).
-->

# Store paperwork for the fast Wi-Fi paths (WP-06 S10)

**Status:** draft for the owner and the G-09 legal review. Nothing here is shipped yet.

## 1. What the fast Wi-Fi paths are (owner ruling, 2026-12-29)

1. **Android 13 and newer: Wi-Fi Aware**, under the "Nearby devices" permission (`NEARBY_WIFI_DEVICES`), declared `neverForLocation`. Android 8 to 12 keep Bluetooth and the same-Wi-Fi path.
2. **iPhone to iPhone: Apple's peer-to-peer Wi-Fi**, through the Network framework's Bonjour (no Multipeer Connectivity, AMD-006), with no new library. It uses the same Local Network permission the same-Wi-Fi path already asks for.
3. **Android to iPhone:** no direct Wi-Fi. Bluetooth, and the same-Wi-Fi path when both phones are on one network.
4. **Only while Visible Nearby is on and Lumos is open on screen** (version 1).
5. **A "no" to the permission** falls back to Bluetooth quietly. Lumos never asks again in a loop, and one plain line in Settings says what the permission adds.

## 2. Permission texts

### Android: "Nearby devices" (Android 13 and newer)

Android shows its own system dialog. Lumos shows this line on its own screen first, the moment Visible Nearby turns on, and never at launch:

> **Faster with Wi-Fi nearby.** Lumos can use Wi-Fi to reach people near you faster than Bluetooth alone, only while you are visible. It never uses this to find where you are. If you say no, Lumos still works over Bluetooth.

The line in Settings, under Nearby:

> **Wi-Fi nearby:** off. Turning on "Nearby devices" for Lumos lets Lumos reach people near you faster, without a Wi-Fi network. Lumos never uses it for your location.

Manifest, for the record:

```xml
<uses-permission
    android:name="android.permission.NEARBY_WIFI_DEVICES"
    android:usesPermissionFlags="neverForLocation" />
<uses-feature android:name="android.hardware.wifi.aware" android:required="false" />
```

`required="false"` keeps phones without Wi-Fi Aware able to install Lumos from Play.

### iPhone: Local Network (unchanged)

Peer-to-peer Wi-Fi rides the Local Network permission and the `_lumos._tcp` Bonjour service already declared for the same-Wi-Fi path. The approved text (2026-12-19) stays as it is, because it already covers "near you" without naming a network:

> Lumos uses your Wi-Fi network to find people near you who are also using Lumos, only while you have Visible Nearby turned on. It is faster than Bluetooth alone; if you say no, Lumos still works over Bluetooth.

**Decision for the owner:** iPhone-to-iPhone Wi-Fi works with no shared Wi-Fi network at all. If the owner wants the text to say so, this is the proposed wording (Apple reviews the purpose string with the build):

> Lumos uses Wi-Fi to find people near you who are also using Lumos, on your network or directly between phones, only while you have Visible Nearby turned on. If you say no, Lumos still works over Bluetooth.

## 3. The local-radio disclosure: new section

This section goes into `docs/legal/local-radio-disclosure.md` after "On the same Wi-Fi", as a new document version, when S10 ships:

> ## Wi-Fi directly between phones
>
> On Android 13 and newer, and between two iPhones, Lumos can also use Wi-Fi to connect to a Lumos phone near you directly, without a Wi-Fi network. Android calls this Wi-Fi Aware and asks for the "Nearby devices" permission; an iPhone uses Apple's peer-to-peer Wi-Fi and the Local Network permission. It runs only while Visible Nearby is on and Lumos is open on your screen. Your phone announces the same random code as on a Wi-Fi network, never your name, and a new one each time. It never goes over the internet or uses mobile data, and Lumos never uses it to work out where you are. If you say no to the permission, Lumos keeps working over Bluetooth.

### The card line (decision for the owner)

A card found only over Wi-Fi says "On the same Wi-Fi" (approved 2026-12-19). Over a direct link the two phones may share no network, so that line would be wrong. Proposed: a card whose Wi-Fi link is direct says **"Close by, over Wi-Fi"**; a card on a shared network keeps "On the same Wi-Fi". Until the owner decides, S10 leaves the line as it is. A direct link needs both phones within Wi-Fi range of each other, so "close by" is true.

## 4. Google Play: Data safety

The fast Wi-Fi paths add **nothing** to the Data safety form:

| Question | Answer for these paths | Why |
|---|---|---|
| Location (approximate or precise) collected? | No | `NEARBY_WIFI_DEVICES` is declared `neverForLocation`. Wi-Fi Aware asks for no location permission on Android 13 and newer. Lumos works out no distance from it, and it does not leave the phone. |
| Device or other IDs collected? | No | The advert carries a random instance name, a new one each session. It is not stored and not sent to any server. |
| Data shared with third parties? | No | The data goes phone to phone only. No server, no SDK. |
| Data encrypted in transit? | Yes (the form's general answer) | Frames on the link are sealed by the Lumos session, as on Bluetooth. |

Play's "collected" means sent off the device to the developer or a third party. Phone-to-phone data that never reaches a server is not collected.

The Play Console's **sensitive permission declaration**: `NEARBY_WIFI_DEVICES` with `neverForLocation` needs no location declaration. The app's purpose for it: "find and connect to nearby devices running Lumos, at the user's request, while the user has made themselves visible".

## 5. Apple: App Privacy ("nutrition label")

The paths add nothing to the label. Apple counts data as collected only when it leaves the device to the developer or a partner; phone-to-phone Wi-Fi does neither.

| Data type | Collected? | Note |
|---|---|---|
| Precise or coarse location | No | Nothing derives or sends a location. |
| Identifiers | No | The random per-session Bonjour name is not linked to the person and not sent to a server. |

## 6. Review table

| Statement | Checked against |
|---|---|
| Android 13+ only, `neverForLocation` | Owner ruling 2026-12-29 point 1; TRS-TRN-005 |
| iPhone peer-to-peer with no new library and no Multipeer | Ruling point 2; AMD-006; TRS-IOS-004 |
| While visible and on screen only | Ruling point 5; `AppOnScreen` (Android), `HomeScreen` scene phase (iPhone), #247 |
| Random name, never the person's | ADR-018 decision 3; data-map "session Nearby ID" |
| Nothing reaches a server | ADR-018; SRS-TRN-009 |
| Bluetooth fallback on "no", no re-asking loop | Ruling point 4; SRS-ONB-005 |
