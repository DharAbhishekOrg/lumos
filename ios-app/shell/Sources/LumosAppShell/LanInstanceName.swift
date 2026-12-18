/// Lumos - ios-app/shell / The Wi-Fi advert's instance name: random, fresh, never the device name.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-007, SRS-TRN-003
/// ADRs: ADR-018
/// Threading: any-thread (stateless; the random source is the caller's)
/// Notes: WP-06 S9b, the Swift twin of Android's LanInstanceName. ADR-018
/// decision 3: the name another phone on the same Wi-Fi sees is
/// LAN_INSTANCE_NAME_BYTES random bytes, hex-encoded in lower case, made
/// fresh each time Visible Nearby turns on, so it identifies nobody and
/// cannot be linked from one session to the next. The OS default (often the
/// device name, "Abhi's iPhone") is never used.

import Foundation
import LumosProtocolGenerated

/// Makes the random instance name a Wi-Fi advert carries.
public enum LanInstanceName {

    /// Characters in every name: two per random byte.
    public static var length: Int { LumosConstants.lanInstanceNameBytesDefault * 2 }

    /// A fresh name; call once each time Visible Nearby turns on.
    public static func fresh<R: RandomNumberGenerator>(using random: inout R) -> String {
        let digits = Array("0123456789abcdef")
        var out = ""
        out.reserveCapacity(length)
        for _ in 0..<LumosConstants.lanInstanceNameBytesDefault {
            let byte = UInt8.random(in: 0...UInt8.max, using: &random)
            out.append(digits[Int(byte >> 4)])
            out.append(digits[Int(byte & 0x0F)])
        }
        return out
    }

    /// A fresh name from the platform CSPRNG.
    public static func fresh() -> String {
        var random = SystemRandomNumberGenerator()
        return fresh(using: &random)
    }

    /// True only for lower-case hex of the right length (our own advert is recognised by equality).
    public static func isWellFormed(_ name: String?) -> Bool {
        guard let name, name.count == length else { return false }
        return name.allSatisfy { ("0"..."9").contains($0) || ("a"..."f").contains($0) }
    }
}
