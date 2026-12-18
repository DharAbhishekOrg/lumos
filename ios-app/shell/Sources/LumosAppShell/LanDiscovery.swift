/// Lumos - ios-app/shell / Wi-Fi discovery: advertise and browse while Visible Nearby is on.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-007, SRS-TRN-003
/// ADRs: ADR-018
/// Threading: confined to the engine's link queue; the directory reports on it too.
/// Notes: WP-06 S9b, the Swift twin of Android's LanDiscovery, with the same
/// rules. While Visible Nearby is on: open the link server, advertise it under
/// a fresh random instance name (LanInstanceName, never the device name, no
/// TXT record: the directory protocol has no way to carry one), and browse for
/// other Lumos phones. Each phone found becomes a hintless sighting with no
/// signal strength. A network browser reports a phone once, while a Bluetooth
/// scan reports it over and over, so resight() repeats the sightings of every
/// phone still listed on each engine tick; otherwise presence would age out.
/// Our own advert is ignored, and so is any name not shaped like ours. stop()
/// withdraws the advert, stops browsing and closes the server.
/// One difference by nature: Android's browser resolves a phone to
/// "host:port", while the Network framework connects to a Bonjour service
/// endpoint directly, so here the link token is what the directory reports
/// (the instance name on a phone; "host:port" in tests).

import Foundation

/// The network service directory (Bonjour on a phone, a fake in tests).
public protocol LanDirectory: AnyObject {
    /// Advertises this phone. There is deliberately no TXT record.
    func advertise(instanceName: String, port: UInt16?)
    /// Withdraws the advert.
    func stopAdvertising()
    /// Starts browsing for LAN_SERVICE_TYPE; `found` gets a phone's instance name and link token.
    func browse(found: @escaping (_ instanceName: String, _ linkToken: String) -> Void, lost: @escaping (String) -> Void)
    /// Stops browsing.
    func stopBrowsing()
}

/// The link server the advert points at (LanLinks on a phone).
public protocol LanServer: AnyObject {
    /// Opens the server; false when it cannot listen, and Bluetooth carries on alone.
    func openServer() -> Bool
    /// The port it listens on, once known.
    var port: UInt16? { get }
    /// Closes the server and every link.
    func close()
}

/// Advertises and browses Lumos phones on the same Wi-Fi while Visible Nearby is on.
public final class LanDiscovery {

    /// A Wi-Fi sighting has no signal strength; every one ranks the same.
    public static let noSignalDbm = Int.min

    private let directory: LanDirectory
    private let server: LanServer
    private let sightings: (BleSighting) -> Void
    private let clock: () -> Int64
    private var listed: [String: String] = [:]

    /// This session's instance name, or nil while off.
    public private(set) var instanceName: String?

    /// - Parameters:
    ///   - directory: the network service directory
    ///   - server: the link server
    ///   - sightings: the engine's sighting input
    ///   - clock: milliseconds, for the sighting times
    public init(
        directory: LanDirectory, server: LanServer, sightings: @escaping (BleSighting) -> Void,
        clock: @escaping () -> Int64
    ) {
        self.directory = directory
        self.server = server
        self.sightings = sightings
        self.clock = clock
    }

    /// Visible Nearby turned on: open, advertise under a fresh name, browse.
    /// - Returns: false when the server cannot listen (nothing is advertised)
    @discardableResult
    public func start() -> Bool {
        if instanceName != nil { return true }
        guard server.openServer() else { return false }
        let fresh = LanInstanceName.fresh()
        instanceName = fresh
        directory.advertise(instanceName: fresh, port: server.port)
        directory.browse(
            found: { [weak self] name, token in self?.found(name, token) },
            lost: { [weak self] name in self?.listed[name] = nil })
        return true
    }

    /// Visible Nearby turned off: withdraw the advert, stop browsing, close.
    public func stop() {
        guard instanceName != nil else { return }
        instanceName = nil
        directory.stopBrowsing()
        directory.stopAdvertising()
        listed.removeAll()
        server.close()
    }

    /// Repeats the sighting of every phone still listed; call on each engine tick.
    public func resight() {
        guard instanceName != nil else { return }
        let now = clock()
        for token in listed.values {
            sightings(BleSighting(linkToken: token, serviceData: nil, rssiDbm: Self.noSignalDbm, atMillis: now))
        }
    }

    private func found(_ name: String, _ token: String) {
        guard let own = instanceName, name != own, LanInstanceName.isWellFormed(name), !token.isEmpty else { return }
        listed[name] = token
        sightings(BleSighting(linkToken: token, serviceData: nil, rssiDbm: Self.noSignalDbm, atMillis: clock()))
    }
}
