/*
 * Lumos - android-app/protocol-java / The shown phone's one-use meet-by-code token.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014
 * ADRs: ADR-019
 * Threading: not thread-safe; the caller serialises it (the link executor)
 * Notes: WP-06 S11a, the Java twin of Go's qr.TokenBook (ADR-019 decision
 * 3). The shown phone is the authority: it keeps the one code it is showing,
 * accepts its token once and only before it expires (on its own clock), and
 * forgets it when a new code is shown or Visible Nearby turns off. A wrong
 * token is refused without using the code up. Compared in constant time.
 */

package com.lumos.protocol.qr;

import java.security.MessageDigest;

/** The one code a phone is showing. */
public final class QrTokenBook {

    private final long ttlSec;
    private byte[] token = new byte[0];
    private long expiresAt;
    private boolean live;

    /** @param ttlSec how long a code lasts (QR_BOOTSTRAP_TTL_SEC) */
    public QrTokenBook(final long ttlSec) {
        this.ttlSec = ttlSec;
    }

    /**
     * Starts showing a new code; any earlier one is forgotten.
     *
     * @param fresh the new random token
     * @param nowSec now, Unix seconds
     * @return the code's expiry, for the payload
     */
    public long show(final byte[] fresh, final long nowSec) {
        token = fresh.clone();
        expiresAt = nowSec + ttlSec;
        live = true;
        return expiresAt;
    }

    /**
     * Whether this is the code being shown and still valid; a token is accepted at most once.
     *
     * @param offered the token from the sealed link
     * @param nowSec now, Unix seconds
     * @return true once, for the right token in time
     */
    public boolean accept(final byte[] offered, final long nowSec) {
        if (!live || nowSec >= expiresAt || !MessageDigest.isEqual(token, offered)) {
            return false;
        }
        live = false;
        return true;
    }

    /** Forgets the code: Visible Nearby turned off, or the person closed it. */
    public void clear() {
        live = false;
        token = new byte[0];
    }
}
