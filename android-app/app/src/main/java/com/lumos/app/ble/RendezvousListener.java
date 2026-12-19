/*
 * Lumos - android-app/app / What the discovery engine reports about a meet-by-code (ADR-019).
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014
 * ADRs: ADR-019
 * Threading: serial-executor (called on the discovery engine's)
 * Notes: WP-06 S11b. The scanning phone hears met when the shown phone
 * echoed the token on a sealed link to the code's EID, and notConfirmed when
 * the shown phone refused it (closed the link), or the code ran out before
 * that phone was reached. The shown phone hears shownTo when it accepted a
 * token. After it, the two phones are exactly as if Bluetooth had found them
 * (ADR-019 decision 3.5): interest still goes through the consent link.
 */

package com.lumos.app.ble;

import com.lumos.protocol.hello.HelloExchange;

/** Hears how a meet-by-code went. */
public interface RendezvousListener {
    /**
     * The scanning phone: the shown phone confirmed the code.
     *
     * @param peer the verified person who showed it
     */
    void met(HelloExchange.Peer peer);

    /** The scanning phone: the code was refused, or ran out before its phone was reached. */
    void notConfirmed();

    /**
     * The shown phone: someone scanned this phone's code and it was accepted.
     *
     * @param peer the verified person who scanned it
     */
    void shownTo(HelloExchange.Peer peer);
}
