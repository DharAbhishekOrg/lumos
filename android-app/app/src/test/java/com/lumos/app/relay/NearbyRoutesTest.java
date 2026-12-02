/*
 * Lumos - android-app/app / Tests: the RELAY_ROUTE swap through two real consent desks, then chat over the relay.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-RMT-001, SRS-RMT-016, SRS-MAT-005, SRS-MAT-006, SRS-TRN-010, TRS-TST-001
 * ADRs: ADR-002, ADR-016
 * Threading: test-only
 * Notes: The composition the phones run: a ConsentDesk over a real interest
 * ledger, NearbyRoutes over a real RelayDevice's route exchange, and a
 * stand-in consent link that behaves as the discovery engine does - one item
 * per person at a time (a second is reported unreachable at once), an item
 * written only when pumped, and unreachable while the person is away. The
 * routes must cross after the match despite the accept still being queued
 * when the accepter first offers, must be offered again after a failed
 * attempt, must not repeat once delivered, and must leave both phones able
 * to chat over the relay alone.
 */

package com.lumos.app.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.Fixtures;
import com.lumos.app.match.ConsentDesk;
import com.lumos.app.match.InterestLedger;
import com.lumos.app.match.PersistedBudget;
import com.lumos.app.profile.FieldValue;
import com.lumos.app.profile.LocalProfile;
import com.lumos.app.profile.PreviewBlob;
import com.lumos.app.profile.ProfileField;
import com.lumos.app.profile.ProfileFieldPolicy;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.TextEventKind;
import com.lumos.protocol.chat.RemoteText;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The route swap the phones run, end to end on the JVM. */
public class NearbyRoutesTest {

    private static final long NOW = 1_755_561_600_000L;
    private static final int ROUTE = MessageClass.RELAY_ROUTE.code();

    private final Fixtures.TestClock clock = new Fixtures.TestClock(1_700_000_000_000L);
    private final FakeRelay relay = new FakeRelay(clock);
    private final List<AutoCloseable> open = new ArrayList<>();

    @AfterEach
    void closeAll() throws Exception {
        for (final AutoCloseable c : open) {
            c.close();
        }
    }

    private static byte[] peerId(final int seed) {
        final byte[] id = new byte[LumosConstants.PEER_ID_LEN_DEFAULT];
        Arrays.fill(id, (byte) seed);
        return id;
    }

    /** An item waiting on the stand-in consent link. */
    private record Item(int messageClass, byte[] messageId, byte[] payload) {}

    /** One phone: relay device, ledger, desk, route coordinator, and its consent link. */
    private final class Phone {
        final String me;
        final RelayDevice device;
        final ConsentDesk desk;
        final List<Integer> written = new ArrayList<>();
        Phone other;
        Item waiting;
        boolean away;

        Phone(final int seed) throws Exception {
            me = Hex.encode(peerId(seed));
            device = new RelayDevice(clock, relay, open);
            final byte[] preview = PreviewBlob.encode(
                            LocalProfile.empty().with(ProfileField.ALIAS, FieldValue.stated("P" + seed)),
                            ProfileFieldPolicy.privateByDefault()
                                    .with(ProfileField.ALIAS, ProfileFieldPolicy.Audience.REQUESTER))
                    .blob();
            desk = new ConsentDesk(
                    new InterestLedger(device.store, new PersistedBudget(device.store), peerId(seed)),
                    () -> preview,
                    this::carry,
                    () -> {});
            desk.attachRoutes(new NearbyRoutes(Runnable::run, Runnable::run, () -> device.exchange, desk::sendRoute));
        }

        /** The engine's sendConsent: one item per person, refused at once when busy or away. */
        private boolean carry(final String to, final int messageClass, final byte[] messageId, final byte[] payload) {
            if (away || waiting != null) {
                desk.unreachable(to, messageClass);
                return true;
            }
            waiting = new Item(messageClass, messageId, payload);
            return true;
        }

        /** The engine writes the waiting item to the other phone. */
        boolean pump() {
            final Item item = waiting;
            if (item == null) {
                return false;
            }
            waiting = null;
            written.add(item.messageClass());
            other.desk.received(me, item.messageClass(), item.messageId(), item.payload(), NOW);
            desk.delivered(other.me, item.messageClass());
            return true;
        }

        long routesWritten() {
            return written.stream().filter(c -> c == ROUTE).count();
        }
    }

