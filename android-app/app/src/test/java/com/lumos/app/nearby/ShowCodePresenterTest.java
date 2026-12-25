/*
 * Lumos - android-app/app / The show-code sheet's rules, second by second.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005
 * ADRs: ADR-019, ADR-020
 * Threading: test
 * Notes: WP-06 S11c2. The iPhone's ShowCodeModelTests are the twin.
 */

package com.lumos.app.nearby;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.lumos.app.ble.MeetByCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

final class ShowCodePresenterTest {

    private static final long T0 = 1_766_000_000_000L;

    /** Codes the test hands out by hand. */
    private static final class Codes implements ShowCodePresenter.Codes {
        final List<Consumer<Optional<MeetByCode.Shown>>> asked = new ArrayList<>();
        int stopped;

        @Override
        public void make(final Consumer<Optional<MeetByCode.Shown>> done) {
            asked.add(done);
        }

        @Override
        public void stop() {
            stopped++;
        }

        void give(final int fill, final long replaceAt) {
            asked.remove(0).accept(Optional.of(new MeetByCode.Shown(new byte[] {(byte) fill}, replaceAt)));
        }
    }

    private final Codes codes = new Codes();
    private final List<ShowCodePresenter.View> drawn = new ArrayList<>();
    private long now = T0;
    private final ShowCodePresenter sheet = new ShowCodePresenter(codes, () -> now, drawn::add);

    private ShowCodePresenter.View last() {
        return drawn.get(drawn.size() - 1);
    }

    @Test
    void openingAsksForACodeAndShowsItWithItsCountdown() {
        sheet.open();
        assertEquals(ShowCodePresenter.Phase.MAKING, last().phase());
        assertNull(last().payload());
        codes.give(7, T0 + 161_000);
        assertEquals(ShowCodePresenter.Phase.SHOWING, last().phase());
        assertArrayEquals(new byte[] {7}, last().payload());
        assertEquals("2:41", last().countdown());
        now += 1_500;
        sheet.tick();
        assertEquals("2:40", last().countdown(), "a partial second still counts as a second left");
    }

    @Test
    void whenTheCodesTimeIsUpAFreshOneReplacesItAndOnlyOneIsAskedFor() {
        sheet.open();
        codes.give(1, T0 + 10_000);
        now = T0 + 10_000;
        sheet.tick();
        sheet.tick();
        assertEquals(1, codes.asked.size(), "one request, however many ticks");
        assertEquals("0:00", last().countdown());
        codes.give(2, T0 + 190_000);
        assertArrayEquals(new byte[] {2}, last().payload());
        assertEquals("3:00", last().countdown());
    }

    @Test
    void whenSomeoneIsAcceptedTheCodeComesDownAndTheSheetSaysSo() {
        sheet.open();
        codes.give(1, T0 + 100_000);
        sheet.shownTo();
        assertEquals(ShowCodePresenter.Phase.USED, last().phase());
        assertNull(last().payload(), "no code left on screen");
        assertEquals(1, codes.stopped);
        now = T0 + 200_000;
        sheet.tick();
        assertEquals(0, codes.asked.size(), "no new code after it was used");
    }

    @Test
    void withVisibleNearbyOffTheSheetSaysSoInsteadOfACode() {
        sheet.open();
        codes.asked.remove(0).accept(Optional.empty());
        assertEquals(ShowCodePresenter.Phase.NOT_VISIBLE, last().phase());
        assertNull(last().payload());
    }

    @Test
    void closingTakesTheCodeDownAndALateCodeIsNotShown() {
        sheet.open();
        sheet.close();
        assertEquals(1, codes.stopped);
        final int before = drawn.size();
        codes.give(1, T0 + 100_000);
        assertEquals(before, drawn.size(), "nothing drawn after closing");
        assertEquals(2, codes.stopped, "the late code is taken down too");
    }

    @Test
    void theClockReadsMinutesAndTwoDigitSeconds() {
        assertEquals("0:00", ShowCodePresenter.clock(-3));
        assertEquals("0:09", ShowCodePresenter.clock(9));
        assertEquals("3:00", ShowCodePresenter.clock(180));
        assertEquals("10:05", ShowCodePresenter.clock(605));
    }
}
