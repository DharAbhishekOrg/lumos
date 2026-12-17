/// Lumos - protocol-conformance / Frames back to back on a byte stream: the Wi-Fi link's reader.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-007, TRS-PROTO-007, TRS-PROTO-006, SRS-TRN-003
/// ADRs: ADR-018, ADR-007
/// Threading: serial-per-link
/// Notes: WP-06 S9a, the Swift twin of the Go wire.StreamReader and the Java
/// StreamReader, decision for decision (ADR-018 decision 3). Frames travel
/// back to back on one TCP connection exactly as encoded, with no prefix; a
/// read can end anywhere, so the reader buffers and returns each frame once
/// whole. Each header is checked by FrameCodec.checkHeader as soon as its fixed
/// bytes are present, so an over-bound declaration is refused before its
/// payload is buffered. An unknown non-critical class passes for the caller to
/// skip, bounded by the largest bound any class has. The first bad header ends
/// the stream: frames returned before it stand, and every later feed returns
/// the same error. Replayed against test-vectors/transport/lan_stream.json.

import Foundation
import LumosProtocolGenerated

/// Splits one connection's byte stream into whole encoded frames.
public struct StreamReader: Sendable {

    /// What one feed returned.
    public struct Result: Sendable {
        /// The whole encoded frames, in order.
        public let frames: [Data]
        /// The stable code that ended the stream (TRS-PROTO-013), or nil while it is healthy.
        public let errorCode: String?
    }

    /// The biggest payload any defined class allows: the bound on an unknown class.
    static let largestClassBound = MessageClassLimits.maxPayloadBytes.values.max() ?? 0

    private var buffer = Data()
    private var failed: String?

    public init() {}

    /// How many bytes wait for the rest of their frame.
    public var buffered: Int { buffer.count }

    /// Appends the bytes that arrived and returns every frame now whole.
    public mutating func feed(_ data: Data) -> Result {
        if let failed { return Result(frames: [], errorCode: failed) }
        buffer.append(data)
        var frames: [Data] = []
        while true {
            let total: Int
            do {
                total = try nextFrameLength()
            } catch let error as LumosCrypto.WireError {
                failed = error.code
                buffer = Data()
                return Result(frames: frames, errorCode: error.code)
            } catch {
                failed = LumosErrors.errPayloadMalformed
                buffer = Data()
                return Result(frames: frames, errorCode: failed)
            }
            if total == 0 || buffer.count < total { return Result(frames: frames, errorCode: nil) }
            frames.append(Data(buffer.prefix(total)))
            buffer = Data(buffer.dropFirst(total))
        }
    }

    /// The whole length of the frame at the front, or 0 while its header is incomplete.
    private func nextFrameLength() throws -> Int {
        let start = buffer.startIndex
        if buffer.count >= 2 {
            let magic = UInt16(buffer[start]) << 8 | UInt16(buffer[start + 1])
            guard magic == UInt16(LumosConstants.frameMagicDefault) else {
                throw LumosCrypto.WireError(LumosErrors.errFrameBadMagic, "magic")
            }
        }
        guard buffer.count >= FrameCodec.headerLen else { return 0 }
        let (header, payloadLen) = try FrameCodec.checkHeader(Data(buffer.prefix(FrameCodec.headerLen)))
        if header.messageClass == nil && Int(payloadLen) > Self.largestClassBound {
            throw LumosCrypto.WireError(LumosErrors.errFramePayloadTooLarge, "declared payload on the stream")
        }
        return FrameCodec.headerLen + Int(payloadLen)
    }
}
