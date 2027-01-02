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
            throw new AssertionError("expected to see " + name + "; on screen:" + onScreen());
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
        // Every scrolling part in turn (the controls above a list, then the
        // list): at the largest text size a card's buttons are further down
        // the list itself, which the page's first scrolling part never moves.
        final int parts = Math.max(1, device.findObjects(By.scrollable(true)).size());
        for (int part = 0; part < parts && !device.hasObject(what); part++) {
            for (final Direction way : new Direction[] {Direction.DOWN, Direction.UP}) {
                for (int i = 0; i < MAX_SCROLLS && !device.hasObject(what); i++) {
                    if (!scrolledOnce(part, way) && !scrolledAfterSettling(part, way)) {
                        break;
                    }
                }
            }
        }
        return sees(what, name, CHANGE_MS);
    }

    private static final float SCROLL_FRACTION = 0.6f; // lumoslint:allow-literal - most of a screen at a time

    private boolean scrolledOnce(final int part, final Direction way) {
        final java.util.List<UiObject2> lists = device.findObjects(By.scrollable(true));
        return part < lists.size() && lists.get(part).scroll(way, SCROLL_FRACTION);
    }

    /**
     * A page that is laying itself out again (just after a save, say) can
     * refuse one scroll; a person waits for it to settle and swipes again.
     * Without this, the search gave up at the top of the page (seen once in
     * FirstDayJourney's 'New friends' line, 2026-12-31).
     */
    private boolean scrolledAfterSettling(final int part, final Direction way) {
        device.waitForIdle();
        return scrolledOnce(part, way);
    }

    /** Taps something the person can see. */
    void taps(final BySelector what, final String name) {
        sees(what, name).click();
    }

    /** Waits until a condition holds, or fails naming it. */
    static void eventually(final BooleanSupplier condition, final String name) throws InterruptedException {
        eventually(condition, name, CHANGE_MS);
    }

    /** As {@link #eventually(BooleanSupplier, String)}, with its own bound. */
    static void eventually(final BooleanSupplier condition, final String name, final long timeoutMs)
            throws InterruptedException {
        final long deadline = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("timed out waiting for " + name);
            }
            Thread.sleep(100); // lumoslint:allow-literal - a poll interval
        }
    }

    /** As {@link #eventually}, and a timeout says what was on screen. */
    void waitsFor(final BooleanSupplier condition, final String name) throws InterruptedException {
        try {
            eventually(condition, name);
        } catch (final AssertionError timedOut) {
            throw new AssertionError(timedOut.getMessage() + "; on screen:" + onScreen(), timedOut);
        }
    }

    /** The smallest touch target, in dp (Android's accessibility guidance). */
    private static final int MIN_TOUCH_DP = 48; // lumoslint:allow-literal - Material's minimum touch target

    /**
     * Fails unless every tappable or editable thing of the app's own on screen
     * has a name a screen reader says, and is at least 48 dp each way. It reads
     * the accessibility tree TalkBack reads: a thing is named by its text, its
     * description, its hint, a label tied to it (labelFor), or a child's words.
     * Things cut by a screen edge are skipped; they are judged when scrolled into view.
     */
    void everyTappableThingIsNamedAndBigEnough(final String screen) {
        device.waitForIdle();
        final android.view.accessibility.AccessibilityNodeInfo root =
                InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
        if (root == null) {
            throw new AssertionError(screen + ": no window to read");
        }
        final StringBuilder problems = new StringBuilder();
        check(
                root,
                Math.round((MIN_TOUCH_DP - 1) * context.getResources().getDisplayMetrics().density),
                problems,
                null);
        if (problems.length() > 0) {
            throw new AssertionError(screen + ":" + problems);
        }
    }

    /**
     * @param clip the nearest scrolling container's bounds, or null: a control
     *     at its edge may be cut off by it, and a person scrolls it into view,
     *     so only its name is judged there, not its size
     */
    private void check(
            final android.view.accessibility.AccessibilityNodeInfo node,
            final int min,
            final StringBuilder problems,
            final android.graphics.Rect clip) {
        if (node == null) {
            return;
        }
        final android.graphics.Rect seen = new android.graphics.Rect();
        node.getBoundsInScreen(seen);
        final boolean cutByScroll = clip != null && (seen.top <= clip.top || seen.bottom >= clip.bottom);
        final boolean ours = pkg.contentEquals(String.valueOf(node.getPackageName()));
        if (ours && node.isVisibleToUser() && (node.isClickable() || node.isEditable()) && isWhole(seen)) {
            final String what =
                    node.getClassName() + " " + node.getViewIdResourceName() + " at " + seen.toShortString();
            if (!named(node)) {
                problems.append("\n  unnamed ").append(what);
            }
            if (!cutByScroll && (seen.width() < min || seen.height() < min)) {
                final float density = context.getResources().getDisplayMetrics().density;
                problems.append("\n  too small (")
                        .append(Math.round(seen.width() / density))
                        .append('x')
                        .append(Math.round(seen.height() / density))
                        .append(" dp) ")
                        .append(what);
            }
        }
        final android.graphics.Rect inner = node.isScrollable() ? seen : clip;
        for (int i = 0; i < node.getChildCount(); i++) {
            check(node.getChild(i), min, problems, inner);
        }
    }

    private static boolean named(final android.view.accessibility.AccessibilityNodeInfo node) {
        if (node == null) {
            return false;
        }
        if (present(node.getText())
                || present(node.getContentDescription())
                || present(node.getHintText())
                || node.getLabeledBy() != null) {
            return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (named(node.getChild(i))) {
                return true;
            }
        }
        return false;
    }

    private boolean isWhole(final android.graphics.Rect seen) {
        return !seen.isEmpty()
                && seen.left > 0
                && seen.top > 0
                && seen.right < device.getDisplayWidth()
                && seen.bottom < device.getDisplayHeight();
    }

    private static boolean present(final CharSequence words) {
        return words != null && words.toString().strip().length() > 0;
    }

    /** @return the words on screen now, for a failure message */
    String onScreen() {
        final StringBuilder all = new StringBuilder();
        for (final UiObject2 shown : device.findObjects(By.textContains(""))) {
            final String text = shown.getText();
            if (text != null && !text.isBlank() && all.length() < 1200) { // lumoslint:allow-literal - a message cap
                all.append(" | ").append(text.replaceAll("\\s+", " "));
            }
        }
        return all.toString();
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
