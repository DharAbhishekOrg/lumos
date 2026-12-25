/*
 * Lumos - android-app/app / "Your code": what the show-code sheet says, second by second.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005, SRS-NFR-PRI-002
 * ADRs: ADR-019, ADR-020
 * Threading: main-safe (called on the main thread only; codes arrive there too)
 * Notes: WP-06 S11c2. Plain Java, so every rule is tested on each run; the
 * sheet only draws the View it is handed (unidirectional, immutable view
 * state). Opening asks MeetByCode for a code; the code is shown with a live
 * countdown to its replacement (its expiry, or the EID's epoch end) and a
 * fresh one is fetched when that moment comes, so the QR on screen always
 * carries the EID this phone's HELLO carries. When someone's phone is
 * accepted the sheet turns to "used" and the code is taken down. While
 * Visible Nearby is off there is no EID to show, so the sheet says so
 * instead of drawing a code nobody could use. Closing takes the code down.
 */

package com.lumos.app.nearby;

import com.lumos.app.ble.MeetByCode;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** The show-code sheet's state machine. */
public final class ShowCodePresenter {

    private static final long MILLIS_PER_SECOND = 1000L;
    private static final long SECONDS_PER_MINUTE = 60L;

    /** Where the sheet is. */
    public enum Phase {
        /** Asking for the first code. */
        MAKING,
        /** A code is on screen. */
        SHOWING,
        /** Someone's phone accepted the code. */
        USED,
        /** Visible Nearby is off: no EID, so no code. */
        NOT_VISIBLE
    }

    /** What the sheet shows now. */
    public static final class View {
        private final Phase phase;
        private final byte[] payload;
        private final long secondsLeft;

        View(final Phase phase, final byte[] payload, final long secondsLeft) {
            this.phase = phase;
            this.payload = payload == null ? null : payload.clone();
            this.secondsLeft = secondsLeft;
        }

        /** @return where the sheet is */
        public Phase phase() {
            return phase;
        }

        /** @return the QR payload to draw, or null when there is none */
        public byte[] payload() {
            return payload == null ? null : payload.clone();
        }

        /** @return whole seconds until the code is replaced (0 while it is being replaced) */
        public long secondsLeft() {
            return secondsLeft;
        }

        /** @return the countdown as minutes and seconds, "2:41" */
        public String countdown() {
            return clock(secondsLeft);
        }
    }

    /** Where codes come from: MeetByCode, delivering on the main thread. */
    public interface Codes {
        /**
         * @param done the code, or empty while Visible Nearby is off
         */
        void make(Consumer<Optional<MeetByCode.Shown>> done);

        /** Takes the code down. */
        void stop();
    }

    private final Codes codes;
    private final LongSupplier clock;
    private final Consumer<View> render;
    private Phase phase = Phase.MAKING;
    private MeetByCode.Shown current;
    private boolean open;
    private boolean asking;

    /**
     * @param codes where codes come from
     * @param clock the millisecond clock
     * @param render draws a view
     */
    public ShowCodePresenter(final Codes codes, final LongSupplier clock, final Consumer<View> render) {
        this.codes = codes;
        this.clock = clock;
        this.render = render;
    }

    /** The sheet opened: ask for a code. */
    public void open() {
        open = true;
        phase = Phase.MAKING;
        current = null;
        draw();
        ask();
    }

    /** Once a second while open: the countdown, and a fresh code when this one's time is up. */
    public void tick() {
        if (!open || phase != Phase.SHOWING) {
            return;
        }
        if (clock.getAsLong() >= current.replaceAtMillis()) {
            ask();
        }
        draw();
    }

    /** Someone's phone accepted the code. */
    public void shownTo() {
        if (!open || phase != Phase.SHOWING) {
            return;
        }
        phase = Phase.USED;
        current = null;
        codes.stop();
        draw();
    }

    /** The sheet closed: the code comes down. */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        codes.stop();
    }

    /**
     * @param seconds whole seconds
     * @return minutes and two-digit seconds, "2:41"
     */
    public static String clock(final long seconds) {
        final long whole = Math.max(0, seconds);
        return String.format(Locale.ROOT, "%d:%02d", whole / SECONDS_PER_MINUTE, whole % SECONDS_PER_MINUTE);
    }

    private void ask() {
        if (asking) {
            return;
        }
        asking = true;
        codes.make(code -> {
            asking = false;
            if (!open || phase == Phase.USED) {
                codes.stop();
                return;
            }
            current = code.orElse(null);
            phase = current == null ? Phase.NOT_VISIBLE : Phase.SHOWING;
            draw();
        });
    }

    private void draw() {
        final long left = current == null
                ? 0
                : Math.max(
                        0,
                        Math.floorDiv(
                                current.replaceAtMillis() - clock.getAsLong() + MILLIS_PER_SECOND - 1,
                                MILLIS_PER_SECOND));
        render.accept(new View(phase, current == null ? null : current.payload(), left));
    }
}
