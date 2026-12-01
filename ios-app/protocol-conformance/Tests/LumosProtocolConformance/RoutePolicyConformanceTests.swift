/// Lumos - LumosProtocolConformance / The send-policy family, replayed on Swift.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-004, SRS-TRN-009, SRS-MSH-005, TRS-TST-001
/// ADRs: ADR-004, ADR-017
/// Threading: test-only
/// Notes: The Java suite on this platform: every committed row recomputed
/// from this platform's generated table, and the relay-guard privacy
/// invariant over all 256 class codes.

import Foundation
import LumosProtocolGenerated
import XCTest
@testable import LumosProtocol

final class RoutePolicyConformanceTests: XCTestCase {

    private var root: URL { Vectors.repoRoot() }
    private let path = "test-vectors/transport/route_policy.json"

    func testCommittedPolicyMatchesEveryRow() throws {
        let file = try Vectors.load(path, root: root)
        let classes = try Vectors.array(file, "classes")
        XCTAssertFalse(classes.isEmpty, "an empty table proves nothing")
        var defined = 0
        for c in classes {
            let code = UInt8(try Vectors.int(c, "code"))
            let isDefined = Vectors.bool(c, "defined")
            XCTAssertEqual(isDefined, MessageClass(rawValue: code) != nil, "class \(code): defined")
            if isDefined {
                defined += 1
                XCTAssertEqual(UInt16(try Vectors.int(c, "required_flags")), RoutePolicy.requiredFlags(code), "class \(code)")
            } else {
                XCTAssertNil(RoutePolicy.requiredFlags(code), "class \(code)")
            }
            let plans = try Vectors.object(c, "plans")
            XCTAssertEqual(plans.count, PeerRoute.Path.allCases.count, "class \(code): one plan per path")
            for p in PeerRoute.Path.allCases {
                let d = RoutePolicy.plan(code, p)
                XCTAssertEqual(plans[p.rawValue] as? String, d.action.rawValue, "class \(code) on \(p.rawValue)")
                if d.action == .refuse {
                    XCTAssertEqual(try Vectors.string(c, "refuse_code"), d.code, "class \(code): refuse code")
                }
            }
            for check in try Vectors.array(c, "flag_checks") {
                let flags = UInt16(try Vectors.int(check, "flags"))
                XCTAssertEqual(Vectors.bool(check, "agree"), RoutePolicy.flagsAgree(code, flags), "class \(code) flags \(flags)")
                XCTAssertEqual(
                    try Vectors.string(check, "relay_code"), RoutePolicy.relayAllowed(code, flags),
                    "class \(code) flags \(flags): relay")
            }
        }
        XCTAssertEqual(defined, MessageClass.allCases.count, "every defined class has a row")
    }

    func testOnlyRelayClassFramesWithoutLocalOnlyPassTheRelayGuard() {
        let localOnly = UInt16(LumosConstants.frameFlagLocalOnlyDefault)
        let mesh = UInt16(LumosConstants.frameFlagRelayEligibleDefault)
        for code in 0...255 {
            let c = UInt8(code)
            let relayClass = MessageClass(rawValue: c).flatMap { MessageClassRoutes.rules[$0] }?.route == .relay
            for flags in [0, localOnly, mesh, localOnly | mesh] {
                let allowed = RoutePolicy.relayAllowed(c, flags).isEmpty
                XCTAssertEqual(relayClass && flags & localOnly == 0, allowed, "class \(code) flags \(flags)")
            }
            if !relayClass {
                XCTAssertNotEqual(RoutePolicy.plan(c, .relay).action, .send, "class \(code) planned onto the relay")
            }
        }
    }
}
