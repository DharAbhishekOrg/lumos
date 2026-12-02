/*
 * Lumos - android-app/app / What the discovery engine reports about consent items (ADR-016).
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-MAT-002, SRS-NBY-005
 * ADRs: ADR-016
 * Threading: serial-executor (called on the discovery engine's)
 * Notes: "Delivered" means sealed and written to the verified person's phone
 * on a fresh keyed link; "unreachable" means nothing was sent (they left,
 * their address now belongs to someone else, or their phone is too old to
 * key a link). "Received" carries an opened item from a verified sender,
 * with the message id its sealed header carried (a conversation frame's own
 * id, so the same text over BLE and the relay is one message).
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
     * @param messageClass a class the consent link carries
     * @param plaintext the opened payload
     */
    void received(HelloExchange.Peer peer, int messageClass, byte[] plaintext);

    /**
     * As {@link #received(HelloExchange.Peer, int, byte[])}, with the message id from the sealed
     * header. The default drops the id, for listeners that only take consent items.
     *
     * @param peer the authenticated sender
     * @param messageClass a class the consent link carries
     * @param messageId the header's 16-byte message id
     * @param plaintext the opened payload
     */
    default void received(
            final HelloExchange.Peer peer, final int messageClass, final byte[] messageId, final byte[] plaintext) {
        received(peer, messageClass, plaintext);
    }
}
