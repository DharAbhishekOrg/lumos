/*
 * Lumos - android-app/app / The radio, as the discovery engine uses it.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-ENV-001
 * ADRs: ADR-002
 * Threading: serial-executor (called on the discovery engine's)
 * Notes: Moved out of DiscoveryEngine (where it was DiscoveryRadio)
 * in WP-06 S11b to keep the engine within TRS-CODE-004's class budget; the
 * iPhone shell already calls the same seam DiscoveryRadio. No behaviour
 * changed. The GATT and Wi-Fi adapters implement it on a device, an
 * in-memory air in the tests. Link handles are the engine's own names: they
 * are never shown, logged or stored.
 */

package com.lumos.app.ble;

/** The radio, as discovery uses it. */
public interface DiscoveryRadio {
    /**
     * Connects out to a sighted peer as the central. The adapter later
     * reports {@link DiscoveryEngine#onLinkReady} (subscribed to LINK_OUT),
     * frames, and {@link DiscoveryEngine#onLinkClosed} under the same handle.
     *
     * @param handle the engine's name for the link
     * @param linkToken the sighting's transport handle
     */
    void connect(String handle, String linkToken);

    /**
     * Sends one whole frame on a link (the adapter fragments it).
     *
     * @param handle the link
     * @param frame the encoded frame
     */
    void send(String handle, byte[] frame);

    /**
     * Closes a link. Idempotent; the adapter need not report it back.
     *
     * @param handle the link
     */
    void disconnect(String handle);
}
