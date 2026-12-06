/// Lumos - LumosProtocol / The held-envelope store: per-tag quotas, the tag cap, the checked ack, TTL and offers, mirrored.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-MSH-006, SRS-MSH-008, SRS-MSH-011, TRS-TRN-013, SRS-NFR-ENV-007, SRS-SAF-002
/// ADRs: ADR-017
/// Threading: confined (one owner; not safe for concurrent use)
/// Notes: The Go reference (protocol/transport/heldstore.go) step for step,
/// held to it by the committed transport/store_forward.json. Quotas are
/// counted per mesh tag in envelopes and stored payload bytes
/// (STORE_FORWARD_QUOTA); the tags a phone holds for are capped by
/// STORE_FORWARD_TAGS_MAX, the tag least recently touched (a hold admitted or
/// an ack accepted) losing every hold it has. A hold goes when an ack opens
/// its commitment or when its deadline plus the clock skew passes. A paused
/// phone keeps what it holds, admits nothing new and offers nothing. Offers
/// are forwards: each passes the relay limits under the neighbour the hold
/// came from and goes out with hop byte 0. Ticks order every scan. A value
/// type, so the one owner holds the one copy.

import Foundation
import LumosProtocolGenerated

/// One phone's held envelopes, by tag.
public struct HeldStore: Sendable {

    /// One hold as the store offers it: the envelope header with hop byte 0 and the payload as received.
    public struct HeldEnvelope: Sendable, Equatable {
        /// The released hold header.
        public let header: FrameHeader
        /// The hold payload.
        public let payload: Data
    }

    /// What an ack did to the store.
    public enum AckOutcome: String, Sendable {
        /// At least one hold with that id opened and went.
        case deleted
        /// Holds with that id exist, none opened: they stay to the deadline.
        case noMatch = "no_match"
        /// No hold with that id.
        case unknown
    }

    private struct Entry: Sendable {
        let key: Data
        let tag: Data
        let messageID: Data
        let commitment: Data
        let deadline: Int64
        let neighbour: Data
        let header: FrameHeader
        let payload: Data
        let tick: UInt64
    }

    private struct TagCount: Sendable {
        var count = 0
        var bytes = 0
        var tick: UInt64 = 0
    }

    private let envelopes: Int
    private let bytes: Int
    private let ttlSec: Int64
    private let tags: Int
    private var tick: UInt64 = 0
    private var totalBytes = 0
    private var byKey: [Data: Entry] = [:]
    private var byTag: [Data: TagCount] = [:]

    /// Uses the register's values; nil when the register is outside its own bounds.
    public init?() {
        let envelopes = LumosConstants.storeForwardQuotaEnvelopes
        let bytes = LumosConstants.storeForwardQuotaBytes
        let ttl = LumosConstants.storeForwardTTLSecDefault
        let tags = LumosConstants.storeForwardTagsMaxDefault
        guard (LumosConstants.storeForwardQuotaEnvelopesMin...LumosConstants.storeForwardQuotaEnvelopesMax).contains(envelopes),
            (LumosConstants.storeForwardQuotaBytesMin...LumosConstants.storeForwardQuotaBytesMax).contains(bytes),
            (LumosConstants.storeForwardTTLSecMin...LumosConstants.storeForwardTTLSecMax).contains(ttl),
            (LumosConstants.storeForwardTagsMaxMin...LumosConstants.storeForwardTagsMaxMax).contains(tags)
        else { return nil }
        self.init(envelopes: envelopes, bytes: bytes, ttlSec: Int64(ttl), tags: tags)
    }

    /// Explicit limits, for tests and vectors.
    /// - Parameters:
    ///   - envelopes: holds per tag
    ///   - bytes: payload bytes per tag
    ///   - ttlSec: the hold TTL
    ///   - tags: tags held for at once
    public init(envelopes: Int, bytes: Int, ttlSec: Int64, tags: Int) {
        self.envelopes = envelopes
        self.bytes = bytes
        self.ttlSec = ttlSec
        self.tags = tags
    }

    /// How many holds the store keeps.
    public var heldEnvelopes: Int { byKey.count }

    /// How many payload bytes the store keeps.
    public var heldBytes: Int { totalBytes }

    /// How many tags the store holds for.
    public var heldTags: Int { byTag.count }

    /// One tag's holds; 0 when not held for.
    public func count(of tag: Data) -> Int {
        byTag[tag]?.count ?? 0
    }

    /// One tag's payload bytes; 0 when not held for.
    public func bytes(of tag: Data) -> Int {
        byTag[tag]?.bytes ?? 0
    }

