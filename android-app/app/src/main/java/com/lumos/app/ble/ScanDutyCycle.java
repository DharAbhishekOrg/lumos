/*
 * Lumos - android-app/app / Bounded scan duty cycling from the register windows.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NBY-005, SRS-NFR-BAT-001, SRS-NFR-BAT-004, TRS-AND-005, SRS-NFR-ENV-007, TRS-ENV-006
 * ADRs: ADR-002
 * Threading: serial-executor
 * Notes: Continuous scanning is a battery requirement violation, not a
 * performance tweak: the register's SCAN_WINDOW_FG_MS (4 s on / 6 s off,
 * foreground) and SCAN_WINDOW_VENUE_MS (6 s on / 4 s off) are the calibrated
 * windows, and the duty percentage each implies is checked against the
 * register's own duty bounds at construction - a signed-config override that
 * violated its bounds would be refused here even if schema validation missed
 * it. Timing runs on the injected scheduler, so the whole cycle is scripted
 * in JVM tests; a scan failure stops the cycle and surfaces the typed state
 * (TRS-AND-005) instead of hot-looping against a refusing stack.
 *
 * WP-06 S7i (2026-12-17): the cycle is itself a BleScanner, so it wraps the
 * radio scanner and Nearby's discovery is unchanged; before this it was built
 * and tested but never in the scan path, which scanned continuously. The pace
 * is asked at the start of every on-window: SAVING, the first stage of the
 * staged degradation (SRS-NFR-ENV-007), keeps the foreground on-window and
 * stretches the off-window to the register's own lower duty bound
 * (duty_min_pct), so no new value is introduced. A pace with no answer
 * counts as SAVING (fail safe, never faster).
 *
 * WP-06 S7j (2026-12-17): the cycle counts each on-window's sightings and
 * reports the finished cycle to the rescan ladder (TRS-ENV-003), then takes
 * the ladder's on-window for the next foreground window. The ladder never
 * applies at the saving pace: degradation never spends more radio. A ladder
 * window that would pass the mode's duty ceiling is refused for the base one.
 */

package com.lumos.app.ble;

import com.lumos.protocol.LumosConstants;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Runs the on/off scan cycle for a discovery mode. */
public final class ScanDutyCycle implements BleScanner {

    /** The two calibrated scan profiles. */
    public enum Mode {
        /** Everyday foreground discovery: SCAN_WINDOW_FG_MS. */
        FOREGROUND(
                LumosConstants.SCAN_WINDOW_FG_MS_ON,
                LumosConstants.SCAN_WINDOW_FG_MS_OFF,
                LumosConstants.SCAN_WINDOW_FG_MS_DUTY_MIN_PCT,
                LumosConstants.SCAN_WINDOW_FG_MS_DUTY_MAX_PCT),
        /**
         * Saving: the foreground on-window, off long enough that the duty is
         * the register's lower bound (SRS-NFR-ENV-007's first stage).
         */
        SAVING(
                LumosConstants.SCAN_WINDOW_FG_MS_ON,
                // lumoslint:allow-literal - the percent scale, not a register value.
                LumosConstants.SCAN_WINDOW_FG_MS_ON
                        * (100 - LumosConstants.SCAN_WINDOW_FG_MS_DUTY_MIN_PCT)
                        / LumosConstants.SCAN_WINDOW_FG_MS_DUTY_MIN_PCT,
                LumosConstants.SCAN_WINDOW_FG_MS_DUTY_MIN_PCT,
                LumosConstants.SCAN_WINDOW_FG_MS_DUTY_MAX_PCT),
        /** Venue mode: SCAN_WINDOW_VENUE_MS, denser but still bounded. */
        VENUE(
                LumosConstants.SCAN_WINDOW_VENUE_MS_ON,
                LumosConstants.SCAN_WINDOW_VENUE_MS_OFF,
                0,
                LumosConstants.SCAN_WINDOW_VENUE_MS_DUTY_MAX_PCT);

        private final int onMillis;
        private final int offMillis;
        private final int dutyMinPct;
        private final int dutyMaxPct;

        Mode(final int onMillis, final int offMillis, final int dutyMinPct, final int dutyMaxPct) {
            this.onMillis = onMillis;
            this.offMillis = offMillis;
            this.dutyMinPct = dutyMinPct;
            this.dutyMaxPct = dutyMaxPct;
        }

        /** @return the scan-on window in milliseconds */
        public int onMillis() {
            return onMillis;
        }

        /** @return the scan-off window in milliseconds */
        public int offMillis() {
            return offMillis;
        }

        /** @return the duty percentage this mode's windows imply */
        public int dutyPct() {
            // lumoslint:allow-literal - the percent scale, not a register value.
            return 100 * onMillis / (onMillis + offMillis);
        }

        /** @return the register's lower duty bound; zero when unbounded below */
        public int dutyMinPct() {
            return dutyMinPct;
        }

        /** @return the register's upper duty bound */
        public int dutyMaxPct() {
            return dutyMaxPct;
        }
    }

