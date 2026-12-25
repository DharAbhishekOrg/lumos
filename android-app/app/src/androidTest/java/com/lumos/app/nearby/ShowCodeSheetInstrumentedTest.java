/*
 * Lumos - android-app/app / The "Your code" sheet on a real screen: whole, square, and readable from its own pixels.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005
 * ADRs: ADR-019, ADR-020
 * Threading: test (sheet work on the main thread)
 * Notes: WP-06 S11c2. Opens the real sheet over the real MeetByCode (with a
 * scripted desk and a fixed EID instead of the radio), takes a screenshot,
 * and checks what a camera would get: the code lies wholly on screen, is
 * square and at least a third of the screen's width, and the screenshot's
 * own pixels decode, through the same QrImage reader the scanner uses, to
 * the EID and token this phone handed out. Done stays on screen too.
 */

package com.lumos.app.nearby;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.widget.ImageView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.zxing.RGBLuminanceSource;
import com.lumos.app.R;
import com.lumos.app.ble.DiscoveryIdentity;
import com.lumos.app.ble.MeetByCode;
import com.lumos.app.ble.MeetDesk;
import com.lumos.app.ble.RendezvousListener;
import com.lumos.app.qr.QrImage;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.qr.QrBootstrap;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class ShowCodeSheetInstrumentedTest {

    private static final long WAIT_MILLIS = 10_000L;
    private static final long POLL_MILLIS = 100L;
    /** QrImage's quiet zone, in modules (package-private there). */
    private static final int QUIET_ZONE_MODULES = 4;

    /** Visible Nearby is on and the scripted desk takes the code. */
    private static final class OpenHost implements NearbyHost {
        @Override
        public boolean entryAllowed() {
            return true;
        }

        @Override
        public FeedState currentState() {
            return FeedState.scanningEmpty();
        }

        @Override
        public boolean advertisingActive() {
            return true;
        }

        @Override
        public void hideCard(final String peerKey) {
            // Not used here.
        }

        @Override
        public void stopNearby() {
            // Not used here.
        }
    }

    /** Remembers the token it was handed. */
    private static final class Desk implements MeetDesk {
        volatile byte[] token;

        @Override
        public long show(final byte[] shown, final long nowMillis) {
            token = shown.clone();
            return nowMillis / 1000 + 180;
        }

        @Override
        public void clearShown() {
            // Nothing held.
        }

        @Override
        public boolean scan(final QrBootstrap.Meet meet, final long nowMillis) {
            return false;
        }

        @Override
        public void cancelScan() {
            // Nothing held.
        }

        @Override
        public void setListener(final RendezvousListener listener) {
            // No radio, no outcomes.
        }
    }

    private static final byte[] EID = filled();

    private static byte[] filled() {
        final byte[] eid = new byte[Hello.EID_LEN];
        Arrays.fill(eid, (byte) 0x5A);
        return eid;
    }

    @After
    public void clearHost() {
        NearbyActivity.setHost(null);
    }

    @Test
    public void theCodeIsWholeSquareOnScreenAndReadsBackFromTheScreensOwnPixels() throws Exception {
        NearbyActivity.setHost(new OpenHost());
        final Desk desk = new Desk();
        final DiscoveryIdentity identity = new DiscoveryIdentity() {
            @Override
            public HelloExchange freshExchange() {
                throw new UnsupportedOperationException("no links here");
            }

            @Override
            public byte[] currentEid(final long nowMillis) {
                return EID.clone();
            }
        };
        final MeetByCode meet =
                new MeetByCode(identity, List.of(desk), Runnable::run, System::currentTimeMillis, new SecureRandom());
        final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        try (ActivityScenario<NearbyActivity> scenario = ActivityScenario.launch(NearbyActivity.class)) {
            final AtomicReference<ShowCodeSheet> sheet = new AtomicReference<>();
            scenario.onActivity(activity -> {
                final ShowCodeSheet opened = new ShowCodeSheet(activity, meet);
                opened.show();
                sheet.set(opened);
            });
            try {
                final Rect onScreen = waitForCode(instrumentation, sheet.get());
                final Bitmap screen = instrumentation.getUiAutomation().takeScreenshot();
                assertNotNull(screen);

                assertTrue(
                        "the code lies wholly on screen",
                        new Rect(0, 0, screen.getWidth(), screen.getHeight()).contains(onScreen));
                assertEquals("the code is square", onScreen.width(), onScreen.height());
                assertTrue(
                        "the code is at least a third of the screen's width",
                        onScreen.width() * 3 >= screen.getWidth());

                // What a camera gets: the whole screen, read by the scanner's own QrImage.
                final int[] pixels = new int[screen.getWidth() * screen.getHeight()];
                screen.getPixels(pixels, 0, screen.getWidth(), 0, 0, screen.getWidth(), screen.getHeight());
                final byte[] bytes =
                        QrImage.read(new RGBLuminanceSource(screen.getWidth(), screen.getHeight(), pixels));
                final QrBootstrap.Decoded read = QrBootstrap.decode(bytes);
                assertEquals(
                        "a camera reads a valid code (" + bytes.length + " bytes read; screen " + screen.getWidth()
                                + "x" + screen.getHeight() + " " + screen.getConfig() + "; code at " + onScreen
                                + "; paper " + Integer.toHexString(screen.getPixel(onScreen.left + 1, onScreen.top + 1))
                                + ", centre "
                                + Integer.toHexString(screen.getPixel(onScreen.centerX(), onScreen.centerY()))
                                + ", first finder module " + Integer.toHexString(finder(screen, onScreen)) + ")",
                        QrBootstrap.Result.OK,
                        read.result());
                assertArrayEquals(
                        "the EID this phone's HELLO carries", EID, read.meet().eid());
                assertArrayEquals(
                        "the token this phone handed out",
                        desk.token,
                        read.meet().token());

                final Rect done = new Rect();
                assertTrue("Done is on screen", sheet.get().view(R.id.code_done).getGlobalVisibleRect(done));
            } finally {
                instrumentation.runOnMainSync(() -> sheet.get().dismiss());
            }
        }
    }

    /** The pixel a quarter-module inside the top-left finder pattern (just past the four-module quiet zone). */
    private static int finder(final Bitmap screen, final Rect code) {
        final int modules = QrImage.draw(new byte[QrBootstrap.PAYLOAD_LEN]).getWidth();
        final int px = code.width() / modules;
        final int at = QUIET_ZONE_MODULES * px + px / 4;
        return screen.getPixel(code.left + at, code.top + at);
    }

    /** Waits for the sheet to draw its code; returns the code's rectangle on screen. */
    private static Rect waitForCode(final Instrumentation instrumentation, final ShowCodeSheet sheet)
            throws InterruptedException {
        final long until = System.currentTimeMillis() + WAIT_MILLIS;
        Rect last = null;
        while (System.currentTimeMillis() < until) {
            final AtomicReference<Rect> found = new AtomicReference<>();
            instrumentation.runOnMainSync(() -> {
                final ImageView image = (ImageView) sheet.view(R.id.code_image);
                final int[] at = new int[2];
                if (image != null && image.getDrawable() != null && image.isShown() && image.getWidth() > 0) {
                    image.getLocationOnScreen(at);
                    final int w = image.getDrawable().getIntrinsicWidth();
                    final int h = image.getDrawable().getIntrinsicHeight();
                    final int left = at[0] + (image.getWidth() - w) / 2;
                    final int top = at[1] + (image.getHeight() - h) / 2;
                    found.set(new Rect(left, top, left + w, top + h));
                }
            });
            // The sheet slides up; the code counts as drawn once it has stopped moving.
            if (found.get() != null && found.get().equals(last)) {
                return found.get();
            }
            last = found.get();
            Thread.sleep(POLL_MILLIS);
        }
        throw new AssertionError("the sheet never drew its code");
    }
}
