/*
 * Lumos - android-app/app / Tests: two phones' consent desks, from Interested to the match moment.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-MAT-002, SRS-MAT-004, SRS-MAT-008, SRS-NBY-009
 * ADRs: ADR-002, ADR-016
 * Threading: test-only
 * Notes: Two desks over two sealed stores and two real ledgers. The courier
 * stands in for the consent link: it hands each item to the other desk as
 * the engine would after opening it, and counts what crossed, so the tests
 * can say exactly what was sent. Previews are real PreviewBlob bytes.
 */

package com.lumos.app.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.Fixtures;
import com.lumos.app.profile.FieldValue;
import com.lumos.app.profile.LocalProfile;
import com.lumos.app.profile.PreviewBlob;
import com.lumos.app.profile.ProfileField;
import com.lumos.app.profile.ProfileFieldPolicy;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

final class ConsentDeskTest {

    private static final long NOW = 1_755_561_600_000L;

    private static String key(final int seed) {
        final byte[] id = new byte[LumosConstants.PEER_ID_LEN_DEFAULT];
        Arrays.fill(id, (byte) seed);
        final StringBuilder sb = new StringBuilder();
        for (final byte b : id) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    /** One phone: a store, a ledger, a desk, and what it sent. */
    private final class Phone {
        final String me;
        final Fixtures.Stack stack;
        final ConsentDesk desk;
        final List<Integer> sentClasses = new ArrayList<>();
        Phone other;
        boolean reachable = true;

        Phone(final int seed, final String name, final ProfileFieldPolicy.Audience bioAudience) throws Exception {
            me = key(seed);
            stack = Fixtures.openInMemory();
            open.add(stack);
            final byte[] id = new byte[LumosConstants.PEER_ID_LEN_DEFAULT];
            Arrays.fill(id, (byte) seed);
            final LocalProfile profile = LocalProfile.empty()
                    .with(ProfileField.ALIAS, FieldValue.stated(name))
                    .with(ProfileField.AGE_BAND, FieldValue.stated("25–34"))
                    .with(ProfileField.BIO, FieldValue.stated("Here for the jazz"));
            final ProfileFieldPolicy policy = ProfileFieldPolicy.privateByDefault()
                    .with(ProfileField.ALIAS, ProfileFieldPolicy.Audience.REQUESTER)
                    .with(ProfileField.AGE_BAND, ProfileFieldPolicy.Audience.REQUESTER)
                    .with(ProfileField.BIO, bioAudience);
            final byte[] preview = PreviewBlob.encode(profile, policy).blob();
            desk = new ConsentDesk(
                    new InterestLedger(stack.store(), new PersistedBudget(stack.store()), id),
                    () -> preview,
                    this::carry,
                    () -> {});
        }

        private boolean carry(final String to, final int messageClass, final byte[] messageId, final byte[] payload) {
            if (!reachable) {
                return false;
            }
            sentClasses.add(messageClass);
            other.desk.received(me, messageClass, payload, NOW);
            desk.delivered(to, messageClass);
            return true;
        }
    }

    private final List<Fixtures.Stack> open = new ArrayList<>();

    @AfterEach
    void close() throws Exception {
        for (final Fixtures.Stack s : open) {
            s.close();
        }
    }

    private Phone[] pair() throws Exception {
        final Phone asha = new Phone(0x11, "Asha", ProfileFieldPolicy.Audience.MATCH);
        final Phone ravi = new Phone(0x22, "Ravi", ProfileFieldPolicy.Audience.REQUESTER);
        asha.other = ravi;
        ravi.other = asha;
        return new Phone[] {asha, ravi};
    }

    @Test
    void aRequestCarriesOnlyWhatTheAskerShowsAndBothYesesMakeOneMoment() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];

        asha.desk.interested(ravi.me, NOW);
        assertEquals(List.of(MessageClass.INTEREST_REQUEST.code()), asha.sentClasses, "one request");
        assertEquals(ConsentDesk.Sent.DELIVERED, asha.desk.snapshot().sent().get(ravi.me));

        final List<ConsentDesk.Incoming> waiting = ravi.desk.snapshot().incoming();
        assertEquals(1, waiting.size());
        assertEquals("Asha", waiting.get(0).fields().get(ProfileField.ALIAS));
        assertEquals("25–34", waiting.get(0).fields().get(ProfileField.AGE_BAND));
        assertNull(
                waiting.get(0).fields().get(ProfileField.BIO),
                "her bio is for matches only, so it never crossed (SRS-MAT-002)");

