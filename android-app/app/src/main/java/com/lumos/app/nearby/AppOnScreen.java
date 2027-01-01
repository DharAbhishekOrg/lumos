/*
 * Lumos - android-app/app / Visible Nearby pauses when Lumos leaves the screen, not when one of its screens does.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NBY-001, SRS-NBY-003
 * ADRs: ADR-016
 * Threading: main (activity callbacks and the delayed check)
 * Notes: The radio runs while Visible Nearby is on and Lumos is on screen.
 * "On screen" used to mean the one activity that drew the Nearby tab, so
 * opening a chat, a legal document or any other Lumos screen paused the
 * radio, and the person went invisible while still in the app; the iPhone,
 * which goes by the whole scene, did not (found 2027-01-02). This counts
 * Lumos's started activities. The first to start resumes the radio at once;
 * when the last one stops, the radio pauses after a short grace, so a
 * rotation or a screen-size change (stop, then start again within
 * milliseconds) does not pause it at all. The grace is the one AndroidX's
 * ProcessLifecycleOwner uses for the same question, without its dependency.
 */

package com.lumos.app.nearby;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.time.Duration;

/** Counts Lumos's started activities and tells the Visible Nearby controller. */
public final class AppOnScreen implements Application.ActivityLifecycleCallbacks {

    /** How long Lumos may be off screen before the radio pauses. */
    public static final Duration GRACE = Duration.ofMillis(700); // lumoslint:allow-literal - ProcessLifecycleOwner's

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable pause = () -> tell(false);
    private int started;

    /** @return true while any Lumos activity is started */
    public boolean any() {
        return started > 0;
    }

    @Override
    public void onActivityStarted(final Activity activity) {
        started++;
        if (started == 1) {
            main.removeCallbacks(pause);
            tell(true);
        }
    }

    @Override
    public void onActivityStopped(final Activity activity) {
        started = Math.max(0, started - 1);
        if (started == 0) {
            main.postDelayed(pause, GRACE.toMillis());
        }
    }

    private void tell(final boolean onScreen) {
        final NearbyHost host = NearbyActivity.host();
        final VisibleNearbyController vn = host == null ? null : host.visibleNearby();
        if (vn != null) {
            vn.setForeground(onScreen);
        }
    }

    @Override
    public void onActivityCreated(final Activity activity, final Bundle savedInstanceState) {
        // Only starts and stops count.
    }

    @Override
    public void onActivityResumed(final Activity activity) {
        // Only starts and stops count.
    }

    @Override
    public void onActivityPaused(final Activity activity) {
        // Only starts and stops count.
    }

    @Override
    public void onActivitySaveInstanceState(final Activity activity, final Bundle outState) {
        // Only starts and stops count.
    }

    @Override
    public void onActivityDestroyed(final Activity activity) {
        // Only starts and stops count.
    }
}
