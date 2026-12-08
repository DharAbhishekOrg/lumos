/// Lumos - ios-app/shell / Which WP-06 features the owner has switched off remotely, and what to do on a lift.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-OPS-004, TRS-ARCH-010, TRS-CFG-005
/// ADRs: ADR-006
/// Threading: any (KillSwitches is a value; KillSwitchState is lock-protected)
/// Notes: WP-06 S8d, the twin of the Android KillSwitches and
/// KillSwitchState, case for case. A kill switch only turns a feature off.
/// The safe baseline (TRS-ARCH-010) is none: with no valid signed package
/// nothing is killed, because a package that fails validation is rejected
/// whole and the last-known-good stays. The hooks: the relay job runs no pass
/// while the remote relay is killed (messages stay queued) and is kicked when
/// it is lifted; MeshSwitch keeps the mesh paused while mesh relay is killed.
/// Mapping the signed package's key names onto these features is WP-08's.
/// Memory only.

import Foundation

/// The features the owner has switched off.
public struct KillSwitches: Sendable, Equatable {

    /// The WP-06 features a kill switch can turn off.
    public enum Feature: Sendable, CaseIterable, Hashable {
        /// Being seen and seeing others nearby (Visible Nearby).
        case nearbyDiscovery
        /// Relaying for other people over the mesh.
        case meshRelay
        /// Sending and fetching through the internet relay.
        case remoteRelay
    }

    /// The safe baseline: nothing killed.
    public static let none = KillSwitches(killed: [])

    /// The features switched off.
    public let killed: Set<Feature>

    /// - Parameter killed: the features switched off
    public init(killed: Set<Feature>) {
        self.killed = killed
    }

    /// True unless the owner has switched the feature off.
    public func allows(_ feature: Feature) -> Bool {
        !killed.contains(feature)
    }
}

/// The kill switches in force now.
public final class KillSwitchState: @unchecked Sendable {

    private let lock = NSLock()
    private var value = KillSwitches.none
    private var onLifted: @Sendable (Set<KillSwitches.Feature>) -> Void

    /// - Parameter onLifted: hears the features a new value brings back (never empty)
    public init(onLifted: @escaping @Sendable (Set<KillSwitches.Feature>) -> Void = { _ in }) {
        self.onLifted = onLifted
    }

    /// Sets who hears lifts, for a listener made after the state (the relay job).
    public func whenLifted(_ listener: @escaping @Sendable (Set<KillSwitches.Feature>) -> Void) {
        lock.lock()
        onLifted = listener
        lock.unlock()
    }

    /// The switches in force now.
    public var current: KillSwitches {
        lock.lock()
        defer { lock.unlock() }
        return value
    }

    /// Puts a validated package's switches in force.
    public func apply(_ next: KillSwitches) {
        lock.lock()
        let before = value
        value = next
        let listener = onLifted
        lock.unlock()
        let lifted = before.killed.subtracting(next.killed)
        if !lifted.isEmpty { listener(lifted) }
    }
}

extension MeshSwitch {
    /// As ``allowsRelaying(gateCleared:stored:)``, and the owner has not
    /// switched mesh relay off (SRS-OPS-004).
    public static func allowsRelaying(gateCleared: Bool, stored: Choice, kills: KillSwitches) -> Bool {
        allowsRelaying(gateCleared: gateCleared, stored: stored) && kills.allows(.meshRelay)
    }
}
