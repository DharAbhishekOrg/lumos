// Lumos - protocol/transport / The held-envelope store: per-tag quotas, the tag cap, the commitment-checked ack, TTL and offers (SRS-MSH-006/008, CR-015).
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, TRS-TRN-013, SRS-NFR-ENV-007, SRS-SAF-002
// ADRs: ADR-017
// Threading: confined (one owner; not safe for concurrent use)
// Notes: WP-06 S6. HoldCheck says whether a hold may be kept; the store says
// whether this phone keeps it now. Quotas are counted per mesh tag - a tag is
// one pair in one hour, and a holder never learns the recipient - in
// envelopes and in stored payload bytes (STORE_FORWARD_QUOTA), and the tags
// a phone holds for are capped by STORE_FORWARD_TAGS_MAX: at the cap the tag
// least recently touched (a hold admitted or an ack accepted) loses every
// hold it has, so a crowd of invented tags is bounded in memory. A hold goes
// when an ack opens its commitment (SHA-256(ack secret) = commitment; only
// an adjacent holder ever sees the ack) or when its deadline plus the clock
// skew passes (CR-015 reading 1). A paused phone keeps what it holds to the
// deadline, admits nothing new and offers nothing (reading 4). Offers are
// forwards: each held envelope offered to a new neighbour passes the S5b
// relay limits under the neighbour the hold came from, and goes out with hop
// byte 0 so the receiver keeps it only if it is the recipient (reading 2).
// Ticks order every scan, so Java and Swift evict, ack and offer the same
// entries in the same order (the store_forward vector family).

package transport

import (
	"fmt"
	"sort"

	"github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"
	"github.com/dharabhishekorg/lumos/protocol/wire"
)

// HeldEnvelope is one hold as the store offers it: the envelope header with
// hop byte 0 and the payload exactly as it was received.
type HeldEnvelope struct {
	Header  wire.Header
	Payload []byte
}

// AckOutcome is what an ack did to the store.
type AckOutcome string

// Outcomes of an ack.
const (
	AckDeleted AckOutcome = "deleted"  // at least one hold with that id opened and went
	AckNoMatch AckOutcome = "no_match" // holds with that id exist, none opened: they stay to the deadline
	AckUnknown AckOutcome = "unknown"  // no hold with that id
)

type heldEntry struct {
	key        DedupKey
	tag        [16]byte
	messageID  [16]byte
	commitment [32]byte
	deadline   int64
	neighbour  MeshNeighbour
	header     wire.Header
	payload    []byte
	tick       uint64
}

type heldTag struct {
	count int
	bytes int
	tick  uint64
}

// HeldStore is one phone's held envelopes, by tag.
type HeldStore struct {
	envelopes  int
	bytes      int
	ttlSec     int64
	tags       int
	tick       uint64
	totalBytes int
	byKey      map[DedupKey]*heldEntry
	byTag      map[[16]byte]*heldTag
}

// NewHeldStore uses the register's values, refusing a register outside its own bounds.
func NewHeldStore() (*HeldStore, error) {
	envelopes := lumosconstants.StoreForwardQuotaEnvelopes
	if envelopes < lumosconstants.StoreForwardQuotaEnvelopesMin || envelopes > lumosconstants.StoreForwardQuotaEnvelopesMax {
		return nil, fmt.Errorf("store-forward: envelope quota outside register bounds")
	}
	bytes := lumosconstants.StoreForwardQuotaBytes
	if bytes < lumosconstants.StoreForwardQuotaBytesMin || bytes > lumosconstants.StoreForwardQuotaBytesMax {
		return nil, fmt.Errorf("store-forward: byte quota outside register bounds")
	}
	ttl := int64(lumosconstants.StoreForwardTTLSecDefault)
	if ttl < lumosconstants.StoreForwardTTLSecMin || ttl > lumosconstants.StoreForwardTTLSecMax {
		return nil, fmt.Errorf("store-forward: TTL outside register bounds")
	}
	tags := lumosconstants.StoreForwardTagsMaxDefault
	if tags < lumosconstants.StoreForwardTagsMaxMin || tags > lumosconstants.StoreForwardTagsMaxMax {
		return nil, fmt.Errorf("store-forward: tag cap outside register bounds")
	}
	return NewHeldStoreWith(envelopes, bytes, ttl, tags), nil
}

// NewHeldStoreWith is NewHeldStore with explicit limits, for tests and vectors.
func NewHeldStoreWith(envelopes, bytes int, ttlSec int64, tags int) *HeldStore {
	return &HeldStore{
		envelopes: envelopes, bytes: bytes, ttlSec: ttlSec, tags: tags,
		byKey: map[DedupKey]*heldEntry{}, byTag: map[[16]byte]*heldTag{},
	}
}

// Envelopes is how many holds the store keeps.
func (s *HeldStore) Envelopes() int { return len(s.byKey) }

// Bytes is how many payload bytes the store keeps.
func (s *HeldStore) Bytes() int { return s.totalBytes }

// Tags is how many tags the store holds for.
func (s *HeldStore) Tags() int { return len(s.byTag) }

// CountOf is one tag's holds; 0 when the tag is not held for.
func (s *HeldStore) CountOf(tag [16]byte) int {
	if t, ok := s.byTag[tag]; ok {
		return t.count
	}
	return 0
}

// BytesOf is one tag's payload bytes; 0 when the tag is not held for.
func (s *HeldStore) BytesOf(tag [16]byte) int {
	if t, ok := s.byTag[tag]; ok {
		return t.bytes
	}
	return 0
}

