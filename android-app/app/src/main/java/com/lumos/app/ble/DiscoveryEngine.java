/*
 * Lumos - android-app/app / Sightings to cards: triage, budgeted links, both HELLOs, presence.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-ENV-001, TRS-ENV-002, TRS-PROTO-017, SRS-NBY-005, SRS-NBY-006, SRS-NBY-007, SRS-NBY-017,
 *             SRS-SAF-002
 * ADRs: ADR-002, ADR-013
 * Threading: serial-executor (one thread drives every call)
 * Notes: The composition the venue path test proved layer by layer, as the
 * one object a device runs: sightings go into DiscoveryTriage; each tick
 * spends the connect budget (MAX_CONCURRENT_GATT_LINKS, counting links in any
 * state and either role) on the strongest candidates; each link runs a
 * LinkSession; a DONE link's Peer goes into PresenceTable, which is the only
 * way a card exists (TRS-ENV-002); finished and failed links are closed at
 * once, so the budget is never held by a dead link. A peer already on a
 * fresh card is not connected again under the same advertisement key
 * (ADR-013 §6); presence and triage both age out on the register bound. One
 * slot of the budget is never spent on outgoing connects, so a room of
 * phones all connecting at once can still accept each other.
 *
 * Blocking (SRS-SAF-002): every link carries the person's refusals, so a
 * blocked identity is never answered or recorded, in either role. A sighting
 * whose link was refused is not connected again until the presence age-out
 * bound passes, so this phone does not keep opening links (and saying HELLO)
 * to someone the person blocked.
 *
 * The radio is the Radio seam: the GATT client and server adapters on a
 * device (once CR-010 names the characteristics), an in-memory air in the
 * tests. They report whole frames - fragmentation is FrameLink's - and
 * opaque link handles, which never leave this class and are never shown,
 * logged or stored. stop() is the one-action stop: every link closes, every
 * card is forgotten and nothing new starts.
 */

package com.lumos.app.ble;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.qr.QrBootstrap;
import com.lumos.protocol.transport.RoutePolicy;
import com.lumos.protocol.wire.Frame;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One device's discovery. */
public final class DiscoveryEngine {

    /** The radio, as discovery uses it. */
    public interface Radio {
        /**
         * Connects out to a sighted peer as the central. The adapter later
         * reports {@link #onLinkReady} (subscribed to LINK_OUT), frames, and
         * {@link #onLinkClosed} under the same handle.
         *
         * @param handle this engine's name for the link
         * @param linkToken the sighting's transport handle
         */
        void connect(String handle, String linkToken);

        /**
         * Sends one whole frame on a link (the adapter fragments it).
         *
         * @param handle the link
         * @param frame the encoded frame
         */
        void send(String handle, byte[] frame);

        /**
         * Closes a link. Idempotent; the adapter need not report it back.
         *
         * @param handle the link
         */
        void disconnect(String handle);
    }

    /** This device's identity, as a fresh exchange per link. */
    public interface Identity {
        /**
         * @return a fresh HELLO exchange for one link
         */
        HelloExchange freshExchange();

        /**
         * One link's handshake: a v2 exchange and its fresh keyring (CR-011).
         * Identities that cannot key a link (tests, v1-only) keep the default.
         *
         * @return the exchange and its keyring, or a null keyring for v1
         */
        default Handshake freshHandshake() {
            return new Handshake(freshExchange(), null);
        }
    }

    /**
     * A link's exchange and the keyring its ephemeral key came from.
     *
     * @param exchange the HELLO exchange
     * @param keyring the link's secrets, or null for a v1-only link
     */
    public record Handshake(HelloExchange exchange, LinkKeyring keyring) {}

    /** Hears about every peer a link verified, on the engine's executor. */
    public interface Found {
        /**
         * @param peer the authenticated peer
         * @param nowMillis when its link finished
         */
        void found(HelloExchange.Peer peer, long nowMillis);
    }

    /** Links kept free for peers that connect to us. */
    static final int INBOUND_RESERVE = 1;

