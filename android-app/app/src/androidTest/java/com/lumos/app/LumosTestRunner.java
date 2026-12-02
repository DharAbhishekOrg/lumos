/*
 * Lumos - android-app/app / The instrumented suite's runner: main-thread work in Lumos code fails the test.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-NFR-PERF-004, SRS-NFR-REL-003, TRS-TST-001
 * ADRs: -
 * Threading: main (callApplicationOnCreate runs there)
 * Notes: AndroidJUnitRunner as before, plus one step after the application is
 * created: the main thread's StrictMode policy becomes fatal for any disk,
 * network or crypto work whose stack passes through Lumos code
 * (MainThreadPolicy). Every instrumented test therefore also checks that the
 * screens it drives keep that work off the main thread.
 */

package com.lumos.app;

import android.app.Application;
import androidx.test.runner.AndroidJUnitRunner;

/** AndroidJUnitRunner with the main-thread policy made fatal. */
public final class LumosTestRunner extends AndroidJUnitRunner {

    @Override
    public void callApplicationOnCreate(final Application app) {
        super.callApplicationOnCreate(app);
        MainThreadPolicy.installFatal();
    }
}
