/*
 * Lumos - android-app/app / This device's identity, as the discovery engine uses it.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-PROTO-017
 * ADRs: ADR-013
 * Threading: serial-executor (called on the discovery engine's)
 * Notes: Moved out of DiscoveryEngine (where it was DiscoveryIdentity
 * and DiscoveryIdentity.Handshake) in WP-06 S11b to keep the engine within
 * TRS-CODE-004's class budget. No behaviour changed. Every link gets a fresh
 * HELLO exchange; a keyed (v2) link also gets a fresh keyring (CR-011).
 */

package com.lumos.app.ble;

import com.lumos.protocol.hello.HelloExchange;

/** This device's identity, as a fresh exchange per link. */
public interface DiscoveryIdentity {
    /**
     * @return a fresh HELLO exchange for one link
     */
    HelloExchange freshExchange();

    /**
     * One link's handshake: a v2 exchange and its fresh keyring (CR-011).
     * Identities that cannot key a link (tests, v1-only) keep the default.
     *
     * @return the exchange and its keyring, or a null keyring for v1
     */
    default Handshake freshHandshake() {
        return new Handshake(freshExchange(), null);
    }

    /**
     * A link's exchange and the keyring its ephemeral key came from.
     *
     * @param exchange the HELLO exchange
     * @param keyring the link's secrets, or null for a v1-only link
     */
    record Handshake(HelloExchange exchange, LinkKeyring keyring) {}
}
