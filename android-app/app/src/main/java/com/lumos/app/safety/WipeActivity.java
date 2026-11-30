/*
 * Lumos - android-app/app / The emergency wipe screen: consequences, typed words, erase, close.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-SAF-009, SRS-SAF-010
 * ADRs: ADR-003
 * Threading: main (the wipe itself runs on its own thread)
 * Notes: Opening the screen issues the challenge, because showing the
 * consequences is what DeliberateConfirmation calls issuing. The erase button
 * does nothing until the typed words match inside the window; a miss issues
 * a fresh challenge. The wipe runs off the main thread (it opens the keystore
 * and the database). Afterwards the screen says so, stops the nearby service
 * and ends the process, so no unlocked key stays in memory; the next launch
 * finds no key root and starts at onboarding. The screen is FLAG_SECURE: it
 * is the one place a person may be under pressure, and it should not appear
 * in screenshots or the recent-apps view.
 */

package com.lumos.app.safety;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import com.lumos.app.AppWipe;
import com.lumos.app.R;
import com.lumos.app.ble.ProximityService;

/** Emergency wipe. */
public final class WipeActivity extends AppCompatActivity {

    private static final long CLOSE_AFTER_MILLIS = 1500L;

    private final Handler main = new Handler(Looper.getMainLooper());
    private DeliberateConfirmation.Challenge challenge;
    private boolean running;

    @Override
    protected void onCreate(final Bundle saved) {
        super.onCreate(saved);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.activity_wipe);
        ViewCompat.setAccessibilityHeading(findViewById(R.id.wipe_heading), true);
        challenge = issue();
        findViewById(R.id.wipe_button).setOnClickListener(v -> erase());
        findViewById(R.id.wipe_cancel).setOnClickListener(v -> finish());
    }

    private DeliberateConfirmation.Challenge issue() {
        return DeliberateConfirmation.issue(
                DeliberateConfirmation.Action.EMERGENCY_WIPE,
                getString(R.string.wipe_confirm_phrase),
                System.currentTimeMillis());
    }

    private void erase() {
        if (running) {
            return;
        }
        final TextView status = findViewById(R.id.wipe_status);
        final EditText phrase = findViewById(R.id.wipe_phrase);
        final DeliberateConfirmation.Confirmation confirmation;
        try {
            confirmation = challenge.confirm(phrase.getText().toString(), System.currentTimeMillis());
        } catch (final DeliberateConfirmation.NotConfirmedException notYet) {
            challenge = issue();
            status.setText(R.string.wipe_not_confirmed);
            return;
        }
        running = true;
        findViewById(R.id.wipe_button).setEnabled(false);
        findViewById(R.id.wipe_cancel).setEnabled(false);
        phrase.setEnabled(false);
        status.setText(R.string.wipe_running);
        final Context app = getApplicationContext();
        new Thread(
                        () -> {
                            ProximityService.stop(app);
                            final boolean erased = AppWipe.execute(app, confirmation);
                            main.post(() -> {
                                status.setText(erased ? R.string.wipe_done : R.string.wipe_partial);
                                main.postDelayed(this::close, CLOSE_AFTER_MILLIS);
                            });
                        },
                        "lumos-wipe")
                .start();
    }

    private void close() {
        finishAndRemoveTask();
        Process.killProcess(Process.myPid());
    }
}