    private final Radio radio;
    private final Identity identity;
    private final LinkSession.Nonces nonces;
    private final long handshakeTimeoutMillis;
    private final DiscoveryTriage triage = new DiscoveryTriage();
    private final PresenceTable presence;
    private final Map<String, LinkSession> links = new LinkedHashMap<>();
    private final Map<String, String> peerByCandidate = new HashMap<>();
    private final Map<String, String> candidateByLink = new HashMap<>();
    /** The radio address each outgoing link dialled (a candidate's key may be its EID, not its address). */
    private final Map<String, String> tokenByLink = new HashMap<>();

    private final Map<String, Long> refusedUntil = new HashMap<>();
    private final LinkSession.Refusals refusals;
    private final ConsentQueue consent = new ConsentQueue();
    private final Map<String, Long> listeningSince = new HashMap<>();
    private final Rendezvous rendezvous = new Rendezvous();
    private ConsentListener onConsent;
    private RendezvousListener onRendezvous;
    private Found onFound;
    private boolean running;
    private long nextHandle;

    /**
     * @param radio the radio seam
     * @param identity this device's identity
     * @param nonces fresh HELLO nonces
     * @param handshakeTimeoutMillis how long a link may take (CR-010's register value on a device)
     */
    public DiscoveryEngine(
            final Radio radio,
            final Identity identity,
            final LinkSession.Nonces nonces,
            final long handshakeTimeoutMillis) {
        this(radio, identity, nonces, handshakeTimeoutMillis, new PresenceTable());
    }

    /**
     * An engine that writes into a presence table it shares with the Nearby
     * feed, so the screen's vetoes (hidden, blocked, interest) apply to what
     * discovery finds; the engine is still the table's only writer.
     *
     * @param radio the radio seam
     * @param identity this device's identity
     * @param nonces fresh HELLO nonces
     * @param handshakeTimeoutMillis how long a link may take (CR-010's register value on a device)
     * @param presence the presence table the feed reads
     */
    public DiscoveryEngine(
            final Radio radio,
            final Identity identity,
            final LinkSession.Nonces nonces,
            final long handshakeTimeoutMillis,
            final PresenceTable presence) {
        this(radio, identity, nonces, handshakeTimeoutMillis, presence, LinkSession.Refusals.NONE);
    }

    /**
     * The device engine: shared presence, and the person's block list.
     *
     * @param radio the radio seam
     * @param identity this device's identity
     * @param nonces fresh HELLO nonces
     * @param handshakeTimeoutMillis how long a link may take (CR-010's register value on a device)
     * @param presence the presence table the feed reads
     * @param refusals identities never answered or recorded (the block list)
     */
    public DiscoveryEngine(
            final Radio radio,
            final Identity identity,
            final LinkSession.Nonces nonces,
            final long handshakeTimeoutMillis,
            final PresenceTable presence,
            final LinkSession.Refusals refusals) {
        this.refusals = refusals;
        this.radio = radio;
        this.identity = identity;
        this.nonces = nonces;
        this.handshakeTimeoutMillis = handshakeTimeoutMillis;
        this.presence = presence;
    }

    /**
     * Sets who hears about verified peers (the app's feed, on its own
     * executor). Call before start, on the engine's executor.
     *
     * @param listener the listener, or null for none
     */
    public void setOnFound(final Found listener) {
        this.onFound = listener;
    }

    /**
     * Sets who hears about consent items. Call on the engine's executor.
     *
     * @param listener the listener, or null for none
     */
    public void setOnConsent(final ConsentListener listener) {
        this.onConsent = listener;
    }

