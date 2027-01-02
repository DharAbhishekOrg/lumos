/*
 * Lumos - android-app/app / Tests: chat between matched phones over the nearby consent link, beside the relay.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-004, SRS-TRN-005, SRS-TRN-006, SRS-TRN-007, TRS-TRN-010, SRS-MAT-006, TRS-TST-001
 * ADRs: ADR-004, ADR-016
 * Threading: test-only
 * Notes: Two phones as the app composes them: a ConsentDesk with
 * NearbyRoutes and NearbyChat attached, over a real RelayDevice (chat store,
 * sessions, relay client against the fake relay). The stand-in consent link
 * behaves as the discovery engine does: one item per person at a time, an
 * item written only when pumped, unreachable while the person is away, and
 * it carries the message id in the sealed header. The relay is used for what
 * still needs it - registration and the first session's prekeys - and then
 * the scenes check that text and its receipts cross nearby without a relay
 * pass, that one message over both paths shows once, that a person out of
 * range leaves it for the relay, and that a failing link is not hammered.
 */

package com.lumos.app.relay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.Fixtures;
import com.lumos.app.chat.ChatRecords;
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
import com.lumos.protocol.chat.DeliveryMachine;
import com.lumos.protocol.chat.RemoteText;
import com.lumos.protocol.transport.PeerRoute;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Nearby text, end to end on the JVM. */
public class NearbyChatTest {

    private static final long NOW = 1_755_561_600_000L;
    private static final int TEXT = MessageClass.TEXT_MESSAGE.code();
    /** Sightings spaced wider than any backoff before the breaker opens (2 s). */
    private static final long BETWEEN_SIGHTINGS_MS = 2_000L;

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

    private record Item(int messageClass, byte[] messageId, byte[] payload) {}

    /** One phone as the app composes it, with its stand-in consent link. */
    private final class Phone {
        final String me;
        final RelayDevice device;
        final ConsentDesk desk;
        final RouteBook routes = new RouteBook();
        final List<Integer> written = new ArrayList<>();
        int attempts;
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
            desk.attachChat(new NearbyChat(
                    Runnable::run,
                    Runnable::run,
                    () -> device.chat,
                    clock::nowUtcMillis,
                    () -> 0,
                    desk::sendChat,
                    routes));
        }

        private boolean carry(final String to, final int messageClass, final byte[] messageId, final byte[] payload) {
            attempts++;
            if (away || waiting != null) {
                desk.unreachable(to, messageClass);
                return true;
            }
            waiting = new Item(messageClass, messageId, payload);
            return true;
        }

        boolean pump() {
            final Item item = waiting;
            if (item == null) {
                return false;
            }
            waiting = null;
            written.add(item.messageClass());
            // As discovery does: the frame's authenticated HELLO names the sender's identity key.
            other.desk.identified(me, device.edPub);
            other.desk.received(me, item.messageClass(), item.messageId(), item.payload(), NOW);
            desk.delivered(other.me, item.messageClass());
            return true;
        }

        long written(final int messageClass) {
            return written.stream().filter(c -> c == messageClass).count();
        }

