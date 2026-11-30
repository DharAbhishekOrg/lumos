/*
 * Lumos - android-app/app / What wipe reaches, and what it does not.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-SAF-010, SRS-NFR-PRI-012
 * ADRs: ADR-003
 * Threading: any
 * Notes: SRS-SAF-010 ends with "to the documented platform limit", and threat
 * model Sec. 7.3 turns that into an obligation: "What cannot be reached is
 * named in the UI rather than implied to be gone." This class is that naming,
 * in a form a screen can render and a test can assert.
 *
 * Two kinds of gap, and they are different in kind, so they are separate lists:
 *
 * - NOT YET BUILT. After WP-05 only venue tokens have no store (WP-08).
 *   Wipe does not miss them; there is nothing there. Each pending item names
 *   the work package that will add it. Conversations, messages, the outbox
 *   (queued packets), photos (cached objects) and the scheduled relay work
 *   exist now and are covered.
 * - CANNOT BE REACHED. Deleted rows may persist in SQLite free pages and in
 *   flash blocks the filesystem has released but the controller has not erased
 *   (threat model LT-14). No application can fix that on either platform. What
 *   makes it survivable is the order: those bytes are ciphertext, and the key
 *   was destroyed in the phase before, so what remains is unreadable rather
 *   than merely deleted.
 *
 * Saying the second one out loud costs nothing and is the difference between a
 * claim that is true and a claim that would be found false by the first person
 * who ran a forensic tool.
 */

package com.lumos.app.wipe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The documented limit of what emergency wipe covers on this build. */
public final class WipeCoverage {

    /** One thing SRS-SAF-010 names, and this build's honest status for it. */
    public static final class Item {

        private final String what;
        private final String status;

        private Item(final String what, final String status) {
            this.what = what;
            this.status = status;
        }

        /**
         * The data SRS-SAF-010 names.
         *
         * @return its description
         */
        public String what() {
            return what;
        }

        /**
         * What this build actually does about it.
         *
         * @return the status
         */
        public String status() {
            return status;
        }
    }

    private final List<Item> covered;
    private final List<Item> notYetBuilt;
    private final List<Item> beyondReach;

    private WipeCoverage(final List<Item> covered, final List<Item> notYetBuilt, final List<Item> beyondReach) {
        this.covered = Collections.unmodifiableList(covered);
        this.notYetBuilt = Collections.unmodifiableList(notYetBuilt);
        this.beyondReach = Collections.unmodifiableList(beyondReach);
    }

    /**
     * The coverage of the stores every install has after WP-05.
     *
     * @return the statement
     */
    public static WipeCoverage current() {
        final String rows = "every row is deleted after the keys are gone";
        return new WipeCoverage(
                List.of(
                        new Item(
                                "app cryptographic state",
                                "the key-encryption key and the wrapped data key are destroyed first, so "
                                        + "everything they protected becomes unreadable at that moment"),
                        new Item("the local profile, its visibility policy and its media metadata", rows),
                        new Item("matches, conversations and messages", rows),
                        new Item("queued packets: messages and receipts waiting to be sent", rows),
                        new Item("your relay address, prekeys and chat sessions", rows),
                        new Item("the block list and the people you hid", rows),
                        new Item("onboarding consent evidence and the Visible Nearby setting", rows),
                        new Item("local diagnostic events", rows)),
                List.of(new Item("venue tokens", "no venue store exists yet - WP-08")),
                List.of(
                        new Item(
                                "deleted rows in database free pages",
                                "they are ciphertext and the key is already destroyed; no "
                                        + "application can overwrite them on either platform"),
                        new Item(
                                "flash blocks the storage controller has not yet erased",
                                "the same: unreadable, not absent, and outside any app's " + "control")));
    }

    /**
     * This statement with the photos among what is destroyed: the key goes
     * first, then every encrypted photo file is deleted.
     *
     * @return a new statement
     */
    public WipeCoverage withProfilePhotos() {
        return with(new Item(
                "cached objects: your profile photos",
                "the key is destroyed first, then every encrypted photo file is deleted"));
    }

    /**
     * This statement with the scheduled background work among what is stopped.
     *
     * @return a new statement
     */
    public WipeCoverage withScheduledWork() {
        return with(new Item("scheduled background work", "the relay check the phone would run later is cancelled"));
    }

    private WipeCoverage with(final Item item) {
        final List<Item> more = new ArrayList<>(covered);
        more.add(item);
        return new WipeCoverage(more, notYetBuilt, beyondReach);
    }

    /**
     * What this build genuinely destroys.
     *
     * @return the covered items
     */
    public List<Item> covered() {
        return covered;
    }

    /**
     * What SRS-SAF-010 names that has no store in this build yet.
     *
     * @return the pending items, each naming its work package
     */
    public List<Item> notYetBuilt() {
        return notYetBuilt;
    }

    /**
     * What no application can reach, and why that is survivable here.
     *
     * @return the platform limits
     */
    public List<Item> beyondReach() {
        return beyondReach;
    }
}
