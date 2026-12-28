/*
 * Lumos - android-app/app / The safety-code sheet's rules: show yours, scan theirs, Verified or not.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002, TRS-UX-005
 * ADRs: ADR-005, ADR-019
 * Threading: main (answers from the worker are handed back to it)
 * Notes: WP-06 S11d2b. Plain Java, so every rule is tested on each run; the
 * iPhone's SafetyCodeModel is the twin. One sheet, two tabs, so two people
 * can each show and scan without leaving it. Show: a fresh code from the
 * store, a countdown, and a new code when it runs out. Scan: the camera is
 * asked for only on the tap (ADR-019 decision 4); a QR that is not a safety
 * code, or an expired one, only changes the hint; the first real code stops
 * reading and is checked; a match says Verified (the store has marked the
 * chat), a mismatch says so plainly with Try again, and never blocks anyone
 * by itself (the owner's choice, 2026-12-27).
 */

package com.lumos.app.conversation;

import com.lumos.app.chat.SafetyCodes;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** The safety-code sheet's state machine. */
public final class SafetyCodePresenter {

    private static final long MILLIS_PER_SECOND = 1000L;
    private static final long SECONDS_PER_MINUTE = 60L;

    /** Which half of the sheet is showing. */
    public enum Tab {
        /** This phone's code, for the other person to scan. */
        SHOW,
        /** The camera, to scan the other person's code. */
        SCAN
    }

    /** Where the sheet is. */
    public enum Phase {
        /** A code is being made. */
        MAKING,
        /** A code is on screen. */
        SHOWING,
        /** No code can be made (this chat has no pinned identity). */
        UNAVAILABLE,
        /** The camera has not been allowed yet. */
        CAMERA_NEEDED,
        /** The person said no to the camera. */
        CAMERA_OFF,
        /** No camera can be used. */
        NO_CAMERA,
        /** The camera is reading. */
        LOOKING,
        /** A code was read and is being checked. */
        CHECKING,
        /** It matched: the chat is Verified. */
        VERIFIED,
        /** It did not match. */
        MISMATCH
    }

    /** A note under the viewfinder while LOOKING. */
    public enum Hint {
        /** How to point the camera. */
        POINT,
        /** A QR was read, but it is not a safety code. */
        NOT_A_SAFETY_CODE,
        /** A safety code was read, but it has run out. */
        RAN_OUT
    }

    /**
     * What the sheet shows now.
     *
     * @param tab which half
     * @param phase where it is
     * @param hint the note under the viewfinder while LOOKING
     * @param payload the code to draw while SHOWING, else null
     * @param secondsLeft whole seconds until the shown code is replaced
     */
    public record View(Tab tab, Phase phase, Hint hint, byte[] payload, long secondsLeft) {

        /**
         * Copies.
         *
         * @param tab see the record
         * @param phase see the record
         * @param hint see the record
         * @param payload see the record
         * @param secondsLeft see the record
         */
        public View {
            payload = payload == null ? null : payload.clone();
        }

        /** @return a copy of the code to draw, or null */
        @Override
        public byte[] payload() {
            return payload == null ? null : payload.clone();
        }

        /** @return true while camera pictures should be read */
        public boolean reading() {
            return phase == Phase.LOOKING;
        }

        /** @return true while the camera should run (reading or checking) */
        public boolean cameraOn() {
            return phase == Phase.LOOKING || phase == Phase.CHECKING;
        }

        /** @return the countdown as minutes and seconds, "2:41" */
        public String countdown() {
            return (secondsLeft / SECONDS_PER_MINUTE) + ":"
                    + String.format(java.util.Locale.ROOT, "%02d", secondsLeft % SECONDS_PER_MINUTE);
        }
    }

    /** The store-backed half, answering on the main thread. */
    public interface Codes {
        /** @param done a fresh code, or empty when none can be made */
        void make(Consumer<Optional<SafetyCodes.Shown>> done);

        /**
         * @param payload the scanned bytes
         * @param done what they say
         */
        void scan(byte[] payload, Consumer<SafetyCodes.Outcome> done);
    }

    private final Codes codes;
    private final LongSupplier clock;
    private final Consumer<View> render;
    private Tab tab = Tab.SHOW;
    private Phase showPhase = Phase.MAKING;
    private Phase scanPhase = Phase.CAMERA_NEEDED;
    private Hint hint = Hint.POINT;
    private SafetyCodes.Shown shown;
    private byte[] lastRefused;
    private boolean open;
    private boolean making;

