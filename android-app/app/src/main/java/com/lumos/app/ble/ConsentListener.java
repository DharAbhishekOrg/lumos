/*
 * Lumos - android-app/app / What the discovery engine reports about consent items (ADR-016).
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-MAT-002, SRS-NBY-005
 * ADRs: ADR-016
 * Threading: serial-executor (called on the discovery engine's)
 * Notes: "Delivered" means sealed and written to the verified person's phone
 * on a fresh keyed link; "unreachable" means nothing was sent (they left,
 * their address now belongs to someone else, or their phone is too old to
 * key a link). "Received" carries an opened item from a verified sender.
 */

package com.lumos.app.ble;

import com.lumos.protocol.hello.HelloExchange;

/** Hears how consent items fared, and receives the ones sent to this phone. */
public interface ConsentListener {
    /**
     * The item was sealed and written to the person's phone.
     *
     * @param peerKey their card key
     * @param messageClass the item's class
     */
    void delivered(String peerKey, int messageClass);

    /**
     * The item could not reach the person in time; nothing was sent.
     *
     * @param peerKey their card key
     * @param messageClass the item's class
     */
    void unreachable(String peerKey, int messageClass);

    /**
     * A verified person sent this phone a sealed consent item.
     *
     * @param peer the authenticated sender
     * @param messageClass INTEREST_REQUEST or INTEREST_RESPONSE
     * @param plaintext the opened payload
     */
    void received(HelloExchange.Peer peer, int messageClass, byte[] plaintext);
}
