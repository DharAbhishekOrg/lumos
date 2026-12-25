/*
 * Lumos - android-app/app / "Scan their code": the bottom sheet that reads a meet-by-code QR with the camera.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005, SRS-NFR-PRI-002
 * ADRs: ADR-019
 * Threading: main (camera frames are read on one frame thread and handed back)
 * Notes: WP-06 S11c2c. Draws ScanCodePresenter's views; holds no rules of its
 * own. The camera permission is asked for only here, after the tap (ADR-019
 * decision 4). CameraX (1.7.0) is bound to this sheet's own lifecycle, so the
 * camera turns off the moment the sheet closes, and only two use cases run:
 * the preview and a keep-only-latest analysis whose frames are read by
 * QrImage (ZXing core) on the frame thread. Pictures never leave that thread:
 * nothing is saved, sent or logged; only a read code's bytes reach the
 * presenter. The viewfinder is the same square "Your code" draws (CodeSide),
 * clipped to the extra-large corner.
 */

package com.lumos.app.nearby;

import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Outline;
import android.net.Uri;
import android.provider.Settings;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.camera.core.CameraInfoUnavailableException;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.common.util.concurrent.ListenableFuture;
import com.lumos.app.R;
import com.lumos.app.ble.MeetByCode;
import com.lumos.app.permissions.FeaturePermissions;
import com.lumos.app.qr.QrImage;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The scan sheet. */
final class ScanCodeSheet implements MeetByCode.Listener {

    /** A QR on a phone fills much of the frame, so a 720p analysis picture is plenty and quick to read. */
    private static final Size ANALYSIS_SIZE = new Size(1280, 720);

    private final Context context;
    private final MeetByCode meet;
    private final NearbyPanel.PermissionAsker asker;
    private final boolean visible;
    private final Executor main;
    private final ScanCodePresenter presenter;
    private BottomSheetDialog sheet;
    private View frame;
    private PreviewView preview;
    private View connecting;
    private TextView hint;
    private View state;
    private ImageView glyph;
    private TextView stateTitle;
    private TextView stateBody;
    private MaterialButton action;
    private View cancel;
    private ExecutorService frames;
    private boolean cameraBound;
    private ScanCodePresenter.Phase phase;

    /**
     * @param context the activity
     * @param meet the meet-by-code coordinator
     * @param asker asks for the camera permission, or null when this screen cannot ask
     * @param visible whether Visible Nearby is on
     */
    ScanCodeSheet(
            final Context context,
            final MeetByCode meet,
            final NearbyPanel.PermissionAsker asker,
            final boolean visible) {
        this.context = context;
        this.meet = meet;
        this.asker = asker;
        this.visible = visible;
        this.main = ContextCompat.getMainExecutor(context);
        this.presenter = new ScanCodePresenter(
                new ScanCodePresenter.Meets() {
                    @Override
                    public void scan(
                            final com.lumos.protocol.qr.QrBootstrap.Meet code,
                            final java.util.function.Consumer<Boolean> accepted) {
                        meet.scan(code, main, accepted);
                    }

                    @Override
                    public void cancel() {
                        meet.cancelScan();
                    }
                },
                System::currentTimeMillis,
                this::render);
    }

