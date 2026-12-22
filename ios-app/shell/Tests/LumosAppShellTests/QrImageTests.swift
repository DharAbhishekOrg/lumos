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
/// under test (QrSegments, whose stream rules the shared
/// transport/qr_segments.json pins in the conformance suite), so the round
/// trip is not the reader agreeing with itself. Core Image may draw a run of
/// capitals or digits in a mode other than byte mode, as text_wrapped shows.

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
