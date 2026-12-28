/*
 * Lumos - android-app/app / The camera that reads codes: a preview and a frame reader, bound to one screen.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, SRS-IDN-005, SRS-NFR-PRI-002
 * ADRs: ADR-019
 * Threading: main to start; frames are read on one frame thread and handed back
 * Notes: WP-06 S11d2b, moved out of ScanCodeSheet so meet-by-code and the
 * safety code read the camera the same way. CameraX (1.7.0) is bound to the
 * lifecycle it is given (the sheet's own), so the camera turns off the moment
 * that sheet closes (or sooner, on stop(), when a sheet leaves scanning), and
 * only two use cases run: the preview and a
 * keep-only-latest analysis whose brightness planes QrImage reads on the
 * frame thread. Pictures never leave that thread: nothing is saved, sent or
 * logged; only a read code's bytes are handed back, on the main thread. The
 * back camera, or the front one on a tablet or laptop that has only that.
 * The viewfinder helper clips the preview to the CodeSide square with the
 * extra-large corner.
 */

package com.lumos.app.qr;

import android.content.Context;
import android.graphics.Outline;
import android.util.Size;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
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
import androidx.lifecycle.LifecycleOwner;
import com.google.common.util.concurrent.ListenableFuture;
import com.lumos.app.R;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One screen's code-reading camera. */
public final class QrCamera {

    /** A QR on a phone fills much of the frame, so a 720p analysis picture is plenty and quick to read. */
    private static final Size ANALYSIS_SIZE = new Size(1280, 720);

    private final Context context;
    private final Executor main;
    private ExecutorService frames;
    private ProcessCameraProvider provider;
    private boolean started;

    /** @param context the screen */
    public QrCamera(final Context context) {
        this.context = context;
        this.main = ContextCompat.getMainExecutor(context);
    }

    /**
     * Sizes a viewfinder to the CodeSide square and clips it to the extra-large corner.
     *
     * @param frame the view holding the preview
     */
    public static void shapeViewfinder(final View frame) {
        final Context context = frame.getContext();
        final int side = CodeSide.of(context);
        final ViewGroup.LayoutParams params = frame.getLayoutParams();
        params.width = side;
        params.height = side;
        frame.setLayoutParams(params);
        frame.setOutlineProvider(new RoundedSquare(context.getResources().getDimension(R.dimen.lumos_radius_xl)));
        frame.setClipToOutline(true);
    }

    /**
     * Starts the camera once; later calls do nothing.
     *
     * @param owner the lifecycle the camera lives in (the sheet's), so closing it turns the camera off
     * @param preview where the picture shows
     * @param alive whether the screen is still showing when the camera is ready
     * @param read each read code's bytes, on the main thread
     * @param unavailable when no camera can be used, on the main thread
     */
    public void start(
            final LifecycleOwner owner,
            final PreviewView preview,
            final BooleanSupplier alive,
            final Consumer<byte[]> read,
            final Runnable unavailable) {
        if (started) {
            return;
        }
        started = true;
        frames = Executors.newSingleThreadExecutor();
        final ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(context);
        future.addListener(
                () -> {
                    if (!alive.getAsBoolean() || !started) {
                        return;
                    }
                    try {
                        provider = future.get();
                    } catch (final ExecutionException noCamera) {
                        unavailable.run();
                        return;
                    } catch (final InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        unavailable.run();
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
                    analysis.setAnalyzer(frames, new FrameReader(main, read));
                    try {
                        provider.bindToLifecycle(owner, lens(provider), picture, analysis);
                    } catch (final IllegalArgumentException | IllegalStateException noCamera) {
                        unavailable.run();
                    }
                },
                main);
    }

    /**
     * Turns the camera off now (the screen moved away from scanning, or closed)
     * and lets the frame thread go; start() may run it again.
     */
    public void stop() {
        started = false;
        if (provider != null) {
            provider.unbindAll();
            provider = null;
        }
        if (frames != null) {
            frames.shutdown();
            frames = null;
        }
    }

    /** The back camera, or the front one on a tablet or laptop that has only that. */
    private static CameraSelector lens(final ProcessCameraProvider cameras) {
        try {
            return cameras.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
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
    private static final class FrameReader implements ImageAnalysis.Analyzer {
        private final Executor main;
        private final Consumer<byte[]> read;
        private byte[] luma = new byte[0];

        FrameReader(final Executor main, final Consumer<byte[]> read) {
            this.main = main;
            this.read = read;
        }

        @Override
        public void analyze(final ImageProxy image) {
            try {
                final ImageProxy.PlaneProxy plane = image.getPlanes()[0];
                final ByteBuffer buffer = plane.getBuffer();
                if (luma.length != buffer.remaining()) {
                    luma = new byte[buffer.remaining()];
                }
                buffer.get(luma);
                final byte[] code = QrImage.readFrame(luma, plane.getRowStride(), image.getWidth(), image.getHeight());
                if (code.length > 0) {
                    main.execute(() -> read.accept(code));
                }
            } finally {
                image.close();
            }
        }
    }
}
