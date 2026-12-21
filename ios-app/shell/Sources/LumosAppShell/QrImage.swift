/// Lumos - ios-app/shell / The meet-by-code payload as a QR picture, and back.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014
/// ADRs: ADR-019
/// Threading: any (no state)
/// Notes: WP-06 S11c, the Swift twin of Android's QrImage. No dependency
/// (ADR-019 decision 4): Core Image draws the code, and the camera
/// (AVFoundation) and Core Image's detector both describe a QR they found
/// as a CIQRCodeDescriptor. The payload is binary (CR-018: no text
/// wrapper), and neither reports binary as text, so the bytes are read from
/// the descriptor's error-corrected payload: the QR's data bit stream after
/// error correction, made of segments (a 4-bit mode, a length, the data)
/// and an end marker. Only byte-mode segments are taken; any other mode
/// (numeric, alphanumeric, kanji, or an ECI that changes the character set)
/// means this is not a Lumos code, and nothing is returned. This layer only
/// carries bytes: whether they are a valid code is QrBootstrap's question,
/// asked after reading and before anything connects.

import Foundation
import LumosProtocolGenerated

#if canImport(CoreImage)
    import CoreImage
#endif

/// Draws a code's bytes as a QR, and reads them back from what a camera saw.
public enum QrImage {

    /// Reads the bytes of a QR made only of byte-mode segments.
    /// - Parameters:
    ///   - errorCorrectedPayload: the QR's data codewords after error correction
    ///   - symbolVersion: the QR's version, 1 to 40 (it sets the length field's width)
    /// - Returns: the bytes, or nil when a segment is not byte mode, the stream
    ///   ends inside a segment, or there are none or more than QR_BOOTSTRAP_MAX_BYTES
    public static func bytes(errorCorrectedPayload: Data, symbolVersion: Int) -> Data? {
        guard (1...40).contains(symbolVersion) else { return nil }
        var stream = BitStream(errorCorrectedPayload)
        var out = Data()
        // Fewer than four bits left is an implied end marker (ISO/IEC 18004 7.4.9).
        while let mode = stream.read(4), mode != endMarker {
            guard mode == byteMode, let count = stream.read(symbolVersion <= 9 ? 8 : 16) else { return nil }
            for _ in 0..<count {
                guard let byte = stream.read(8) else { return nil }
                out.append(UInt8(byte))
            }
            if out.count > LumosConstants.qrBootstrapMaxBytesDefault { return nil }
        }
        return out.isEmpty ? nil : out
    }

    private static let endMarker = 0b0000
    private static let byteMode = 0b0100

    /// Reads bits most-significant first.
    private struct BitStream {
        private let bytes: [UInt8]
        private var position = 0

        init(_ data: Data) { bytes = Array(data) }

        mutating func read(_ width: Int) -> Int? {
            guard position + width <= bytes.count * 8 else { return nil }
            var value = 0
            for _ in 0..<width {
                let bit = (bytes[position >> 3] >> (7 - UInt8(position & 7))) & 1
                value = (value << 1) | Int(bit)
                position += 1
            }
            return value
        }
    }

    #if canImport(CoreImage)
        /// Draws the payload as a QR at one point per module, medium error
        /// correction (about 15% may be damaged or glared). Scale it up with
        /// nearest-neighbour sampling, on a light background, to show it.
        /// - Parameter payload: the code's bytes, 1 to QR_BOOTSTRAP_MAX_BYTES
        /// - Returns: the code, or nil when the payload is empty or too long
        public static func draw(_ payload: Data) -> CIImage? {
            guard !payload.isEmpty, payload.count <= LumosConstants.qrBootstrapMaxBytesDefault,
                let filter = CIFilter(name: "CIQRCodeGenerator")
            else { return nil }
            filter.setValue(payload, forKey: "inputMessage")
            filter.setValue("M", forKey: "inputCorrectionLevel")
            return filter.outputImage
        }

        /// Reads one QR's raw bytes from what the camera or the detector found.
        /// - Parameter descriptor: the found code
        /// - Returns: the bytes, or nil (see `bytes(errorCorrectedPayload:symbolVersion:)`)
        public static func read(_ descriptor: CIQRCodeDescriptor) -> Data? {
            bytes(errorCorrectedPayload: descriptor.errorCorrectedPayload, symbolVersion: descriptor.symbolVersion)
        }
    #endif
}
