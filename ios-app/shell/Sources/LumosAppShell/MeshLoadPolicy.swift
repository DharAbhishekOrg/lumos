/// Lumos - ios-app/shell / What the phone's own state allows the mesh to do: normal, constrained or paused.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: SRS-NFR-ENV-007, TRS-ENV-006, SRS-NFR-BAT-008, SRS-MSH-010
/// ADRs: ADR-017
/// Threading: any (pure; the OS read is a property read)
/// Notes: WP-06 S8a, the twin of the Android MeshLoadPolicy row for row. The
/// mesh relay limiter (S5b, CR-014) takes a load: normal, constrained
/// (MESH_RELAY_CONSTRAINED_PCT of the limits) or paused. The person's mesh
/// switch off pauses it; critical heat pauses it; serious heat or Low Power
/// Mode constrains it; otherwise it is normal (SRS-NFR-ENV-007's staged
/// degradation). Only states the OS reports are used - no battery percentage
/// or temperature of our own. iOS exposes no battery-low flag, so that input
/// is always false here; Low Power Mode is the iPhone's battery signal.

import Foundation
import LumosProtocol

/// The phone's state, as the mesh limiter's load.
public enum MeshLoadPolicy {

    /// How hot the phone says it is, in three steps.
    public enum Heat: Sendable, CaseIterable {
        /// iOS nominal or fair (Android NONE, LIGHT).
        case none
        /// iOS serious (Android MODERATE).
        case moderate
        /// iOS critical (Android SEVERE and up).
        case severe
    }

    /// The load, most restrictive first.
    public static func load(userAllowsMesh: Bool, powerSave: Bool, batteryLow: Bool, heat: Heat) -> MeshLimiter.Load {
        if !userAllowsMesh || heat == .severe { return .paused }
        if heat == .moderate || powerSave || batteryLow { return .constrained }
        return .normal
    }

    #if canImport(Darwin)
        /// The step a ProcessInfo thermal state belongs to; an unknown one counts as severe (fail safe).
        public static func heat(_ state: ProcessInfo.ThermalState) -> Heat {
            switch state {
            case .nominal, .fair: return .none
            case .serious: return .moderate
            case .critical: return .severe
            @unknown default: return .severe
            }
        }

        /// The load now, from Low Power Mode and the thermal state.
        public static func current(userAllowsMesh: Bool, info: ProcessInfo = .processInfo) -> MeshLimiter.Load {
            load(
                userAllowsMesh: userAllowsMesh, powerSave: info.isLowPowerModeEnabled, batteryLow: false,
                heat: heat(info.thermalState))
        }
    #endif
}