// Hold runs the hold checks at this store's TTL and, for a hold this phone may
// keep, the store's rules in a fixed order: expired holds are swept, then
// paused, duplicate, the tag's envelope quota, the tag's byte quota, the tag
// cap (evicting the tag least recently touched), then held. A delivery and
// every drop are returned as the checks gave them and the store is not
// touched. A refusal changes nothing.
func (s *HeldStore) Hold(
	envelope *wire.Header, payload []byte, nowSec int64, view MeshView, neighbour MeshNeighbour, load MeshLoad,
) HoldDecision {
	d := HoldCheckWith(envelope, payload, nowSec, view, s.ttlSec)
	if d.Verdict != HoldKeep {
		return d
	}
	s.Sweep(nowSec)
	if load == MeshLoadPaused {
		d.Verdict = HoldRefusedPaused
		return d
	}
	key := KeyOf(d.Original.SessionID, d.Original.MessageID)
	if _, dup := s.byKey[key]; dup {
		d.Verdict = HoldDuplicate
		return d
	}
	t := s.byTag[d.Original.SessionID]
	if t != nil && t.count >= s.envelopes {
		d.Verdict = HoldRefusedQuotaEnvelopes
		return d
	}
	have := 0
	if t != nil {
		have = t.bytes
	}
	if have+len(payload) > s.bytes {
		d.Verdict = HoldRefusedQuotaBytes
		return d
	}
	if t == nil {
		if len(s.byTag) >= s.tags {
			s.evictOldestTag()
		}
		t = &heldTag{}
		s.byTag[d.Original.SessionID] = t
	}
	s.tick++
	stored := make([]byte, len(payload))
	copy(stored, payload)
	s.byKey[key] = &heldEntry{
		key: key, tag: d.Original.SessionID, messageID: d.Original.MessageID, commitment: d.Commitment,
		deadline: HoldDeadlineWith(d.Original.ExpirySeconds, s.ttlSec), neighbour: neighbour,
		header: *envelope, payload: stored, tick: s.tick,
	}
	t.count++
	t.bytes += len(payload)
	t.tick = s.tick
	s.totalBytes += len(payload)
	d.Verdict = HoldHeld
	return d
}

// Ack opens every hold with that message id whose commitment is SHA-256 of
// the secret, in tick order, and deletes it; a tag that lost a hold is
// touched. Expired holds are swept first.
func (s *HeldStore) Ack(messageID [16]byte, ackSecret [32]byte, nowSec int64) AckOutcome {
	s.Sweep(nowSec)
	commitment := MeshCommitment(ackSecret)
	outcome := AckUnknown
	for _, e := range s.entriesInTickOrder() {
		if e.messageID != messageID {
			continue
		}
		if e.commitment != commitment {
			if outcome == AckUnknown {
				outcome = AckNoMatch
			}
			continue
		}
		s.remove(e)
		if t, ok := s.byTag[e.tag]; ok {
			s.tick++
			t.tick = s.tick
		}
		outcome = AckDeleted
	}
	return outcome
}

// Sweep deletes every hold past its deadline plus the clock skew and returns how many went.
func (s *HeldStore) Sweep(nowSec int64) int {
	gone := 0
	for _, e := range s.entriesInTickOrder() {
		if nowSec > e.deadline+lumosconstants.MeshClockSkewSecDefault {
			s.remove(e)
			gone++
		}
	}
	return gone
}

// Offer is what this phone releases onto a new link, in tick order: nothing
// while paused; otherwise each hold that passes the relay limits under the
// neighbour it came from, with hop byte 0. A hold the limiter refuses stays
// and is offered again next time. Expired holds are swept first.
func (s *HeldStore) Offer(nowSec int64, limiter *MeshLimiter, load MeshLoad) []HeldEnvelope {
	s.Sweep(nowSec)
	if load == MeshLoadPaused {
		return nil
	}
	var out []HeldEnvelope
	for _, e := range s.entriesInTickOrder() {
		if limiter.Step(e.neighbour, nowSec, load) != MeshLimitAdmitted {
			continue
		}
		header := e.header
		header.HopLimit = HoldHopReleased
		out = append(out, HeldEnvelope{Header: header, Payload: e.payload})
	}
	return out
}

// entriesInTickOrder is every hold, oldest admission first (ticks are unique).
func (s *HeldStore) entriesInTickOrder() []*heldEntry {
	out := make([]*heldEntry, 0, len(s.byKey))
	for _, e := range s.byKey {
		out = append(out, e)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].tick < out[j].tick })
	return out
}

// remove forgets one hold and its share of its tag's counts; an empty tag goes with it.
func (s *HeldStore) remove(e *heldEntry) {
	delete(s.byKey, e.key)
	s.totalBytes -= len(e.payload)
	t, ok := s.byTag[e.tag]
	if !ok {
		return
	}
	t.count--
	t.bytes -= len(e.payload)
	if t.count <= 0 {
		delete(s.byTag, e.tag)
	}
}

// evictOldestTag drops every hold of the tag least recently touched (the
// smallest tick; ticks are unique, so the choice is deterministic).
func (s *HeldStore) evictOldestTag() {
	var oldest [16]byte
	var oldestTick uint64
	first := true
	for tag, t := range s.byTag {
		if first || t.tick < oldestTick {
			oldest, oldestTick, first = tag, t.tick, false
		}
	}
	for _, e := range s.entriesInTickOrder() {
		if e.tag == oldest {
			s.remove(e)
		}
	}
	delete(s.byTag, oldest)
}
