/// Lumos - ios-app/shell / The Wi-Fi local link's connections: frames back to back on TCP.
/// Author: dhar.abhishek.email@gmail.com
/// Implements: TRS-TRN-007, TRS-TRN-006, TRS-IOS-004, SRS-TRN-003, SRS-NFR-REL-012, TRS-PROTO-007
/// ADRs: ADR-018
/// Threading: serial-executor (the Network framework calls back on the link queue the engine runs on)
/// Notes: WP-06 S9b, the Swift twin of Android's LanLinks, decision for
/// decision (design: docs/plans/wp06-s9b-design.md). It is a LinkRadio, so a
/// second DiscoveryEngine drives it exactly as the Bluetooth engine drives
/// CoreBluetoothGattLink: connect(handle, "host:port") opens an NWConnection
/// and reports onLinkReady; a peer connecting in is reported as
/// onCentralSubscribed under a fresh handle, and the engine's own link cap
/// refuses it when full; every inbound byte goes through the S9a StreamReader
/// and each whole frame to onFrame; a closed connection or a bad header ends
/// the link with onLinkClosed. The Network framework's parameters are the
/// seam: on a phone the local Wi-Fi network and, since WP-06 S10, Apple's
/// peer-to-peer Wi-Fi between iPhones, never cellular (ADR-018 decision 3.4,
/// TRS-IOS-004: Network framework, never Multipeer Connectivity); loopback in
/// tests. Bonjour advertising and browsing are a separate layer.
/// Every listener and connection is started on the one link queue, which is
/// also the engine's, so this class needs no locks; that confinement is the
/// @unchecked Sendable contract. Nothing logs, stores or shows an address or
/// a payload byte.

import Foundation
import LumosProtocol
import LumosProtocolGenerated
import Network

/// DiscoveryRadio over TCP connections on the local Wi-Fi network.
public final class LanLinks: LinkRadio, LanServer, @unchecked Sendable {

    private static let readChunk = 8192

    private let parameters: NWParameters
    private let queue: DispatchQueue
    private let clock: () -> Int64
    private var engine: DiscoveryEngine?
    private var listener: NWListener?
    private var connections: [String: NWConnection] = [:]
    private var readers: [String: StreamReader] = [:]
    private var inbound = 0

    /// The port the listener is on once it is ready, for the Bonjour advertisement.
    public private(set) var port: UInt16?

    /// The Bonjour instance name the listener advertises, or nil for none (ADR-018 decision 3).
    public private(set) var advertisedName: String?

    /// - Parameters:
    ///   - parameters: TCP parameters; Wi-Fi only on a phone, loopback in tests
    ///   - queue: the serial link queue the engine runs on; every callback lands here
    ///   - clock: milliseconds, for the engine's timings
    public init(parameters: NWParameters, queue: DispatchQueue, clock: @escaping () -> Int64) {
        self.parameters = parameters
        self.queue = queue
        self.clock = clock
    }

    /// TCP on the local Wi-Fi network or Apple's peer-to-peer Wi-Fi between
    /// iPhones, never cellular (ADR-018 decision 3.4; WP-06 S10, owner ruling
    /// 2026-12-29 point 2: Network framework peer-to-peer, no Multipeer, no new
    /// library). Peer-to-peer is opt-in on every listener, browser and
    /// connection, so all three use these parameters. It is not a required
    /// .wifi interface: the Network framework reports the peer-to-peer
    /// interface differently on some versions, and requiring .wifi can block it.
    /// Cellular is prohibited instead, and Bonjour's .local domain never
    /// crosses the internet.
    public static func wifiOnly() -> NWParameters {
        let parameters = NWParameters.tcp
        parameters.includePeerToPeer = true
        parameters.prohibitedInterfaceTypes = [.cellular]
        return parameters
    }

    public func bind(_ engine: DiscoveryEngine) {
        self.engine = engine
    }

    public func openServer() -> Bool {
        if listener != nil { return true }
        guard let listening = try? NWListener(using: parameters, on: .any) else { return false }
        listener = listening
        listening.service = advertisedName.map(Self.service)
        listening.stateUpdateHandler = { [weak self, weak listening] state in
            guard let self, let listening, self.listener === listening else { return }
            switch state {
            case .ready: self.port = listening.port?.rawValue
            case .failed, .cancelled: self.port = nil
            default: break
            }
        }
        listening.newConnectionHandler = { [weak self] connection in
            self?.accepted(connection)
        }
        listening.start(queue: queue)
        return true
    }

