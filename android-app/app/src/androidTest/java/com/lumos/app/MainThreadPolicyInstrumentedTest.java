/*
 * Lumos - android-app/app / Instrumented: the suite really runs with the main-thread policy on.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-PERF-004, TRS-TST-001
 * ADRs: -
 * Threading: test-only
 * Notes: A green instrumented run only means something if the fatal policy
 * was actually in force while the other tests drove the screens. This checks
 * that LumosTestRunner left a non-lax StrictMode policy on the main thread
 * (on API 28 and up, where the listener exists), and that a background
 * thread is untouched.
 */

package com.lumos.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import android.os.Build;
import android.os.StrictMode;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;

/** The runner's policy is in force. */
@RunWith(AndroidJUnit4.class)
public class MainThreadPolicyInstrumentedTest {

    @Test
    public void theMainThreadRunsUnderThePolicyAndOtherThreadsDoNot() throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return;
        }
        final AtomicReference<String> main = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation()
                .runOnMainSync(() -> main.set(StrictMode.getThreadPolicy().toString()));
        final String lax = StrictMode.ThreadPolicy.LAX.toString();
        assertNotEquals("LumosTestRunner must leave the policy on the main thread", lax, main.get());
        final AtomicReference<String> background = new AtomicReference<>();
        final Thread t =
                new Thread(() -> background.set(StrictMode.getThreadPolicy().toString()));
        t.start();
        t.join();
        assertEquals("a background thread is not watched", lax, background.get());
    }
}
