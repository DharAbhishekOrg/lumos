/*
 * Lumos - android-app/app / Safety codes through two real chat stores, and the Verified mark.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002
 * ADRs: ADR-005, ADR-019
 * Threading: test
 * Notes: WP-06 S11d2b. The iPhone's SafetyCodesTests are the twin. Alice and
 * Bob each pin the other as a match does; Alice shows a code and Bob scans
 * it. A match marks only Bob's chat Verified; a code from someone else, a
 * changed code, an expired code or another QR does not. Re-pinning another
 * identity clears the mark; re-pinning the same one keeps it; a record stored
 * before the mark existed reads as not verified.
 */

package com.lumos.app.chat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.Fixtures;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.qr.SafetyCode;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

final class SafetyCodesTest {

    private static final long T0 = 1_766_000_000_000L;
    private static final byte[] MATCH = filled(0x4D, 16);

    private final Fixtures.TestClock clock = new Fixtures.TestClock(T0);
    private final java.util.List<AutoCloseable> open = new java.util.ArrayList<>();
    private final AtomicLong now = new AtomicLong(T0);

    @org.junit.jupiter.api.AfterEach
    void close() throws Exception {
        for (final AutoCloseable c : open) {
            c.close();
        }
    }

    private ChatTestDevice device() throws Exception {
        return new ChatTestDevice(new ChatTestDevice.Keys(), clock, open);
    }

    private static byte[] filled(final int b, final int n) {
        final byte[] out = new byte[n];
        Arrays.fill(out, (byte) b);
        return out;
    }

    private ChatTestDevice[] pinnedPair() throws Exception {
        final ChatTestDevice alice = device();
        final ChatTestDevice bob = device();
        alice.chat.acceptConversation(MATCH, bob.keys.edPub);
        bob.chat.acceptConversation(MATCH, alice.keys.edPub);
        return new ChatTestDevice[] {alice, bob};
    }

    private SafetyCodes codes(final ChatTestDevice d) {
        return new SafetyCodes(d.chat, new SecureRandom(), now::get);
    }

    @Test
    void aCodeShownByOneScansAsAMatchOnTheOtherAndMarksOnlyThatChatVerified() throws Exception {
        final ChatTestDevice[] p = pinnedPair();
        final SafetyCodes.Shown shown = codes(p[0]).show(MATCH).orElseThrow();
        assertEquals(SafetyCode.PAYLOAD_LEN, shown.payload().length);
        assertEquals(T0 + LumosConstants.QR_BOOTSTRAP_TTL_SEC_DEFAULT * 1000L, shown.expiresAtMillis());
        assertFalse(p[1].chat.checks().verified(MATCH));
        assertEquals(SafetyCodes.Outcome.MATCH, codes(p[1]).scan(MATCH, shown.payload()));
        assertTrue(p[1].chat.checks().verified(MATCH), "the scanning phone's chat is Verified");
        assertFalse(p[0].chat.checks().verified(MATCH), "the showing phone verifies by scanning back");
        assertArrayEquals(p[0].keys.edPub, p[1].chat.peerIdentity(MATCH).orElseThrow(), "the pinned identity is kept");
    }

    @Test
    void aFreshNonceMakesEveryCodeDifferent() throws Exception {
        final ChatTestDevice[] p = pinnedPair();
        assertFalse(Arrays.equals(
                codes(p[0]).show(MATCH).orElseThrow().payload(),
                codes(p[0]).show(MATCH).orElseThrow().payload()));
    }

    @Test
    void someoneInBetweenAChangedCodeAnExpiredCodeOrAnotherQrNeverVerify() throws Exception {
        final ChatTestDevice[] p = pinnedPair();
        final ChatTestDevice mallory = device();
        mallory.chat.acceptConversation(MATCH, p[1].keys.edPub);
        final byte[] fromMallory = codes(mallory).show(MATCH).orElseThrow().payload();
        assertEquals(SafetyCodes.Outcome.MISMATCH, codes(p[1]).scan(MATCH, fromMallory));

        final byte[] changed = codes(p[0]).show(MATCH).orElseThrow().payload();
        changed[2] ^= 1;
        assertEquals(SafetyCodes.Outcome.MISMATCH, codes(p[1]).scan(MATCH, changed));

        final byte[] old = codes(p[0]).show(MATCH).orElseThrow().payload();
        now.addAndGet(
                (LumosConstants.QR_BOOTSTRAP_TTL_SEC_DEFAULT + LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT + 1) * 1000L);
        assertEquals(SafetyCodes.Outcome.EXPIRED, codes(p[1]).scan(MATCH, old));

        assertEquals(
                SafetyCodes.Outcome.NOT_A_SAFETY_CODE,
                codes(p[1]).scan(MATCH, "https://example.com".getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        assertEquals(SafetyCodes.Outcome.NO_CONVERSATION, codes(p[1]).scan(filled(1, 16), old));
        assertFalse(p[1].chat.checks().verified(MATCH));
        assertTrue(codes(p[1]).show(filled(1, 16)).isEmpty());
    }

    @Test
    void reAcceptingTheSameIdentityKeepsTheMarkAndAnotherIdentityClearsIt() throws Exception {
        final ChatTestDevice[] p = pinnedPair();
        assertTrue(p[1].chat.checks().markVerified(MATCH));
        p[1].chat.acceptConversation(MATCH, p[0].keys.edPub);
        assertTrue(p[1].chat.checks().verified(MATCH), "same identity, mark kept");
        p[1].chat.acceptConversation(MATCH, filled(0x77, 32));
        assertFalse(p[1].chat.checks().verified(MATCH), "another identity, mark cleared");
        assertFalse(p[1].chat.checks().markVerified(filled(1, 16)), "no conversation, nothing marked");
    }

    @Test
    void aRecordStoredBeforeTheMarkReadsAsNotVerifiedAndAVerifiedOneRoundTrips() throws Exception {
        final MatchRecords.Conversation before = new MatchRecords.Conversation(MATCH, filled(0x22, 32));
        final byte[] oldBytes = before.encode();
        assertFalse(MatchRecords.Conversation.decode(oldBytes).verified());
        final byte[] verified = before.asVerified().encode();
        assertEquals(oldBytes.length + 1, verified.length, "one trailing byte, only when set");
        assertTrue(MatchRecords.Conversation.decode(verified).verified());
        final byte[] bad = Arrays.copyOf(verified, verified.length);
        bad[bad.length - 1] = 2;
        org.junit.jupiter.api.Assertions.assertThrows(
                com.lumos.app.store.StoreException.class, () -> MatchRecords.Conversation.decode(bad));
    }
}
