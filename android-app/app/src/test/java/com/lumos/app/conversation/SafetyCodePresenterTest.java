/*
 * Lumos - android-app/app / The safety-code sheet's rules.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, TRS-UX-005
 * ADRs: ADR-005, ADR-019
 * Threading: test
 * Notes: WP-06 S11d2b. The iPhone's SafetyCodeModelTests are the twin.
 */

package com.lumos.app.conversation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.app.chat.SafetyCodes;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

final class SafetyCodePresenterTest {

    private static final long T0 = 1_766_000_000_000L;
    private static final long LIFE_MS = 180_000L;

    /** The store-backed half, answered by hand. */
    private static final class Codes implements SafetyCodePresenter.Codes {
        final List<Consumer<Optional<SafetyCodes.Shown>>> makes = new ArrayList<>();
        final List<byte[]> scanned = new ArrayList<>();
        final List<Consumer<SafetyCodes.Outcome>> answers = new ArrayList<>();

        @Override
        public void make(final Consumer<Optional<SafetyCodes.Shown>> done) {
            makes.add(done);
        }

        @Override
        public void scan(final byte[] payload, final Consumer<SafetyCodes.Outcome> done) {
            scanned.add(payload);
            answers.add(done);
        }
    }

    private final Codes codes = new Codes();
    private final List<SafetyCodePresenter.View> drawn = new ArrayList<>();
    private long now = T0;
    private final SafetyCodePresenter sheet = new SafetyCodePresenter(codes, () -> now, drawn::add);

    private SafetyCodePresenter.View last() {
        return drawn.get(drawn.size() - 1);
    }

    private static SafetyCodes.Shown shown(final int fill, final long expiresAt) {
        final byte[] payload = new byte[42];
        java.util.Arrays.fill(payload, (byte) fill);
        return new SafetyCodes.Shown(payload, expiresAt);
    }

    @Test
    void showMakesACodeCountsDownAndMakesAFreshOneWhenItRunsOut() {
        sheet.open(SafetyCodePresenter.Tab.SHOW, false);
        assertEquals(SafetyCodePresenter.Phase.MAKING, last().phase());
        codes.makes.get(0).accept(Optional.of(shown(1, T0 + LIFE_MS)));
        assertEquals(SafetyCodePresenter.Phase.SHOWING, last().phase());
        assertEquals(180, last().secondsLeft());
        assertEquals("3:00", last().countdown());
        now += 179_500L;
        sheet.tick();
        assertEquals("0:01", last().countdown());
        now += 500L;
        sheet.tick();
        sheet.tick();
        assertEquals(2, codes.makes.size(), "one fresh code, however many ticks");
        codes.makes.get(1).accept(Optional.of(shown(2, now + LIFE_MS)));
        assertArrayEquals(shown(2, 0).payload(), last().payload());
    }

    @Test
    void aChatWithNoPinnedIdentityHasNoCode() {
        sheet.open(SafetyCodePresenter.Tab.SHOW, false);
        codes.makes.get(0).accept(Optional.empty());
        assertEquals(SafetyCodePresenter.Phase.UNAVAILABLE, last().phase());
        assertNull(last().payload());
    }

    @Test
    void scanAsksForTheCameraOnlyWhenNeededAndANoPointsToSettings() {
        sheet.open(SafetyCodePresenter.Tab.SCAN, false);
        assertEquals(SafetyCodePresenter.Phase.CAMERA_NEEDED, last().phase());
        assertFalse(last().cameraOn());
        sheet.cameraAnswered(false);
        assertEquals(SafetyCodePresenter.Phase.CAMERA_OFF, last().phase());
        sheet.cameraAnswered(true);
        assertEquals(SafetyCodePresenter.Phase.LOOKING, last().phase());
        assertTrue(last().cameraOn());
        sheet.cameraUnavailable();
        assertEquals(SafetyCodePresenter.Phase.NO_CAMERA, last().phase());
    }

    @Test
    void aMatchSaysVerifiedAndAMismatchSaysSoWithTryAgain() {
        sheet.open(SafetyCodePresenter.Tab.SCAN, true);
        sheet.read(new byte[] {1, 2, 3});
        assertEquals(SafetyCodePresenter.Phase.CHECKING, last().phase());
        assertTrue(last().cameraOn());
        assertFalse(last().reading());
        sheet.read(new byte[] {4});
        assertEquals(1, codes.scanned.size(), "one code checked at a time");
        codes.answers.get(0).accept(SafetyCodes.Outcome.MISMATCH);
        assertEquals(SafetyCodePresenter.Phase.MISMATCH, last().phase());
        sheet.retry();
        sheet.read(new byte[] {1, 2, 3});
        assertEquals(2, codes.scanned.size(), "after Try again the same code is read afresh");
        codes.answers.get(1).accept(SafetyCodes.Outcome.MATCH);
        assertEquals(SafetyCodePresenter.Phase.VERIFIED, last().phase());
        assertFalse(last().cameraOn(), "the camera stops once Verified");
    }

    @Test
    void anotherQrOrAnExpiredCodeOnlyChangesTheHintAndIsNotReadAgain() {
        sheet.open(SafetyCodePresenter.Tab.SCAN, true);
        sheet.read(new byte[] {9});
        codes.answers.get(0).accept(SafetyCodes.Outcome.NOT_A_SAFETY_CODE);
        assertEquals(SafetyCodePresenter.Phase.LOOKING, last().phase());
        assertEquals(SafetyCodePresenter.Hint.NOT_A_SAFETY_CODE, last().hint());
        sheet.read(new byte[] {9});
        assertEquals(1, codes.scanned.size());
        sheet.read(new byte[] {8});
        codes.answers.get(1).accept(SafetyCodes.Outcome.EXPIRED);
        assertEquals(SafetyCodePresenter.Hint.RAN_OUT, last().hint());
    }

    @Test
    void theTabsKeepTheirOwnStateAndCodesAreReadOnlyOnScan() {
        sheet.open(SafetyCodePresenter.Tab.SHOW, true);
        codes.makes.get(0).accept(Optional.of(shown(1, T0 + LIFE_MS)));
        sheet.read(new byte[] {1});
        assertTrue(codes.scanned.isEmpty(), "nothing is read while showing");
        sheet.switchTo(SafetyCodePresenter.Tab.SCAN);
        assertEquals(SafetyCodePresenter.Phase.LOOKING, last().phase());
        assertNull(last().payload());
        sheet.switchTo(SafetyCodePresenter.Tab.SHOW);
        assertEquals(SafetyCodePresenter.Phase.SHOWING, last().phase());
        sheet.close();
        final int before = drawn.size();
        sheet.tick();
        sheet.read(new byte[] {1});
        assertEquals(before, drawn.size(), "nothing after close");
    }
}
