/*
 * Lumos - android-app/app / Given/When/Then steps for the person-journey tests, over UI Automator.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TST-001
 * ADRs: -
 * Threading: test-only (the instrumentation thread; UI Automator waits on the device)
 * Notes: The journeys are written the way docs/acceptance/user-journeys.md
 * reads: each step is a sentence, and a failure names the step it happened
 * in, so a red journey says "When they save their name: ..." rather than a
 * bare line number. Everything is found the way a person finds it - by the
 * words on the screen, or by the app's own view ids where the words repeat -
 * across every window, so bottom sheets, dialogs and Android's own
 * permission prompt are tapped like any other button. No step logs anything.
 */

package com.lumos.app.journey;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.Direction;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import java.util.function.BooleanSupplier;

/** One person's journey, step by step. */
final class JourneySteps {

    /** How long a screen may take to appear (the first set-up makes keys). */
    static final long SCREEN_MS = 60_000; // lumoslint:allow-literal - a test wait, not a product value

    /** How long a change on the same screen may take. */
    static final long CHANGE_MS = 10_000; // lumoslint:allow-literal - a test wait, not a product value

    /** How many flings a scroll may take to reach something. */
    private static final int MAX_SCROLLS = 30; // lumoslint:allow-literal - a test bound; each way stops at its end

    /** A step's body. */
    @FunctionalInterface
    interface Body {
        /**
         * Runs the step.
         *
         * @throws Exception anything the step throws
         */
        void run() throws Exception;
    }

    private final UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
    private final Context context;
    private final String pkg;

    JourneySteps(final Context context) {
        this.context = context;
        this.pkg = context.getPackageName();
    }

    /** @return the device */
    UiDevice device() {
        return device;
    }

    void given(final String sentence, final Body body) throws Exception {
        step("Given " + sentence, body);
    }

    void when(final String sentence, final Body body) throws Exception {
        step("When " + sentence, body);
    }

    void then(final String sentence, final Body body) throws Exception {
        step("Then " + sentence, body);
    }

    private static void step(final String sentence, final Body body) throws Exception {
        try {
            body.run();
        } catch (final AssertionError failure) {
            throw new AssertionError(sentence + ": " + failure.getMessage(), failure);
        }
    }

    /** @return a selector for one of the app's own views */
    BySelector id(final String name) {
        return By.res(pkg, name);
    }

    /** @return a selector for text that starts like the app's string */
    BySelector words(final int string) {
        return By.textStartsWith(opening(context.getString(string)));
    }

    /** @return the string's first words, which a wrapped line still starts with */
    static String opening(final String text) {
        final String flat = text.replaceAll("\\s+", " ").strip();
        final int cut = 24; // lumoslint:allow-literal - long enough to be unique, short of any wrap
        return flat.length() <= cut ? flat : flat.substring(0, cut);
    }

    /** Waits for something to be on screen, or fails naming it. */
    UiObject2 sees(final BySelector what, final String name) {
        return sees(what, name, SCREEN_MS);
    }

    UiObject2 sees(final BySelector what, final String name, final long ms) {
        final UiObject2 found = device.wait(Until.findObject(what), ms);
        if (found == null) {
            throw new AssertionError("expected to see " + name);
        }
        return found;
    }

    /** Fails if something is on screen. */
    void doesNotSee(final BySelector what, final String name) {
        if (device.hasObject(what)) {
            throw new AssertionError("expected NOT to see " + name);
        }
    }

    /**
     * Scrolls the screen until something is on it, then returns it: down
     * first, then back up, as a person looks for a line they passed.
     */
    UiObject2 scrollsTo(final BySelector what, final String name) {
        for (final Direction way : new Direction[] {Direction.DOWN, Direction.UP}) {
            for (int i = 0; i < MAX_SCROLLS && !device.hasObject(what); i++) {
                final UiObject2 list = device.findObject(By.scrollable(true));
                if (list == null || !list.scroll(way, 0.6f)) { // lumoslint:allow-literal - a scroll fraction
                    break;
                }
            }
        }
        return sees(what, name, CHANGE_MS);
    }

    /** Taps something the person can see. */
    void taps(final BySelector what, final String name) {
        sees(what, name).click();
    }

    /** Waits until a condition holds, or fails naming it. */
    static void eventually(final BooleanSupplier condition, final String name) throws InterruptedException {
        final long deadline = System.currentTimeMillis() + CHANGE_MS;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("timed out waiting for " + name);
            }
            Thread.sleep(100); // lumoslint:allow-literal - a poll interval
        }
    }

    /** Fails unless the thing is whole on screen: not cut by an edge. */
    void isWholeOnScreen(final UiObject2 thing, final String name) {
        final android.graphics.Rect seen = thing.getVisibleBounds();
        final int width = device.getDisplayWidth();
        final int height = device.getDisplayHeight();
        if (seen.left < 0 || seen.top < 0 || seen.right > width || seen.bottom > height || seen.isEmpty()) {
            throw new AssertionError(name + " is not whole on screen: " + seen.toShortString());
        }
    }
}
