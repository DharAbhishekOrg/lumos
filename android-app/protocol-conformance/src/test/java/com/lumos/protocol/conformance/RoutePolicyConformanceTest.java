/*
 * Lumos - android-app/protocol-conformance / The send-policy family, replayed on Java.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-001, TRS-TRN-011, SRS-TRN-004, SRS-TRN-009, SRS-MSH-005, TRS-TST-001
 * ADRs: ADR-004, ADR-017
 * Threading: test-only
 * Notes: Every row of the committed transport/route_policy.json recomputed
 * from this platform's generated table, plus the privacy invariant checked
 * over all 256 class codes on this platform: nothing but a relay-class frame
 * with LOCAL_ONLY clear passes the relay guard.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.MessageClassRoutes;
import com.lumos.protocol.transport.PeerRoute;
import com.lumos.protocol.transport.RoutePolicy;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** Holds the Java send policy to the committed golden vectors. */
public class RoutePolicyConformanceTest {

    private static final String FILE = "test-vectors/transport/route_policy.json";
    private static final int CLASS_CODES = 256;

    @Test
    void committedPolicyMatchesEveryRow() {
        final JsonObject root = Vectors.load(FILE);
        assertFalse(Vectors.arr(root, "classes").isEmpty(), "an empty table proves nothing");
        int defined = 0;
        for (final JsonElement e : Vectors.arr(root, "classes")) {
            final JsonObject c = Vectors.obj(e);
            final int code = Vectors.i(c, "code");
            final boolean isDefined = Vectors.b(c, "defined");
            assertEquals(isDefined, MessageClass.fromCode(code) != null, "class " + code + ": defined");
            if (isDefined) {
                defined++;
                assertEquals(Vectors.i(c, "required_flags"), RoutePolicy.requiredFlags(code), "class " + code);
            } else {
                assertEquals(RoutePolicy.UNDEFINED, RoutePolicy.requiredFlags(code), "class " + code);
            }
            final JsonObject plans = c.getAsJsonObject("plans");
            assertEquals(PeerRoute.Path.values().length, plans.size(), "class " + code + ": one plan per path");
            for (final PeerRoute.Path p : PeerRoute.Path.values()) {
                final String pathName = p.name().toLowerCase(Locale.ROOT);
                final RoutePolicy.Decision d = RoutePolicy.plan(code, p);
                final String at = "class " + code + " on " + pathName;
                assertEquals(Vectors.str(plans, pathName), d.action().name().toLowerCase(Locale.ROOT), at);
                if (d.action() == RoutePolicy.Action.REFUSE) {
                    assertEquals(Vectors.str(c, "refuse_code"), d.code(), at + ": code");
                }
            }
            for (final JsonElement f : Vectors.arr(c, "flag_checks")) {
                final JsonObject check = Vectors.obj(f);
                final int flags = Vectors.i(check, "flags");
                final String at = "class " + code + " flags " + flags;
                assertEquals(Vectors.b(check, "agree"), RoutePolicy.flagsAgree(code, flags), at + ": agree");
                assertEquals(Vectors.str(check, "relay_code"), RoutePolicy.relayAllowed(code, flags), at + ": relay");
            }
        }
        assertEquals(MessageClass.values().length, defined, "every defined class has a row");
    }

    @Test
    void onlyRelayClassFramesWithoutLocalOnlyPassTheRelayGuard() {
        final int[] combos = {
            0,
            LumosConstants.FRAME_FLAG_LOCAL_ONLY_DEFAULT,
            LumosConstants.FRAME_FLAG_RELAY_ELIGIBLE_DEFAULT,
            LumosConstants.FRAME_FLAG_LOCAL_ONLY_DEFAULT | LumosConstants.FRAME_FLAG_RELAY_ELIGIBLE_DEFAULT
        };
        for (int code = 0; code < CLASS_CODES; code++) {
            final MessageClass mc = MessageClass.fromCode(code);
            final boolean relayClass =
                    mc != null && MessageClassRoutes.ruleOf(mc).route() == MessageClassRoutes.Route.RELAY;
            for (final int flags : combos) {
                final boolean allowed = RoutePolicy.relayAllowed(code, flags).isEmpty();
                final boolean localOnly = (flags & LumosConstants.FRAME_FLAG_LOCAL_ONLY_DEFAULT) != 0;
                assertEquals(relayClass && !localOnly, allowed, "class " + code + " flags " + flags);
            }
            if (!relayClass) {
                assertTrue(
                        RoutePolicy.plan(code, PeerRoute.Path.RELAY).action() != RoutePolicy.Action.SEND,
                        "class " + code + " planned onto the relay");
            }
        }
    }
}
