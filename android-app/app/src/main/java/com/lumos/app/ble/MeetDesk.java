/*
 * Lumos - android-app/app / One engine's meet-by-code desk, as the coordinator over both engines uses it.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014
 * ADRs: ADR-019
 * Threading: serial-executor (the engine's link executor, like the Rendezvous behind it)
 * Notes: WP-06 S11c2. Rendezvous implements it; MeetByCode holds one per
 * discovery engine (Bluetooth, and Wi-Fi when there is one) and combines
 * them. The seam lets the combining rules be tested against scripted desks.
 */

package com.lumos.app.ble;

import com.lumos.protocol.qr.QrBootstrap;

/** One engine's meet-by-code operations. */
public interface MeetDesk {

    /**
     * Starts showing a code with this token; any earlier one is forgotten.
     *
     * @param token the code's token
     * @param nowMillis now
     * @return the code's expiry, Unix seconds
     */
    long show(byte[] token, long nowMillis);

    /** Stops showing the code. */
    void clearShown();

    /**
     * Meets the person whose code was scanned.
     *
     * @param meet the decoded code
     * @param nowMillis now
     * @return false when this engine is off or the code has run out
     */
    boolean scan(QrBootstrap.Meet meet, long nowMillis);

    /** Forgets the scanned code without reporting anything (another engine met the person). */
    void cancelScan();

    /**
     * Sets who hears how a meet-by-code went on this engine.
     *
     * @param listener the listener, or null
     */
    void setListener(RendezvousListener listener);
}
