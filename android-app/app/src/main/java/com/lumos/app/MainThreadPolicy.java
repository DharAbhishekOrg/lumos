/*
 * Lumos - android-app/app / The main thread only draws: StrictMode and a crypto guard in debug builds.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-PERF-004, SRS-NFR-PERF-003, SRS-NFR-REL-003
 * ADRs: -
 * Threading: main (install); the guard runs on any thread
 * Notes: SRS-NFR-PERF-004 says no cryptography, BLE parsing, media decoding,
 * disk I/O or network work may run synchronously on the main thread. Under
 * the instrumented suite (LumosTestRunner) StrictMode watches the main
 * thread for disk reads and writes, network and "custom slow calls", and is
 * fatal for a violation whose stack passes through Lumos's own code, so a
 * regression fails CI instead of reaching a phone. Violations raised purely
 * inside the platform or a library (font loading, a framework preference
 * read) are ignored: they are not ours to fix in place. Debug builds wrap
 * the installed crypto backend so every X25519, Ed25519 and AEAD call notes
 * a custom slow call; StrictMode reports it only on a thread whose policy
 * asks, which is the main thread under the suite. Nothing is logged
 * (SRS-NFR-SEC-013), the owner's debug phone never crashes for a slow call,
 * and release builds are untouched: nothing is installed, nothing wrapped.
 */

package com.lumos.app;

import android.os.Build;
import android.os.StrictMode;
import android.os.strictmode.Violation;
import androidx.annotation.RequiresApi;
import com.lumos.protocol.wire.CryptoBackend;
import java.security.GeneralSecurityException;

/** Debug-only guards that keep work off the main thread. */
public final class MainThreadPolicy {

    private static final String OURS = "com.lumos.";
    private static final String SELF = MainThreadPolicy.class.getName();

    private MainThreadPolicy() {
        throw new AssertionError("no instances");
    }

    /**
     * Makes main-thread work in Lumos code fatal. Call on the main thread,
     * from the instrumented suite's runner only. Needs API 28 for the
     * listener; on older devices it does nothing.
     */
    public static void installFatal() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return;
        }
        StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder()
                .detectDiskReads()
                .detectDiskWrites()
                .detectNetwork()
                .detectCustomSlowCalls()
                .penaltyListener(Runnable::run, MainThreadPolicy::onViolation)
                .build());
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private static void onViolation(final Violation violation) {
        if (ours(violation.getStackTrace())) {
            throw new IllegalStateException("main-thread work in Lumos code (SRS-NFR-PERF-004)", violation);
        }
    }

    /**
     * Whether a violation's stack passes through Lumos's own code - not this
     * guard, and not a test class driving it.
     *
     * @param stack the violation's stack
     * @return true when a Lumos frame put the work on the main thread
     */
    static boolean ours(final StackTraceElement[] stack) {
        for (final StackTraceElement frame : stack) {
            final String cls = frame.getClassName();
            if (cls.startsWith(OURS) && !cls.startsWith(SELF) && !isTest(cls)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTest(final String cls) {
        final int nested = cls.indexOf('$');
        final String outer = nested < 0 ? cls : cls.substring(0, nested);
        return outer.endsWith("Test") || outer.endsWith("Tests") || outer.endsWith("TestRunner");
    }

    /**
     * Wraps a crypto backend so every operation notes a custom slow call,
     * which StrictMode reports on the main thread only.
     *
     * @param inner the real backend
     * @param debug whether this is a debug build; release builds get {@code inner} back unchanged
     * @return the backend to install
     */
    public static CryptoBackend guard(final CryptoBackend inner, final boolean debug) {
        return debug ? new Guarded(inner) : inner;
    }

    /**
     * @param backend an installed backend
     * @return the real backend under the debug wrapper, or {@code backend} itself
     */
    public static CryptoBackend unwrap(final CryptoBackend backend) {
        return backend instanceof Guarded guarded ? guarded.inner : backend;
    }

    /** The debug wrapper: notes, then delegates. */
    private static final class Guarded implements CryptoBackend {
        private static final String NOTE = "cryptography on the main thread";
        private final CryptoBackend inner;

        Guarded(final CryptoBackend inner) {
            this.inner = inner;
        }

        @Override
        public byte[] x25519(final byte[] privateScalar, final byte[] peerPublic) throws GeneralSecurityException {
            StrictMode.noteSlowCall(NOTE);
            return inner.x25519(privateScalar, peerPublic);
        }

        @Override
        public byte[] x25519Base(final byte[] privateScalar) throws GeneralSecurityException {
            StrictMode.noteSlowCall(NOTE);
            return inner.x25519Base(privateScalar);
        }

        @Override
        public boolean ed25519Verify(final byte[] publicKey, final byte[] message, final byte[] signature) {
            StrictMode.noteSlowCall(NOTE);
            return inner.ed25519Verify(publicKey, message, signature);
        }

        @Override
        public byte[] aeadSeal(final byte[] key, final byte[] nonce, final byte[] plaintext, final byte[] aad)
                throws GeneralSecurityException {
            StrictMode.noteSlowCall(NOTE);
            return inner.aeadSeal(key, nonce, plaintext, aad);
        }

        @Override
        public byte[] aeadOpen(final byte[] key, final byte[] nonce, final byte[] ciphertext, final byte[] aad)
                throws GeneralSecurityException {
            StrictMode.noteSlowCall(NOTE);
            return inner.aeadOpen(key, nonce, ciphertext, aad);
        }
    }
}
