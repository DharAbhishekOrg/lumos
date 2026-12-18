# WP-06 S9b: the Wi-Fi local link, design before code

- **Status:** written 2026-12-18 by the agent, for the next session. Builds on ADR-018 (decided B, 2026-12-17), CR-017 (accepted 2026-12-18) and S9a (the stream reader, PR #198).
- **Owner decisions taken 2026-12-19 (chat):** the proposed local-network prompt wording and the "On the same Wi-Fi" card line, both as written in section 5.

## 1. What S9b delivers

Two phones on the same Wi-Fi find each other over the network as well as over Bluetooth, run the same HELLO and sealed link, and show up once in Nearby. Bluetooth stays the baseline: if Wi-Fi is off, refused or failing, nothing changes for the person (SRS-TRN-003, SRS-NFR-REL-012).

## 2. The shape: a second engine, one shared Nearby list

The discovery engine is already radio-neutral. It asks a `Radio` to `connect(handle, linkToken)`, `send(handle, frame)` and `disconnect(handle)`, and it can be given an existing `PresenceTable`.

- **A second `DiscoveryEngine` for Wi-Fi**, with its own `Radio` (`LanRadio`), **sharing the Bluetooth engine's `PresenceTable`**.
  - A peer met on both shows as one card, because presence keys on the authenticated identity, never on the transport (TRS-PROTO-018).
- **Sightings come from the network browser instead of the Bluetooth scan.** A resolved service is one sighting: the link token is the resolved address and port.
  - It has no RSSI and no advertisement hint. The engine already handles hintless peers the same way (every iPhone peer is one today).
- **The engine's budgets apply unchanged.** Wi-Fi links are capped at `MAX_CONCURRENT_GATT_LINKS`, counted separately from Bluetooth. The HELLO must finish within `HELLO_HANDSHAKE_TIMEOUT_SEC`.
- **Frames:** a connection's bytes go through the S9a `StreamReader`, and each whole frame goes to the engine exactly as a reassembled GATT frame does. Writes are `Frame.encode` output, back to back.
- **The orchestrator decides routes** (plan guardrail). The Wi-Fi link reports link-up and link-lost to the route book like Bluetooth does, and never promotes itself. Dedup across both paths is the existing S4 rule.

## 3. Android

| Part | How |
|---|---|
| Advertise | `NsdManager.registerService`, type `LAN_SERVICE_TYPE`, a fresh random instance name of `LAN_INSTANCE_NAME_BYTES` hex-encoded each time Visible Nearby turns on, no TXT attributes. Unregistered the moment Visible Nearby turns off. |
| Listen | One `ServerSocket` bound to the Wi-Fi network's address only (`Network.bindSocket` / the Wi-Fi `LinkProperties` address), port chosen by the OS and given to NSD. |
| Browse | `NsdManager.discoverServices` while Visible Nearby is on; each resolved service becomes a sighting. Our own instance name is ignored. |
| Connect | A `Socket` bound to the Wi-Fi `Network` (`network.bindSocket`), connecting only to an address NSD resolved; never cellular. |
| Threads | Socket reads on one I/O thread per link, handing frames to the link executor; everything else stays on the existing executors. |
| Permission | None new at the current target SDK. On newer Android versions a nearby-Wi-Fi or local-network permission may apply; **checked when S9b is built, and no permission is added without asking first.** |

## 4. iPhone

| Part | How |
|---|---|
| Advertise and listen | `NWListener` with `NWListener.Service(name: random, type: "_lumos._tcp")`, `requiredInterfaceType = .wifi`, no TXT record. Cancelled when Visible Nearby turns off. |
| Browse | `NWBrowser` for `_lumos._tcp` on `.wifi`; each result is a sighting. |
| Connect | `NWConnection` to the browse result's endpoint, `requiredInterfaceType = .wifi`. |
| Info.plist | `NSBonjourServices: [_lumos._tcp]` and `NSLocalNetworkUsageDescription` (section 5). |
| Prompt timing | Apple shows its local-network prompt on first use. It is triggered only the first time Visible Nearby turns on while on Wi-Fi, never at launch. If the person declines, Lumos works over Bluetooth exactly as today. |

## 5. Owner decision: the local-network prompt wording (approved 2026-12-19)

Apple shows this sentence under "Lumos would like to find and connect to devices on your local network". **Approved by the owner on 2026-12-19** (it mirrors the existing Bluetooth wording):

> Lumos uses your Wi-Fi network to find people near you who are also using Lumos, only while you have Visible Nearby turned on. It is faster than Bluetooth alone; if you say no, Lumos still works over Bluetooth.

Under ADR-018 B, someone on the same Wi-Fi may be anywhere on that network, so the Nearby screen also needs honest wording for a card found only over Wi-Fi. **Approved** (2026-12-19) small line on such a card: "On the same Wi-Fi".

## 5a. Owner decision: the local-radio disclosure (approved and applied 2026-12-19)

`docs/legal/local-radio-disclosure.md` (shipped in the app, version 2026-08-19.1, owner-reviewed under G-09) says Lumos finds people "using Bluetooth Low Energy". With S9b that is no longer the whole truth, so the slice must not ship until the disclosure says so. The owner approved a shorter form of the proposal below on 2026-12-19 (chat); it is in the page as version 2026-12-19.1, which the onboarding documents step shows again. The proposal as first drafted:

> ## On the same Wi-Fi
>
> When Visible Nearby is on and your phone is on Wi-Fi, Lumos also looks for other Lumos phones on that same Wi-Fi network. Your phone announces a random code on the network. It is not your name, your phone's name or a fixed identifier, and it is new every time you turn on Visible Nearby.
>
> Anyone on the same network with Visible Nearby on can find you this way, even if they are not in the same room, for example elsewhere in the same office or building. Their card says "On the same Wi-Fi", so you can tell. The connection stays on that network: it never goes over the internet and never uses mobile data. Turning off Visible Nearby stops it at once. On iPhone, the system asks your permission the first time; if you say no, Lumos still works over Bluetooth.

And the opening sentence would read: "Lumos finds people near you using Bluetooth Low Energy - the same short-range radio your headphones use - and, when you are on Wi-Fi, the Wi-Fi network you are on."

## 5b. Build state (2026-12-19)

| Part | Android | iPhone |
|---|---|---|
| Link connections (`LanLinks`), stream reader | done | done |
| Random instance name | done | done |
| Discovery (`LanDiscovery`): advert, browse, resight, stop | done | done |
| Platform directory | `NsdDirectory` | `BonjourDirectory` |
| Wi-Fi-only sockets | `WifiSockets` | `LanLinks.wifiOnly()` |
| Second engine in Nearby, one card per person | done | done |
| "On the same Wi-Fi" card line | done | done |
| Local-network prompt wording | n/a | done (Info.plist) |
| Consent items over the Wi-Fi link (the local link that has the person; the route book unchanged) | done | done |
| Wi-Fi counts in TransportMetrics (S12a: met, carried; debug builds only) | done | done |
| Local-radio disclosure (shared text, both apps) | done, version 2026-12-19.1 | done, version 2026-12-19.1 |
| Two real phones on one network (AT-011) | owner row | owner row |

## 6. Tests

- **Shared:** the S9a stream vectors (done). Nothing new is needed on the wire; the HELLO and link vectors already cover the handshake.
- **Android:** a loopback instrumented test. Two `LanRadio`s on the emulator's loopback connect, complete both HELLOs through two engines sharing one presence table, and show one card, not two, when the same peer is also "seen" over a fake Bluetooth radio.
- **iPhone:** the same loopback test in the app's UI-test target on the simulator.
- **Unit tests:** the random instance name is fresh each time and never the device name; no TXT record; advertising stops when Visible Nearby turns off; a connection that sends a bad header is closed with nothing granted.
- **Owner rows (S13):** AT-011, Bluetooth to Wi-Fi on two real phones on one network.

## 7. Order of work

1. Android `LanRadio` plus loopback test.
2. iPhone `LanRadio` plus loopback test, after the prompt wording is approved.
3. Route-book events and Wi-Fi counts (S12a's "counts for the Wi-Fi path").
4. Plan, trace and handover.
