/*
 * Lumos - android-app/app / The safety-code sheet: show your code, or scan theirs, and see Verified.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002, SRS-NFR-A11Y-003, TRS-UX-005
 * ADRs: ADR-005, ADR-019
 * Threading: main (the store work runs on the conversation's worker)
 * Notes: WP-06 S11d2b. Draws SafetyCodePresenter's views and holds no rules
 * of its own. The code is drawn by QrPicture at the CodeSide square on
 * Daylight paper, with full brightness while it shows; the camera is
 * QrCamera, bound to this sheet's lifecycle, asked for only on the tap. The
 * sheet closes with its screen. A match is written by the store before
 * "Verified" shows, and onVerified tells the conversation to show its tick.
 */

package com.lumos.app.conversation;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.lumos.app.R;
import com.lumos.app.qr.CodeSide;
import com.lumos.app.qr.QrCamera;
import com.lumos.app.qr.QrPicture;
import java.util.Arrays;
import java.util.function.Consumer;

/** The safety-code sheet for one conversation. */
final class SafetyCodeSheet {

    private static final long TICK_MILLIS = 1000L;

    /** Asks for runtime permissions; answers on the main thread. */
    interface CameraAsker {
        /** @param granted called with whether the camera was allowed */
        void ask(Consumer<Boolean> granted);
    }

    private final Context context;
    private final String name;
    private final CameraAsker asker;
    private final Runnable onVerified;
    private final SafetyCodePresenter presenter;
    private final QrCamera camera;
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private BottomSheetDialog sheet;
    private SafetyCodePresenter.View last;
    private byte[] drawn;

    /**
     * @param context the conversation screen
     * @param name the match's shown name
     * @param codes the store-backed half
     * @param asker asks for the camera
     * @param onVerified called once a scanned code matched
     */
    SafetyCodeSheet(
            final Context context,
            final String name,
            final SafetyCodePresenter.Codes codes,
            final CameraAsker asker,
            final Runnable onVerified) {
        this.context = context;
        this.name = name;
        this.asker = asker;
        this.onVerified = onVerified;
        this.camera = new QrCamera(context);
        this.presenter = new SafetyCodePresenter(codes, System::currentTimeMillis, this::render);
    }

