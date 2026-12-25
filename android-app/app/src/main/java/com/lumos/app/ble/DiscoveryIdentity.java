/*
 * Lumos - android-app/app / This device's identity, as the discovery engine uses it.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-PROTO-017, SRS-IDN-004
 * ADRs: ADR-013, ADR-020
 * Threading: serial-executor (called on the discovery engine's)
 * Notes: Moved out of DiscoveryEngine (where it was DiscoveryEngine.Identity
 * and DiscoveryEngine.Handshake) in WP-06 S11b to keep the engine within
 * TRS-CODE-004's class budget. No behaviour changed. Every link gets a fresh
 * HELLO exchange; a keyed (v2) link also gets a fresh keyring (CR-011).
 * WP-06 S11c2: the session hooks and the current EID (ADR-020) are default
 * methods, so an identity without a rotating EID (tests, v1) sends zeros as
 * before and the discovery engine is unchanged.
 */

package com.lumos.app.ble;

import com.lumos.protocol.hello.Hello;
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

    /** Visible Nearby turned on: identities with a rotating EID start a fresh session (ADR-020). */
    default void sessionStarted() {}

    /** Visible Nearby turned off: the session's EID secret is wiped. */
    default void sessionEnded() {}

    /**
     * @param nowMillis now
     * @return the EID every HELLO carries now; all zeros for identities without one
     */
    default byte[] currentEid(final long nowMillis) {
        return new byte[Hello.EID_LEN];
    }

    /**
     * A link's exchange and the keyring its ephemeral key came from.
     *
     * @param exchange the HELLO exchange
     * @param keyring the link's secrets, or null for a v1-only link
     */
    record Handshake(HelloExchange exchange, LinkKeyring keyring) {}
}
