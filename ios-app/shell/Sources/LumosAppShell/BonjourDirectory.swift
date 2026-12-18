/// Lumos - ios-app/shell / Bonjour on Wi-Fi: the phone's LanDirectory.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-007, TRS-IOS-004, SRS-TRN-003
/// ADRs: ADR-018
/// Threading: serial-executor (the browser reports on the engine's link queue)
/// Notes: WP-06 S9b. The Network framework only, never Multipeer
/// Connectivity (TRS-IOS-004). The advert is the link listener itself
/// (LanLinks.advertise(as:)): a Bonjour service of LAN_SERVICE_TYPE under the
/// random instance name, with no TXT record. Browsing uses NWBrowser for the
/// same type on Wi-Fi only; each phone added is reported with its instance
/// name as the link token, because NWConnection connects to a Bonjour
/// service endpoint directly. Apple shows its local-network prompt the first
/// time this browses or advertises, which is only when Visible Nearby turns
/// on while on Wi-Fi, never at launch; the owner-approved wording is
/// NSLocalNetworkUsageDescription in the app's Info.plist.

import Foundation
import LumosProtocolGenerated
import Network

/// Bonjour advertise and browse for Lumos phones on the same Wi-Fi.
public final class BonjourDirectory: LanDirectory, @unchecked Sendable {

    private let links: LanLinks
    private let queue: DispatchQueue
    private var browser: NWBrowser?
    private var found: ((String, String) -> Void)?
    private var lost: ((String) -> Void)?

    /// - Parameters:
    ///   - links: the link listener that carries the advert
    ///   - queue: the engine's link queue; the browser reports on it
    public init(links: LanLinks, queue: DispatchQueue) {
        self.links = links
        self.queue = queue
    }

    public func advertise(instanceName: String, port: UInt16?) {
        links.advertise(as: instanceName)
    }

    public func stopAdvertising() {
        links.advertise(as: nil)
    }

    public func browse(found: @escaping (String, String) -> Void, lost: @escaping (String) -> Void) {
        browser?.cancel()
        self.found = found
        self.lost = lost
        let browsing = NWBrowser(
            for: .bonjour(type: LumosConstants.lanServiceTypeValue, domain: nil), using: LanLinks.wifiOnly())
        browsing.browseResultsChangedHandler = { [weak self] _, changes in
            self?.changed(changes)
        }
        browser = browsing
        browsing.start(queue: queue)
    }

    /// Runs on the link queue: each added phone is found, each removed one lost.
    private func changed(_ changes: Set<NWBrowser.Result.Change>) {
        for change in changes {
            switch change {
            case .added(let result):
                if case .service(let name, _, _, _) = result.endpoint { found?(name, name) }
            case .removed(let result):
                if case .service(let name, _, _, _) = result.endpoint { lost?(name) }
            default:
                break
            }
        }
    }

    public func stopBrowsing() {
        browser?.cancel()
        browser = nil
        found = nil
        lost = nil
    }
}
