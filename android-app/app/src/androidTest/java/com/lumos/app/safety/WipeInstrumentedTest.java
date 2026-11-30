/*
 * Lumos - android-app/app / On a device: the wipe screen guards the action, and the wipe erases a real install.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-SAF-009, SRS-SAF-010, TRS-LOC-007
 * ADRs: ADR-003, ADR-012
 * Threading: test-only (the screen is driven on the main thread)
 * Notes: The install is onboarded through the production DeviceInstallation,
 * so the KEK is a real AndroidKeyStore key under the app's own alias, the key
 * root is the real file and the store is the real Room database. The screen
 * test never types the right words: a matching phrase ends the process, which
 * would end the test run with it. The erase itself is driven through AppWipe,
 * exactly what the screen's button runs.
 */

package com.lumos.app.safety;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.Context;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.lumos.app.AppBoot;
import com.lumos.app.AppWipe;
import com.lumos.app.DeviceInstallation;
import com.lumos.app.R;
import com.lumos.app.identity.LibsodiumIdentityCrypto;
import com.lumos.app.media.MediaObjectStore;
import com.lumos.app.onboarding.LegalDocuments;
import com.lumos.app.onboarding.OnboardingMachine;
import com.lumos.app.onboarding.OnboardingService;
import com.lumos.app.relay.RelayJobs;
import com.lumos.app.relay.RelaySyncJobService;
import com.lumos.app.store.room.LumosRoomDatabase;
import java.io.File;
import java.security.KeyStore;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class WipeInstrumentedTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 29);
    private static final String PHRASE = "erase everything";

    private final Context context = ApplicationProvider.getApplicationContext();

    private void clearInstall() throws Exception {
        AppBoot.keyRootFile(context).delete();
        context.deleteDatabase(LumosRoomDatabase.DATABASE_FILE);
        final KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(AppBoot.KEK_ALIAS)) {
            keyStore.deleteEntry(AppBoot.KEK_ALIAS);
        }
        RelayJobs.cancelAll(context);
    }

    private void onboard() throws Exception {
        final OnboardingService service = new OnboardingService(
                new OnboardingMachine(), LibsodiumIdentityCrypto.load(), System::currentTimeMillis);
        service.declareAge(TODAY.minusYears(30), TODAY);
        service.acceptDocuments(
                LegalDocuments.load(document -> context.getAssets().open(document.assetName())));
        service.createIdentity(new DeviceInstallation(context));
    }

    private boolean relayWorkPending() {
        for (final JobInfo job : context.getSystemService(JobScheduler.class).getAllPendingJobs()) {
            if (RelaySyncJobService.class.getName().equals(job.getService().getClassName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean aliasExists() throws Exception {
        final KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        return keyStore.containsAlias(AppBoot.KEK_ALIAS);
    }

    @Before
    public void freshInstall() throws Exception {
        clearInstall();
    }

    @After
    public void cleanUp() throws Exception {
        clearInstall();
    }

    @Test
    public void theWipeScreenShowsEveryConsequenceAndAWrongPhraseErasesNothing() throws Exception {
        onboard();
        final AtomicReference<String> status = new AtomicReference<>();
        try (ActivityScenario<WipeActivity> screen = ActivityScenario.launch(WipeActivity.class)) {
            screen.onActivity(activity -> {
                assertEquals(
                        activity.getString(R.string.wipe_body),
                        ((TextView) activity.findViewById(R.id.wipe_body))
                                .getText()
                                .toString());
                assertEquals(
                        activity.getString(R.string.wipe_confirm_prompt),
                        ((TextView) activity.findViewById(R.id.wipe_prompt))
                                .getText()
                                .toString());
                // Any words but the right ones: the screen's own title will do.
                ((EditText) activity.findViewById(R.id.wipe_phrase)).setText(R.string.wipe_title);
                activity.findViewById(R.id.wipe_button).performClick();
                status.set(((TextView) activity.findViewById(R.id.wipe_status))
                        .getText()
                        .toString());
            });
        }
        assertEquals(context.getString(R.string.wipe_not_confirmed), status.get());
        assertTrue("a wrong phrase erases nothing", AppBoot.keyRootFile(context).exists());
        assertTrue(aliasExists());
        assertTrue(AppBoot.openOnboarded(context).isPresent());
    }

    @Test
    public void theWipeErasesARealInstallUnderTheRealKeystore() throws Exception {
        onboard();
        final MediaObjectStore media = AppBoot.openMediaStore(context).orElseThrow();
        media.put(new byte[] {1, 2, 3});
        RelayJobs.ensurePeriodic(context);
        assertTrue(relayWorkPending());

        final DeliberateConfirmation.Confirmation confirmation = DeliberateConfirmation.issue(
                        DeliberateConfirmation.Action.EMERGENCY_WIPE, PHRASE, System.currentTimeMillis())
                .confirm(PHRASE, System.currentTimeMillis());
        assertTrue("every key went", AppWipe.execute(context, confirmation));

        assertFalse(
                "the wrapped data key's file is gone",
                AppBoot.keyRootFile(context).exists());
        assertFalse("the KEK's keystore alias is gone", aliasExists());
        assertFalse(
                "the next launch is not onboarded",
                AppBoot.openOnboarded(context).isPresent());
        final File[] photos = new File(context.getNoBackupFilesDir(), "media").listFiles();
        assertTrue("no photo file is left", photos == null || photos.length == 0);
        assertFalse("the scheduled relay work is cancelled", relayWorkPending());
    }
}
