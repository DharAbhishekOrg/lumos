/*
 * Lumos - protocol/gen/java / Generated per-class route, mesh and queue rules.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-CONST-001, TRS-CONST-002, TRS-CONST-005, TRS-REP-002
 * ADRs: ADR-002, ADR-004
 * Threading: any
 * GENERATED - DO NOT EDIT. Generator: tools/constantsgen
 * Source register: protocol/constants/lumos_constants.json
 * Baseline: TRS v1.1 Sec. 23 / EDP v1.0 Sec. 4 (ADR-004)
 * constants_hash: sha256:e293aef55664b9aebf43b37121e2e9d328bf5081fcb644926b319276a4d34c77
 */
package com.lumos.protocol;

import java.util.Map;

/** Every message class's CR-013 routing rule, generated from the constants register. */
public final class MessageClassRoutes {

    private MessageClassRoutes() {
        throw new AssertionError("no instances");
    }

    /** Where a class may travel. */
    public enum Route {
        CONTROL,
        LOCAL,
        RELAY
    }

    /** What happens to a class's frame when no path exists. */
    public enum Queue {
        NONE,
        OUTBOX,
        LOCAL_OUTBOX
    }

    /**
     * One message class's routing rule.
     *
     * route is control (this link only, never forwarded), local (nearby paths only) or relay
     * (may also use the internet relay); mesh says whether a mesh relay may carry it (ADR-017);
     * queue is what happens with no path: outbox (persisted, any eligible path later),
     * local_outbox (persisted, nearby paths only) or none (dropped).
     *
     * @param route where it may travel
     * @param mesh whether a mesh relay may carry it
     * @param queue what happens with no path
     */
    public record Rule(Route route, boolean mesh, Queue queue) {}

    /** The rule for every class this protocol version defines. */
    public static final Map<MessageClass, Rule> RULES = Map.ofEntries(
            Map.entry(MessageClass.HELLO, new Rule(Route.CONTROL, false, Queue.NONE)),
            Map.entry(MessageClass.HELLO_ACK, new Rule(Route.CONTROL, false, Queue.NONE)),
            Map.entry(MessageClass.INTEREST_REQUEST, new Rule(Route.LOCAL, false, Queue.NONE)),
            Map.entry(MessageClass.INTEREST_RESPONSE, new Rule(Route.LOCAL, false, Queue.NONE)),
            Map.entry(MessageClass.PROFILE_PREVIEW, new Rule(Route.LOCAL, false, Queue.NONE)),
            Map.entry(MessageClass.PROFILE_FULL, new Rule(Route.LOCAL, false, Queue.LOCAL_OUTBOX)),
            Map.entry(MessageClass.RELAY_ROUTE, new Rule(Route.LOCAL, false, Queue.LOCAL_OUTBOX)),
            Map.entry(MessageClass.QR_RENDEZVOUS, new Rule(Route.CONTROL, false, Queue.NONE)),
            Map.entry(MessageClass.TEXT_MESSAGE, new Rule(Route.RELAY, true, Queue.OUTBOX)),
            Map.entry(MessageClass.DELIVERY_RECEIPT, new Rule(Route.RELAY, true, Queue.OUTBOX)),
            Map.entry(MessageClass.READ_RECEIPT, new Rule(Route.RELAY, true, Queue.OUTBOX)),
            Map.entry(MessageClass.TYPING, new Rule(Route.LOCAL, false, Queue.NONE)),
            Map.entry(MessageClass.OBJECT_META, new Rule(Route.LOCAL, true, Queue.LOCAL_OUTBOX)),
            Map.entry(MessageClass.OBJECT_CHUNK, new Rule(Route.LOCAL, true, Queue.LOCAL_OUTBOX)),
            Map.entry(MessageClass.OBJECT_ACK, new Rule(Route.LOCAL, true, Queue.LOCAL_OUTBOX)),
            Map.entry(MessageClass.OBJECT_CANCEL, new Rule(Route.LOCAL, true, Queue.LOCAL_OUTBOX)),
            Map.entry(MessageClass.VOICE_META, new Rule(Route.LOCAL, true, Queue.LOCAL_OUTBOX)),
            Map.entry(MessageClass.MESH_RELAY, new Rule(Route.CONTROL, false, Queue.NONE)),
            Map.entry(MessageClass.STORE_FORWARD, new Rule(Route.CONTROL, false, Queue.NONE)),
            Map.entry(MessageClass.VENUE_PACKAGE_HINT, new Rule(Route.LOCAL, false, Queue.NONE)),
            Map.entry(MessageClass.VENUE_ROOM_EVENT, new Rule(Route.LOCAL, false, Queue.NONE)),
            Map.entry(MessageClass.VOUCHER_TOKEN, new Rule(Route.LOCAL, false, Queue.NONE)),
            Map.entry(MessageClass.HEARTBEAT, new Rule(Route.CONTROL, false, Queue.NONE)),
            Map.entry(MessageClass.ERROR, new Rule(Route.CONTROL, false, Queue.NONE))
    );

    /**
     * Returns a class's routing rule.
     *
     * @param mc a message class
     * @return the rule, or null when this protocol version does not define the class;
     *     callers refuse to route it
     */
    public static Rule ruleOf(final MessageClass mc) {
        return RULES.get(mc);
    }
}
