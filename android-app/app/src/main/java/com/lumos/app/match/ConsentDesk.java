/*
 * Lumos - android-app/app / From a tap on a card to a match: requests out, requests in, the match moment.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-MAT-002, SRS-MAT-004, SRS-MAT-005, SRS-MAT-008, SRS-NBY-009
 * ADRs: ADR-002, ADR-016
 * Threading: serial-executor (the store's); snapshot() is safe from any thread
 * Notes: The one place the consent link, the interest ledger and the Nearby
 * screen meet. Tapping Interested runs the ledger (rate limit first); its one
 * outbound frame goes to the Courier, which is the discovery engine's fresh
 * keyed consent link (ADR-016) on a device. A request that arrives is opened
 * by InterestSession; its preview is read by PreviewBlob's strict reader and
 * kept in memory only, until the person answers, the age-out passes, or
 * Visible Nearby goes off (clear()). "Not now" sends nothing (SRS-MAT-004).
 * When both have said yes, the match moment carries the token both screens
 * show (SRS-MAT-008).
 *
 * Before a request, nothing about the other person is fetched: a card is
 * only their authenticated HELLO. The only preview that ever crosses is the
 * asker's own, inside their request (SRS-NBY-009, SRS-MAT-002).
 *
 * After a match the same consent link carries RELAY_ROUTE (CR-005), the swap
 * that lets two phones reach each other through the relay later. The desk
 * owns only the consent side of it: it tells the Routes listener when a
 * matched person is reachable (the match moment, their card showing, any
 * item to them landing), sends a route through InterestSession's consent
 * gate, and hands a route that passed the gate to the listener. What the
 * route says and when it is resent are the relay layer's (NearbyRoutes).
 * Nearby chat (a text or its receipts, with the message's own id) crosses
 * the same gate the same way, to the chat layer (NearbyChat); MatchedLinks
 * fans both out.
 */

package com.lumos.app.match;

import com.lumos.app.profile.PreviewBlob;
import com.lumos.app.profile.ProfileField;
import com.lumos.app.store.StoreException;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.match.InterestWire;
import com.lumos.protocol.match.MatchMachine;
import com.lumos.protocol.match.MatchToken;
import com.lumos.protocol.wire.Frame;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Interest requests, both ways, for the Nearby screen. */
public final class ConsentDesk {

    /** Carries one consent item to one person nearby. */
    public interface Courier {
        /**
         * Queues one item on a fresh consent link.
         *
         * @param peerKey their card key
         * @param messageClass a class the consent link carries
         * @param messageId the 16-byte id the sealed header carries
         * @param payload the encoded item
         * @return false when they are not on a card now, so nothing was queued
         */
        boolean send(String peerKey, int messageClass, byte[] messageId, byte[] payload);
    }

    /** How a request this person sent is doing. */
    public enum Sent {
        /** Queued on a consent link. */
        SENDING,
        /** Sealed and written to their phone. */
        DELIVERED,
        /** They could not be reached; nothing was sent. */
        UNREACHABLE,
        /** The hourly request limit refused it; nothing was sent. */
        LIMITED
    }

    /**
     * Someone nearby who asked to connect, with what they chose to show.
     *
     * @param peerKey their card key
     * @param fields their REQUESTER-audience preview, field by field
     * @param receivedAtMillis when it arrived
     */
    public record Incoming(String peerKey, Map<ProfileField, String> fields, long receivedAtMillis) {
        /**
         * Defensive copy.
         *
         * @param peerKey their card key
         * @param fields their preview
         * @param receivedAtMillis when it arrived
         */
        public Incoming {
            fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
        }
    }

    /**
     * The moment both said yes.
     *
     * @param peerKey their card key
     * @param matchIdHex the shared match identifier
     * @param token what both screens show (SRS-MAT-008)
     * @param name their name from the request, or empty
     */
    public record Moment(String peerKey, String matchIdHex, MatchToken token, String name) {}

    /**
     * What the screen draws.
     *
     * @param sent the status of each request this person sent, by card key
     * @param incoming the requests waiting for an answer, oldest first
     * @param moment a match moment not yet shown, or null
     */
    public record Snapshot(Map<String, Sent> sent, List<Incoming> incoming, Moment moment) {
        /**
         * Defensive copies.
         *
         * @param sent request statuses
         * @param incoming waiting requests
         * @param moment a moment not yet shown, or null
         */
        public Snapshot {
            sent = Collections.unmodifiableMap(new HashMap<>(sent));
            incoming = List.copyOf(incoming);
        }

        /** Nothing sent, nothing waiting. */
        public static final Snapshot EMPTY = new Snapshot(Map.of(), List.of(), null);
    }

    private static final long AGE_OUT_MILLIS = LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT * 1000L;