        List<ChatRecords.Message> messages(final byte[] matchId) throws Exception {
            return device.chat.messages(matchId);
        }
    }

    private static void pumpAll(final Phone a, final Phone b) {
        boolean moved = true;
        while (moved) {
            moved = a.pump() | b.pump();
        }
    }

    private static void seeEachOther(final Phone a, final Phone b) {
        a.desk.seen(b.me);
        b.desk.seen(a.me);
        pumpAll(a, b);
    }

    /** Match, swap routes, and start the session (the relay is needed once, for prekeys). */
    private byte[] conversation(final Phone asha, final Phone ravi) throws Exception {
        asha.device.sync.run();
        ravi.device.sync.run();
        asha.desk.interested(ravi.me, NOW);
        pumpAll(asha, ravi);
        ravi.desk.interested(asha.me, NOW + 1);
        pumpAll(asha, ravi);
        final ConsentDesk.Moment moment = ravi.desk.snapshot().moment();
        assertNotNull(moment);
        final byte[] matchId = Hex.decode(moment.matchIdHex(), LumosConstants.MATCH_ID_LEN_DEFAULT);
        // The match itself pins each conversation to the other's identity key
        // (found 2027-01-02: nothing did, so Matches stayed empty after a match).
        assertArrayEquals(
                ravi.device.edPub, asha.device.chat.peerIdentity(matchId).orElseThrow());
        assertArrayEquals(
                asha.device.edPub, ravi.device.chat.peerIdentity(matchId).orElseThrow());
        asha.device.sync.run();
        ravi.device.sync.run();
        assertTrue(asha.device.sessions.start(matchId, ravi.device.edPub));
        return matchId;
    }

    private static void say(final Phone p, final byte[] matchId, final String text) throws Exception {
        p.device.chat.send(
                matchId, new RemoteText.TextEvent(TextEventKind.TEXT, null, text.getBytes(StandardCharsets.UTF_8)));
    }

    private Phone[] pair() throws Exception {
        final Phone asha = new Phone(0x11);
        final Phone ravi = new Phone(0x22);
        asha.other = ravi;
        ravi.other = asha;
        return new Phone[] {asha, ravi};
    }

    @Test
    void textAndItsReceiptCrossNearbyWithNoRelayPass() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        final byte[] matchId = conversation(asha, ravi);

        say(asha, matchId, "Coffee at the counter?");
        seeEachOther(asha, ravi);

        assertEquals(1, asha.written(TEXT), "the text went over the consent link");
        assertEquals(1, ravi.messages(matchId).size(), "Ravi sees it with no relay pass");
        assertEquals(
                "Coffee at the counter?",
                new String(ravi.messages(matchId).get(0).body(), StandardCharsets.UTF_8));
        assertTrue(
                asha.device.chat.pendingOutbox().isEmpty(),
                "delivered nearby, so accepted: nothing left for the relay");

        assertTrue(asha.routes.here(matchId), "the conversation can say Here now");
        seeEachOther(asha, ravi);
        assertEquals(
                DeliveryMachine.State.DELIVERED,
                asha.messages(matchId).get(0).state(),
                "Ravi's delivery receipt came back over the link too");
    }

    @Test
    void hereNowIsTheOrchestratorsRouteAndEndsWhenTheCardGoesOrVisibleNearbyGoesOff() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        final byte[] matchId = conversation(asha, ravi);
        assertTrue(asha.routes.here(matchId), "the match itself showed them reachable on the link");
        assertEquals(PeerRoute.State.LOCAL_ACTIVE, asha.routes.stateOf(matchId));
        asha.desk.present(Set.of(ravi.me));
        assertTrue(asha.routes.here(matchId), "still on a card: still here");
        asha.desk.present(Set.of());
        assertFalse(asha.routes.here(matchId), "their card left the feed: the link is gone");
        asha.desk.seen(ravi.me);
        assertTrue(asha.routes.here(matchId), "seen again: here again");
        asha.desk.clear();
        assertFalse(asha.routes.here(matchId), "Visible Nearby off: nobody is near");
        assertFalse(asha.routes.here(new byte[matchId.length]), "another conversation was never seen");
    }

    @Test
    void oneMessageOverBothPathsShowsOnce() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        final byte[] matchId = conversation(asha, ravi);

        say(asha, matchId, "Here");
        asha.desk.seen(ravi.me); // in flight on the link, not yet written
        assertEquals(1, asha.device.sync.run().sent(), "the relay pass sends the same message too");
        pumpAll(asha, ravi);
        assertEquals(1, ravi.messages(matchId).size());
        assertEquals(0, ravi.device.sync.run().shown(), "the relay copy is the same message: not shown again");
        assertEquals(1, ravi.messages(matchId).size());
    }

    @Test
    void aPersonOutOfRangeLeavesTheMessageForTheRelay() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        final byte[] matchId = conversation(asha, ravi);

        asha.away = true;
        say(asha, matchId, "Are you still here?");
        asha.desk.seen(ravi.me);
        assertEquals(0, asha.written(TEXT));
        assertEquals(1, asha.device.chat.pendingOutbox().size(), "not lost: still waiting");
        assertEquals(1, asha.device.sync.run().sent(), "the relay carries it");
        assertEquals(1, ravi.device.sync.run().shown());
    }

    @Test
    void aFailingLinkIsNotHammeredAndIsTriedAgainLater() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        final byte[] matchId = conversation(asha, ravi);

        asha.away = true;
        say(asha, matchId, "Hello?");
        final int before = asha.attempts;
        asha.desk.seen(ravi.me);
        assertEquals(1, asha.attempts - before);
        asha.desk.seen(ravi.me);
        assertEquals(1, asha.attempts - before, "a sighting within the jittered backoff sends nothing");
        for (int i = 0; i < 10; i++) {
            clock.advance(BETWEEN_SIGHTINGS_MS);
            asha.desk.seen(ravi.me);
        }
        assertEquals(
                LumosConstants.CIRCUIT_BREAKER_OPEN_AFTER_FAILS,
                asha.attempts - before,
                "three failures open the link's breaker; the later sightings send nothing");

        asha.away = false;
        clock.advance(LumosConstants.CIRCUIT_BREAKER_HALF_OPEN_AFTER_SEC * 1000L);
        asha.desk.seen(ravi.me); // the probe slot is taken; the 4th attempt's backoff still applies
        clock.advance(BETWEEN_SIGHTINGS_MS * 2);
        asha.desk.seen(ravi.me);
        pumpAll(asha, ravi);
        assertEquals(1, ravi.messages(matchId).size(), "after the breaker's window one probe goes, and lands");
    }
}
