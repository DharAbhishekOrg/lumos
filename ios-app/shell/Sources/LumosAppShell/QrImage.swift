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
/// the descriptor's error-corrected payload (the QR's data codewords) with
/// QrSegments, the reader every platform shares (transport/qr_segments.json):
/// whatever modes the drawing phone chose, every byte comes back as it went
/// in. This layer only carries bytes: whether they are a valid code is
/// QrBootstrap's question, asked after reading and before anything connects.

import Foundation
import LumosProtocol
import LumosProtocolGenerated

#if canImport(CoreImage)
    import CoreImage

    /// Draws a code's bytes as a QR, and reads them back from what a camera saw.
    public enum QrImage {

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
        /// - Returns: the bytes, or nil when the code is refused (see QrSegments)
        public static func read(_ descriptor: CIQRCodeDescriptor) -> Data? {
            QrSegments.read(descriptor.errorCorrectedPayload, version: descriptor.symbolVersion)
        }
    }
#endif
