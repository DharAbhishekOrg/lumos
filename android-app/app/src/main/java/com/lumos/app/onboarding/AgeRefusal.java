/*
 * Lumos - android-app/app / Remembers, on this phone only, that the age gate said no.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-ONB-001, SRS-NFR-LEG-007
 * ADRs: ADR-004
 * Threading: any thread that may touch the disk (never the main thread)
 * Notes: Owner ruling Q1 (2026-12-30): someone stopped at the age gate stays
 * stopped after closing and reopening Lumos. What is kept is an empty file in
 * the no-backup folder: its existence is the whole record. No date of birth,
 * no age, no time and nothing else about the person is in it, and it never
 * leaves the phone (the no-backup folder is outside Android's cloud and
 * device-to-device backup). It is written only when the gate refuses, and
 * only removing Lumos clears it: there is no in-app way back, because an
 * in-app way back would be a way round.
 */

package com.lumos.app.onboarding;

import android.content.Context;
import java.io.File;
import java.io.IOException;

/** The age gate's remembered refusal. */
public final class AgeRefusal {

    /** The marker's name, beside the key root in the no-backup folder. */
    public static final String NAME = "age-gate-refused";

    private final File marker;

    /**
     * @param directory the folder that holds the marker
     */
    public AgeRefusal(final File directory) {
        this.marker = new File(directory, NAME);
    }

    /**
     * @param context any context
     * @return the phone's remembered refusal, in its no-backup folder
     */
    public static AgeRefusal of(final Context context) {
        return new AgeRefusal(context.getNoBackupFilesDir());
    }

    /** @return whether this phone has refused the age gate before */
    public boolean remembered() {
        return marker.exists();
    }

    /**
     * Remembers the refusal.
     *
     * @throws IOException when the marker cannot be written
     */
    public void remember() throws IOException {
        if (marker.exists()) {
            return;
        }
        final File folder = marker.getParentFile();
        if (folder != null && !folder.isDirectory() && !folder.mkdirs()) {
            throw new IOException("cannot make the folder for the age-gate marker");
        }
        if (!marker.createNewFile() && !marker.exists()) {
            throw new IOException("cannot write the age-gate marker");
        }
    }

    /** @return the marker file, for tests that start from a fresh install */
    public File file() {
        return marker;
    }
}