    /**
     * Queues one sealed consent item for a person on a card (ADR-016): a
     * fresh keyed link is dialled for it, it is sealed and written, and the
     * link closes. Call on the engine's executor.
     *
     * @param peerKey the person's card key
     * @param messageClass a class a consent link carries: INTEREST_REQUEST, INTEREST_RESPONSE or (after
     *     a match) RELAY_ROUTE, TEXT_MESSAGE, DELIVERY_RECEIPT or READ_RECEIPT
     * @param messageId the 16-byte id the sealed header carries: zeros for a consent item, a chat
     *     item's own id so the receiver deduplicates it against the relay copy (TRS-TRN-010)
     * @param plaintext the payload (an encoded request or response, or a chat envelope)
     * @param nowMillis now
     * @return false when discovery is off, the person is not on a card now (SRS-MAT-001: only a
     *     currently or recently discovered peer), the id is not 16 bytes, or one is already waiting
     */
    public boolean sendConsent(
            final String peerKey,
            final int messageClass,
            final byte[] messageId,
            final byte[] plaintext,
            final long nowMillis) {
        if (!running
                || messageId.length != LumosConstants.MESSAGE_ID_LEN_BYTES_DEFAULT
                || !LinkSession.carries(MessageClass.fromCode(messageClass))
                || presence.cards().stream().noneMatch(card -> card.peerKey().equals(peerKey))) {
            return false;
        }
        return consent.offer(new ConsentQueue.Item(
                peerKey,
                messageClass,
                messageId,
                plaintext,
                nowMillis + (long) LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT * 1000));
    }

    /**
     * Sets who hears how a meet-by-code went (ADR-019). Call on the engine's executor.
     *
     * @param listener the listener, or null for none
     */
    public void setOnRendezvous(final RendezvousListener listener) {
        this.onRendezvous = listener;
    }

    /**
     * Starts showing a meet-by-code with a fresh token (WP-06 S11b); any
     * earlier code is forgotten. The token is accepted once, before the
     * expiry on this phone's clock, from the first sealed frame of a keyed
     * inbound link. Call on the engine's executor.
     *
     * @param token a fresh random QR_TOKEN_BYTES token
     * @param nowMillis now
     * @return the code's expiry, Unix seconds, for the QR payload
     */
    public long showCode(final byte[] token, final long nowMillis) {
        return rendezvous.show(token, nowMillis);
    }

    /** Stops showing the code. Call on the engine's executor. */
    public void clearCode() {
        rendezvous.clearShown();
    }

    /**
     * Meets the person whose code was scanned (WP-06 S11b): the next keyed
     * link that verifies the code's EID carries the token as its first sealed
     * frame, and the shown phone echoes it. A person already on a card is
     * dialled again for it. Call on the engine's executor.
     *
     * @param meet the decoded code
     * @param nowMillis now
     * @return false when discovery is off or the code has run out
     */
    public boolean meetByCode(final QrBootstrap.Meet meet, final long nowMillis) {
        return running && rendezvous.scan(meet, nowMillis);
    }

    /** Starts discovery: sightings count and links may open. */
    public void start() {
        running = true;
    }

    /**
     * The one-action stop (SRS-NBY-017): every link closes, nothing new
     * starts, and candidates and everyone found are forgotten, so a restart
     * dials a peer still in the room rather than skipping it as present.
     */
    public void stop() {
        running = false;
        for (final String handle : new ArrayList<>(links.keySet())) {
            radio.disconnect(handle);
        }
        links.clear();
        presence.clear();
        peerByCandidate.clear();
        candidateByLink.clear();
        tokenByLink.clear();
        refusedUntil.clear();
        listeningSince.clear();
        consent.clear();
        rendezvous.clear();
        for (final DiscoveryTriage.Candidate c : triage.candidates()) {
            triage.remove(c.key());
        }
    }

    /** @return true between start and stop */
    public boolean running() {
        return running;
    }

    /** @return the links open now, in either role */
    public int activeLinks() {
        return links.size();
    }

    /** @return the authenticated cards, newest first */
    public List<PresenceTable.Card> cards() {
        return presence.cards();
    }

    /**
     * The scanner saw an advertiser.
     *
     * @param sighting what it saw
     */
    public void onSighting(final ScanSighting sighting) {
        if (running) {
            triage.ingest(sighting);
        }
    }