    /// Advertises the listener under a random instance name, with no TXT record, or stops (nil).
    public func advertise(as name: String?) {
        advertisedName = name
        listener?.service = name.map(Self.service)
    }

    private static func service(_ name: String) -> NWListener.Service {
        NWListener.Service(name: name, type: LumosConstants.lanServiceTypeValue)
    }

    public func close() {
        listener?.cancel()
        listener = nil
        port = nil
        for handle in Array(connections.keys) {
            disconnect(handle: handle)
        }
    }

    public func connect(handle: String, linkToken: String) {
        // A phone's browser reports its instance name; connect to that Bonjour service directly.
        if LanInstanceName.isWellFormed(linkToken) {
            let service = NWEndpoint.service(
                name: linkToken, type: LumosConstants.lanServiceTypeValue, domain: "local.", interface: nil)
            start(handle, NWConnection(to: service, using: parameters))
            return
        }
        guard let colon = linkToken.lastIndex(of: ":"), colon != linkToken.startIndex,
            let rawPort = UInt16(linkToken[linkToken.index(after: colon)...]),
            let port = NWEndpoint.Port(rawValue: rawPort)
        else {
            ended(handle)
            return
        }
        let host = NWEndpoint.Host(String(linkToken[..<colon]))
        start(handle, NWConnection(host: host, port: port, using: parameters))
    }

    private func start(_ handle: String, _ connection: NWConnection) {
        track(handle, connection)
        connection.stateUpdateHandler = { [weak self, weak connection] state in
            guard let self, let connection, self.connections[handle] === connection else { return }
            switch state {
            case .ready:
                self.engine?.onLinkReady(handle: handle, nowMillis: self.clock())
                self.receive(handle, connection)
            case .failed, .cancelled:
                self.drop(handle)
            default:
                break
            }
        }
        connection.start(queue: queue)
    }

    public func send(handle: String, frame: Data) {
        guard let connection = connections[handle] else { return }
        connection.send(
            content: frame,
            completion: .contentProcessed { [weak self, weak connection] error in
                guard error != nil, let self, let connection, self.connections[handle] === connection else { return }
                self.drop(handle)
            })
    }

    /// Ends a link after every frame already queued for it is sent: the engine
    /// hangs up straight after its last HELLO frame, and cancelling at once
    /// could drop that frame, leaving the other phone without a card. The
    /// link is forgotten now; the connection ends with a final message,
    /// behind the queued sends, and is cancelled once that is processed.
    public func disconnect(handle: String) {
        readers[handle] = nil
        guard let connection = connections.removeValue(forKey: handle) else { return }
        connection.send(
            content: nil, contentContext: .finalMessage, isComplete: true,
            completion: .contentProcessed { _ in connection.cancel() })
    }

    // MARK: - Private

    private func accepted(_ connection: NWConnection) {
        inbound += 1
        let handle = "lan-in-\(inbound)"
        track(handle, connection)
        connection.stateUpdateHandler = { [weak self, weak connection] state in
            guard let self, let connection, self.connections[handle] === connection else { return }
            switch state {
            case .ready:
                self.engine?.onCentralSubscribed(handle: handle, nowMillis: self.clock())
                self.receive(handle, connection)
            case .failed, .cancelled:
                self.drop(handle)
            default:
                break
            }
        }
        connection.start(queue: queue)
    }

    private func track(_ handle: String, _ connection: NWConnection) {
        connections[handle] = connection
        readers[handle] = StreamReader()
    }

    /// Reads until the connection ends; each whole frame goes to the engine in order.
    private func receive(_ handle: String, _ connection: NWConnection) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: Self.readChunk) { [weak self] data, _, done, error in
            self?.received(handle, connection, data, done: done || error != nil)
        }
    }

    private func received(_ handle: String, _ connection: NWConnection, _ data: Data?, done: Bool) {
        guard connections[handle] === connection else { return }
        if let data, !data.isEmpty, var reader = readers[handle] {
            let result = reader.feed(data)
            readers[handle] = reader
            for frame in result.frames {
                guard connections[handle] === connection else { return }
                engine?.onFrame(handle: handle, frame: frame, nowMillis: clock())
            }
            if result.errorCode != nil {
                drop(handle)
                return
            }
        }
        if done {
            drop(handle)
            return
        }
        receive(handle, connection)
    }

    /// Ends a link the radio lost (not one the engine closed) and tells the engine.
    private func drop(_ handle: String) {
        guard let connection = connections.removeValue(forKey: handle) else { return }
        readers[handle] = nil
        connection.cancel()
        ended(handle)
    }

    private func ended(_ handle: String) {
        engine?.onLinkClosed(handle: handle)
    }
}
