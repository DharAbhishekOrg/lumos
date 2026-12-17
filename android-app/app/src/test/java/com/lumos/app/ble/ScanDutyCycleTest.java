/*
 * Lumos - android-app/app / The register duty cycle, executed on virtual time.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NBY-005, SRS-NFR-BAT-001, SRS-NFR-BAT-004, TRS-AND-005, TRS-TST-001, SRS-NFR-ENV-007,
 *             TRS-ENV-006
 * ADRs: ADR-002
 * Threading: test-only
 * Notes: Battery discipline as an executed property: the cycle alternates
 * exactly on the register windows, both calibrated profiles sit inside their
 * own duty bounds, and a refusing radio stops the cycle with its typed state
 * instead of hot-looping - a day of cycling costs one advanceTo call.
 * S7i adds the saving pace: only the off-window stretches, to the register's
 * lower duty bound; the pace is asked at every on-window, a change is
 * reported once, and a pace with no answer counts as saving.
 */

package com.lumos.app.ble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.protocol.LumosConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** ScanDutyCycle, held to the register windows. */
final class ScanDutyCycleTest {

    /** Records start/stop transitions and can inject failures. */
    private static final class FakeScanner implements BleScanner {
        private final List<String> transitions = new ArrayList<>();
        private Listener listener;

        @Override
        public void start(final Listener l) {
            transitions.add("start");
            listener = l;
        }

        @Override
        public void stop() {
            transitions.add("stop");
        }
    }

    private final FakeScanner scanner = new FakeScanner();
    private final FakeScheduler scheduler = new FakeScheduler();

    private static final class SilentListener implements BleScanner.Listener {
        private BlePermissions.ScanFailure failure;

        @Override
        public void onSighting(final ScanSighting sighting) {
            // Not under test here.
        }

        @Override
        public void onScanFailed(final BlePermissions.ScanFailure state) {
            failure = state;
        }
    }

    @Test
    void bothProfilesSitInsideTheirOwnDutyBounds() {
        for (final ScanDutyCycle.Mode mode : ScanDutyCycle.Mode.values()) {
            final int duty = mode.dutyPct();
            assertTrue(
                    duty >= mode.dutyMinPct() && duty <= mode.dutyMaxPct(),
                    mode + " windows imply " + duty + "% duty, outside its register bounds");
        }
    }

    @Test
    void theCycleAlternatesOnTheRegisterWindows() {
        final ScanDutyCycle cycle = new ScanDutyCycle(scanner, scheduler, ScanDutyCycle.Mode.FOREGROUND);
        cycle.start(new SilentListener());
        assertTrue(cycle.scanning(), "the cycle opens scanning");
        assertEquals(List.of("start"), scanner.transitions);

        scheduler.advanceBy(ScanDutyCycle.Mode.FOREGROUND.onMillis());
        assertFalse(cycle.scanning(), "the on window ends on time");
        assertEquals(List.of("start", "stop"), scanner.transitions);

        scheduler.advanceBy(ScanDutyCycle.Mode.FOREGROUND.offMillis());
        assertTrue(cycle.scanning(), "the off window ends on time");
        assertEquals(List.of("start", "stop", "start"), scanner.transitions);
    }

    @Test
    void sustainedCyclingMakesExactlyTheBudgetedWindows() {
        // SRS-NFR-BAT-001: the window count is the battery spend.
        final ScanDutyCycle.Mode mode = ScanDutyCycle.Mode.FOREGROUND;
        final ScanDutyCycle cycle = new ScanDutyCycle(scanner, scheduler, mode);
        cycle.start(new SilentListener());

        final int periods = 6;
        scheduler.advanceBy((long) periods * (mode.onMillis() + mode.offMillis()));
        final long starts = scanner.transitions.stream().filter("start"::equals).count();
        assertEquals(periods + 1, starts, "one scan window per period, never more");
        cycle.stop();
    }