    /**
     * Advances time: ends overdue links, ages out stale candidates and cards,
     * and spends the free connect budget.
     *
     * @param nowMillis now
     */
    public void tick(final long nowMillis) {
        for (final Map.Entry<String, LinkSession> link : new ArrayList<>(links.entrySet())) {
            link.getValue().tick(nowMillis);
            settle(link.getKey(), link.getValue(), nowMillis);
        }
        triage.prune(nowMillis);
        presence.prune(nowMillis);
        refusedUntil.values().removeIf(until -> until <= nowMillis);
        for (final ConsentQueue.Item gone : consent.expire(nowMillis)) {
            if (onConsent != null) {
                onConsent.unreachable(gone.peerKey(), gone.messageClass());
            }
        }
        if (rendezvous.scannedExpired(nowMillis)) {
            rendezvousNotConfirmed();
        }
        if (!running) {
            return;
        }
        // One slot always stays free for a link someone else opens to us.
        // Without it, a room where every phone fills its budget with its own
        // outgoing connects at the same moment refuses every incoming link,
        // and nobody finds anybody (the venue test's deadlock).
        // A peer already on a card is dropped from rotation without spending
        // budget; otherwise the same strongest few, all known, would fill
        // every wave and starve the peers still to be found.
        int budget = LumosConstants.MAX_CONCURRENT_GATT_LINKS_DEFAULT - links.size() - INBOUND_RESERVE;
        // Consent items go first: a person waiting on an answer outranks a new card.
        for (final ConsentQueue.Item item : consent.waiting()) {
            if (budget <= 0) {
                break;
            }
            budget--;
            final String handle = "k" + (++nextHandle);
            links.put(handle, session(LinkSession.Role.CENTRAL, handle));
            consent.dialled(handle, item);
            radio.connect(handle, consent.token(item.peerKey()).orElseThrow());
        }
        // A scanned code's phone, already on a card, is dialled again for it (ADR-019).
        final String address = budget > 0 ? rendezvous.takeDial() : null;
        if (address != null) {
            budget--;
            final String handle = "q" + (++nextHandle);
            links.put(handle, session(LinkSession.Role.CENTRAL, handle));
            tokenByLink.put(handle, address);
            radio.connect(handle, address);
        }
        for (final DiscoveryTriage.Candidate candidate : triage.candidates()) {
            if (budget <= 0) {
                break;
            }
            triage.remove(candidate.key());
            if (alreadyPresent(candidate.key()) || refusedUntil.containsKey(candidate.key())) {
                continue;
            }
            budget--;
            final String handle = "c" + (++nextHandle);
            links.put(handle, session(LinkSession.Role.CENTRAL, handle));
            candidateByLink.put(handle, candidate.key());
            tokenByLink.put(handle, candidate.linkToken());
            radio.connect(handle, candidate.linkToken());
        }
    }

    private boolean alreadyPresent(final String candidateKey) {
        final String peerKey = peerByCandidate.get(candidateKey);
        if (peerKey == null) {
            return false;
        }
        for (final PresenceTable.Card card : presence.cards()) {
            if (card.peerKey().equals(peerKey)) {
                return true;
            }
        }
        peerByCandidate.remove(candidateKey);
        return false;
    }

    private LinkSession session(final LinkSession.Role role, final String handle) {
        final Handshake handshake = identity.freshHandshake();
        return new LinkSession(
                role,
                handshake.exchange(),
                frame -> radio.send(handle, frame),
                nonces,
                handshakeTimeoutMillis,
                refusals,
                handshake.keyring());
    }

    /**
     * A central link is connected and subscribed to LINK_OUT: say HELLO.
     *
     * @param handle the link
     * @param nowMillis now
     */
    public void onLinkReady(final String handle, final long nowMillis) {
        final LinkSession link = links.get(handle);
        if (link != null) {
            link.open(nowMillis);
            settle(handle, link, nowMillis);
        }
    }

    /**
     * A central subscribed to our LINK_OUT: a peripheral-role link opens and
     * says HELLO. Refused (closed) when the budget is full or discovery is off.
     *
     * @param handle the adapter's name for the link
     * @param nowMillis now
     */
    public void onCentralSubscribed(final String handle, final long nowMillis) {
        if (!running || links.containsKey(handle) || links.size() >= LumosConstants.MAX_CONCURRENT_GATT_LINKS_DEFAULT) {
            radio.disconnect(handle);
            return;
        }
        final LinkSession link = session(LinkSession.Role.PERIPHERAL, handle);
        links.put(handle, link);
        link.open(nowMillis);
        settle(handle, link, nowMillis);
    }