    /// Runs the hold checks at this store's TTL and, for a hold this phone may
    /// keep, the store's rules in a fixed order: expired holds are swept, then
    /// paused, duplicate, the tag's envelope quota, the tag's byte quota, the
    /// tag cap (evicting the tag least recently touched), then held. A delivery
    /// and every drop are returned as the checks gave them and the store is
    /// not touched. A refusal changes nothing.
    /// - Parameters:
    ///   - envelope: the hold header the link opened
    ///   - payload: its payload
    ///   - nowSec: this phone's clock, seconds since 1970
    ///   - view: what this phone knows
    ///   - from: the neighbour it arrived from and the phone's state
    /// - Returns: the decision
    public mutating func hold(
        envelope: FrameHeader, payload: Data, nowSec: Int64, view: MeshRelay.View, from: MeshLimiter.Arrival
    ) -> StoreForward.Decision {
        var d = StoreForward.check(envelope: envelope, payload: payload, nowSec: nowSec, view: view, ttlSec: ttlSec)
        guard d.verdict == .hold, let original = d.original, let commitment = d.commitment else { return d }
        _ = sweep(nowSec: nowSec)
        if from.load == .paused {
            d.verdict = .refusedPaused
            return d
        }
        let fallback = original.sessionID + original.messageID
        let key = FrameDedup.key(conversation: original.sessionID, messageID: original.messageID) ?? fallback
        if byKey[key] != nil {
            d.verdict = .duplicate
            return d
        }
        let tag = original.sessionID
        let have = byTag[tag]
        if let have, have.count >= envelopes {
            d.verdict = .refusedQuotaEnvelopes
            return d
        }
        if (have?.bytes ?? 0) + payload.count > bytes {
            d.verdict = .refusedQuotaBytes
            return d
        }
        if have == nil, byTag.count >= tags {
            evictOldestTag()
        }
        tick += 1
        byKey[key] = Entry(
            key: key, tag: tag, messageID: original.messageID, commitment: commitment,
            deadline: StoreForward.holdDeadline(expiry: original.expirySeconds, ttlSec: ttlSec),
            neighbour: from.neighbour, header: envelope, payload: payload, tick: tick)
        var t = byTag[tag] ?? TagCount()
        t.count += 1
        t.bytes += payload.count
        t.tick = tick
        byTag[tag] = t
        totalBytes += payload.count
        d.verdict = .held
        return d
    }

    /// Opens every hold with that message id whose commitment is SHA-256 of
    /// the secret, oldest first, and deletes it; a tag that lost a hold is
    /// touched. Expired holds are swept first.
    public mutating func ack(messageID: Data, ackSecret: Data, nowSec: Int64) -> AckOutcome {
        _ = sweep(nowSec: nowSec)
        let commitment = MeshRelay.commitment(ackSecret)
        var outcome = AckOutcome.unknown
        for e in inTickOrder() where e.messageID == messageID {
            if e.commitment != commitment {
                if outcome == .unknown { outcome = .noMatch }
                continue
            }
            remove(e)
            if var t = byTag[e.tag] {
                tick += 1
                t.tick = tick
                byTag[e.tag] = t
            }
            outcome = .deleted
        }
        return outcome
    }

    /// Deletes every hold past its deadline plus the clock skew; returns how many went.
    public mutating func sweep(nowSec: Int64) -> Int {
        var gone = 0
        for e in inTickOrder() where nowSec > e.deadline + Int64(LumosConstants.meshClockSkewSecDefault) {
            remove(e)
            gone += 1
        }
        return gone
    }

    /// What this phone releases onto a new link, oldest first: nothing while
    /// paused; otherwise each hold that passes the relay limits under the
    /// neighbour it came from, with hop byte 0. A hold the limiter refuses stays
    /// and is offered again next time. Expired holds are swept first.
    public mutating func offer(nowSec: Int64, limiter: inout MeshLimiter, load: MeshLimiter.Load) -> [HeldEnvelope] {
        _ = sweep(nowSec: nowSec)
        if load == .paused { return [] }
        var out: [HeldEnvelope] = []
        for e in inTickOrder() {
            guard limiter.step(neighbour: e.neighbour, nowSec: nowSec, load: load) == .admitted else { continue }
            var header = e.header
            header.hopLimit = StoreForward.holdHopReleased
            out.append(HeldEnvelope(header: header, payload: e.payload))
        }
        return out
    }

    /// Every hold, oldest admission first (ticks are unique).
    private func inTickOrder() -> [Entry] {
        byKey.values.sorted { $0.tick < $1.tick }
    }

    /// Forgets one hold and its share of its tag's counts; an empty tag goes with it.
    private mutating func remove(_ e: Entry) {
        byKey[e.key] = nil
        totalBytes -= e.payload.count
        guard var t = byTag[e.tag] else { return }
        t.count -= 1
        t.bytes -= e.payload.count
        byTag[e.tag] = t.count <= 0 ? nil : t
    }

    /// Drops every hold of the tag least recently touched (the smallest tick; ticks are unique).
    private mutating func evictOldestTag() {
        guard let oldest = byTag.min(by: { $0.value.tick < $1.value.tick })?.key else { return }
        for e in inTickOrder() where e.tag == oldest {
            remove(e)
        }
        byTag[oldest] = nil
    }
}
