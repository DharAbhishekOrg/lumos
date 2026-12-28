/*
 * Lumos - android-app/app / A conversation's safety number, safety code and Verified tick.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PERF-004, SRS-NFR-A11Y-003
 * ADRs: ADR-005, ADR-019
 * Threading: main (every store call goes to the conversation's worker and back)
 * Notes: WP-06 S11d2b, moved out of ConversationActivity to keep it within
 * its TRS-CODE-004 budget. Opens the safety number (derived on the worker),
 * the safety-code sheet on either tab, and keeps the header's Verified tick
 * in step with the store: read on resume and after a scanned code matched.
 * The camera permission is asked for only on the tap on "Allow camera",
 * through a launcher registered when the screen is created.
 */

package com.lumos.app.conversation;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.google.android.material.snackbar.Snackbar;
import com.lumos.app.R;
import com.lumos.app.chat.SafetyCodes;
import com.lumos.protocol.safety.SafetyNumber;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One conversation's safety flows. */
final class ConversationSafetyFlow {

    private final AppCompatActivity activity;
    private final Supplier<ConversationPresenter> presenter;
    private final Supplier<Executor> worker;
    private final Handler main;
    private final Supplier<String> name;
    private final ActivityResultLauncher<String> cameraLauncher;
    private Consumer<Boolean> cameraAnswer;
    private SafetyNumberSheet numberSheet;
    private SafetyCodeSheet codeSheet;
    private boolean verified;

    /**
     * Registers the camera launcher; call while the screen is being created.
     *
     * @param activity the conversation screen
     * @param presenter its presenter, once made
     * @param worker its worker, once made
     * @param main its main-thread handler
     * @param name the match's shown name
     */
    ConversationSafetyFlow(
            final AppCompatActivity activity,
            final Supplier<ConversationPresenter> presenter,
            final Supplier<Executor> worker,
            final Handler main,
            final Supplier<String> name) {
        this.activity = activity;
        this.presenter = presenter;
        this.worker = worker;
        this.main = main;
        this.name = name;
        this.cameraLauncher =
                activity.registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                    final Consumer<Boolean> answer = cameraAnswer;
                    cameraAnswer = null;
                    if (answer != null) {
                        answer.accept(granted);
                    }
                });
    }

    /** Derives the safety number on the worker, then shows it with the safety-code actions. */
    void showSafetyNumber() {
        final String shown = name.get();
        worker.get().execute(() -> {
            final Optional<SafetyNumber> number = presenter.get().safetyNumber();
            final boolean isVerified = presenter.get().verified();
            main.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (number.isEmpty()) {
                    Snackbar.make(
                                    activity.findViewById(R.id.conversation_root),
                                    R.string.safety_number_unavailable,
                                    Snackbar.LENGTH_LONG)
                            .show();
                    return;
                }
                numberSheet = SafetyNumberSheet.show(activity, shown, number.get(), isVerified, this::openCodes);
            });
        });
    }

    /** @param tab which tab the safety-code sheet opens on */
    void openCodes(final SafetyCodePresenter.Tab tab) {
        codeSheet = new SafetyCodeSheet(activity, name.get(), new StoreCodes(), this::askCamera, this::refreshVerified);
        codeSheet.show(tab, cameraAllowed());
    }

    /** Reads the Verified mark on the worker and shows or hides the header's tick. */
    void refreshVerified() {
        final Executor w = worker.get();
        if (w == null || presenter.get() == null) {
            return;
        }
        w.execute(() -> {
            final boolean now = presenter.get().verified();
            main.post(() -> showVerified(now));
        });
    }

    /** @return the last safety-number sheet opened, for the instrumented test */
    SafetyNumberSheet numberSheet() {
        return numberSheet;
    }

    /** @return the last safety-code sheet opened, for the instrumented test */
    SafetyCodeSheet codeSheet() {
        return codeSheet;
    }

    /** @return whether the header shows Verified, for the instrumented test */
    boolean verifiedShown() {
        return verified;
    }

    private void showVerified(final boolean isVerified) {
        verified = isVerified;
        if (!(activity.findViewById(R.id.conversation_name) instanceof TextView title)) {
            return;
        }
        title.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, isVerified ? R.drawable.ic_verified : 0, 0);
        title.setCompoundDrawablePadding(activity.getResources().getDimensionPixelSize(R.dimen.lumos_space_2));
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(
                title, ContextCompat.getColorStateList(activity, R.color.lumos_live));
        title.setContentDescription(
                isVerified ? activity.getString(R.string.conversation_name_verified, title.getText()) : null);
    }

    private boolean cameraAllowed() {
        return ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void askCamera(final Consumer<Boolean> granted) {
        cameraAnswer = granted;
        cameraLauncher.launch(Manifest.permission.CAMERA);
    }

    /** The store half on the conversation's worker, answering on the main thread. */
    private final class StoreCodes implements SafetyCodePresenter.Codes {
        @Override
        public void make(final Consumer<Optional<SafetyCodes.Shown>> done) {
            worker.get().execute(() -> {
                final Optional<SafetyCodes.Shown> made = presenter.get().showSafetyCode();
                main.post(() -> done.accept(made));
            });
        }

        @Override
        public void scan(final byte[] payload, final Consumer<SafetyCodes.Outcome> done) {
            worker.get().execute(() -> {
                final SafetyCodes.Outcome outcome = presenter.get().scanSafetyCode(payload);
                main.post(() -> done.accept(outcome));
            });
        }
    }
}