    private Phone[] pair() throws Exception {
        final Phone asha = new Phone(0x11);
        final Phone ravi = new Phone(0x22);
        asha.other = ravi;
        ravi.other = asha;
        return new Phone[] {asha, ravi};
    }

    private static void pumpAll(final Phone a, final Phone b) {
        boolean moved = true;
        while (moved) {
            moved = a.pump() | b.pump();
        }
    }

    private static void register(final Phone... phones) throws Exception {
        for (final Phone p : phones) {
            p.device.sync.run();
        }
    }

    private static byte[] matched(final Phone a, final Phone b) throws Exception {
        a.desk.interested(b.me, NOW);
        pumpAll(a, b);
        b.desk.interested(a.me, NOW + 1);
        final ConsentDesk.Moment moment = b.desk.snapshot().moment();
        assertNotNull(moment, "the accept makes the match");
        return Hex.decode(moment.matchIdHex(), LumosConstants.MATCH_ID_LEN_DEFAULT);
    }

    @Test
    void theRoutesCrossAfterTheMatchAndTheyChatOverTheRelayAlone() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        register(asha, ravi);

        final byte[] matchId = matched(asha, ravi);
        // Ravi's accept is still waiting on the link, so his first offer was
        // refused as busy; it must go once the accept is written.
        assertEquals(0, ravi.routesWritten());
        pumpAll(asha, ravi);
        assertEquals(1, asha.routesWritten(), "Asha offers her route once she hears the accept");
        assertEquals(1, ravi.routesWritten(), "Ravi offers his once the link is free");

        asha.desk.seen(ravi.me);
        ravi.desk.seen(asha.me);
        pumpAll(asha, ravi);
        assertEquals(1, asha.routesWritten(), "a delivered route is not sent again");
        assertEquals(1, ravi.routesWritten());

        // The radio is gone: chat goes over the relay alone (SRS-RMT-018).
        asha.device.chat.acceptConversation(matchId, ravi.device.edPub);
        ravi.device.chat.acceptConversation(matchId, asha.device.edPub);
        register(asha, ravi);
        assertTrue(asha.device.sessions.start(matchId, ravi.device.edPub));
        asha.device.chat.send(
                matchId,
                new RemoteText.TextEvent(TextEventKind.TEXT, null, "Made it home".getBytes(StandardCharsets.UTF_8)));
        assertEquals(1, asha.device.sync.run().sent(), "the relay took it: Asha holds Ravi's route");
        assertEquals(1, ravi.device.sync.run().shown(), "Ravi sees it: the route crossed both ways");
    }

    @Test
    void aRouteThatCouldNotBeDeliveredIsOfferedAgainWhenThePersonIsBack() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        register(asha, ravi);
        matched(asha, ravi);
        pumpAll(asha, ravi);
        assertEquals(1, ravi.routesWritten());

        // Ravi re-registers (a new routing id, so a new route) while Asha is away.
        ravi.device.account.forget();
        register(ravi);
        ravi.away = true;
        ravi.desk.seen(asha.me);
        assertEquals(1, ravi.routesWritten(), "nothing can be written while she is away");

        ravi.away = false;
        ravi.desk.seen(asha.me);
        pumpAll(asha, ravi);
        assertEquals(2, ravi.routesWritten(), "the changed route goes when she is back");
    }

    @Test
    void noRouteIsOfferedBeforeThisPhoneIsRegisteredThenItIs() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        matched(asha, ravi);
        pumpAll(asha, ravi);
        assertEquals(0, asha.routesWritten(), "no registration yet, so no route to offer");
        assertEquals(0, ravi.routesWritten());

        register(asha, ravi);
        asha.desk.seen(ravi.me);
        ravi.desk.seen(asha.me);
        pumpAll(asha, ravi);
        assertEquals(1, asha.routesWritten());
        assertEquals(1, ravi.routesWritten());
    }

    @Test
    void anUnmatchedPersonOnACardIsNeverOfferedARoute() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        register(asha, ravi);
        asha.desk.interested(ravi.me, NOW);
        pumpAll(asha, ravi);
        asha.desk.seen(ravi.me);
        ravi.desk.seen(asha.me);
        pumpAll(asha, ravi);
        assertEquals(0, asha.routesWritten() + ravi.routesWritten(), "a request is not a match (SRS-MAT-006)");
    }
}
