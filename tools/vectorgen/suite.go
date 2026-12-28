// Lumos - tools/vectorgen / The TRS Sec. 18.4 suite completeness gate.
// Author: dhar.abhishek.email@gmail.com
// Implements: TRS-TST-001, TRS-PROTO-015
// ADRs: -
// Threading: any
// Notes: TRS Sec. 18.4 is explicit that "a skipped file is a failed gate". The
// prescribed tree is transcribed here BY HAND from the specification table, not
// derived from whatever the generator happens to emit - a completeness check
// built from the artefact it checks would pass for any suite, including an empty
// one. Generation fails if a file is missing or if an unlisted file appears.
// Additions the specification does not prescribe live in ExtensionFiles, which
// keeps "what the TRS asked for" and "what we chose to add" separable by eye.
package main

import (
	"fmt"
	"sort"
	"strings"
)

// TRS184Files is the TRS Sec. 18.4 golden-vector tree, transcribed by hand from
// the specification table. manifest.json is excluded: it is the index of this
// set, not a member of it.
//
// Nothing may be added here that is not in that table. Files this project needs
// beyond the specification go in ExtensionFiles, so this list stays a faithful
// copy that a reviewer can diff against the PDF.
var TRS184Files = []string{
	"test-vectors/adv/ble_advertisement.json",
	"test-vectors/config/package_invalid.json",
	"test-vectors/config/package_valid.json",
	"test-vectors/crypto/aead_kat.json",
	"test-vectors/crypto/ratchet_sequences.json",
	"test-vectors/crypto/safety_number.json",
	"test-vectors/crypto/x3dh_kat.json",
	"test-vectors/errors/error_codes.json",
	"test-vectors/framing/frame_invalid.json",
	"test-vectors/framing/frame_roundtrip.json",
	"test-vectors/media/object_pipeline.json",
	"test-vectors/voucher/voucher_tokens.json",
}