    /**
     * A whole frame arrived on a link.
     *
     * @param handle the link
     * @param frame the reassembled frame
     * @param nowMillis now
     */
    public void onFrame(final String handle, final byte[] frame, final long nowMillis) {
        final LinkSession link = links.get(handle);
        if (link == null) {
            return;
        }
        if (link.state() == LinkSession.State.DONE && listeningSince.containsKey(handle)) {
            receiveSealed(handle, link, frame, nowMillis);
            return;
        }
        link.onFrame(frame, nowMillis);
        settle(handle, link, nowMillis);
    }

    /** A sealed frame on a DONE link that listens: a meet-by-code token or echo, a consent item, or the link closes. */
    private void receiveSealed(final String handle, final LinkSession link, final byte[] blob, final long nowMillis) {
        try {
            final Frame opened = link.receiveSealed(blob);
            // CR-013: a frame whose routing flags contradict its class is
            // dropped before anything uses it; nothing is kept.
            final boolean routable = RoutePolicy.flagsAgree(opened.header().type, opened.header().flags);
            if (opened.header().type == MessageClass.QR_RENDEZVOUS.code()) {
                if (routable && rendezvousFrame(handle, link, opened.payload(), nowMillis)) {
                    return;
                }
                close(handle);
                return;
            }
            if (onConsent != null && routable) {
                onConsent.received(link.peer(), opened.header().type, opened.header().messageId, opened.payload());
            }
        } catch (final Frame.WireException refused) {
            // Wrong class, replay or AEAD failure: nothing is kept, the link ends.
            listeningSince.remove(handle);
        }
        close(handle);
    }

    /**
     * A QR_RENDEZVOUS frame (CR-019): on the scanning phone, the shown phone's
     * echo; on the shown phone, the scanner's token.
     *
     * @return true to keep the link up (the shown phone waits for the scanner to hang up)
     */
    private boolean rendezvousFrame(
            final String handle, final LinkSession link, final byte[] token, final long nowMillis) {
        if (rendezvous.echoAwaited(handle)) {
            if (rendezvous.echoMatches(token)) {
                rendezvous.clearScanned();
                if (onRendezvous != null) {
                    onRendezvous.met(link.peer());
                }
            } else {
                rendezvousNotConfirmed();
            }
            return false;
        }
        if (link.role() != LinkSession.Role.PERIPHERAL
                || token.length != QrBootstrap.TOKEN_LEN
                || !rendezvous.accept(token, nowMillis)
                || !sealToken(handle, link, token)) {
            // A wrong, used or expired token: the link ends with nothing kept (ADR-019 decision 3.4).
            return false;
        }
        if (onRendezvous != null) {
            onRendezvous.shownTo(link.peer());
        }
        listeningSince.put(handle, nowMillis);
        return true;
    }

    /** Seals a meet-by-code token on this link: local-only, never meshed (CR-019). */
    private boolean sealToken(final String handle, final LinkSession link, final byte[] token) {
        final Frame.Header header = new Frame.Header();
        header.type = MessageClass.QR_RENDEZVOUS.code();
        header.flags = RoutePolicy.requiredFlags(header.type);
        header.expirySeconds = LumosConstants.MESH_FRAME_TTL_SEC_DEFAULT;
        try {
            radio.send(handle, link.seal(header, token));
            return true;
        } catch (final Frame.WireException unsealable) {
            return false;
        }
    }

    private void rendezvousNotConfirmed() {
        rendezvous.clearScanned();
        if (onRendezvous != null) {
            onRendezvous.notConfirmed();
        }
    }

    /**
     * The link dropped (either side, or the radio).
     *
     * @param handle the link
     */
    public void onLinkClosed(final String handle) {
        if (rendezvous.echoAwaited(handle)) {
            // The shown phone hung up without echoing: a wrong, used or expired code.
            rendezvousNotConfirmed();
        }
        links.remove(handle);
        candidateByLink.remove(handle);
        tokenByLink.remove(handle);
        listeningSince.remove(handle);
        consent.finish(handle).ifPresent(this::unreachableNow);
    }