    @Test
    void aScanFailureStopsTheCycleAndSurfacesTheTypedState() {
        final ScanDutyCycle cycle = new ScanDutyCycle(scanner, scheduler, ScanDutyCycle.Mode.VENUE);
        final SilentListener listener = new SilentListener();
        cycle.start(listener);
        scanner.listener.onScanFailed(BlePermissions.ScanFailure.SCANNING_TOO_FREQUENTLY);

        assertEquals(BlePermissions.ScanFailure.SCANNING_TOO_FREQUENTLY, listener.failure);
        assertFalse(cycle.scanning(), "a refusing radio must not be hot-looped");
        final int transitions = scanner.transitions.size();
        scheduler.advanceBy(45_000);
        assertEquals(transitions, scanner.transitions.size(), "the cycle stays stopped");
    }

    @Test
    void stopIsIdempotentAndCancelsTheNextPhase() {
        final ScanDutyCycle cycle = new ScanDutyCycle(scanner, scheduler, ScanDutyCycle.Mode.FOREGROUND);
        cycle.start(new SilentListener());
        cycle.stop();
        cycle.stop();
        scheduler.advanceBy(45_000);
        assertEquals(List.of("start", "stop"), scanner.transitions, "no phase may fire after stop");
    }

    @Test
    void savingKeepsTheOnWindowAndStretchesTheOffWindowToTheRegisterFloor() {
        final ScanDutyCycle.Mode saving = ScanDutyCycle.Mode.SAVING;
        assertEquals(ScanDutyCycle.Mode.FOREGROUND.onMillis(), saving.onMillis(), "a window still finds people");
        assertEquals(LumosConstants.SCAN_WINDOW_FG_MS_DUTY_MIN_PCT, saving.dutyPct(), "exactly the register floor");
        assertTrue(saving.offMillis() > ScanDutyCycle.Mode.FOREGROUND.offMillis(), "saving waits longer");
    }

    @Test
    void thePaceIsAskedAtEveryOnWindowAndAChangeIsReportedOnce() {
        final AtomicReference<ScanDutyCycle.Mode> pace = new AtomicReference<>(ScanDutyCycle.Mode.FOREGROUND);
        final List<ScanDutyCycle.Mode> reported = new ArrayList<>();
        final ScanDutyCycle cycle = new ScanDutyCycle(scanner, scheduler, pace::get, reported::add);
        cycle.start(new SilentListener());
        assertEquals(ScanDutyCycle.Mode.FOREGROUND, cycle.mode());

        pace.set(ScanDutyCycle.Mode.SAVING);
        scheduler.advanceBy(ScanDutyCycle.Mode.FOREGROUND.onMillis() + ScanDutyCycle.Mode.FOREGROUND.offMillis());
        assertEquals(ScanDutyCycle.Mode.SAVING, cycle.mode(), "the next window runs at the saving pace");
        assertEquals(List.of(ScanDutyCycle.Mode.SAVING), reported);

        final int starts =
                (int) scanner.transitions.stream().filter("start"::equals).count();
        scheduler.advanceBy(ScanDutyCycle.Mode.SAVING.onMillis() + ScanDutyCycle.Mode.FOREGROUND.offMillis());
        assertEquals(
                starts,
                scanner.transitions.stream().filter("start"::equals).count(),
                "the off-window is the saving one, not the foreground one");
        scheduler.advanceBy(ScanDutyCycle.Mode.SAVING.offMillis() - ScanDutyCycle.Mode.FOREGROUND.offMillis());
        assertEquals(List.of(ScanDutyCycle.Mode.SAVING), reported, "no repeat report while the pace holds");

        pace.set(ScanDutyCycle.Mode.FOREGROUND);
        scheduler.advanceBy(ScanDutyCycle.Mode.SAVING.onMillis() + ScanDutyCycle.Mode.SAVING.offMillis());
        assertEquals(List.of(ScanDutyCycle.Mode.SAVING, ScanDutyCycle.Mode.FOREGROUND), reported, "back to normal");
        cycle.stop();
    }

