/*
 * Lumos - android-app/app / Meet by code (ADR-019): the shown code, the scanned code, and who is who.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
 * ADRs: ADR-019
 * Threading: serial-executor (the discovery engine's; never shared)
 * Notes: WP-06 S11b, the engine's state for a meet-by-code, kept out of the
 * engine's own maps. Shown side: the one code this phone is showing, through
 * S11a's QrTokenBook (accepted once, before its expiry on this phone's
 * clock). Scanning side: the one code this phone scanned (its EID, token and
 * expiry), whether a dial for it is due, and which links are waiting for the
 * shown phone's echo. It also remembers which radio address each verified
 * EID answered at, so a person already on a card can be dialled again for
 * the code: the engine never re-dials someone it already shows. EIDs rotate,
 * and the memory is cleared when discovery stops.
 */

package com.lumos.app.ble;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.qr.QrBootstrap;
import com.lumos.protocol.qr.QrTokenBook;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

/** The engine's meet-by-code state. */
final class Rendezvous {

    private final QrTokenBook shown = new QrTokenBook(LumosConstants.QR_BOOTSTRAP_TTL_SEC_DEFAULT);
    private final Map<String, String> addressByEid = new HashMap<>();
    private final Set<String> awaitingEcho = new HashSet<>();
    private QrBootstrap.Meet scanned;
    private boolean dialDue;

    // --- shown side ---

    /**
     * Starts showing a code with a fresh token; any earlier one is forgotten.
     *
     * @return its expiry, Unix seconds
     */
    long show(final byte[] token, final long nowMillis) {
        return shown.show(token, nowMillis / 1000);
    }

    /** Stops showing the code. */
    void clearShown() {
        shown.clear();
    }

    /** @return whether this is the shown code's token, in time; it is used up if so */
    boolean accept(final byte[] token, final long nowMillis) {
        return shown.accept(token, nowMillis / 1000);
    }

    // --- scanning side ---

    /**
     * Remembers a scanned code; a dial is due if its phone's address is known.
     *
     * @return false when the code is already past its expiry and the clock skew
     */
    boolean scan(final QrBootstrap.Meet meet, final long nowMillis) {
        if (QrBootstrap.expired(meet, nowMillis / 1000)) {
            return false;
        }
        scanned = meet;
        dialDue = addressByEid.containsKey(key(meet.eid()));
        return true;
    }

    /** @return the scanned code, or null */
    QrBootstrap.Meet scanned() {
        return scanned;
    }

    /** @return the address to dial for the scanned code once, or null */
    String takeDial() {
        if (!dialDue || scanned == null) {
            return null;
        }
        dialDue = false;
        return addressByEid.get(key(scanned.eid()));
    }

    /** @return whether a verified EID is the scanned code's */
    boolean isTarget(final byte[] eid) {
        return scanned != null && Arrays.equals(scanned.eid(), eid);
    }

    /** The token went out on this link; its echo is awaited. */
    void sent(final String handle) {
        awaitingEcho.add(handle);
    }

    /** @return whether this link waits for the echo (and stops waiting) */
    boolean echoAwaited(final String handle) {
        return awaitingEcho.remove(handle);
    }

    /** @return whether the echo is the scanned token (constant time) */
    boolean echoMatches(final byte[] echo) {
        return scanned != null && java.security.MessageDigest.isEqual(scanned.token(), echo);
    }

    /** @return whether the scanned code has run out (expiry plus clock skew) */
    boolean scannedExpired(final long nowMillis) {
        return scanned != null && QrBootstrap.expired(scanned, nowMillis / 1000);
    }

    /** The scanned code is finished with: met, refused or expired. */
    void clearScanned() {
        scanned = null;
        dialDue = false;
        awaitingEcho.clear();
    }

    // --- addresses ---

    /** A verified EID answered at this radio address. */
    void remember(final byte[] eid, final String address) {
        if (address != null) {
            addressByEid.put(key(eid), address);
        }
    }

    /** Discovery stopped: everything is forgotten. */
    void clear() {
        clearShown();
        clearScanned();
        addressByEid.clear();
    }

    private static String key(final byte[] eid) {
        return HexFormat.of().formatHex(eid);
    }
}