    private void unreachableNow(final ConsentQueue.Item item) {
        if (onConsent != null) {
            onConsent.unreachable(item.peerKey(), item.messageClass());
        }
    }

    private void settle(final String handle, final LinkSession link, final long nowMillis) {
        if (link.state() == LinkSession.State.DONE) {
            if (listeningSince.containsKey(handle)) {
                if (nowMillis - listeningSince.get(handle) >= handshakeTimeoutMillis) {
                    close(handle);
                }
                return;
            }
            final PresenceTable.Card card = presence.record(link.peer(), nowMillis);
            if (onFound != null) {
                onFound.found(link.peer(), nowMillis);
            }
            final String candidate = candidateByLink.get(handle);
            if (candidate != null) {
                peerByCandidate.put(candidate, card.peerKey());
                consent.remember(card.peerKey(), tokenByLink.get(handle));
            }
            final byte[] eid = link.peer().fields().eid();
            rendezvous.remember(eid, tokenByLink.get(handle));
            if (!consent.carries(handle)
                    && link.role() == LinkSession.Role.CENTRAL
                    && link.encrypted()
                    && rendezvous.isTarget(eid)
                    && sealToken(handle, link, rendezvous.scanned().token())) {
                // ADR-019 decision 3.2: the token is the first sealed frame; wait for the echo.
                rendezvous.sent(handle);
                listeningSince.put(handle, nowMillis);
                return;
            }
            if (consent.carries(handle)) {
                deliver(handle, link, card.peerKey());
                // Stay up until the receiver hangs up (or the timeout), so the
                // written frame is never cut off by our own disconnect.
                listeningSince.put(handle, nowMillis);
                return;
            } else if (link.role() == LinkSession.Role.PERIPHERAL && link.encrypted()) {
                // An inbound keyed link may be a consent link: listen briefly for one sealed item.
                listeningSince.put(handle, nowMillis);
                return;
            }
            close(handle);
        } else if (link.state() == LinkSession.State.FAILED) {
            consent.finish(handle).ifPresent(this::unreachableNow);
            final String candidate = candidateByLink.get(handle);
            if (link.refused() && candidate != null) {
                refusedUntil.put(candidate, nowMillis + (long) LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT * 1000);
            }
            close(handle);
        }
    }

    /** Seals the consent item to the verified person on this link, or reports it unreachable. */
    private void deliver(final String handle, final LinkSession link, final String verifiedPeerKey) {
        final ConsentQueue.Item item = consent.finish(handle).orElseThrow();
        if (!item.peerKey().equals(verifiedPeerKey) || !link.encrypted()) {
            // The address now belongs to someone else, or an old phone: nothing is sent.
            unreachableNow(item);
            return;
        }
        final Frame.Header header = new Frame.Header();
        header.type = item.messageClass();
        // The class decides the routing flags (CR-013); consent frames are
        // local-only and never meshed (SRS-MSH-005).
        header.flags = RoutePolicy.requiredFlags(item.messageClass());
        header.expirySeconds = LumosConstants.MESH_FRAME_TTL_SEC_DEFAULT;
        System.arraycopy(item.messageId(), 0, header.messageId, 0, LumosConstants.MESSAGE_ID_LEN_BYTES_DEFAULT);
        try {
            radio.send(handle, link.seal(header, item.plaintext()));
            if (onConsent != null) {
                onConsent.delivered(item.peerKey(), item.messageClass());
            }
        } catch (final Frame.WireException unsealable) {
            unreachableNow(item);
        }
    }

    private void close(final String handle) {
        if (rendezvous.echoAwaited(handle)) {
            // No echo before the listening time ran out.
            rendezvousNotConfirmed();
        }
        links.remove(handle);
        candidateByLink.remove(handle);
        tokenByLink.remove(handle);
        listeningSince.remove(handle);
        radio.disconnect(handle);
    }
}