    /** Opens the sheet: the camera question, or the camera itself. */
    @SuppressLint("InflateParams") // a bottom sheet's content has no parent until setContentView
    void show() {
        sheet = new BottomSheetDialog(context);
        final View content = LayoutInflater.from(context).inflate(R.layout.sheet_scan_code, null, false);
        frame = content.findViewById(R.id.scan_frame);
        preview = content.findViewById(R.id.scan_preview);
        connecting = content.findViewById(R.id.scan_connecting);
        hint = content.findViewById(R.id.scan_hint);
        state = content.findViewById(R.id.scan_state);
        glyph = content.findViewById(R.id.scan_state_glyph);
        stateTitle = content.findViewById(R.id.scan_state_title);
        stateBody = content.findViewById(R.id.scan_state_body);
        action = content.findViewById(R.id.scan_action);
        cancel = content.findViewById(R.id.scan_cancel);
        sizeFrame();
        action.setOnClickListener(view -> act());
        cancel.setOnClickListener(view -> sheet.dismiss());
        sheet.setContentView(content);
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.setOnShowListener(dialog -> sheet.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED));
        sheet.setOnDismissListener(dialog -> {
            meet.setListener(null, main);
            presenter.close();
            if (frames != null) {
                frames.shutdown();
            }
        });
        closeWithTheScreen();
        meet.setListener(this, main);
        sheet.show();
        presenter.open(visible, cameraAllowed());
    }

    /** Closes the sheet: the camera turns off. */
    void dismiss() {
        if (sheet != null) {
            sheet.dismiss();
        }
    }

    /**
     * When the screen under the sheet goes away (turned, or closed), the sheet
     * closes with it, so the camera turns off and nothing draws into a window
     * that no longer exists.
     */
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

    /**
     * @param id a view id in the sheet
     * @return that view, or null before the sheet is shown (for the instrumented test)
     */
    View view(final int id) {
        return sheet == null ? null : sheet.findViewById(id);
    }

    @Override
    public void met(final String peerKey) {
        presenter.met();
    }

    @Override
    public void notConfirmed() {
        presenter.notConfirmed();
    }

    @Override
    public void shownTo(final String peerKey) {
        // The showing side's outcome; this sheet only scans.
    }

    private boolean cameraAllowed() {
        return camera().stream()
                .allMatch(
                        name -> ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED);
    }

    /** What scanning needs, from the one feature-to-permission table (SRS-ONB-004). */
    private static java.util.List<String> camera() {
        return FeaturePermissions.requiredRuntimePermissions(
                FeaturePermissions.Feature.MEET_BY_CODE_SCAN, android.os.Build.VERSION.SDK_INT);
    }

    /** The primary action, which depends on where the sheet is. */
    private void act() {
        if (phase == null) {
            return;
        }
        switch (phase) {
            case CAMERA_NEEDED -> askForCamera();
            case CAMERA_OFF -> openSettings();
            case NOT_CONFIRMED -> presenter.retry();
            default -> sheet.dismiss();
        }
    }

    private void askForCamera() {
        if (asker == null) {
            presenter.cameraAnswered(false);
            return;
        }
        asker.ask(camera().toArray(new String[0]), presenter::cameraAnswered);
    }

    /** This app's page in Settings, where the camera can be allowed; the sheet closes behind it. */
    private void openSettings() {
        final Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package", context.getPackageName(), null));
        try {
            context.startActivity(intent);
        } catch (final ActivityNotFoundException noSettings) {
            // A phone with no such page: closing is all that is left to do.
        }
        sheet.dismiss();
    }

    private void render(final ScanCodePresenter.View view) {
        phase = view.phase();
        final boolean camera = phase == ScanCodePresenter.Phase.LOOKING || phase == ScanCodePresenter.Phase.CONNECTING;
        frame.setVisibility(camera ? View.VISIBLE : View.GONE);
        hint.setVisibility(camera ? View.VISIBLE : View.GONE);
        connecting.setVisibility(phase == ScanCodePresenter.Phase.CONNECTING ? View.VISIBLE : View.GONE);
        hint.setText(
                switch (view.hint()) {
                    case POINT -> R.string.scan_code_hint_point;
                    case NOT_LUMOS -> R.string.scan_code_hint_not_lumos;
                    case RAN_OUT -> R.string.scan_code_hint_ran_out;
                });
        state.setVisibility(camera ? View.GONE : View.VISIBLE);
        cancel.setVisibility(phase == ScanCodePresenter.Phase.MET ? View.GONE : View.VISIBLE);
        drawState();
        if (camera && !cameraBound) {
            bindCamera();
        }
    }

    /** The glyph, words and action for the states without a camera picture. */
    private void drawState() {
        final int actionText;
        switch (phase) {
            case CAMERA_NEEDED -> {
                stateWith(
                        R.drawable.ic_qr_scan,
                        R.color.lumos_accent,
                        R.string.scan_code_camera_title,
                        R.string.perm_meet_by_code_scan_rationale);
                actionText = R.string.scan_code_camera_allow;
            }
            case CAMERA_OFF -> {
                stateWith(
                        R.drawable.ic_qr_scan,
                        R.color.lumos_ink_subtle,
                        R.string.scan_code_camera_off_title,
                        R.string.perm_meet_by_code_scan_denied);
                actionText = R.string.scan_code_open_settings;
            }
            case NO_CAMERA -> {
                stateWith(
                        R.drawable.ic_qr_scan,
                        R.color.lumos_ink_subtle,
                        R.string.scan_code_no_camera_title,
                        R.string.scan_code_no_camera_body);
                actionText = 0;
            }
            case NOT_VISIBLE -> {
                stateWith(
                        R.drawable.ic_tab_nearby,
                        R.color.lumos_ink_subtle,
                        R.string.scan_code_not_visible_title,
                        R.string.scan_code_not_visible_body);
                actionText = 0;
            }
            case MET -> {
                stateWith(
                        R.drawable.ic_tick_nearby,
                        R.color.lumos_live,
                        R.string.scan_code_met_title,
                        R.string.scan_code_met_body);
                actionText = R.string.show_code_done;
            }
            case NOT_CONFIRMED -> {
                stateWith(
                        R.drawable.ic_tick_failed,
                        R.color.lumos_amber,
                        R.string.scan_code_not_confirmed_title,
                        R.string.scan_code_not_confirmed_body);
                actionText = R.string.scan_code_try_again;
            }
            default -> actionText = 0;
        }
        action.setVisibility(actionText == 0 ? View.GONE : View.VISIBLE);
        if (actionText != 0) {
            action.setText(actionText);
        }
    }

    private void stateWith(final int drawable, final int tint, final int title, final int body) {
        glyph.setImageResource(drawable);
        glyph.setImageTintList(ContextCompat.getColorStateList(context, tint));
        stateTitle.setText(title);
        stateBody.setText(body);
    }

    /** The viewfinder: the CodeSide square, its picture clipped to the extra-large corner. */
    private void sizeFrame() {
        final int side = CodeSide.of(context);
        final ViewGroup.LayoutParams params = frame.getLayoutParams();
        params.width = side;
        params.height = side;
        frame.setLayoutParams(params);
        final float radius = context.getResources().getDimension(R.dimen.lumos_radius_xl);
        frame.setOutlineProvider(new RoundedSquare(radius));
        frame.setClipToOutline(true);
    }

    /** Starts the preview and the frame reader, bound to this sheet: closing the sheet turns the camera off. */
    private void bindCamera() {
        cameraBound = true;
        frames = Executors.newSingleThreadExecutor();
        final ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(context);
        future.addListener(
                () -> {
                    if (!sheet.isShowing()) {
                        return;
                    }
                    final ProcessCameraProvider provider;
                    try {
                        provider = future.get();
                    } catch (final ExecutionException noCamera) {
                        presenter.cameraUnavailable();
                        return;
                    } catch (final InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        presenter.cameraUnavailable();
                        return;
                    }
                    final Preview picture = new Preview.Builder().build();
                    picture.setSurfaceProvider(preview.getSurfaceProvider());
                    final ImageAnalysis analysis = new ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setResolutionSelector(new ResolutionSelector.Builder()
                                    .setResolutionStrategy(new ResolutionStrategy(
                                            ANALYSIS_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                                    .build())
                            .build();
                    analysis.setAnalyzer(frames, new FrameReader());
                    try {
                        provider.bindToLifecycle(sheet, lens(provider), picture, analysis);
                    } catch (final IllegalArgumentException | IllegalStateException noCamera) {
                        presenter.cameraUnavailable();
                    }
                },
                main);
    }

    /** The back camera, or the front one on a tablet or laptop that has only that. */
    private static CameraSelector lens(final ProcessCameraProvider provider) {
        try {
            return provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                    ? CameraSelector.DEFAULT_BACK_CAMERA
                    : CameraSelector.DEFAULT_FRONT_CAMERA;
        } catch (final CameraInfoUnavailableException unknown) {
            return CameraSelector.DEFAULT_BACK_CAMERA;
        }
    }

    /** The viewfinder's outline: its square with the given corner. */
    private static final class RoundedSquare extends ViewOutlineProvider {
        private final float radius;

        RoundedSquare(final float radius) {
            this.radius = radius;
        }

        @Override
        public void getOutline(final View view, final Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
        }
    }

    /** Reads each frame's brightness plane on the frame thread; only a read code's bytes go to the main thread. */
    private final class FrameReader implements ImageAnalysis.Analyzer {
        private byte[] luma = new byte[0];

        @Override
        public void analyze(final ImageProxy image) {
            try {
                final ImageProxy.PlaneProxy plane = image.getPlanes()[0];
                final ByteBuffer buffer = plane.getBuffer();
                if (luma.length != buffer.remaining()) {
                    luma = new byte[buffer.remaining()];
                }
                buffer.get(luma);
                final byte[] read = QrImage.readFrame(luma, plane.getRowStride(), image.getWidth(), image.getHeight());
                if (read.length > 0) {
                    main.execute(() -> presenter.read(read));
                }
            } finally {
                image.close();
            }
        }
    }
}