    /**
     * Opens the sheet.
     *
     * @param first which tab to start on
     * @param cameraAllowed whether the camera is already allowed
     */
    @SuppressLint("InflateParams") // a bottom sheet's content has no parent until setContentView
    void show(final SafetyCodePresenter.Tab first, final boolean cameraAllowed) {
        sheet = new BottomSheetDialog(context);
        final View content = LayoutInflater.from(context).inflate(R.layout.sheet_safety_code, null, false);
        sheet.setContentView(content);
        view(R.id.sc_card).setBackground(QrPicture.paperCard(context));
        QrCamera.shapeViewfinder(view(R.id.sc_frame));
        final MaterialButtonToggleGroup tabs = view(R.id.sc_tabs);
        tabs.check(first == SafetyCodePresenter.Tab.SHOW ? R.id.sc_tab_show : R.id.sc_tab_scan);
        tabs.addOnButtonCheckedListener((group, id, checked) -> {
            if (checked) {
                presenter.switchTo(
                        id == R.id.sc_tab_show ? SafetyCodePresenter.Tab.SHOW : SafetyCodePresenter.Tab.SCAN);
            }
        });
        view(R.id.sc_action).setOnClickListener(v -> act());
        view(R.id.sc_close).setOnClickListener(v -> sheet.dismiss());
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.setOnShowListener(d -> sheet.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED));
        sheet.setOnDismissListener(d -> {
            ticker.removeCallbacks(tick);
            presenter.close();
            camera.stop();
        });
        closeWithTheScreen();
        sheet.show();
        presenter.open(first, cameraAllowed);
        ticker.postDelayed(tick, TICK_MILLIS);
    }

    /** Closes the sheet: the code comes down and the camera turns off. */
    void dismiss() {
        if (sheet != null) {
            sheet.dismiss();
        }
    }

    /**
     * @param id a view id in the sheet
     * @return that view, for the instrumented test
     */
    <T extends View> T view(final int id) {
        final T v = sheet.findViewById(id);
        if (v == null) {
            throw new IllegalStateException("the safety-code layout lost a view");
        }
        return v;
    }

    /** @return the presenter, so the instrumented test can hand it a read code */
    SafetyCodePresenter presenter() {
        return presenter;
    }

    private void tick() {
        presenter.tick();
        ticker.postDelayed(tick, TICK_MILLIS);
    }

    private void act() {
        if (last == null) {
            return;
        }
        switch (last.phase()) {
            case CAMERA_NEEDED -> asker.ask(presenter::cameraAnswered);
            case CAMERA_OFF -> openSettings();
            case MISMATCH -> presenter.retry();
            default -> sheet.dismiss();
        }
    }

    /** This app's page in Settings, where the camera can be allowed; the sheet closes behind it. */
    private void openSettings() {
        try {
            context.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", context.getPackageName(), null)));
        } catch (final ActivityNotFoundException noSettings) {
            // A phone with no such page: closing is all that is left to do.
        }
        sheet.dismiss();
    }

    private void render(final SafetyCodePresenter.View v) {
        final SafetyCodePresenter.Phase was = last == null ? null : last.phase();
        last = v;
        final boolean showTab = v.tab() == SafetyCodePresenter.Tab.SHOW;
        final boolean code =
                v.phase() == SafetyCodePresenter.Phase.SHOWING || v.phase() == SafetyCodePresenter.Phase.MAKING;
        final boolean cameraOn = v.cameraOn();
        view(R.id.sc_card).setVisibility(code ? View.VISIBLE : View.GONE);
        view(R.id.sc_frame).setVisibility(cameraOn ? View.VISIBLE : View.GONE);
        view(R.id.sc_checking)
                .setVisibility(v.phase() == SafetyCodePresenter.Phase.CHECKING ? View.VISIBLE : View.GONE);
        this.<TextView>view(R.id.sc_explainer)
                .setText(context.getString(
                        showTab ? R.string.safety_code_show_explainer : R.string.safety_code_scan_explainer, name));
        drawCode(v.payload());
        view(R.id.sc_code).setContentDescription(context.getString(R.string.safety_code_image_description, name));
        final TextView status = view(R.id.sc_status);
        status.setVisibility(code || cameraOn ? View.VISIBLE : View.GONE);
        status.setText(statusText(v));
        drawState(v.phase());
        brightness(v.phase() == SafetyCodePresenter.Phase.SHOWING);
        if (cameraOn) {
            camera.start(sheet, view(R.id.sc_preview), sheet::isShowing, presenter::read, presenter::cameraUnavailable);
        } else {
            camera.stop(); // the camera is never on behind the code or a result
        }
        if (v.phase() == SafetyCodePresenter.Phase.VERIFIED && was != SafetyCodePresenter.Phase.VERIFIED) {
            onVerified.run();
        }
    }

    private String statusText(final SafetyCodePresenter.View v) {
        return switch (v.phase()) {
            case MAKING -> context.getString(R.string.show_code_making);
            case SHOWING -> context.getString(R.string.show_code_countdown, v.countdown());
            case LOOKING ->
                switch (v.hint()) {
                    case POINT -> context.getString(R.string.scan_code_hint_point);
                    case NOT_A_SAFETY_CODE -> context.getString(R.string.safety_code_hint_not_safety, name);
                    case RAN_OUT -> context.getString(R.string.scan_code_hint_ran_out);
                };
            default -> "";
        };
    }

    private void drawCode(final byte[] payload) {
        final ImageView image = view(R.id.sc_code);
        final int side = CodeSide.of(context);
        if (payload == null) {
            image.setImageDrawable(null);
            image.setMinimumWidth(side);
            image.setMinimumHeight(side);
            drawn = null;
        } else if (!Arrays.equals(payload, drawn)) {
            image.setImageBitmap(QrPicture.of(context, payload, side));
            drawn = payload;
        }
    }

    /** The glyph, words and action for every state without a code or a camera picture. */
    private void drawState(final SafetyCodePresenter.Phase phase) {
        final View state = view(R.id.sc_state);
        final MaterialButton action = view(R.id.sc_action);
        int actionText = 0;
        boolean shown = true;
        switch (phase) {
            case UNAVAILABLE ->
                stateWith(
                        R.drawable.ic_safety_number,
                        R.color.lumos_ink_subtle,
                        context.getString(R.string.safety_code_unavailable_title),
                        context.getString(R.string.safety_code_unavailable_body));
            case CAMERA_NEEDED -> {
                stateWith(
                        R.drawable.ic_qr_scan,
                        R.color.lumos_accent,
                        context.getString(R.string.scan_code_camera_title),
                        context.getString(R.string.perm_meet_by_code_scan_rationale));
                actionText = R.string.scan_code_camera_allow;
            }
            case CAMERA_OFF -> {
                stateWith(
                        R.drawable.ic_qr_scan,
                        R.color.lumos_ink_subtle,
                        context.getString(R.string.scan_code_camera_off_title),
                        context.getString(R.string.perm_meet_by_code_scan_denied));
                actionText = R.string.scan_code_open_settings;
            }
            case NO_CAMERA ->
                stateWith(
                        R.drawable.ic_qr_scan,
                        R.color.lumos_ink_subtle,
                        context.getString(R.string.scan_code_no_camera_title),
                        context.getString(R.string.scan_code_no_camera_body));
            case VERIFIED -> {
                stateWith(
                        R.drawable.ic_verified,
                        R.color.lumos_live,
                        context.getString(R.string.safety_code_verified_title),
                        context.getString(R.string.safety_code_verified_body, name));
                actionText = R.string.show_code_done;
            }
            case MISMATCH -> {
                stateWith(
                        R.drawable.ic_tick_failed,
                        R.color.lumos_amber,
                        context.getString(R.string.safety_code_mismatch_title),
                        context.getString(R.string.safety_code_mismatch_body, name));
                actionText = R.string.scan_code_try_again;
            }
            default -> shown = false;
        }
        state.setVisibility(shown ? View.VISIBLE : View.GONE);
        action.setVisibility(actionText == 0 ? View.GONE : View.VISIBLE);
        if (actionText != 0) {
            action.setText(actionText);
        }
        // Verified has one way out: "Done" already closes the sheet, so a second "Close" goes.
        view(R.id.sc_close).setVisibility(phase == SafetyCodePresenter.Phase.VERIFIED ? View.GONE : View.VISIBLE);
    }

    private void stateWith(final int drawable, final int tint, final String title, final String body) {
        final ImageView glyph = view(R.id.sc_state_glyph);
        glyph.setImageResource(drawable);
        glyph.setImageTintList(ContextCompat.getColorStateList(context, tint));
        this.<TextView>view(R.id.sc_state_title).setText(title);
        this.<TextView>view(R.id.sc_state_body).setText(body);
    }

    /** Full brightness only while a code shows, the way boarding passes do; given back otherwise. */
    private void brightness(final boolean full) {
        final Window window = sheet == null ? null : sheet.getWindow();
        if (window == null || !window.getDecorView().isAttachedToWindow()) {
            return;
        }
        final WindowManager.LayoutParams params = window.getAttributes();
        params.screenBrightness = full
                ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
                : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        window.setAttributes(params);
    }

    /** When the screen under the sheet goes away, the sheet closes with it. */
    private void closeWithTheScreen() {
        if (context instanceof LifecycleOwner owner) {
            owner.getLifecycle().addObserver(new DefaultLifecycleObserver() {
                @Override
                public void onDestroy(final LifecycleOwner gone) {
                    gone.getLifecycle().removeObserver(this);
                    dismiss();
                }
            });
        }
    }
}