    /** What the cycle tells and asks the rescan ladder (TRS-ENV-003, S7j). */
    public interface Ladder {
        /**
         * @param mode the base profile of the next window
         * @return the next on-window at the ladder's current step
         */
        int onMillis(Mode mode);

        /**
         * A cycle finished.
         *
         * @param sightings how many sightings its on-window delivered
         */
        void cycleCompleted(int sightings);
    }

    private final BleScanner scanner;
    private final TaskScheduler scheduler;
    private final Supplier<Mode> pace;
    private volatile Ladder ladder;
    // Counted on the radio's callback thread, read on the scheduler's.
    private final AtomicInteger sightingsInWindow = new AtomicInteger();
    private final Consumer<Mode> onPace;
    private volatile Mode mode;

    private BleScanner.Listener listener;
    private volatile TaskScheduler.Scheduled phaseHandle;
    // Volatile: a scan failure stops the cycle from the radio's callback thread.
    private volatile boolean running;
    private volatile boolean scanning;

    /**
     * @param scanner the scanning seam
     * @param scheduler the deferred-execution seam the windows run on
     * @param mode the calibrated profile
     * @throws IllegalStateException when the mode's windows violate the
     *     register's own duty bounds - fail at construction, not in the field
     */
    public ScanDutyCycle(final BleScanner scanner, final TaskScheduler scheduler, final Mode mode) {
        this(scanner, scheduler, () -> mode, changed -> {});
    }

    /**
     * A cycle whose pace is asked at the start of every on-window (S7i).
     *
     * @param scanner the scanning seam
     * @param scheduler the deferred-execution seam the windows run on
     * @param pace the mode for the next on-window; asked on the scheduler's thread
     * @param onPace told whenever the mode changes from the last window's
     * @throws IllegalStateException when any mode's windows violate the register's duty bounds
     */
    public ScanDutyCycle(
            final BleScanner scanner,
            final TaskScheduler scheduler,
            final Supplier<Mode> pace,
            final Consumer<Mode> onPace) {
        for (final Mode each : Mode.values()) {
            final int duty = each.dutyPct();
            if (duty < each.dutyMinPct() || duty > each.dutyMaxPct()) {
                throw new IllegalStateException("scan windows imply a duty cycle outside the register bounds");
            }
        }
        this.scanner = scanner;
        this.scheduler = scheduler;
        this.pace = pace;
        this.onPace = onPace;
        this.mode = askPace();
    }

    /**
     * Attaches the rescan ladder (S7j); the next cycle uses it.
     *
     * @param attached the ladder, or null for the base windows only
     */
    public void attachLadder(final Ladder attached) {
        ladder = attached;
    }

    /** @return the profile the current (or next) window runs */
    public Mode mode() {
        return mode;
    }

    /** @return whether the cycle is currently in a scan-on window */
    public boolean scanning() {
        return scanning;
    }

    /**
     * Starts cycling. Idempotent while running.
     *
     * @param sightings where sightings and failures go; a failure stops the
     *     cycle before it is delivered
     */
    @Override
    public void start(final BleScanner.Listener sightings) {
        if (running) {
            return;
        }
        running = true;
        listener = new BleScanner.Listener() {
            @Override
            public void onSighting(final ScanSighting sighting) {
                sightingsInWindow.incrementAndGet();
                sightings.onSighting(sighting);
            }

            @Override
            public void onScanFailed(final BlePermissions.ScanFailure state) {
                stop();
                sightings.onScanFailed(state);
            }
        };
        beginOnWindow();
    }

    /** Stops cycling and the radio scan; idempotent. */
    @Override
    public void stop() {
        running = false;
        if (phaseHandle != null) {
            phaseHandle.cancel();
            phaseHandle = null;
        }
        if (scanning) {
            scanning = false;
            scanner.stop();
        }
    }

    private void beginOnWindow() {
        if (!running) {
            return;
        }
        final Mode next = askPace();
        if (next != mode) {
            mode = next;
            onPace.accept(next);
        }
        scanning = true;
        sightingsInWindow.set(0);
        scanner.start(listener);
        phaseHandle = scheduler.schedule(this::beginOffWindow, onWindowMillis());
    }

    private Mode askPace() {
        final Mode asked = pace.get();
        return asked == null ? Mode.SAVING : asked;
    }

    /** The next on-window: the ladder's, at the foreground pace only, never past the ceiling. */
    private int onWindowMillis() {
        final Ladder attached = ladder;
        if (attached == null || mode != Mode.FOREGROUND) {
            return mode.onMillis();
        }
        final int on = attached.onMillis(mode);
        // lumoslint:allow-literal - the percent scale, not a register value.
        final boolean withinCeiling = on > 0 && 100 * on / (on + mode.offMillis()) <= mode.dutyMaxPct();
        return withinCeiling ? on : mode.onMillis();
    }

    private void beginOffWindow() {
        if (!running) {
            return;
        }
        scanning = false;
        scanner.stop();
        final Ladder attached = ladder;
        if (attached != null) {
            attached.cycleCompleted(sightingsInWindow.getAndSet(0));
        }
        phaseHandle = scheduler.schedule(this::beginOnWindow, mode.offMillis());
    }
}
