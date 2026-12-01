/*
 * Lumos - android-app/protocol-java / The per-class send policy: routing flags, the send plan and the relay guard (CR-013), mirrored.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-004, SRS-TRN-009, SRS-MSH-005
 * ADRs: ADR-004, ADR-017
 * Threading: any
 * Notes: The Go reference (protocol/transport/policy.go) rule for rule, held to
 * it by the committed transport/route_policy.json. Every decision reads the
 * generated MessageClassRoutes table; nothing here lists classes by hand.
 * Senders never choose routing flags: requiredFlags computes them. The relay
 * guard refuses, never downgrades: a non-relay class or a LOCAL_ONLY frame
 * offered to the internet relay is ERR_TRANSPORT_LOCAL_ONLY_VIOLATION
 * (SRS-TRN-009). Classes are wire codes, so an undefined code is handled here
 * rather than by every caller.
 */

package com.lumos.protocol.transport;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.LumosErrors;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.MessageClassRoutes;

/** The CR-013 send policy for one message class code. */
public final class RoutePolicy {

    /** The marker requiredFlags returns for an undefined class code. */
    public static final int UNDEFINED = -1;

    private static final int ROUTING_FLAGS =
            LumosConstants.FRAME_FLAG_LOCAL_ONLY_DEFAULT | LumosConstants.FRAME_FLAG_RELAY_ELIGIBLE_DEFAULT;

    private RoutePolicy() {
        throw new AssertionError("no instances");
    }

    /** What to do with a frame now. */
    public enum Action {
        /** Send it over the current path. */
        SEND,
        /** Keep it, persisted, for any eligible path later. */
        QUEUE_OUTBOX,
        /** Keep it, persisted, for a nearby path later. */
        QUEUE_LOCAL_OUTBOX,
        /** Discard it: it has no value later. */
        DROP,
        /** Reject a frame of a class this version does not define. */
        REFUSE
    }

    /**
     * A send plan for one frame.
     *
     * @param action what to do
     * @param code the register error code when action is REFUSE, otherwise empty
     */
    public record Decision(Action action, String code) {}

    private static MessageClassRoutes.Rule ruleOf(final int classCode) {
        final MessageClass mc = MessageClass.fromCode(classCode);
        return mc == null ? null : MessageClassRoutes.ruleOf(mc);
    }

    /**
     * @param classCode a message class wire code
     * @return the routing flags its frames carry, or {@link #UNDEFINED}
     */
    public static int requiredFlags(final int classCode) {
        final MessageClassRoutes.Rule rule = ruleOf(classCode);
        if (rule == null) {
            return UNDEFINED;
        }
        int flags = 0;
        if (rule.route() != MessageClassRoutes.Route.RELAY) {
            flags |= LumosConstants.FRAME_FLAG_LOCAL_ONLY_DEFAULT;
        }
        if (rule.mesh()) {
            flags |= LumosConstants.FRAME_FLAG_RELAY_ELIGIBLE_DEFAULT;
        }
        return flags;
    }

    /**
     * @param classCode a message class wire code
     * @param flags a frame's header flags
     * @return whether its routing bits are the ones the class requires; never for an undefined code
     */
    public static boolean flagsAgree(final int classCode, final int flags) {
        final int want = requiredFlags(classCode);
        return want != UNDEFINED && (flags & ROUTING_FLAGS) == want;
    }

    /**
     * @param classCode a message class wire code
     * @param path the route's current path
     * @return what happens to the frame now; never a path its class forbids
     */
    public static Decision plan(final int classCode, final PeerRoute.Path path) {
        final MessageClassRoutes.Rule rule = ruleOf(classCode);
        if (rule == null) {
            return new Decision(Action.REFUSE, LumosErrors.ERR_FRAME_UNKNOWN_TYPE);
        }
        final boolean nearby = path == PeerRoute.Path.BLE || path == PeerRoute.Path.FAST_LOCAL;
        if (nearby || (path == PeerRoute.Path.RELAY && rule.route() == MessageClassRoutes.Route.RELAY)) {
            return new Decision(Action.SEND, "");
        }
        return switch (rule.queue()) {
            case OUTBOX -> new Decision(Action.QUEUE_OUTBOX, "");
            case LOCAL_OUTBOX -> new Decision(Action.QUEUE_LOCAL_OUTBOX, "");
            case NONE -> new Decision(Action.DROP, "");
        };
    }

    /**
     * The guard before anything reaches the internet relay.
     *
     * @param classCode a message class wire code
     * @param flags the frame's header flags (0 when only the class is known)
     * @return empty when it may go, otherwise the register error code; the send is refused, never
     *     downgraded
     */
    public static String relayAllowed(final int classCode, final int flags) {
        final MessageClassRoutes.Rule rule = ruleOf(classCode);
        if (rule == null) {
            return LumosErrors.ERR_FRAME_UNKNOWN_TYPE;
        }
        final boolean localOnly = (flags & LumosConstants.FRAME_FLAG_LOCAL_ONLY_DEFAULT) != 0;
        if (rule.route() != MessageClassRoutes.Route.RELAY || localOnly) {
            return LumosErrors.ERR_TRANSPORT_LOCAL_ONLY_VIOLATION;
        }
        return "";
    }
}
