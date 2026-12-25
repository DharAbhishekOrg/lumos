/*
 * Lumos - android-app/app / "Scan a code": what the scan sheet says, from camera to connected.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005, SRS-NFR-PRI-002
 * ADRs: ADR-019, ADR-020
 * Threading: main-safe (called on the main thread only; answers arrive there too)
 * Notes: WP-06 S11c2c. Plain Java, so every rule is tested on each run; the
 * sheet only draws the View it is handed. The camera is asked for only here,
 * when the person has tapped "Scan a code" (ADR-019 decision 4), never at
 * start-up. Each picture's bytes are checked by QrBootstrap before anything
 * connects: bytes that are not a Lumos code, or a code that has run out, only
 * change the hint under the viewfinder, so the person can keep pointing. The
 * first good code stops reading and goes to MeetByCode; the sheet then says
 * "Connected" or "Not confirmed". A code that was refused is not tried again
 * by itself: the person asks for a fresh one, or taps "Try again".
 */

package com.lumos.app.nearby;

import com.lumos.protocol.qr.QrBootstrap;
import java.util.Arrays;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** The scan sheet's state machine. */
public final class ScanCodePresenter {

    private static final long MILLIS_PER_SECOND = 1000L;

    /** Where the sheet is. */
    public enum Phase {
        /** The camera has not been allowed yet: a short reason and "Allow camera". */
        CAMERA_NEEDED,
        /** The person said no to the camera: how to allow it in Settings. */
        CAMERA_OFF,
        /** The phone has no camera this app can use (none, or it is in use or broken). */
        NO_CAMERA,
        /** Visible Nearby is off, so there is nobody to meet. */
        NOT_VISIBLE,
        /** The camera is reading. */
        LOOKING,
        /** A good code was read; its phone is being reached. */
        CONNECTING,
        /** The other phone confirmed the code. */
        MET,
        /** The code was refused, or ran out before its phone was reached. */
        NOT_CONFIRMED
    }

    /** A note under the viewfinder while LOOKING. */
    public enum Hint {
        /** Nothing read yet: how to point the camera. */
        POINT,
        /** A QR was read, but it is not a Lumos code. */
        NOT_LUMOS,
        /** A Lumos code was read, but it has run out. */
        RAN_OUT
    }

    /**
     * What the sheet shows now.
     *
     * @param phase where the sheet is
     * @param hint the note under the viewfinder while LOOKING
     */
    public record View(Phase phase, Hint hint) {

        /** @return true while camera pictures should be read */
        public boolean reading() {
            return phase == Phase.LOOKING;
        }
    }

    /** Who meets a scanned code: MeetByCode, answering on the main thread. */
    public interface Meets {
        /**
         * @param meet the decoded code
         * @param accepted false when no engine took it
         */
        void scan(QrBootstrap.Meet meet, Consumer<Boolean> accepted);

        /** Stops trying to meet the scanned code. */
        void cancel();
    }

    private final Meets meets;
    private final LongSupplier clock;
    private final Consumer<View> render;
    private Phase phase = Phase.CAMERA_NEEDED;
    private Hint hint = Hint.POINT;
    private byte[] lastRefused;
    private boolean open;

    /**
     * @param meets who meets a scanned code
     * @param clock the millisecond clock
     * @param render draws a view
     */
    public ScanCodePresenter(final Meets meets, final LongSupplier clock, final Consumer<View> render) {
        this.meets = meets;
        this.clock = clock;
        this.render = render;
    }

    /**
     * The sheet opened.
     *
     * @param visible whether Visible Nearby is on
     * @param cameraAllowed whether the camera is already allowed
     */
    public void open(final boolean visible, final boolean cameraAllowed) {
        open = true;
        if (!visible) {
            phase = Phase.NOT_VISIBLE;
        } else {
            phase = cameraAllowed ? Phase.LOOKING : Phase.CAMERA_NEEDED;
        }
        hint = Hint.POINT;
        lastRefused = null;
        draw();
    }

    /**
     * The answer to the camera question.
     *
     * @param granted whether the person allowed the camera
     */
    public void cameraAnswered(final boolean granted) {
        if (!open || (phase != Phase.CAMERA_NEEDED && phase != Phase.CAMERA_OFF)) {
            return;
        }
        phase = granted ? Phase.LOOKING : Phase.CAMERA_OFF;
        hint = Hint.POINT;
        draw();
    }

    /** The camera could not be started: no camera, or another app holds it. */
    public void cameraUnavailable() {
        if (open && phase == Phase.LOOKING) {
            phase = Phase.NO_CAMERA;
            draw();
        }
    }

    /**
     * What one camera picture held.
     *
     * @param payload the QR's bytes, or an empty array when the picture held no readable QR
     */
    public void read(final byte[] payload) {
        if (!open || phase != Phase.LOOKING || payload.length == 0 || Arrays.equals(payload, lastRefused)) {
            return;
        }
        final QrBootstrap.Decoded decoded = QrBootstrap.decode(payload);
        if (decoded.result() != QrBootstrap.Result.OK) {
            refuse(payload, Hint.NOT_LUMOS);
            return;
        }
        final QrBootstrap.Meet meet = decoded.meet();
        if (QrBootstrap.expired(meet, Math.floorDiv(clock.getAsLong(), MILLIS_PER_SECOND))) {
            refuse(payload, Hint.RAN_OUT);
            return;
        }
        phase = Phase.CONNECTING;
        draw();
        meets.scan(meet, accepted -> {
            if (open && phase == Phase.CONNECTING && !accepted) {
                phase = Phase.NOT_CONFIRMED;
                draw();
            }
        });
    }

    /** The other phone confirmed the code. */
    public void met() {
        if (open && phase == Phase.CONNECTING) {
            phase = Phase.MET;
            draw();
        }
    }

    /** The code was refused, or ran out before its phone was reached. */
    public void notConfirmed() {
        if (open && phase == Phase.CONNECTING) {
            phase = Phase.NOT_CONFIRMED;
            draw();
        }
    }

    /** "Try again" after a code was not confirmed: back to reading, the refused code forgotten. */
    public void retry() {
        if (open && phase == Phase.NOT_CONFIRMED) {
            phase = Phase.LOOKING;
            hint = Hint.POINT;
            lastRefused = null;
            draw();
        }
    }

    /** The sheet closed: a code still being met is let go. */
    public void close() {
        if (!open) {
            return;
        }
        open = false;
        if (phase == Phase.CONNECTING) {
            meets.cancel();
        }
    }

    private void refuse(final byte[] payload, final Hint why) {
        lastRefused = payload.clone();
        if (hint != why) {
            hint = why;
            draw();
        }
    }

    private void draw() {
        render.accept(new View(phase, hint));
    }
}