    private final InterestLedger ledger;
    private final Supplier<byte[]> ownPreview;
    private final Courier courier;
    private final Runnable changed;
    private final Map<String, InterestSession> sessions = new HashMap<>();
    private final Map<String, Long> inboundSequence = new HashMap<>();
    private final Map<String, Sent> sent = new HashMap<>();
    private final Map<String, Incoming> incoming = new LinkedHashMap<>();
    private final Map<String, Long> seenAt = new HashMap<>(); // when each asker was last on a card

    private final Map<String, String> names = new HashMap<>();
    private Moment moment;
    /** A frame header's message id length. */
    private static final int MESSAGE_ID_BYTES = 16;

    private final MatchedLinks links = new MatchedLinks();
    /** Matched people told reachable and still on a card: peer key to match id (hex). */
    private final Map<String, String> reachableNow = new ConcurrentHashMap<>();

    private volatile Snapshot snapshot = Snapshot.EMPTY;

    /**
     * @param ledger the persisted interest ledger
     * @param ownPreview this person's REQUESTER-audience preview blob, read when a request goes
     * @param courier the consent link
     * @param changed called after the snapshot changes, on this desk's executor
     */
    public ConsentDesk(
            final InterestLedger ledger,
            final Supplier<byte[]> ownPreview,
            final Courier courier,
            final Runnable changed) {
        this.ledger = ledger;
        this.ownPreview = ownPreview;
        this.courier = courier;
        this.changed = changed;
    }

    /** @return what the screen draws now */
    public Snapshot snapshot() {
        return snapshot;
    }

    private InterestSession session(final String peerKey) {
        return sessions.computeIfAbsent(peerKey, key -> {
            final InterestSession created =
                    new InterestSession(ledger, key, ownPreview.get(), frame -> forward(key, frame));
            created.onConversation(new InterestSession.ConversationSink() {
                @Override
                public void deliver(
                        final MessageClass messageClass, final byte[] payload, final MatchMachine.State state)
                        throws StoreException {
                    deliver(messageClass, new byte[MESSAGE_ID_BYTES], payload, state);
                }

                @Override
                public void deliver(
                        final MessageClass messageClass,
                        final byte[] messageId,
                        final byte[] payload,
                        final MatchMachine.State state)
                        throws StoreException {
                    conversationFrame(key, messageClass, messageId, payload, state);
                }
            });
            return created;
        });
    }

    /** A conversation frame that passed the gate: the route swap or nearby chat. */
    private void conversationFrame(
            final String peerKey,
            final MessageClass messageClass,
            final byte[] messageId,
            final byte[] payload,
            final MatchMachine.State state)
            throws StoreException {
        if (state != MatchMachine.State.MATCHED) {
            return;
        }
        final String matchIdHex = matchIdOf(peerKey);
        if (matchIdHex.isEmpty()) {
            return;
        }
        links.arrived(peerKey, InterestLedger.fromHex(matchIdHex), messageClass, messageId, payload);
    }

    /**
     * Connects the chat layer's side of nearby text. Desk executor.
     *
     * @param listener the chat layer
     */
    public void attachChat(final MatchedLinks.Chat listener) {
        links.attach(listener);
    }

    /**
     * Sends one chat item (a text or a receipt envelope, with its own message
     * id) to a matched person, through the consent gate. Desk executor. The
     * outcome arrives through chatOutcome.
     *
     * @param peerKey their card key
     * @param messageClass TEXT_MESSAGE, DELIVERY_RECEIPT or READ_RECEIPT
     * @param messageId its 16-byte id
     * @param envelope the envelope, exactly as the relay would carry it
     * @return false when the gate refused or it is not a chat class: nothing was sent
     */
    public boolean sendChat(
            final String peerKey, final MessageClass messageClass, final byte[] messageId, final byte[] envelope) {
        if (!MatchedLinks.isChat(messageClass)) {
            return false;
        }
        try {
            return session(peerKey).sendConversation(messageClass, messageId, envelope);
        } catch (final StoreException | Frame.WireException notSent) {
            return false;
        }
    }

    /**
     * Connects the relay layer's side of the RELAY_ROUTE swap. Desk executor.
     *
     * @param listener the relay layer
     */
    public void attachRoutes(final MatchedLinks.Routes listener) {
        links.attach(listener);
    }

    /**
     * A person is on a card now. If they are matched, the relay layer hears
     * they are reachable (so a route not yet delivered is offered again).
     * Desk executor.
     *
     * @param peerKey their card key
     */
    public void seen(final String peerKey) {
        tellReachable(peerKey);
    }

