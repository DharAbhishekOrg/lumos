// Lumos - protocol/transport / Receiver-side dedup before any domain sees a frame (TRS-TRN-010).
// Author: dhar.abhishek.email@gmail.com
// Implements: SRS-TRN-006, TRS-TRN-010, TRS-LOC-005, SRS-RMT-004
// ADRs: ADR-004, ADR-017
// Threading: confined (one owner; not safe for concurrent use)
// Notes: The same frame can arrive over BLE, a fast local path, the mesh and
// the relay. The key is the transport-independent conversation plus the
// message id: path session ids differ (a mesh frame carries the hourly mesh
// tag), so they cannot be the key, and scoping by the authenticated
// conversation stops one peer from suppressing another's message by sending
// its id first. Bounded twice over by the register's DEDUP_CACHE: at most
// ids entries, each forgotten days after it was seen; the oldest is evicted
// first. Deterministic: time is an input. The chat store keeps its own
// persisted dedup for displayed text (SRS-RMT-004); this one sits in front
// of every domain and every class.

package transport

import "github.com/dharabhishekorg/lumos/protocol/gen/go/lumosconstants"

// DedupKey is conversation (16 bytes) followed by message id (16 bytes).
type DedupKey [32]byte

// KeyOf builds a dedup key.
func KeyOf(conversation, messageID [16]byte) DedupKey {
	var k DedupKey
	copy(k[:16], conversation[:])
	copy(k[16:], messageID[:])
	return k
}

const msPerDay = int64(24 * 60 * 60 * 1000)

type dedupEntry struct {
	key       DedupKey
	expiresMS int64
}

// Dedup is the bounded window of recently admitted frames.
type Dedup struct {
	limit    int
	windowMS int64
	expiry   map[DedupKey]int64
	order    []dedupEntry
}

// NewDedup uses the register's DEDUP_CACHE (ids, days).
func NewDedup() *Dedup {
	return NewDedupWith(lumosconstants.DedupCacheIDS, int64(lumosconstants.DedupCacheDays)*msPerDay)
}

// NewDedupWith is NewDedup with explicit bounds, for tests and vectors.
func NewDedupWith(limit int, windowMS int64) *Dedup {
	return &Dedup{limit: limit, windowMS: windowMS, expiry: map[DedupKey]int64{}}
}

// Len is how many keys are remembered.
func (d *Dedup) Len() int { return len(d.expiry) }

// popOldest removes the oldest order entry, and its key when that entry is
// still the key's current one (a key re-admitted after expiry has a newer
// entry further back).
func (d *Dedup) popOldest() {
	head := d.order[0]
	d.order = d.order[1:]
	if d.expiry[head.key] == head.expiresMS {
		delete(d.expiry, head.key)
	}
}

// Contains reports whether a key is remembered and unexpired, changing
// nothing. A receiver that must commit a frame before remembering it - so a
// crash mid-commit cannot lose the frame - asks Contains first and Admits
// after the commit.
func (d *Dedup) Contains(k DedupKey, nowMS int64) bool {
	exp, ok := d.expiry[k]
	return ok && exp > nowMS
}

// Admit reports whether a frame is new and remembers it. A key seen within
// its window is a duplicate: false, and nothing changes.
func (d *Dedup) Admit(k DedupKey, nowMS int64) bool {
	for len(d.order) > 0 && d.order[0].expiresMS <= nowMS {
		d.popOldest()
	}
	if exp, ok := d.expiry[k]; ok && exp > nowMS {
		return false
	}
	exp := nowMS + d.windowMS
	d.expiry[k] = exp
	d.order = append(d.order, dedupEntry{key: k, expiresMS: exp})
	for len(d.expiry) > d.limit {
		d.popOldest()
	}
	return true
}
