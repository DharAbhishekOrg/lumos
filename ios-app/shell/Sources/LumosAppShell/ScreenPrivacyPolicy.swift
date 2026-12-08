/// Lumos - ios-app/shell / The ADR-011 screen-capture policy, as a table.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-SEC-013, SRS-SAF-004
/// ADRs: ADR-011
/// Threading: any
/// Notes: The twin of the Android ScreenPrivacyPolicy, rule for rule. One:
/// the app-switcher snapshot is ALWAYS redacted, on every surface - iOS
/// writes that thumbnail to disk, so it is at-rest data, not a display
/// concern; the app covers itself whenever it is not active (the standard
/// resign-active cover the ADR names), so the snapshot iOS takes on the way
/// out shows nothing. Two: screenshot detection with a warning applies to
/// conversations. Three: capture is NEVER blocked, because SRS-SAF-004's
/// evidence capture must remain possible. The policy test walks every
/// AppSurface, so a surface added later gets a row by construction.

import Foundation

/// Per-surface screen-capture policy (ADR-011).
public enum ScreenPrivacyPolicy {

    /// Where the app stands with the system, as the scene reports it.
    public enum Activity: Sendable, Equatable {
        /// On screen and taking input.
        case active
        /// On screen but not taking input: the app switcher, a call, Control Centre.
        case inactive
        /// Off screen.
        case background
    }

    /// Whether the app-switcher snapshot is redacted for a surface: always.
    public static func recentsRedacted(_ surface: AppSurface) -> Bool { true }

    /// Whether a screenshot of a surface is prevented: never (ruling 3).
    public static func captureBlocked(_ surface: AppSurface) -> Bool { false }

    /// Whether a detected screenshot warns the person on this surface (ruling 2).
    public static func screenshotDetectAndWarn(_ surface: AppSurface) -> Bool { surface == .conversations }

    /// Whether the privacy cover is drawn over the whole app: whenever it is
    /// not active, so the snapshot iOS takes as it leaves is the cover.
    public static func covered(_ activity: Activity) -> Bool { activity != .active }
}
