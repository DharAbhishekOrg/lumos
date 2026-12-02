/*
 * Lumos - android-app/app / Tests: which main-thread violations are Lumos's to fix.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-PERF-004, TRS-TST-001
 * ADRs: -
 * Threading: test-only
 * Notes: The filter that decides whether a StrictMode violation fails the
 * instrumented suite: a Lumos frame anywhere in the stack does; the guard
 * itself, test classes and platform-only stacks do not. The release path is
 * checked too: guard() hands the real backend back untouched.
 */

package com.lumos.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.protocol.wire.CryptoBackend;
import org.junit.jupiter.api.Test;

class MainThreadPolicyTest {

    private static StackTraceElement at(final String cls) {
        return new StackTraceElement(cls, "m", "F.java", 1);
    }

    @Test
    void aLumosFrameAnywhereInTheStackMakesItOurs() {
        assertTrue(MainThreadPolicy.ours(new StackTraceElement[] {
            at("android.os.StrictMode"),
            at("java.io.FileInputStream"),
            at("com.lumos.app.store.LocalStore"),
            at("android.app.Activity")
        }));
    }

    @Test
    void platformOnlyStacksTheGuardAndTestsAreNot() {
        assertFalse(MainThreadPolicy.ours(
                new StackTraceElement[] {at("android.graphics.Typeface"), at("android.app.ActivityThread")}));
        assertFalse(MainThreadPolicy.ours(
                new StackTraceElement[] {at("com.lumos.app.MainThreadPolicy$Guarded"), at("android.os.StrictMode")}));
        assertFalse(MainThreadPolicy.ours(new StackTraceElement[] {
            at("com.lumos.app.wipe.WipeInstrumentedTest"),
            at("com.lumos.app.LumosTestRunner"),
            at("com.lumos.app.conversation.ConversationPresenterTest$Scripted")
        }));
    }

    @Test
    void releaseBuildsInstallTheRealBackendUntouched() {
        final CryptoBackend real = new CryptoBackend() {
            @Override
            public byte[] x25519(final byte[] privateScalar, final byte[] peerPublic) {
                return new byte[0];
            }

            @Override
            public byte[] x25519Base(final byte[] privateScalar) {
                return new byte[0];
            }

            @Override
            public boolean ed25519Verify(final byte[] publicKey, final byte[] message, final byte[] signature) {
                return false;
            }

            @Override
            public byte[] aeadSeal(final byte[] key, final byte[] nonce, final byte[] plaintext, final byte[] aad) {
                return new byte[0];
            }

            @Override
            public byte[] aeadOpen(final byte[] key, final byte[] nonce, final byte[] ciphertext, final byte[] aad) {
                return new byte[0];
            }
        };
        assertSame(real, MainThreadPolicy.guard(real, false));
    }
}
