/*
 * Lumos - android-app/app / Who hears about a matched person's consent link: the route swap and nearby chat.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-RMT-001, SRS-MAT-006, SRS-TRN-004, SRS-TRN-010
 * ADRs: ADR-002, ADR-016
 * Threading: serial-executor (the desk's)
 * Notes: After a match the consent link carries two kinds of conversation
 * item: RELAY_ROUTE (CR-005), the swap that lets two phones reach each other
 * through the relay later, and nearby chat (a text or its receipts, with the
 * message's own id). ConsentDesk keeps the consent gate; this is only the
 * fan-out to the two listeners that act on those items - the relay layer's
 * NearbyRoutes and the chat layer's NearbyChat - so the desk itself stays
 * about requests and matches. Nothing here decides consent.
 */

package com.lumos.app.match;

import com.lumos.protocol.MessageClass;
import java.util.HashMap;
import java.util.Map;

/** The two listeners on a matched person's consent link. */
public final class MatchedLinks {

    /**
     * The relay layer's side of the RELAY_ROUTE swap. Called on the desk's
     * executor; implementations hop to their own.
     */
    public interface Routes {
        /**
         * A matched person is reachable on a consent link now.
         *
         * @param peerKey their card key
         * @param matchId the conversation
         */
        void reachable(String peerKey, byte[] matchId);

        /**
         * Their RELAY_ROUTE passed the consent gate.
         *
         * @param peerKey their card key
         * @param matchId the conversation
         * @param payload the route
         */
        void routeArrived(String peerKey, byte[] matchId, byte[] payload);

        /**
         * What became of this phone's last RELAY_ROUTE to them.
         *
         * @param peerKey their card key
         * @param delivered true when sealed and written to their phone
         */
        void routeOutcome(String peerKey, boolean delivered);
    }

    /**
     * The chat layer's side of nearby text (text and its receipts over the
     * consent link). Called on the desk's executor; implementations hop to
     * their own.
     */
    public interface Chat {
        /**
         * A matched person is reachable on a consent link now.
         *
         * @param peerKey their card key
         * @param matchId the conversation
         */
        void reachable(String peerKey, byte[] matchId);

        /**
         * A text or receipt from them passed the consent gate.
         *
         * @param peerKey their card key
         * @param matchId the conversation
         * @param messageClass TEXT_MESSAGE, DELIVERY_RECEIPT or READ_RECEIPT
         * @param messageId the frame's message id
         * @param payload the envelope, exactly as the relay would carry it
         */
        void chatArrived(String peerKey, byte[] matchId, MessageClass messageClass, byte[] messageId, byte[] payload);

        /**
         * What became of this phone's last chat item to them.
         *
         * @param peerKey their card key
         * @param delivered true when sealed and written to their phone
         */
        void chatOutcome(String peerKey, boolean delivered);

        /**
         * Two people just matched: the conversation is pinned to the identity
         * key their authenticated HELLO carried, so Matches lists it and a
         * session can start (found 2027-01-02: nothing made the conversation,
         * so a match never reached Matches or chat).
         * @param peerKey their card key
         * @param matchId the conversation
         * @param peerIdentityEd their identity's Ed25519 public key
         */
        void matched(String peerKey, byte[] matchId, byte[] peerIdentityEd);

        /** Visible Nearby went off: nobody is reachable on a consent link any more. */
        void allGone();

        /**
         * A matched person's card left the feed: their consent link is gone.
         *
         * @param peerKey their card key
         * @param matchId the conversation
         */
        void linkGone(String peerKey, byte[] matchId);
    }

    private final Map<String, byte[]> identities = new HashMap<>();
    private Routes routes;
    private Chat chat;

    void attach(final Routes listener) {
        this.routes = listener;
    }

    void attach(final Chat listener) {
        this.chat = listener;
    }

    /** @return whether anyone listens, so the desk can skip reading the ledger */
    boolean listening() {
        return routes != null || chat != null;
    }

    /**
     * @param messageClass a class
     * @return whether it is a nearby chat class: TEXT_MESSAGE, DELIVERY_RECEIPT or READ_RECEIPT
     */
    public static boolean isChat(final MessageClass messageClass) {
        return messageClass == MessageClass.TEXT_MESSAGE
                || messageClass == MessageClass.DELIVERY_RECEIPT
                || messageClass == MessageClass.READ_RECEIPT;
    }

    /** Remembers a person's identity key, from their authenticated HELLO. */
    void identified(final String peerKey, final byte[] ed25519Public) {
        identities.put(peerKey, ed25519Public.clone());
    }

    /** Visible Nearby went off: the identity keys held in memory go too (ADR-016). */
    void forgetIdentities() {
        identities.clear();
    }

    /** Two people matched: the chat layer pins the conversation to the identity their HELLO carried. */
    void matched(final String peerKey, final byte[] matchId) {
        final byte[] identity = identities.get(peerKey);
        if (chat != null && identity != null) {
            chat.matched(peerKey, matchId, identity.clone());
        }
    }

    /** A matched person is reachable: both listeners hear it. */
    void reachable(final String peerKey, final byte[] matchId) {
        if (routes != null) {
            routes.reachable(peerKey, matchId);
        }
        if (chat != null) {
            chat.reachable(peerKey, matchId);
        }
    }

    /** A matched person's card left the feed. */
    void linkGone(final String peerKey, final byte[] matchId) {
        if (chat != null) {
            chat.linkGone(peerKey, matchId);
        }
    }

    /** Visible Nearby went off: the chat layer forgets who was near. */
    void allGone() {
        if (chat != null) {
            chat.allGone();
        }
    }

    /** A conversation item from a matched person passed the gate. */
    void arrived(
            final String peerKey,
            final byte[] matchId,
            final MessageClass messageClass,
            final byte[] messageId,
            final byte[] payload) {
        if (messageClass == MessageClass.RELAY_ROUTE && routes != null) {
            routes.routeArrived(peerKey, matchId, payload);
        } else if (isChat(messageClass) && chat != null) {
            chat.chatArrived(peerKey, matchId, messageClass, messageId, payload);
        }
    }

    /**
     * What became of an item the link carried.
     *
     * @return true when it was a route or chat item (handled here), false for a consent item
     */
    boolean outcome(final String peerKey, final int messageClass, final boolean delivered) {
        if (messageClass == MessageClass.RELAY_ROUTE.code()) {
            if (routes != null) {
                routes.routeOutcome(peerKey, delivered);
            }
            return true;
        }
        if (isChat(MessageClass.fromCode(messageClass))) {
            if (chat != null) {
                chat.chatOutcome(peerKey, delivered);
            }
            return true;
        }
        return false;
    }
}
