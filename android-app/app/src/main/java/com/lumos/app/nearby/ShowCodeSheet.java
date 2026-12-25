/*
 * Lumos - android-app/app / "Your code": the bottom sheet that shows the meet-by-code QR.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, TRS-UX-005, SRS-NFR-PRI-002
 * ADRs: ADR-019, ADR-020
 * Threading: main
 * Notes: WP-06 S11c2. Draws ShowCodePresenter's views; holds no rules of its own.
 * The code is sized from the screen: the sheet's width (Material caps a
 * bottom sheet at 640 dp on large screens) less its margins, and at most
 * QR_HEIGHT_SHARE of the screen's height, so a landscape phone or a folded
 * screen still shows the whole code with the Done button in reach. It is
 * drawn at a whole number of pixels per module, so every module is a crisp
 * square at any density. The card uses the Daylight paper and ink tokens in
 * both themes (16:1), read through a light-mode configuration, so cameras
 * always get dark-on-light. While a code is on screen the sheet asks for full
 * brightness, the way boarding passes do, and gives it back when it closes.
 */

package com.lumos.app.nearby;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.zxing.common.BitMatrix;
import com.lumos.app.R;
import com.lumos.app.ble.MeetByCode;
import com.lumos.app.qr.QrImage;
import java.util.concurrent.Executor;

/** The show-code sheet. */
final class ShowCodeSheet implements MeetByCode.Listener {

    private static final long TICK_MILLIS = 1000L;
    /** Material's largest bottom-sheet width; the sheet never grows past it. */
    private static final int SHEET_MAX_WIDTH_DP = 640;
    /** At most this share of the screen's height goes to the code. */
    private static final float QR_HEIGHT_SHARE = 0.45f;

    private final Context context;
    private final MeetByCode meet;
    private final Executor main;
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final ShowCodePresenter presenter;
    private BottomSheetDialog sheet;
    private ImageView image;
    private View making;
    private View used;
    private View card;
    private TextView status;
    private byte[] drawnPayload;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            presenter.tick();
            ticker.postDelayed(this, TICK_MILLIS);
        }
    };

    ShowCodeSheet(final Context context, final MeetByCode meet) {
        this.context = context;
        this.meet = meet;
        this.main = ContextCompat.getMainExecutor(context);
        this.presenter = new ShowCodePresenter(
                new ShowCodePresenter.Codes() {
                    @Override
                    public void make(final java.util.function.Consumer<java.util.Optional<MeetByCode.Shown>> done) {
                        meet.show(main, done);
                    }

                    @Override
                    public void stop() {
                        meet.stopShowing();
                    }
                },
                System::currentTimeMillis,
                this::render);
    }

    /** Opens the sheet and asks for a code. */
    @SuppressLint("InflateParams") // a bottom sheet's content has no parent until setContentView
    void show() {
        sheet = new BottomSheetDialog(context);
        final View content = LayoutInflater.from(context).inflate(R.layout.sheet_show_code, null, false);
        image = content.findViewById(R.id.code_image);
        making = content.findViewById(R.id.code_making);
        used = content.findViewById(R.id.code_used);
        card = content.findViewById(R.id.code_card);
        status = content.findViewById(R.id.code_status);
        card.setBackground(paperCard());
        content.findViewById(R.id.code_done).setOnClickListener(view -> sheet.dismiss());
        sheet.setContentView(content);
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.setOnShowListener(dialog -> sheet.getBehavior()
                .setState(com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED));
        sheet.setOnDismissListener(dialog -> {
            ticker.removeCallbacks(tick);
            meet.setListener(null, main);
            presenter.close();
        });
        closeWithTheScreen();
        meet.setListener(this, main);
        sheet.show();
        presenter.open();
        ticker.postDelayed(tick, TICK_MILLIS);
    }

    /** Closes the sheet: the code comes down. */
    void dismiss() {
        if (sheet != null) {
            sheet.dismiss();
        }
    }

    /**
     * When the screen under the sheet goes away (turned, or closed), the sheet
     * closes with it, so the code comes down and the countdown stops instead of
     * drawing into a window that no longer exists.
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
        // The scanning side's outcome; this sheet only shows.
    }

    @Override
    public void notConfirmed() {
        // The scanning side's outcome; this sheet only shows.
    }

    @Override
    public void shownTo(final String peerKey) {
        presenter.shownTo();
    }

    private void render(final ShowCodePresenter.View view) {
        final ShowCodePresenter.Phase phase = view.phase();
        making.setVisibility(phase == ShowCodePresenter.Phase.MAKING ? View.VISIBLE : View.GONE);
        card.setVisibility(
                phase == ShowCodePresenter.Phase.USED || phase == ShowCodePresenter.Phase.NOT_VISIBLE
                        ? View.GONE
                        : View.VISIBLE);
        used.setVisibility(phase == ShowCodePresenter.Phase.USED ? View.VISIBLE : View.GONE);
        final byte[] payload = view.payload();
        if (payload == null) {
            image.setImageDrawable(null);
            image.setMinimumWidth(side());
            image.setMinimumHeight(side());
            drawnPayload = null;
        } else if (!java.util.Arrays.equals(payload, drawnPayload)) {
            image.setImageBitmap(bitmap(QrImage.draw(payload), side()));
            drawnPayload = payload;
        }
        status.setText(
                switch (phase) {
                    case MAKING -> context.getString(R.string.show_code_making);
                    case SHOWING -> context.getString(R.string.show_code_countdown, view.countdown());
                    case NOT_VISIBLE -> context.getString(R.string.show_code_not_visible);
                    case USED -> "";
                });
        brightness(phase == ShowCodePresenter.Phase.SHOWING);
    }

    /** The code's side in pixels: the sheet's width less its margins, capped by the screen's height. */
    private int side() {
        final Resources res = context.getResources();
        final Configuration config = res.getConfiguration();
        final float density = res.getDisplayMetrics().density;
        final int margins = 2
                * (res.getDimensionPixelSize(R.dimen.lumos_space_6) + res.getDimensionPixelSize(R.dimen.lumos_space_4));
        final int byWidth = Math.round(Math.min(config.screenWidthDp, SHEET_MAX_WIDTH_DP) * density) - margins;
        final int byHeight = Math.round(config.screenHeightDp * density * QR_HEIGHT_SHARE);
        return Math.max(0, Math.min(byWidth, byHeight));
    }

    /** The modules at a whole number of pixels each, as close to `side` as that allows. */
    private Bitmap bitmap(final BitMatrix modules, final int side) {
        final int count = modules.getWidth();
        final int scale = Math.max(1, side / count);
        final int size = count * scale;
        final Context paper = daylight();
        final int ink = ContextCompat.getColor(paper, R.color.lumos_ink);
        final int ground = ContextCompat.getColor(paper, R.color.lumos_canvas);
        final int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                pixels[y * size + x] = modules.get(x / scale, y / scale) ? ink : ground;
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }

    /** The card: Daylight paper with the extra-large corner, in both themes. */
    private GradientDrawable paperCard() {
        final GradientDrawable shape = new GradientDrawable();
        shape.setColor(ContextCompat.getColor(daylight(), R.color.lumos_canvas));
        shape.setCornerRadius(context.getResources().getDimension(R.dimen.lumos_radius_xl));
        return shape;
    }

    /** This context as Daylight, to read the paper and ink tokens whatever the theme. */
    private Context daylight() {
        final Configuration light = new Configuration(context.getResources().getConfiguration());
        light.uiMode = (light.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_NO;
        return context.createConfigurationContext(light);
    }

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
}