    /**
     * The feed's cards now. A matched person told reachable whose card is no
     * longer here has lost their consent link (the route book's
     * LOCAL_LINK_LOST, WP-06 S7f).
     *
     * @param onCards the peer keys on the feed's cards
     */
    public void present(final Set<String> onCards) {
        reachableNow.entrySet().removeIf(e -> {
            if (onCards.contains(e.getKey())) {
                return false;
            }
            links.linkGone(e.getKey(), InterestLedger.fromHex(e.getValue()));
            return true;
        });
    }

    /**
     * Sends this phone's RELAY_ROUTE to a matched person, through the consent
     * gate. Desk executor. The outcome arrives through routeOutcome.
     *
     * @param peerKey their card key
     * @param route the payload
     * @return false when the gate refused (no longer matched) or it could not be encoded: nothing was sent
     */
    public boolean sendRoute(final String peerKey, final byte[] route) {
        try {
            return session(peerKey).sendConversation(MessageClass.RELAY_ROUTE, route);
        } catch (final StoreException | Frame.WireException notSent) {
            return false;
        }
    }

    private void tellReachable(final String peerKey) {
        if (!links.listening()) {
            return;
        }
        try {
            if (ledger.stateOf(peerKey) != MatchMachine.State.MATCHED) {
                return;
            }
            final String matchIdHex = matchIdOf(peerKey);
            if (!matchIdHex.isEmpty()) {
                reachableNow.put(peerKey, matchIdHex);
                links.reachable(peerKey, InterestLedger.fromHex(matchIdHex));
            }
        } catch (final StoreException unreadable) {
            // Fail closed: an unreadable state offers nothing.
        }
    }

    private void forward(final String peerKey, final byte[] encoded) {
        try {
            final Frame frame = Frame.decode(encoded);
            final boolean request = frame.header().messageClass() == MessageClass.INTEREST_REQUEST;
            if (request) {
                sent.put(peerKey, Sent.SENDING);
            }
            final boolean queued = courier.send(
                    peerKey, frame.header().messageClass().code(), frame.header().messageId, frame.payload());
            if (!queued && request) {
                sent.put(peerKey, Sent.UNREACHABLE);
            }
        } catch (final Frame.WireException cannotHappen) {
            // The session encoded it a moment ago; nothing is sent on a frame that does not parse.
            sent.put(peerKey, Sent.UNREACHABLE);
        }
    }

    /**
     * The person tapped Interested: a request, or the yes to their request.
     *
     * @param peerKey the card key
     * @param nowMillis now
     */
    public void interested(final String peerKey, final long nowMillis) {
        final boolean answering = incoming.remove(peerKey) != null;
        try {
            final MatchMachine.State before = ledger.stateOf(peerKey);
            final MatchMachine.Event event =
                    asked(before) ? MatchMachine.Event.LOCAL_ACCEPT : MatchMachine.Event.LOCAL_REQUEST;
            final InterestLedger.Outcome outcome = session(peerKey).local(event, nowMillis);
            if (outcome.rateLimited()) {
                sent.put(peerKey, Sent.LIMITED);
            } else if (outcome.matchIdHex() != null && outcome.effect().establishes()) {
                matched(peerKey, outcome.matchIdHex());
            }
        } catch (final StoreException | Frame.WireException | InterestWire.WireException notSent) {
            if (!answering) {
                sent.put(peerKey, Sent.UNREACHABLE);
            }
        }
        publish();
    }

    /**
     * The person tapped Not now on a request: nothing is sent, ever (SRS-MAT-004).
     *
     * @param peerKey the card key
     * @param nowMillis now
     */
    public void notNow(final String peerKey, final long nowMillis) {
        incoming.remove(peerKey);
        names.remove(peerKey);
        try {
            session(peerKey).local(MatchMachine.Event.LOCAL_DECLINE, nowMillis);
        } catch (final StoreException | Frame.WireException | InterestWire.WireException ignored) {
            // A decline transmits nothing either way; the screen already moved on.
        }
        publish();
    }

    /**
     * The engine wrote an item to the person's phone.
     *
     * @param peerKey their card key
     * @param messageClass the item's class
     */
    public void delivered(final String peerKey, final int messageClass) {
        if (links.outcome(peerKey, messageClass, true)) {
            return;
        }
        if (messageClass == MessageClass.INTEREST_REQUEST.code()) {
            sent.put(peerKey, Sent.DELIVERED);
            publish();
        }
        // The link is free again: a route that waited behind this item may go now.
        tellReachable(peerKey);
    }

    /**
     * The engine could not reach the person; nothing was sent.
     *
     * @param peerKey their card key
     * @param messageClass the item's class
     */
    public void unreachable(final String peerKey, final int messageClass) {
        if (links.outcome(peerKey, messageClass, false)) {
            return;
        }
        if (messageClass == MessageClass.INTEREST_REQUEST.code()) {
            sent.put(peerKey, Sent.UNREACHABLE);
            publish();
        }
    }

