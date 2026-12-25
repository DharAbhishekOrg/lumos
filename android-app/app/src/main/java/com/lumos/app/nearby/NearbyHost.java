/*
 * Lumos - android-app/app / What the Nearby screen needs from the app.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-ONB-001, SRS-NBY-003, SRS-NBY-012, SRS-NBY-017
 * ADRs: ADR-002
 * Threading: main
 * Notes: The seam between the rendering layer and the running app. The
 * composition root - the slice that assembles store, radio and controllers
 * at process start - implements this against the real stack; until it
 * exists, the ONLY implementor is the instrumented state demo, and the
 * activity refuses to open without one, which is also how the AT-001 rule
 * holds: entryAllowed() must consult the onboarding machine's
 * isReachable(NEARBY_DISCOVERY), so a fresh install shows nothing of the
 * product before consent (SRS-ONB-001). Kept as an interface rather than
 * static wiring into singletons so every decision stays testable off the
 * device, which is the whole architecture of this app.
 */

package com.lumos.app.nearby;

import com.lumos.app.match.ConsentDesk;
import java.util.function.Consumer;

/** The running app, as the Nearby screen sees it. */
public interface NearbyHost {

    /**
     * Whether this surface may open at all - the AT-001 gate. Implementors
     * answer from the onboarding machine, never from a flag of their own.
     *
     * @return true when onboarding has made NEARBY_DISCOVERY reachable
     */
    boolean entryAllowed();

    /**
     * What the feed shows right now.
     *
     * @return the controller's current state
     */
    FeedState currentState();

    /**
     * Whether advertising is actually active, for the SRS-NBY-003 indicator.
     * The indicator reflects the radio, not the preference: a user who is
     * visible-on-paper but not currently advertising is shown nothing.
     *
     * @return true while the advertisement is on the air
     */
    boolean advertisingActive();

    /**
     * Hides one card, silently (SRS-NBY-012).
     *
     * @param peerKey the card's authenticated identifier
     */
    void hideCard(String peerKey);

    /**
     * The one-action stop (SRS-NBY-017): advertising off, scanning off,
     * presence cleared. The screen offers nothing softer.
     */
    void stopNearby();

    /**
     * Visible Nearby's controller, when this host has one.
     *
     * @return the controller, or null (the state demo, and before onboarding)
     */
    default VisibleNearbyController visibleNearby() {
        return null;
    }

    /**
     * Asks to be told when Visible Nearby changes off the main flow (a radio failure).
     *
     * @param listener run on the main thread; null to stop
     */
    default void setOnVisibilityChanged(final Runnable listener) {
        // Hosts without Visible Nearby never change.
    }

    /**
     * Answers whether the person's profile may be shown at all - active, with
     * a name and an age (SRS-PRO-010) - before Visible Nearby turns on.
     *
     * @param answer called on the main thread; true to go ahead
     */
    default void checkProfileShowable(final Consumer<Boolean> answer) {
        // Hosts without a profile store (the state demos) have nothing to check.
        answer.accept(Boolean.TRUE);
    }

    /**
     * @return meet by code over the live discovery engines (ADR-019), or null when
     *     there is no live discovery (the state demos)
     */
    default com.lumos.app.ble.MeetByCode meetByCode() {
        return null;
    }

    /**
     * Interest requests both ways, as the Nearby screen draws them (ADR-016).
     *
     * @return the latest snapshot; empty for hosts without a consent desk
     */
    default ConsentDesk.Snapshot consent() {
        return ConsentDesk.Snapshot.EMPTY;
    }

    /**
     * The person tapped Interested on a card or on a request (SRS-MAT-001).
     *
     * @param peerKey the card key
     */
    default void interested(final String peerKey) {
        // Hosts without a consent desk send nothing.
    }

    /**
     * The person tapped Not now on a request: nothing is sent (SRS-MAT-004).
     *
     * @param peerKey the card key
     */
    default void notNow(final String peerKey) {
        // Hosts without a consent desk send nothing.
    }

    /**
     * WP-06 S7i: whether Nearby is scanning at the saving pace because the
     * phone is hot or saving battery, so the screen can say so (SRS-NFR-ENV-007).
     *
     * @return true while the last scan window ran at the saving pace
     */
    default boolean scanSaving() {
        return false;
    }

    /** The screen showed the match moment. */
    default void momentShown() {
        // Hosts without a consent desk have no moments.
    }
}
