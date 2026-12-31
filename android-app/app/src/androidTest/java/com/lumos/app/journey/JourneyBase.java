/*
 * Lumos - android-app/app / What every person journey shares: a fresh install before, everything put back after.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TST-001
 * ADRs: ADR-012
 * Threading: test-only
 * Notes: Split from FirstDayJourneyInstrumentedTest to keep each type within
 * TRS-CODE-004's 500-line budget. Before each journey: no key root, store,
 * Keystore key or age-gate marker, no scripted source left by another test,
 * no onboarding in progress, the default text size. After it: Nearby stopped,
 * the screen's size, density and rotation put back, and the install wiped
 * again, so the next test - journey or not - starts as it would have.
 */

package com.lumos.app.journey;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.uiautomator.BySelector;
import com.lumos.app.AppBoot;
import com.lumos.app.LumosApplication;
import com.lumos.app.conversation.ConversationActivity;
import com.lumos.app.home.HomeActivity;
import com.lumos.app.nearby.NearbyActivity;
import com.lumos.app.onboarding.AgeRefusal;
import com.lumos.app.onboarding.OnboardingActivity;
import com.lumos.app.store.room.LumosRoomDatabase;
import java.security.KeyStore;
import org.junit.After;
import org.junit.Before;

/** The fresh install every journey starts from, and the clean-up after it. */
abstract class JourneyBase {

    /** An adult's year of birth. */
    protected static final int BIRTH_YEAR = 1990; // lumoslint:allow-literal - an adult's date of birth

    protected final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    protected final Context context = ApplicationProvider.getApplicationContext();
    protected final JourneySteps steps = new JourneySteps(context);

    protected void wipeInstall() throws Exception {
        AppBoot.keyRootFile(context).delete();
        AgeRefusal.of(context).file().delete();
        context.deleteDatabase(LumosRoomDatabase.DATABASE_FILE);
        final KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(AppBoot.KEK_ALIAS)) {
            keyStore.deleteEntry(AppBoot.KEK_ALIAS);
        }
    }

    @Before
    public void freshInstall() throws Exception {
        wipeInstall();
        ((LumosApplication) context).forgetOnboardingInProgress();
        // The real wiring: no scripted source left behind by another test.
        HomeActivity.setSource(null);
        HomeActivity.setProfileSource(null);
        HomeActivity.setProfilePhotos(null);
        ConversationActivity.setSource(null);
        NearbyActivity.setHost(((LumosApplication) context).host());
        textSize(1.0f);
    }

    @After
    public void leave() throws Exception {
        ((LumosApplication) context).host().stopNearby();
        steps.device().setOrientationNatural();
        steps.device().unfreezeRotation();
        screen(null);
        steps.device().pressHome();
        textSize(1.0f);
        NearbyActivity.setHost(null);
        wipeInstall();
        // A journey that stopped part-way must not leave the next test on its step.
        ((LumosApplication) context).forgetOnboardingInProgress();
    }

    /** Android's largest font scale. */
    protected static final float LARGEST_TEXT = 2.0f; // lumoslint:allow-literal - Android's largest font scale

    /** A small phone: 360 by 640 dp. */
    protected static final String SMALL_PHONE = "720x1280 320"; // lumoslint:allow-literal - 360 by 640 dp

    /** A tablet: 800 by 1280 dp. */
    protected static final String TABLET = "1600x2560 320"; // lumoslint:allow-literal - 800 by 1280 dp

    protected void textSize(final float scale) throws Exception {
        steps.device().executeShellCommand("settings put system font_scale " + scale);
    }

    protected void openLumos() {
        context.startActivity(new Intent(context, OnboardingActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    /** The resumed activity; call on the main thread. */
    protected static Activity resumedOnMain() {
        final java.util.Collection<Activity> all =
                ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED);
        if (all.isEmpty()) {
            throw new AssertionError("no screen is showing");
        }
        return all.iterator().next();
    }

    protected BySelector tab(final String name) {
        return steps.id(name);
    }

    /** Resizes the emulator's screen: "WIDTHxHEIGHT DENSITY", or null for its own. */
    protected void screen(final String size) throws Exception {
        if (size == null) {
            steps.device().executeShellCommand("wm size reset");
            steps.device().executeShellCommand("wm density reset");
        } else {
            final String[] parts = size.split(" ");
            steps.device().executeShellCommand("wm size " + parts[0]);
            steps.device().executeShellCommand("wm density " + parts[1]);
        }
        steps.device().waitForIdle();
    }
}