        ravi.desk.interested(asha.me, NOW + 1);
        assertTrue(ravi.desk.snapshot().incoming().isEmpty());
        final ConsentDesk.Moment his = ravi.desk.snapshot().moment();
        final ConsentDesk.Moment hers = asha.desk.snapshot().moment();
        assertNotNull(his);
        assertNotNull(hers);
        assertEquals(his.matchIdHex(), hers.matchIdHex(), "one match, one identifier");
        assertEquals(his.token().colorName(), hers.token().colorName(), "both screens show the same token");
        assertEquals("Asha", his.name());
        assertTrue(asha.desk.snapshot().sent().isEmpty(), "a match is not a pending request");
        asha.desk.momentShown();
        assertNull(asha.desk.snapshot().moment());
    }

    @Test
    void notNowSendsNothingAndTheAskerSeesNoDifference() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        asha.desk.interested(ravi.me, NOW);
        ravi.desk.notNow(asha.me, NOW + 1);
        assertTrue(ravi.sentClasses.isEmpty(), "a decline transmits nothing (SRS-MAT-004)");
        assertTrue(ravi.desk.snapshot().incoming().isEmpty());
        assertEquals(
                ConsentDesk.Sent.DELIVERED,
                asha.desk.snapshot().sent().get(ravi.me),
                "Asha's screen is exactly as before");
        assertNull(asha.desk.snapshot().moment());
    }

    @Test
    void someoneWhoLeftIsUnreachableAndTheLimitIsCheckedFirst() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        asha.reachable = false;
        asha.desk.interested(ravi.me, NOW);
        assertEquals(ConsentDesk.Sent.UNREACHABLE, asha.desk.snapshot().sent().get(ravi.me));
        assertTrue(ravi.desk.snapshot().incoming().isEmpty());

        // The hourly limit refuses before any radio work.
        asha.reachable = true;
        final List<String> others = new ArrayList<>();
        for (int i = 0; i < LumosConstants.INTEREST_RATE_LIMIT_PER_HOUR_DEFAULT; i++) {
            others.add(key(0x40 + i));
        }
        final Phone sink = new Phone(0x7F, "Sink", ProfileFieldPolicy.Audience.MATCH);
        asha.other = sink;
        for (final String other : others) {
            asha.desk.interested(other, NOW + 10);
        }
        final int before = asha.sentClasses.size();
        asha.desk.interested(key(0x7E), NOW + 11);
        assertEquals(ConsentDesk.Sent.LIMITED, asha.desk.snapshot().sent().get(key(0x7E)));
        assertEquals(before, asha.sentClasses.size(), "a limited request sends nothing");
    }

    @Test
    void aRequestStaysWhileTheAskerIsStillOnACardAndAgesOutFromWhenTheyLeft() throws Exception {
        // The two-person journey's finding (2027-01-01): measured from receipt, a
        // request vanished after 90 s with the asker right there.
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        final long bound = LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT * 1000L;
        asha.desk.interested(ravi.me, NOW);
        ravi.desk.ageOut(NOW + bound + 1, Set.of(asha.me));
        assertEquals(1, ravi.desk.snapshot().incoming().size(), "she is still on a card: still there");
        ravi.desk.ageOut(NOW + 3 * bound, Set.of(asha.me));
        assertEquals(1, ravi.desk.snapshot().incoming().size(), "however long the answer takes");
        ravi.desk.ageOut(NOW + 4 * bound, Set.of());
        assertEquals(1, ravi.desk.snapshot().incoming().size(), "her card went only just now");
        ravi.desk.ageOut(NOW + 4 * bound + bound + 1, Set.of());
        assertTrue(ravi.desk.snapshot().incoming().isEmpty(), "gone for the bound: she has left");
    }

    @Test
    void aRequestAndAMatchMomentOutlastARadioPauseAndGoOnlyWithVisibleNearby() throws Exception {
        // The two-person journey's finding (2027-01-01): a screen-size change stops the
        // radio for a moment, and the request she sent vanished from his screen.
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        asha.desk.interested(ravi.me, NOW);
        ravi.desk.radioStopped();
        assertEquals(1, ravi.desk.snapshot().incoming().size(), "still waiting for his answer");
        ravi.desk.interested(asha.me, NOW + 1);
        assertNotNull(ravi.desk.snapshot().moment(), "his yes after the pause still matches");
        assertNotNull(asha.desk.snapshot().moment());
        ravi.desk.radioStopped();
        assertNotNull(ravi.desk.snapshot().moment(), "the moment still shows after a pause");
        ravi.desk.clear();
        assertNull(ravi.desk.snapshot().moment(), "Visible Nearby off: all of it goes");
        assertTrue(ravi.desk.snapshot().incoming().isEmpty());
    }

    @Test
    void waitingRequestsAgeOutAndVisibleNearbyOffForgetsEverything() throws Exception {
        final Phone[] p = pair();
        final Phone asha = p[0];
        final Phone ravi = p[1];
        asha.desk.interested(ravi.me, NOW);
        ravi.desk.ageOut(NOW + LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT * 1000L, Set.of());
        assertEquals(1, ravi.desk.snapshot().incoming().size(), "still inside the bound");
        ravi.desk.ageOut(NOW + LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT * 1000L + 1, Set.of());
        assertTrue(ravi.desk.snapshot().incoming().isEmpty(), "they have left");

        asha.desk.clear();
        assertTrue(asha.desk.snapshot().sent().isEmpty(), "nothing about anyone stays in memory");
    }

    @Test
    void aGarbledPreviewNeverReachesTheScreen() throws Exception {
        final Phone[] p = pair();
        final Phone ravi = p[1];
        ravi.desk.received(key(0x33), MessageClass.INTEREST_REQUEST.code(), new byte[] {9, 9, 9}, NOW);
        assertTrue(ravi.desk.snapshot().incoming().isEmpty());
    }
}