    @Test
    void aPaceWithNoAnswerCountsAsSavingNeverFaster() {
        final ScanDutyCycle cycle = new ScanDutyCycle(scanner, scheduler, () -> null, changed -> {});
        cycle.start(new SilentListener());
        assertEquals(ScanDutyCycle.Mode.SAVING, cycle.mode());
        cycle.stop();
    }

    /** A ladder that records what the cycle tells it and answers a fixed window. */
    private static final class RecordingLadder implements ScanDutyCycle.Ladder {
        private final List<Integer> cycles = new ArrayList<>();
        private int answer;

        @Override
        public int onMillis(final ScanDutyCycle.Mode mode) {
            return answer;
        }

        @Override
        public void cycleCompleted(final int sightings) {
            cycles.add(sightings);
        }
    }

    @Test
    void eachFinishedCycleReportsItsSightingsToTheLadder() {
        // S7j (TRS-ENV-003): the ladder learns how each window went.
        final ScanDutyCycle.Mode mode = ScanDutyCycle.Mode.FOREGROUND;
        final ScanDutyCycle cycle = new ScanDutyCycle(scanner, scheduler, mode);
        final RecordingLadder ladder = new RecordingLadder();
        ladder.answer = mode.onMillis();
        cycle.attachLadder(ladder);
        cycle.start(new SilentListener());
        scanner.listener.onSighting(null);
        scanner.listener.onSighting(null);
        scheduler.advanceBy(mode.onMillis() + mode.offMillis());
        scheduler.advanceBy(mode.onMillis());
        assertEquals(List.of(2, 0), ladder.cycles, "two sightings, then an empty window");
        cycle.stop();
    }

    @Test
    void theForegroundWindowTakesTheLaddersOnWindow() {
        final ScanDutyCycle.Mode mode = ScanDutyCycle.Mode.FOREGROUND;
        final ScanDutyCycle cycle = new ScanDutyCycle(scanner, scheduler, mode);
        final RecordingLadder ladder = new RecordingLadder();
        // A quarter longer than the base window: inside the duty ceiling.
        ladder.answer = mode.onMillis() + mode.onMillis() / 4;
        cycle.attachLadder(ladder);
        cycle.start(new SilentListener());
        scheduler.advanceBy(mode.onMillis());
        assertTrue(cycle.scanning(), "the longer window is still open when the base one would have closed");
        scheduler.advanceBy(ladder.answer - mode.onMillis());
        assertFalse(cycle.scanning(), "and closes exactly at the ladder's window");
        cycle.stop();
    }

    @Test
    void theLadderNeverAppliesAtTheSavingPace() {
        // Degradation never spends more radio.
        final ScanDutyCycle cycle =
                new ScanDutyCycle(scanner, scheduler, () -> ScanDutyCycle.Mode.SAVING, changed -> {});
        final RecordingLadder ladder = new RecordingLadder();
        ladder.answer = ScanDutyCycle.Mode.SAVING.onMillis() * 2;
        cycle.attachLadder(ladder);
        cycle.start(new SilentListener());
        scheduler.advanceBy(ScanDutyCycle.Mode.SAVING.onMillis());
        assertFalse(cycle.scanning(), "the saving on-window, not the ladder's");
        cycle.stop();
    }

    @Test
    void aLadderWindowPastTheDutyCeilingIsRefusedForTheBaseOne() {
        final ScanDutyCycle.Mode mode = ScanDutyCycle.Mode.FOREGROUND;
        final ScanDutyCycle cycle = new ScanDutyCycle(scanner, scheduler, mode);
        final RecordingLadder ladder = new RecordingLadder();
        // Ten off-windows long: far past duty_max_pct.
        ladder.answer = mode.offMillis() * 10;
        cycle.attachLadder(ladder);
        cycle.start(new SilentListener());
        scheduler.advanceBy(mode.onMillis());
        assertFalse(cycle.scanning(), "a window past duty_max_pct never runs; the base window is used");
        cycle.stop();
    }
}
