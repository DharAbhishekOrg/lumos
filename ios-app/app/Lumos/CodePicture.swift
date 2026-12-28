/// Lumos - ios-app/app / Drawing a code: whole-pixel modules in Daylight ink on Daylight paper.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-TRN-014, SRS-IDN-005, TRS-UX-005
/// ADRs: ADR-019
/// Threading: main-actor
/// Notes: WP-06 S11d2b, moved out of ShowCodeSheet so "Your code" and the
/// safety code draw the same way: the twin of Android's QrPicture and
/// CodeSide. Every module is a whole number of pixels, so the code is crisp
/// at any scale, and the colours are always Daylight ink on paper whatever the
/// theme, so cameras always get dark-on-light. The square is the width less
/// the margins, at most 45% of the height, so it is whole on any phone.

import CoreImage
import LumosAppShell
import SwiftUI
import UIKit

/// Draws codes for people to scan.
enum CodePicture {

    /// The code's side in points for a sheet of this size.
    static func side(in size: CGSize) -> CGFloat {
        max(0, min(size.width - 2 * (24 + 16), size.height * 0.45))
    }

    /// The modules at a whole number of pixels each, in Daylight ink on Daylight paper.
    static func image(_ payload: Data, side: CGFloat, scale: CGFloat) -> UIImage? {
        guard let code = QrImage.draw(payload), code.extent.width > 0,
            let colored = CIFilter(
                name: "CIFalseColor",
                parameters: [
                    kCIInputImageKey: code,
                    "inputColor0": CIColor(color: UIColor(rgba: LumosTokens.Color.ink.daylight)),
                    "inputColor1": CIColor(color: UIColor(rgba: LumosTokens.Color.canvas.daylight))
                ])?.outputImage
        else { return nil }
        let factor = max(1, floor(side * scale / code.extent.width))
        let scaled = colored.samplingNearest().transformed(by: CGAffineTransform(scaleX: factor, y: factor))
        guard let image = CIContext().createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: image, scale: scale, orientation: .up)
    }
}
