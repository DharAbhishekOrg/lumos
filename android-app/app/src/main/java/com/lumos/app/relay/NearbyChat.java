/*
 * Lumos - android-app/app / Nearby text: a matched person in range gets messages over the consent link, no internet needed.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-004, SRS-TRN-005, SRS-TRN-006, SRS-TRN-007, TRS-TRN-010, SRS-MAT-006, TRS-TRN-009
 * ADRs: ADR-004, ADR-016
 * Threading: any for the MatchedLinks.Chat calls; the chat store runs on the relay executor, the desk on its own
 * Notes: The chat store's outbox is one queue for two paths. When the desk
 * says a matched person is reachable on a consent link, their oldest waiting
 * item (a text or a receipt) goes over BLE with the message id it already
 * has, so the receiver's dedup and chat store see one message whichever
 * path - or both - carried it (SRS-TRN-005, TRS-TRN-010). One item per
 * person at a time (the link takes one); the next goes when the link
 * reports the last DELIVERED, which is also when it is marked accepted -
 * the same tick the relay gives. A failed item stays in the outbox, where
 * the relay pass still finds it; nothing is ever lost to the nearby path.
 *
 * Bounded by the S1/S4 policy: each person's BLE link keeps one RouteHealth
 * (three failures open its breaker, so a person at the edge of range is not
 * hammered); each item a FrameSender, so its BLE attempts are budgeted and
 * a jittered wait is honoured as a not-before time. Retries are driven by
 * events (cards, deliveries), never a timer. Inbound, a text or receipt
 * that passed the consent gate is checked against the transport dedup
 * window before the chat store sees it and remembered only after the store
 * committed it, so a crash mid-commit cannot lose it.
 */

package com.lumos.app.relay;

import com.lumos.app.chat.ChatRecords;
import com.lumos.app.chat.ChatStore;
import com.lumos.app.match.MatchedLinks;
import com.lumos.app.store.StoreException;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.transport.FrameDedup;
import com.lumos.protocol.transport.FrameSender;
import com.lumos.protocol.transport.PeerRoute;
import com.lumos.protocol.transport.RouteHealth;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Sends and receives chat over the nearby consent link. */
public final class NearbyChat implements MatchedLinks.Chat {

    /** Where chat items go: the desk, on its own executor. */
    public interface Sender {
        /**
         * Sends one item through the consent gate.
         *
         * @param peerKey their card key
         * @param messageClass its class
         * @param messageId its id
         * @param envelope the envelope
         * @return false when nothing was sent
         */
        boolean sendChat(String peerKey, MessageClass messageClass, byte[] messageId, byte[] envelope);
    }

    private record InFlight(byte[] matchId, byte[] messageId) {}

    private final Executor relay;
    private final Executor desk;
    private final Supplier<ChatStore> chat;
    private final LongSupplier clock;
    private final IntSupplier draws;
    private final Sender sender;
    private final RouteBook routes;

    // Relay-executor state.
    private final Map<String, InFlight> inFlight = new HashMap<>();
    private final Map<String, RouteHealth> health = new HashMap<>();
    private final Map<String, FrameSender> senders = new HashMap<>();
    private final Map<String, Long> notBefore = new HashMap<>();
    private final FrameDedup dedup = new FrameDedup();

    /**
     * @param relay the relay executor, where the chat store lives
     * @param desk the desk's executor
     * @param chat the chat store, or null while the chat runtime is not booted
     * @param clock wall clock, milliseconds
     * @param draws uniform 16-bit random numbers for the retry jitter
     * @param sender the desk's chat sender
     * @param routes the route book: this adapter reports link events, never route state
     */
    public NearbyChat(
            final Executor relay,
            final Executor desk,
            final Supplier<ChatStore> chat,
            final LongSupplier clock,
            final IntSupplier draws,
            final Sender sender,
            final RouteBook routes) {
        this.relay = relay;
        this.desk = desk;
        this.chat = chat;
        this.clock = clock;
        this.draws = draws;
        this.sender = sender;
        this.routes = routes;
    }

    @Override
    public void reachable(final String peerKey, final byte[] matchId) {
        final byte[] id = matchId.clone();
        routes.visible(true);
        routes.linkUp(id);
        relay.execute(() -> offerNext(peerKey, id));
    }

    @Override
    public void matched(final String peerKey, final byte[] matchId, final byte[] peerIdentityEd) {
        final byte[] id = matchId.clone();
        final byte[] identity = peerIdentityEd.clone();
        relay.execute(() -> {
            final ChatStore store = chat.get();
            if (store == null) {
                return;
            }
            try {
                // A conversation already there keeps its identity and its Verified
                // mark; an identity change is the sessions' question, not this one.
                if (!store.peerIdentity(id).isPresent()) {
                    store.acceptConversation(id, identity);
                }
            } catch (final StoreException notStored) {
                // The next match moment on this link tries again; nothing is half-made.
            }
        });
    }

    @Override
    public void allGone() {
        routes.visible(false);
    }

