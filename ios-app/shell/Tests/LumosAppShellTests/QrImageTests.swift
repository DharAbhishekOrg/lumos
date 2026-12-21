/// Lumos - ios-app/shell / Every committed code survives the trip through a QR picture.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, TRS-TRN-014
/// ADRs: ADR-019
/// Threading: test
/// Notes: WP-06 S11c, the twin of Android's QrImageTest. Every payload in
/// transport/qr_bootstrap.json (codec and decode cases, malformed ones
/// included) is drawn by Core Image, found by Core Image's own detector, and
/// read back from the detector's descriptor: the bytes must come back
/// exactly. Apple's encoder and detector are independent of the reader
/// under test, so the round trip is not the reader agreeing with itself.
/// The stream-level cases pin the rules the reader adds: byte mode only,
/// the wider length field from version 10, and nothing for a cut stream.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import XCTest

@testable import LumosAppShell

#if canImport(CoreImage)
    import CoreImage
#endif

final class QrImageTests: XCTestCase {

    private let vectorPath = "test-vectors/transport/qr_bootstrap.json"

    /// Every non-empty payload the file holds, named.
    private func payloads() throws -> [(String, Data)] {
        let file = try Vectors.load(vectorPath, root: Vectors.repoRoot())
        var all: [(String, Data)] = []
        for family in ["codec", "decode"] {
            for c in try Vectors.array(file, family) {
                let payload = try Vectors.hex(c, "payload_hex")
                if !payload.isEmpty { all.append(("\(family)/\(try Vectors.string(c, "name"))", payload)) }
            }
        }
        return all
    }

    /// One QR data segment: its 4-bit mode, its length field's width, its bytes.
    private struct Segment {
        let mode: Int
        let lengthBits: Int
        let bytes: [UInt8]
    }

    /// A segment stream: the segments, then the end marker and padding.
    private func stream(_ segments: [Segment], padTo length: Int) -> Data {
        var bits: [Int] = []
        func put(_ value: Int, _ width: Int) {
            for i in stride(from: width - 1, through: 0, by: -1) { bits.append((value >> i) & 1) }
        }
        for segment in segments {
            put(segment.mode, 4)
            put(segment.bytes.count, segment.lengthBits)
            for byte in segment.bytes { put(Int(byte), 8) }
        }
        put(0, 4)
        while bits.count % 8 != 0 { bits.append(0) }
        var out = Data()
        for i in stride(from: 0, to: bits.count, by: 8) {
            out.append(UInt8(bits[i..<i + 8].reduce(0) { ($0 << 1) | $1 }))
        }
        var pad: UInt8 = 0xEC
        while out.count < length {
            out.append(pad)
            pad = pad == 0xEC ? 0x11 : 0xEC
        }
        return out
    }

    func testByteModeSegmentsAreReadWithTheLengthFieldTheVersionSets() {
        let small = stream([Segment(mode: 0b0100, lengthBits: 8, bytes: [0x01, 0xFF, 0x00, 0x80])], padTo: 34)
        XCTAssertEqual(QrImage.bytes(errorCorrectedPayload: small, symbolVersion: 3), Data([0x01, 0xFF, 0x00, 0x80]))
        let large = stream([Segment(mode: 0b0100, lengthBits: 16, bytes: [0x7F, 0x80])], padTo: 200)
        XCTAssertEqual(QrImage.bytes(errorCorrectedPayload: large, symbolVersion: 10), Data([0x7F, 0x80]))
        let two = stream(
            [Segment(mode: 0b0100, lengthBits: 8, bytes: [0x01]), Segment(mode: 0b0100, lengthBits: 8, bytes: [0x02, 0x03])],
            padTo: 20)
        XCTAssertEqual(QrImage.bytes(errorCorrectedPayload: two, symbolVersion: 1), Data([0x01, 0x02, 0x03]))
    }

    func testAnythingButByteModeACutStreamOrNoBytesReadsAsNothing() {
        let numeric = stream([Segment(mode: 0b0001, lengthBits: 10, bytes: [0x12])], padTo: 19)
        XCTAssertNil(QrImage.bytes(errorCorrectedPayload: numeric, symbolVersion: 1), "numeric mode")
        let eci = stream([Segment(mode: 0b0111, lengthBits: 8, bytes: [0x1A])], padTo: 19)
        XCTAssertNil(QrImage.bytes(errorCorrectedPayload: eci, symbolVersion: 1), "a character-set change")
        let full = stream([Segment(mode: 0b0100, lengthBits: 8, bytes: Array(repeating: 0x41, count: 10))], padTo: 19)
        XCTAssertNil(QrImage.bytes(errorCorrectedPayload: full.prefix(6), symbolVersion: 1), "cut inside the data")
        XCTAssertNil(QrImage.bytes(errorCorrectedPayload: stream([], padTo: 19), symbolVersion: 1), "no bytes")
        XCTAssertNil(QrImage.bytes(errorCorrectedPayload: full, symbolVersion: 0), "no such version")
    }

    #if canImport(CoreImage)
        /// Finds the one QR in a drawn code, scaled up on a white field, as a camera would.
        private func detect(_ code: CIImage) throws -> CIQRCodeDescriptor {
            let big = code.samplingNearest().transformed(by: CGAffineTransform(scaleX: 8, y: 8))
            let field = CIImage(color: CIColor(red: 1, green: 1, blue: 1))
                .cropped(to: big.extent.insetBy(dx: -64, dy: -64))
            let detector = try XCTUnwrap(
                CIDetector(
                    ofType: CIDetectorTypeQRCode, context: CIContext(),
                    options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]))
            let found = detector.features(in: big.composited(over: field)).compactMap { $0 as? CIQRCodeFeature }
            XCTAssertEqual(found.count, 1, "exactly one code")
            return try XCTUnwrap(found.first?.symbolDescriptor)
        }

        func testEveryCommittedPayloadComesBackExactly() throws {
            let all = try payloads()
            XCTAssertGreaterThanOrEqual(all.count, 13, "an empty family proves nothing")
            for (name, payload) in all {
                let code = try XCTUnwrap(QrImage.draw(payload), name)
                XCTAssertEqual(QrImage.read(try detect(code)), payload, name)
            }
        }

        func testAReadCodeStillGoesThroughTheCodecsChecks() throws {
            let file = try Vectors.load(vectorPath, root: Vectors.repoRoot())
            for c in try Vectors.array(file, "codec") {
                let payload = try Vectors.hex(c, "payload_hex")
                let read = try XCTUnwrap(QrImage.read(try detect(try XCTUnwrap(QrImage.draw(payload)))))
                let (result, meet) = QrBootstrap.decode(read)
                XCTAssertEqual(result, .ok)
                XCTAssertEqual(meet?.token, try Vectors.hex(try Vectors.object(c, "fields"), "token_hex"))
            }
        }

        func testAnEmptyOrOversizedPayloadIsNeverDrawn() {
            XCTAssertNil(QrImage.draw(Data()))
            XCTAssertNil(QrImage.draw(Data(count: LumosConstants.qrBootstrapMaxBytesDefault + 1)))
        }
    #endif
}
