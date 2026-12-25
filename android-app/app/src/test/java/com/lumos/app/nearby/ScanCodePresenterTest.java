/*
 * Lumos - android-app/app / The scan sheet's rules, from the camera question to connected.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005
 * ADRs: ADR-019
 * Threading: test
 * Notes: WP-06 S11c2c. The iPhone's ScanCodeModelTests are the twin.
 */

package com.lumos.app.nearby;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.qr.QrBootstrap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

final class ScanCodePresenterTest {

    private static final long T0 = 1_766_000_000_000L;
    private static final long T0_SEC = T0 / 1000L;
    private static final long LIFE_SEC = 120L;

    /** MeetByCode stood in by hand. */
    private static final class Meets implements ScanCodePresenter.Meets {
        final List<QrBootstrap.Meet> scanned = new ArrayList<>();
        final List<Consumer<Boolean>> answers = new ArrayList<>();
        int cancelled;

        @Override
        public void scan(final QrBootstrap.Meet meet, final Consumer<Boolean> accepted) {
            scanned.add(meet);
            answers.add(accepted);
        }

        @Override
        public void cancel() {
            cancelled++;
        }
    }

    private final Meets meets = new Meets();
    private final List<ScanCodePresenter.View> drawn = new ArrayList<>();
    private long now = T0;
    private final ScanCodePresenter sheet = new ScanCodePresenter(meets, () -> now, drawn::add);

    private ScanCodePresenter.View last() {
        return drawn.get(drawn.size() - 1);
    }

    private static byte[] code(final int fill, final long expiresAtSec) {
        final byte[] eid = new byte[Hello.EID_LEN];
        final byte[] token = new byte[QrBootstrap.TOKEN_LEN];
        Arrays.fill(eid, (byte) fill);
        Arrays.fill(token, (byte) (fill + 1));
        return QrBootstrap.encode(new QrBootstrap.Meet(eid, token, expiresAtSec));
    }

    @Test
    void theCameraIsAskedForOnlyWhenNotAllowedAndASayNoPointsToSettings() {
        sheet.open(true, true);
        assertEquals(ScanCodePresenter.Phase.LOOKING, last().phase());
        assertTrue(last().reading());
        sheet.close();

        sheet.open(true, false);
        assertEquals(ScanCodePresenter.Phase.CAMERA_NEEDED, last().phase());
        assertFalse(last().reading());
        sheet.cameraAnswered(false);
        assertEquals(ScanCodePresenter.Phase.CAMERA_OFF, last().phase());
        sheet.cameraAnswered(true);
        assertEquals(ScanCodePresenter.Phase.LOOKING, last().phase());
        assertEquals(ScanCodePresenter.Hint.POINT, last().hint());
    }

    @Test
    void aCameraThatCannotStartSaysSoAndReadsNothing() {
        sheet.open(true, true);
        sheet.cameraUnavailable();
        assertEquals(ScanCodePresenter.Phase.NO_CAMERA, last().phase());
        assertFalse(last().reading());
        sheet.read(code(0x5A, T0_SEC + LIFE_SEC));
        assertTrue(meets.scanned.isEmpty());
    }

    @Test
    void withVisibleNearbyOffThereIsNobodyToMeetAndTheCameraIsNotAsked() {
        sheet.open(false, false);
        assertEquals(ScanCodePresenter.Phase.NOT_VISIBLE, last().phase());
        sheet.cameraAnswered(true);
        assertEquals(ScanCodePresenter.Phase.NOT_VISIBLE, last().phase());
        sheet.read(code(0x5A, T0_SEC + LIFE_SEC));
        assertTrue(meets.scanned.isEmpty());
    }

    @Test
    void aGoodCodeStopsReadingAndConnectsOnce() {
        sheet.open(true, true);
        final byte[] good = code(0x5A, T0_SEC + LIFE_SEC);
        sheet.read(good);
        assertEquals(ScanCodePresenter.Phase.CONNECTING, last().phase());
        assertFalse(last().reading());
        assertEquals(1, meets.scanned.size());
        assertArrayEquals(
                QrBootstrap.decode(good).meet().token(), meets.scanned.get(0).token());
        sheet.read(good);
        assertEquals(1, meets.scanned.size());
        meets.answers.get(0).accept(true);
        assertEquals(ScanCodePresenter.Phase.CONNECTING, last().phase());
        sheet.met();
        assertEquals(ScanCodePresenter.Phase.MET, last().phase());
        sheet.close();
        assertEquals(0, meets.cancelled);
    }

    @Test
    void otherQrsAndRunOutCodesOnlyChangeTheHintOnce() {
        sheet.open(true, true);
        final int before = drawn.size();
        sheet.read(new byte[0]);
        sheet.read("https://example.com".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        assertEquals(ScanCodePresenter.Hint.NOT_LUMOS, last().hint());
        sheet.read("https://example.com".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        assertEquals(before + 1, drawn.size());
        // Within the allowed clock skew a code still counts; past it, it has run out.
        sheet.read(code(0x5A, T0_SEC - LumosConstants.MESH_CLOCK_SKEW_SEC_DEFAULT - 1));
        assertEquals(ScanCodePresenter.Hint.RAN_OUT, last().hint());
        assertEquals(ScanCodePresenter.Phase.LOOKING, last().phase());
        assertTrue(meets.scanned.isEmpty());
    }

    @Test
    void aRefusedOrUntakenCodeSaysNotConfirmedAndTryAgainReadsAfresh() {
        sheet.open(true, true);
        final byte[] good = code(0x5A, T0_SEC + LIFE_SEC);
        sheet.read(good);
        meets.answers.get(0).accept(false);
        assertEquals(ScanCodePresenter.Phase.NOT_CONFIRMED, last().phase());
        sheet.read(good);
        assertEquals(1, meets.scanned.size());
        sheet.retry();
        assertEquals(ScanCodePresenter.Phase.LOOKING, last().phase());
        sheet.read(good);
        assertEquals(2, meets.scanned.size());
        sheet.notConfirmed();
        assertEquals(ScanCodePresenter.Phase.NOT_CONFIRMED, last().phase());
        sheet.met();
        assertEquals(ScanCodePresenter.Phase.NOT_CONFIRMED, last().phase());
    }

    @Test
    void closingWhileConnectingLetsTheCodeGoAndLateAnswersAreIgnored() {
        sheet.open(true, true);
        sheet.read(code(0x5A, T0_SEC + LIFE_SEC));
        final int before = drawn.size();
        sheet.close();
        assertEquals(1, meets.cancelled);
        meets.answers.get(0).accept(false);
        sheet.met();
        sheet.notConfirmed();
        assertEquals(before, drawn.size());
        sheet.close();
        assertEquals(1, meets.cancelled);
    }
}