// ExtensionFiles are vector files this project emits BEYOND TRS Sec. 18.4.
//
// The specification's table was written before the ADR-003 RecoveryRecord
// existed, so it prescribes no recovery family. WP-02 S4b adds one on the
// owner's instruction, because the record is a cross-language format with three
// implementations and that is exactly the kind of thing golden vectors are for.
// Keeping it in its own list means the completeness gate still covers it while
// the Sec. 18.4 transcription above cannot be quietly grown to hide an addition.
var ExtensionFiles = []string{
	"test-vectors/crypto/identity_binding.json",
	"test-vectors/crypto/recovery_record.json",
	// WP-03 S2: the TRS-PROTO-010 fragmentation layer is stateful and
	// cross-language (Go reference, Java for the Android BLE adapter, Swift),
	// so it gets the same treatment the Sec. 18.4 families get - including
	// scripted timelines, which a stateful layer needs and KATs cannot give.
	"test-vectors/framing/fragmentation.json",
	// WP-03 S4: the HELLO/HELLO_ACK canonical trust point (TRS-PROTO-017).
	// Three implementations grant presence from this exchange, and
	// TRS-ENV-002's zero-false-positive rule is only as strong as their
	// agreement on exactly which bytes verify and which are rejected.
	"test-vectors/session/hello_exchange.json",
	// CR-011 (owner-accepted 2026-11-29): the ADR-015 option C local-link key
	// schedule and sealed frames. Three implementations must derive the same
	// keys from the same handshake and refuse the same attacks.
	"test-vectors/session/link_v2.json",
	// WP-04 S2: the interest/consent state machine (TRS Sec. 4.2) and the
	// SRS-MAT-007 identifier. The transition table and the race tiebreak are
	// encodings the specification states in prose, frozen here as replayable
	// timelines per TRS Sec. 19 so three implementations agree on every
	// absorption, every silence and the single unlocking door.
	"test-vectors/matches/match_timelines.json",
	// WP-05 S1: the SRS-RMT-005 delivery machine and the owner's WhatsApp-
	// style ticks (ruling 2026-11-21). Frozen as timelines so both apps draw
	// the same tick for the same truth, and so "delivered" provably comes
	// only from the recipient on every platform.
	"test-vectors/chat/delivery_states.json",
	// WP-05 S7a: the remote-text wire - AMD-005 text events, the ratchet
	// plaintext and the relay envelope - and a scripted offline-peer session.
	// Three implementations must agree byte for byte, so a Go-made first
	// message opens on both apps and theirs open here.
	"test-vectors/chat/remote_text.json",
	// WP-05 S7e1 / CR-005: the RELAY_ROUTE payload and delivery and read
	// receipts sealed in the chat's ratchet, with a relay's relabelling moves
	// as negatives.
	"test-vectors/chat/receipts.json",
	// WP-06 S1: one route's retry budget, jittered backoff and circuit
	// breaker (TRS-TRN-009). Integer arithmetic with time and randomness as
	// inputs, so three implementations wait the same milliseconds and open,
	// probe and close on the same step.
	"test-vectors/transport/route_health.json",
	// WP-06 S2: the TRS 11 route state machine toward one peer, as scenes
	// and seeded walks, so three implementations climb and fall down the
	// same ladder on the same events and never claim a path they lack.
	"test-vectors/transport/orchestrator_timelines.json",
	// WP-06 S3: the CR-013 send policy per class code - routing flags, the
	// plan on each path, flag agreement and the relay guard - so no platform
	// can put a local-only frame on the internet relay.
	"test-vectors/transport/route_policy.json",
	// WP-06 S4: receiver dedup before any domain, and one frame keeping its
	// identity across path changes under injected faults (path death, no
	// route, a flapping path), with bounded retries per path.
	"test-vectors/transport/dedup_migration.json",
	// WP-06 S5: the mesh relay rules of ADR-017 option A - the rotating tag
	// and ack derivations, the first envelope, and one verdict per drop rule,
	// so every platform drops the same envelope for the same reason.
	"test-vectors/transport/mesh_relay.json",
	// WP-06 S5b: the CR-014 relay limits - limiter timelines (window resets,
	// the per-neighbour share, the total, the constrained share, paused,
	// eviction) and the composed relay step, so every platform forwards and
	// refuses the same envelope on the same step.
	"test-vectors/transport/mesh_limits.json",
	// WP-06 S6: store-and-forward (CR-013 layouts, CR-015 values) - the
	// class-49 hold and ack codec, the hold window, holder timelines (per-tag
	// quotas, the tag cap, the commitment-checked ack, the sweep, offers under
	// the relay limits, paused) and the recipient's receipt, so every platform
	// keeps, deletes and delivers the same envelope on the same step.
	"test-vectors/transport/store_forward.json",
	// WP-06 S9 (ADR-018 decision 3): the Wi-Fi local link's byte stream -
	// frames back to back, cut anywhere, headers checked on arrival, the
	// first bad header ending the stream - so every platform returns the same
	// frames and the same code from the same bytes.
	"test-vectors/transport/lan_stream.json",
	// WP-06 S11a (ADR-019 decision 3.6): the meet-by-code QR - the codec,
	// what decoding refuses, and the shown phone's one-use token - so every
	// platform reads the same code the same way and accepts a token once.
	"test-vectors/transport/qr_bootstrap.json",
	// WP-06 S11c (ADR-019 decision 4): a QR's data codewords and the bytes
	// they carry, whatever modes the drawing phone chose (ZXing writes byte
	// mode; Core Image may mix in numeric, alphanumeric and Kanji runs), so
	// every phone reads the same bytes from every code.
	"test-vectors/transport/qr_segments.json",
	// WP-06 S11d2a (CR-020): the safety code - its tag, payload, what
	// decoding refuses and what a scan says - so every phone tells two
	// people the same thing about the same code.
	"test-vectors/transport/safety_code.json",
}

// SuiteFiles is everything generation must emit: the specification's tree plus
// the deliberate extensions, sorted so the manifest's order is stable.
var SuiteFiles = sortedUnion(TRS184Files, ExtensionFiles)

// sortedUnion concatenates and sorts, so the emitted order never depends on
// which group a path came from.
func sortedUnion(groups ...[]string) []string {
	var out []string
	for _, g := range groups {
		out = append(out, g...)
	}
	sort.Strings(out)
	return out
}

// assertSuiteComplete enforces that emitted is exactly SuiteFiles.
func assertSuiteComplete(emitted []VectorFile) error {
	got := map[string]bool{}
	for _, f := range emitted {
		if f.Path == "test-vectors/manifest.json" {
			continue
		}
		got[f.Path] = true
	}

	var missing, unexpected []string
	want := map[string]bool{}
	for _, p := range SuiteFiles {
		want[p] = true
		if !got[p] {
			missing = append(missing, p)
		}
	}
	for p := range got {
		if !want[p] {
			unexpected = append(unexpected, p)
		}
	}
	sort.Strings(missing)
	sort.Strings(unexpected)

	if len(missing) > 0 {
		return fmt.Errorf("TRS Sec. 18.4 suite is incomplete - a missing vector file is a FAILED GATE:\n  %s",
			strings.Join(missing, "\n  "))
	}
	if len(unexpected) > 0 {
		return fmt.Errorf("vector files emitted that TRS Sec. 18.4 does not prescribe (extend SuiteFiles deliberately):\n  %s",
			strings.Join(unexpected, "\n  "))
	}
	return nil
}
