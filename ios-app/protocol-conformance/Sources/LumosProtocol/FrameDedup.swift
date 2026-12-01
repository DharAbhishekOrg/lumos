/// Lumos - LumosProtocol / Receiver-side dedup before any domain sees a frame (TRS-TRN-010), mirrored.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-006, TRS-TRN-010, TRS-LOC-005, SRS-RMT-004
/// ADRs: ADR-004, ADR-017
/// Threading: confined (one owner; not safe for concurrent use)
/// Notes: The Go reference (protocol/transport/dedup.go) step for step, held
/// to it by the committed transport/dedup_migration.json. The key is the
/// transport-independent conversation plus the message id, so the same frame
/// over BLE, a fast path, the mesh and the relay reaches the domain once, and
/// one peer cannot suppress another's message by sending its id first.
/// Bounded by the register's DEDUP_CACHE (ids, days); oldest evicted first.

import Foundation
import LumosProtocolGenerated

/// The bounded window of recently admitted frames.
public struct FrameDedup: Sendable {

    private struct Entry: Sendable {
        let key: Data
        let expiresMS: Int64
    }

    private static let msPerDay: Int64 = 24 * 60 * 60 * 1000

    private let limit: Int
    private let windowMS: Int64
    private var expiry: [Data: Int64] = [:]
    private var order: [Entry] = []
    private var head = 0

    /// Uses the register's DEDUP_CACHE.
    public init() {
        self.init(limit: LumosConstants.dedupCacheIDS, windowMS: Int64(LumosConstants.dedupCacheDays) * Self.msPerDay)
    }

    /// - Parameters:
    ///   - limit: the most keys remembered
    ///   - windowMS: how long a key is remembered
    public init(limit: Int, windowMS: Int64) {
        self.limit = limit
        self.windowMS = windowMS
    }

    /// - Parameters:
    ///   - conversation: the transport-independent conversation id, 16 bytes
    ///   - messageID: the message id, 16 bytes
    /// - Returns: the dedup key, or nil when an id is not 16 bytes
    public static func key(conversation: Data, messageID: Data) -> Data? {
        guard conversation.count == 16, messageID.count == 16 else { return nil }
        return conversation + messageID
    }

    /// How many keys are remembered.
    public var count: Int { expiry.count }

    private mutating func popOldest() {
        let oldest = order[head]
        head += 1
        if expiry[oldest.key] == oldest.expiresMS {
            expiry[oldest.key] = nil
        }
        if head > 64 && head * 2 > order.count {
            order.removeFirst(head)
            head = 0
        }
    }

    /// Whether a key is remembered and unexpired, changing nothing. A
    /// receiver that must commit a frame before remembering it - so a crash
    /// mid-commit cannot lose the frame - asks this first and admits after
    /// the commit.
    public func contains(_ key: Data, nowMS: Int64) -> Bool {
        guard let seen = expiry[key] else { return false }
        return seen > nowMS
    }

    /// Reports whether a frame is new and remembers it.
    /// - Parameters:
    ///   - key: from ``key(conversation:messageID:)``
    ///   - nowMS: the clock
    /// - Returns: true the first time within the window; false for a duplicate, which changes nothing
    public mutating func admit(_ key: Data, nowMS: Int64) -> Bool {
        while head < order.count && order[head].expiresMS <= nowMS {
            popOldest()
        }
        if let seen = expiry[key], seen > nowMS {
            return false
        }
        let exp = nowMS + windowMS
        expiry[key] = exp
        order.append(Entry(key: key, expiresMS: exp))
        while expiry.count > limit {
            popOldest()
        }
        return true
    }
}