    /**
     * A verified person sent this phone a consent item.
     *
     * @param peerKey their authenticated key
     * @param messageClass its class
     * @param payload the opened payload
     * @param nowMillis now
     */
    public void received(final String peerKey, final int messageClass, final byte[] payload, final long nowMillis) {
        received(peerKey, messageClass, new byte[MESSAGE_ID_BYTES], payload, nowMillis);
    }

    /**
     * As {@link #received(String, int, byte[], long)}, with the message id the sealed header
     * carried (nearby chat needs it). Desk executor.
     *
     * @param peerKey the sender's card key
     * @param messageClass its class
     * @param messageId the header's 16-byte message id
     * @param payload the opened payload
     * @param nowMillis now
     */
    public void received(
            final String peerKey,
            final int messageClass,
            final byte[] messageId,
            final byte[] payload,
            final long nowMillis) {
        final InterestSession session = session(peerKey);
        try {
            final MatchMachine.State before = session.state();
            final Frame.Header header = new Frame.Header();
            header.type = messageClass;
            if (messageId.length == header.messageId.length) {
                System.arraycopy(messageId, 0, header.messageId, 0, messageId.length);
            }
            header.sequence = inboundSequence.merge(peerKey, 1L, Long::sum);
            final InterestSession.Inbound inbound = session.onFrame(Frame.encode(header, payload), nowMillis);
            if (!inbound.delivered()) {
                return;
            }
            if (messageClass == MessageClass.INTEREST_REQUEST.code() && asked(inbound.state())) {
                final Map<ProfileField, String> fields = PreviewBlob.decode(session.lastReceivedPreview());
                incoming.put(peerKey, new Incoming(peerKey, fields, nowMillis));
                names.put(peerKey, fields.getOrDefault(ProfileField.ALIAS, ""));
            } else if (inbound.state() == MatchMachine.State.MATCHED && before != MatchMachine.State.MATCHED) {
                matched(peerKey, matchIdOf(peerKey));
            }
        } catch (final StoreException | Frame.WireException | PreviewBlob.RejectedException refused) {
            // Refused as a whole: nothing reaches the screen.
            incoming.remove(peerKey);
        }
        publish();
    }

    /** @return whether the other person has asked and is waiting for this person's answer */
    private static boolean asked(final MatchMachine.State state) {
        return state == MatchMachine.State.REQUESTED_IN || state == MatchMachine.State.BOTH_REQUESTED;
    }

    private String matchIdOf(final String peerKey) throws StoreException {
        final String record = ledger.matchRecordOf(peerKey);
        final String[] lines = record == null ? new String[0] : record.split("\n", -1);
        return lines.length > 1 ? lines[1] : "";
    }

    private void matched(final String peerKey, final String matchIdHex) {
        sent.remove(peerKey);
        incoming.remove(peerKey);
        if (matchIdHex.isEmpty()) {
            return;
        }
        moment = new Moment(
                peerKey,
                matchIdHex,
                MatchToken.derive(InterestLedger.fromHex(matchIdHex)),
                names.getOrDefault(peerKey, ""));
        tellReachable(peerKey);
    }

    /** The screen showed the match moment. */
    public void momentShown() {
        moment = null;
        publish();
    }

    /**
     * Drops the requests of people not seen on a card for the age-out bound: they have left
     * (ADR-016). Someone still on a card is still there (from receipt, a request vanished after
     * 90 s with the asker right there; 2027-01-01).
     *
     * @param nowMillis now
     * @param onCards the card keys shown now
     */
    public void ageOut(final long nowMillis, final Set<String> onCards) {
        incoming.keySet().stream().filter(onCards::contains).forEach(k -> seenAt.put(k, nowMillis));
        final boolean dropped = incoming.values()
                .removeIf(i -> nowMillis - Math.max(i.receivedAtMillis(), seenAt.getOrDefault(i.peerKey(), 0L))
                        > AGE_OUT_MILLIS);
        seenAt.keySet().retainAll(incoming.keySet());
        if (dropped) {
            publish();
        }
    }

    /** Visible Nearby went off: everything held in memory goes (ADR-016). */
    public void clear() {
        sent.clear();
        incoming.clear();
        seenAt.clear();
        names.clear();
        moment = null;
        radioStopped();
    }

    /**
     * The radio stopped while Visible Nearby stays on (the app left the screen, or the
     * screen changed size): the links and anything in flight go; requests wait for
     * age-out or Visible Nearby off (ADR-016), and a match moment still shows.
     */
    public void radioStopped() {
        sessions.clear();
        inboundSequence.clear();
        sent.values().removeIf(Sent.SENDING::equals);
        reachableNow.clear();
        links.allGone();
        publish();
    }

    private void publish() {
        snapshot = new Snapshot(sent, new ArrayList<>(incoming.values()), moment);
        changed.run();
    }
}
