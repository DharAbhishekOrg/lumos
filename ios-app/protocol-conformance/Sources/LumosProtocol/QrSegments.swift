/// Lumos - LumosProtocol / Reading a QR's bytes from its data codewords, whatever modes the drawing phone chose.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014
/// ADRs: ADR-019
/// Threading: any (no state)
/// Notes: WP-06 S11c, the Swift twin of protocol/qr.ReadSegments. A QR's data
/// codewords (after error correction; on the iPhone the CIQRCodeDescriptor's
/// errorCorrectedPayload) are segments (ISO/IEC 18004 7.4): a 4-bit mode, a
/// character count whose width depends on the mode and the symbol version,
/// the data, and an end marker. The drawing phone chooses the modes: ZXing
/// writes byte mode, Core Image may switch to numeric or alphanumeric mode
/// for a run of digits or capitals, or Kanji mode for Shift-JIS pairs. All
/// four data modes read back to the bytes they stand for, so every phone gets
/// the same bytes from every code. An ECI segment only says how to show the
/// bytes as text and never changes them, so its one-to-three-byte designator
/// is read past. Structured append, FNC1, Hanzi, a cut stream, a designator
/// of no known form, a value outside its mode's range, no bytes or more than
/// QR_BOOTSTRAP_MAX_BYTES refuse the code. Fewer than four bits left is an
/// implied end marker (7.4.9). QrBootstrap judges the bytes next.

import Foundation
import LumosProtocolGenerated

/// Reads the bytes a QR's data codewords carry (transport/qr_segments.json).
public enum QrSegments {

    private static let endMode = 0b0000
    private static let eciMode = 0b0111
    private static let numericMode = 0b0001
    private static let alphanumericMode = 0b0010
    private static let byteMode = 0b0100
    private static let kanjiMode = 0b1000
    private static let alphanumericSet = Array("0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:".utf8)

    /// Reads a QR's bytes.
    /// - Parameters:
    ///   - codewords: the data codewords after error correction
    ///   - version: the symbol version, 1 to 40
    /// - Returns: the bytes, or nil when the code is refused
    public static func read(_ codewords: Data, version: Int) -> Data? {
        guard (1...40).contains(version) else { return nil }
        var bits = Bits(codewords)
        var out = Data()
        while let mode = bits.read(4), mode != endMode {
            if mode == eciMode {
                guard skipECI(&bits) else { return nil }
                continue
            }
            guard [numericMode, alphanumericMode, byteMode, kanjiMode].contains(mode),
                let count = bits.read(countBits(mode, version)),
                segment(&bits, mode: mode, count: count, into: &out),
                out.count <= LumosConstants.qrBootstrapMaxBytesDefault
            else { return nil }
        }
        return out.isEmpty ? nil : out
    }

    /// The character-count width for a mode at a version (table 3).
    static func countBits(_ mode: Int, _ version: Int) -> Int {
        let band = version >= 27 ? 2 : version >= 10 ? 1 : 0
        switch mode {
        case numericMode: return [10, 12, 14][band]
        case alphanumericMode: return [9, 11, 13][band]
        case byteMode: return [8, 16, 16][band]
        default: return [8, 10, 12][band]
        }
    }

    /// Reads past an ECI designator: 0xxxxxxx, 10xxxxxx + 1 byte, or 110xxxxx + 2 bytes (7.4.2.1).
    private static func skipECI(_ bits: inout Bits) -> Bool {
        guard let first = bits.read(8) else { return false }
        let more: Int
        if first & 0x80 == 0 {
            more = 0
        } else if first & 0xC0 == 0x80 {
            more = 8
        } else if first & 0xE0 == 0xC0 {
            more = 16
        } else {
            return false
        }
        return bits.read(more) != nil
    }

    private static func segment(_ bits: inout Bits, mode: Int, count: Int, into out: inout Data) -> Bool {
        switch mode {
        case numericMode: return numeric(&bits, count, &out)
        case alphanumericMode: return alphanumeric(&bits, count, &out)
        case byteMode:
            for _ in 0..<count {
                guard let byte = bits.read(8) else { return false }
                out.append(UInt8(byte))
            }
            return true
        default: return kanji(&bits, count, &out)
        }
    }

    private static func numeric(_ bits: inout Bits, _ count: Int, _ out: inout Data) -> Bool {
        var left = count
        while left > 0 {
            let digits = min(left, 3)
            // lumoslint:allow-literal - 10, 100 and 1000 are the ISO/IEC 18004 numeric group bounds, not register values.
            guard let value = bits.read([0, 4, 7, 10][digits]), value < [0, 10, 100, 1000][digits] else {
                return false
            }
            // lumoslint:allow-literal - 10, 100 and 1000 are the ISO/IEC 18004 numeric group bounds, not register values.
            var divisor = [0, 1, 10, 100][digits]
            while divisor > 0 {
                out.append(UInt8(ascii: "0") + UInt8(value / divisor % 10))
                divisor /= 10
            }
            left -= digits
        }
        return true
    }

    private static func alphanumeric(_ bits: inout Bits, _ count: Int, _ out: inout Data) -> Bool {
        var left = count
        while left >= 2 {
            guard let value = bits.read(11), value < 45 * 45 else { return false }
            out.append(alphanumericSet[value / 45])
            out.append(alphanumericSet[value % 45])
            left -= 2
        }
        if left == 1 {
            guard let value = bits.read(6), value < 45 else { return false }
            out.append(alphanumericSet[value])
        }
        return true
    }

    /// Kanji: 13 bits back to a Shift-JIS pair (8.4.5).
    private static func kanji(_ bits: inout Bits, _ count: Int, _ out: inout Data) -> Bool {
        for _ in 0..<count {
            guard let value = bits.read(13) else { return false }
            var sjis = (value / 0xC0) << 8 | value % 0xC0
            sjis += sjis < 0x1F00 ? 0x8140 : 0xC140
            out.append(UInt8(sjis >> 8))
            out.append(UInt8(sjis & 0xFF))
        }
        return true
    }

    /// Reads bits most-significant first.
    struct Bits {
        private let bytes: [UInt8]
        private var position = 0

        init(_ data: Data) { bytes = Array(data) }

        mutating func read(_ width: Int) -> Int? {
            guard position + width <= bytes.count * 8 else { return nil }
            var value = 0
            for _ in 0..<width {
                value = value << 1 | Int((bytes[position >> 3] >> (7 - UInt8(position & 7))) & 1)
                position += 1
            }
            return value
        }
    }
}