    /**
     * @param codes the store-backed half
     * @param clock the millisecond clock
     * @param render draws a view
     */
    public SafetyCodePresenter(final Codes codes, final LongSupplier clock, final Consumer<View> render) {
        this.codes = codes;
        this.clock = clock;
        this.render = render;
    }

    /**
     * The sheet opened.
     *
     * @param first which tab to start on
     * @param cameraAllowed whether the camera is already allowed
     */
    public void open(final Tab first, final boolean cameraAllowed) {
        open = true;
        tab = first;
        scanPhase = cameraAllowed ? Phase.LOOKING : Phase.CAMERA_NEEDED;
        hint = Hint.POINT;
        makeCode();
        draw();
    }

    /** @param next the tab the person picked */
    public void switchTo(final Tab next) {
        if (open && next != tab) {
            tab = next;
            draw();
        }
    }

    /** Once a second while open: the countdown, and a new code when it runs out. */
    public void tick() {
        if (!open) {
            return;
        }
        if (showPhase == Phase.SHOWING && secondsLeft() <= 0) {
            makeCode();
        }
        if (tab == Tab.SHOW) {
            draw();
        }
    }

    /** @param granted the answer to the camera question */
    public void cameraAnswered(final boolean granted) {
        if (open && (scanPhase == Phase.CAMERA_NEEDED || scanPhase == Phase.CAMERA_OFF)) {
            scanPhase = granted ? Phase.LOOKING : Phase.CAMERA_OFF;
            draw();
        }
    }

    /** The camera could not be started. */
    public void cameraUnavailable() {
        if (open && scanPhase == Phase.LOOKING) {
            scanPhase = Phase.NO_CAMERA;
            draw();
        }
    }

    /** @param payload one QR's bytes from the camera */
    public void read(final byte[] payload) {
        if (!open
                || tab != Tab.SCAN
                || scanPhase != Phase.LOOKING
                || payload.length == 0
                || Arrays.equals(payload, lastRefused)) {
            return;
        }
        scanPhase = Phase.CHECKING;
        draw();
        codes.scan(payload, outcome -> scanned(payload, outcome));
    }

    /** "Try again" after a mismatch: back to reading. */
    public void retry() {
        if (open && scanPhase == Phase.MISMATCH) {
            scanPhase = Phase.LOOKING;
            hint = Hint.POINT;
            lastRefused = null;
            draw();
        }
    }

    /** The sheet closed: late answers are ignored. */
    public void close() {
        open = false;
    }

    private void scanned(final byte[] payload, final SafetyCodes.Outcome outcome) {
        if (!open || scanPhase != Phase.CHECKING) {
            return;
        }
        switch (outcome) {
            case MATCH -> scanPhase = Phase.VERIFIED;
            case MISMATCH -> {
                scanPhase = Phase.MISMATCH;
                lastRefused = payload.clone();
            }
            case EXPIRED -> refuse(payload, Hint.RAN_OUT);
            default -> refuse(payload, Hint.NOT_A_SAFETY_CODE);
        }
        draw();
    }

    private void refuse(final byte[] payload, final Hint why) {
        scanPhase = Phase.LOOKING;
        hint = why;
        lastRefused = payload.clone();
    }

    private void makeCode() {
        if (making) {
            return;
        }
        making = true;
        showPhase = shown == null ? Phase.MAKING : showPhase;
        codes.make(made -> {
            making = false;
            if (!open) {
                return;
            }
            shown = made.orElse(null);
            showPhase = made.isPresent() ? Phase.SHOWING : Phase.UNAVAILABLE;
            draw();
        });
    }

    private long secondsLeft() {
        return shown == null
                ? 0
                : Math.max(
                        0,
                        Math.floorDiv(
                                shown.expiresAtMillis() - clock.getAsLong() + MILLIS_PER_SECOND - 1,
                                MILLIS_PER_SECOND));
    }

    private void draw() {
        final boolean showing = tab == Tab.SHOW;
        render.accept(new View(
                tab,
                showing ? showPhase : scanPhase,
                hint,
                showing && showPhase == Phase.SHOWING ? shown.payload() : null,
                showing ? secondsLeft() : 0));
    }
}