    @Override
    public void linkGone(final String peerKey, final byte[] matchId) {
        routes.linkLost(matchId.clone());
    }

    @Override
    public void chatOutcome(final String peerKey, final boolean delivered) {
        relay.execute(() -> outcome(peerKey, delivered));
    }

    @Override
    public void chatArrived(
            final String peerKey,
            final byte[] matchId,
            final MessageClass messageClass,
            final byte[] messageId,
            final byte[] payload) {
        final byte[] conversation = matchId.clone();
        final byte[] id = messageId.clone();
        final byte[] envelope = payload.clone();
        relay.execute(() -> take(conversation, messageClass, id, envelope));
    }

    /** Relay executor. */
    private void take(final byte[] matchId, final MessageClass cls, final byte[] messageId, final byte[] envelope) {
        final ChatStore store = chat.get();
        if (store == null || matchId.length != messageId.length) {
            return;
        }
        final ByteBuffer key = FrameDedup.keyOf(matchId, messageId);
        final long now = clock.getAsLong();
        if (dedup.contains(key, now)) {
            routes.metrics().nearbyDuplicate();
            return;
        }
        try {
            if (cls == MessageClass.TEXT_MESSAGE) {
                store.receive(matchId, messageId, envelope);
            } else {
                store.receiveReceipt(matchId, messageId, cls, envelope);
            }
            dedup.admit(key, now);
        } catch (final StoreException notCommitted) {
            // Not remembered: the same item, over either path, can still land.
        }
    }

    /** Relay executor. */
    private void outcome(final String peerKey, final boolean delivered) {
        final InFlight sent = inFlight.remove(peerKey);
        if (sent == null) {
            return;
        }
        routes.metrics().nearbyOutcome(delivered);
        final String idHex = Hex.encode(sent.messageId());
        final FrameSender s = senders.get(idHex);
        if (s != null) {
            final FrameSender.Reported r = s.report(delivered, healthOf(peerKey), clock.getAsLong());
            health.put(peerKey, r.health());
            senders.put(idHex, r.sender());
        }
        final ChatStore store = chat.get();
        if (delivered && store != null) {
            try {
                store.markAccepted(sent.messageId());
                senders.remove(idHex);
            } catch (final StoreException notMarked) {
                // The relay pass may send it again; the receiver's dedup answers that.
            }
        }
        if (delivered) {
            offerNext(peerKey, sent.matchId());
        }
    }

    private RouteHealth healthOf(final String peerKey) {
        return health.getOrDefault(peerKey, RouteHealth.fresh());
    }

    /** Relay executor: sends this person's oldest waiting item, if the link and the budget allow. */
    private void offerNext(final String peerKey, final byte[] matchId) {
        final ChatStore store = chat.get();
        if (inFlight.containsKey(peerKey) || store == null) {
            return;
        }
        final long now = clock.getAsLong();
        try {
            for (final ChatRecords.OutboxItem item : store.pendingOutbox()) {
                if (!Arrays.equals(item.matchId(), matchId)) {
                    continue;
                }
                if (tryItem(peerKey, matchId, item, now)) {
                    return;
                }
            }
        } catch (final StoreException unreadable) {
            // Nothing offered; the next sign the person is reachable tries again.
        }
    }

    /** @return true when this item is now in flight or must be waited for (order is kept) */
    private boolean tryItem(
            final String peerKey, final byte[] matchId, final ChatRecords.OutboxItem item, final long now) {
        final String idHex = Hex.encode(item.messageId());
        final Long wait = notBefore.get(idHex);
        if (wait != null) {
            if (now < wait) {
                return true;
            }
            notBefore.remove(idHex);
            send(peerKey, matchId, item);
            return true;
        }
        final FrameSender s = senders.computeIfAbsent(
                idHex,
                k -> FrameSender.start(new FrameSender.Identity(
                        matchId,
                        item.messageId(),
                        item.sequence(),
                        item.messageClass().code())));
        final FrameSender.Offered o = s.offer(PeerRoute.Path.BLE, healthOf(peerKey), now, draws.getAsInt());
        senders.put(idHex, o.sender());
        health.put(peerKey, o.health());
        switch (o.move().kind()) {
            case SEND_NOW -> {
                if (o.move().waitMs() > 0) {
                    notBefore.put(idHex, now + o.move().waitMs());
                } else {
                    send(peerKey, matchId, item);
                }
                return true;
            }
            case WAIT_FOR_PATH -> {
                return true;
            }
            default -> {
                // This item's BLE budget is spent: it stays for the relay; try the next.
                return false;
            }
        }
    }

    private void send(final String peerKey, final byte[] matchId, final ChatRecords.OutboxItem item) {
        inFlight.put(peerKey, new InFlight(matchId, item.messageId()));
        final MessageClass cls = item.messageClass();
        final byte[] id = item.messageId();
        final byte[] envelope = item.envelope();
        desk.execute(() -> {
            if (!sender.sendChat(peerKey, cls, id, envelope)) {
                relay.execute(() -> outcome(peerKey, false));
            }
        });
    }
}
