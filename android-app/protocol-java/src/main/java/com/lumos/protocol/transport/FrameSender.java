/*
 * Lumos - android-app/protocol-java / One outgoing frame across path changes: identity kept, retries bounded per path, mirrored.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-005, SRS-TRN-007, SRS-TRN-008, SRS-NFR-REL-008, TRS-TRN-011
 * ADRs: ADR-004
 * Threading: any
 * Notes: The Go reference (protocol/transport/sender.go) step for step, held
 * to it by the committed transport/dedup_migration.json. The frame's
 * identity (conversation, message id, sequence, class) is fixed and the same
 * on every path, so receivers see one message however many paths carried it.
 * Path health belongs to the route toward the peer and is shared by every
 * frame, so it is passed in and handed back. The retry budget restarts on a
 * new path; a path whose budget this frame spent is not tried again until it
 * has proven healthy. Failures never loop: they consume budget or wait on the
 * breaker's clock. No route means queued, never an error (SRS-TRN-008).
 */

package com.lumos.protocol.transport;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.MessageClassRoutes;

/**
 * One outgoing frame's state.
 *
 * @param identity what stays the same on every path
 * @param path the path it is on, or NONE
 * @param attemptsOnPath sends on that path so far
 * @param exhaustedMask bit per path ordinal: budget spent there
 * @param done a path accepted it
 */
public record FrameSender(Identity identity, PeerRoute.Path path, int attemptsOnPath, int exhaustedMask, boolean done) {

    private static final long HALF_OPEN_AFTER_MS = LumosConstants.CIRCUIT_BREAKER_HALF_OPEN_AFTER_SEC * 1000L;

    /**
     * What stays the same on every path.
     *
     * @param conversation the transport-independent conversation id
     * @param messageId the message id
     * @param seq the sequence number
     * @param classCode the message class wire code
     */
    public record Identity(byte[] conversation, byte[] messageId, long seq, int classCode) {

        /** Copies the ids, so nothing outside can change an identity. */
        public Identity {
            conversation = conversation.clone();
            messageId = messageId.clone();
        }

        /** @return a copy of the conversation id */
        @Override
        public byte[] conversation() {
            return conversation.clone();
        }

        /** @return a copy of the message id */
        @Override
        public byte[] messageId() {
            return messageId.clone();
        }
    }

    /** What the caller does next with the frame. */
    public enum MoveKind {
        SEND_NOW,
        WAIT_FOR_PATH,
        TO_OUTBOX,
        TO_LOCAL_OUTBOX,
        DISCARD,
        REJECTED,
        DELIVERED
    }

    /**
     * The decision for one offer.
     *
     * @param kind what to do
     * @param path the path it concerns
     * @param waitMs how long to wait first (0 for none or unknown)
     */
    public record Move(MoveKind kind, PeerRoute.Path path, long waitMs) {}

    /**
     * An offer's result.
     *
     * @param sender the frame's new state
     * @param move what to do
     * @param health the offered path's new shared health
     */
    public record Offered(FrameSender sender, Move move, RouteHealth health) {}

    /**
     * A report's result.
     *
     * @param sender the frame's new state
     * @param health the path's new shared health
     */
    public record Reported(FrameSender sender, RouteHealth health) {}

    /**
     * @param identity the frame's identity
     * @return a frame with no path yet
     */
    public static FrameSender start(final Identity identity) {
        return new FrameSender(identity, PeerRoute.Path.NONE, 0, 0, false);
    }

    /**
     * @param classCode a message class wire code
     * @return whether its frames may be in flight on two paths at once: relay classes only
     */
    public static boolean dualSendAllowed(final int classCode) {
        final MessageClass mc = MessageClass.fromCode(classCode);
        return mc != null && MessageClassRoutes.ruleOf(mc).route() == MessageClassRoutes.Route.RELAY;
    }

    private static boolean provenHealthy(final RouteHealth h) {
        return h.circuit() == RouteHealth.Circuit.CLOSED && h.consecutiveFailures() == 0 && !h.osDown();
    }

    private static int bit(final PeerRoute.Path p) {
        return 1 << p.ordinal();
    }

    private Offered leave(final RoutePolicy.Decision d, final int mask, final RouteHealth h) {
        final FrameSender off = new FrameSender(identity, PeerRoute.Path.NONE, 0, mask, done);
        final MoveKind kind = switch (d.action()) {
            case QUEUE_OUTBOX -> MoveKind.TO_OUTBOX;
            case QUEUE_LOCAL_OUTBOX -> MoveKind.TO_LOCAL_OUTBOX;
            case REFUSE -> MoveKind.REJECTED;
            case SEND, DROP -> MoveKind.DISCARD;
        };
        return new Offered(off, new Move(kind, PeerRoute.Path.NONE, 0L), h);
    }

    /**
     * Asks what to do now that the route's path is {@code p}, whose shared health is {@code h}.
     *
     * @param p the route's current path
     * @param h that path's shared health
     * @param nowMs the clock
     * @param draw a uniform 16-bit random number
     * @return the new frame state, the move and the path's new health
     */
    public Offered offer(final PeerRoute.Path p, final RouteHealth h, final long nowMs, final int draw) {
        if (done) {
            return new Offered(this, new Move(MoveKind.DELIVERED, path, 0L), h);
        }
        final RoutePolicy.Decision d = RoutePolicy.plan(identity.classCode(), p);
        if (d.action() != RoutePolicy.Action.SEND) {
            return leave(d, exhaustedMask, h);
        }
        int mask = exhaustedMask;
        if ((mask & bit(p)) != 0) {
            if (!provenHealthy(h)) {
                return leave(RoutePolicy.plan(identity.classCode(), PeerRoute.Path.NONE), mask, h);
            }
            mask &= ~bit(p);
        }
        final int attempts = p == path ? attemptsOnPath : 0;
        if (!h.usable(nowMs)) {
            final long wait = !h.osDown() && h.effective(nowMs) == RouteHealth.Circuit.OPEN
                    ? h.openedAtMs() + HALF_OPEN_AFTER_MS - nowMs
                    : 0L;
            return new Offered(
                    new FrameSender(identity, p, attempts, mask, false), new Move(MoveKind.WAIT_FOR_PATH, p, wait), h);
        }
        final long delay = RouteHealth.nextAttemptDelayMs(attempts, draw);
        if (delay < 0) {
            return leave(RoutePolicy.plan(identity.classCode(), PeerRoute.Path.NONE), mask | bit(p), h);
        }
        final RouteHealth probed = h.effective(nowMs) == RouteHealth.Circuit.HALF_OPEN
                ? h.step(RouteHealth.Event.PROBE_STARTED, nowMs)
                : h;
        return new Offered(
                new FrameSender(identity, p, attempts + 1, mask, false), new Move(MoveKind.SEND_NOW, p, delay), probed);
    }

    /**
     * Records the outcome of the last SEND_NOW on the frame's current path.
     *
     * @param accepted the path accepted it
     * @param h that path's shared health
     * @param nowMs the clock
     * @return the new frame state and the path's new health
     */
    public Reported report(final boolean accepted, final RouteHealth h, final long nowMs) {
        if (done || path == PeerRoute.Path.NONE) {
            return new Reported(this, h);
        }
        if (accepted) {
            return new Reported(
                    new FrameSender(identity, path, attemptsOnPath, exhaustedMask, true),
                    h.step(RouteHealth.Event.ATTEMPT_SUCCEEDED, nowMs));
        }
        return new Reported(this, h.step(RouteHealth.Event.ATTEMPT_FAILED, nowMs));
    }
}
