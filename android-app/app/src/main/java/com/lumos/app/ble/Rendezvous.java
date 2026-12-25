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
 *
 * It also does the meet-by-code part of a link, so the engine only hands it
 * frames and link events: it seals the token (local-only, never meshed,
 * CR-019), checks it on the shown phone, matches the echo on the scanning
 * phone, and tells the listener how it went. The token only ever leaves this
 * phone sealed, on a keyed link to the code's own EID (ADR-019 decision 3.3).
 */

package com.lumos.app.ble;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.qr.QrBootstrap;
import com.lumos.protocol.qr.QrTokenBook;
import com.lumos.protocol.transport.RoutePolicy;
import com.lumos.protocol.wire.Frame;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Meet by code: show a code, meet the person whose code was scanned. Use on the engine's executor. */
public final class Rendezvous implements MeetDesk {

    private final DiscoveryRadio radio;
    private final QrTokenBook shown = new QrTokenBook(LumosConstants.QR_BOOTSTRAP_TTL_SEC_DEFAULT);
    private final Map<String, String> addressByEid = new HashMap<>();
    private final Set<String> awaitingEcho = new HashSet<>();
    private RendezvousListener listener;
    private QrBootstrap.Meet scanned;
    private boolean dialDue;
    private boolean running;

    Rendezvous(final DiscoveryRadio radio) {
        this.radio = radio;
    }

    /**
     * Sets who hears how a meet-by-code went.
     *
     * @param listener the listener, or null for none
     */
    @Override
    public void setListener(final RendezvousListener listener) {
        this.listener = listener;
    }

    // --- shown side ---

    /**
     * Starts showing a code with a fresh token; any earlier one is forgotten.
     * The token is accepted once, before this expiry on this phone's clock,
     * from the first sealed frame of a keyed inbound link.
     *
     * @param token a fresh random QR_TOKEN_BYTES token
     * @param nowMillis now
     * @return the code's expiry, Unix seconds, for the QR payload
     */
    @Override
    public long show(final byte[] token, final long nowMillis) {
        return shown.show(token, nowMillis / 1000);
    }

    /** Stops showing the code. */
    @Override
    public void clearShown() {
        shown.clear();
    }

    // --- scanning side ---

    /**
     * Meets the person whose code was scanned: the next keyed link that
     * verifies the code's EID carries the token as its first sealed frame,
     * and the shown phone echoes it. A person already on a card is dialled
     * again for it.
     *
     * @param meet the decoded code
     * @param nowMillis now
     * @return false when discovery is off or the code is past its expiry and the clock skew
     */
    @Override
    public boolean scan(final QrBootstrap.Meet meet, final long nowMillis) {
        if (!running || QrBootstrap.expired(meet, nowMillis / 1000)) {
            return false;
        }
        scanned = meet;
        dialDue = addressByEid.containsKey(key(meet.eid()));
        return true;
    }

    /** Forgets the scanned code without reporting anything (another engine met the person). */
    @Override
    public void cancelScan() {
        clearScanned();
    }

    // --- the engine's hooks ---

    /** Discovery started: codes may be scanned. */
    void start() {
        running = true;
    }

    /** Discovery stopped: everything is forgotten. */
    void stop() {
        running = false;
        clearShown();
        clearScanned();
        addressByEid.clear();
    }

    /** @return the address to dial for the scanned code once, or null */
    String takeDial() {
        if (!dialDue || scanned == null) {
            return null;
        }
        dialDue = false;
        return addressByEid.get(key(scanned.eid()));
    }

    /** A tick: a scanned code that ran out (expiry plus clock skew) is not confirmed. */
    void expire(final long nowMillis) {
        if (scanned != null && QrBootstrap.expired(scanned, nowMillis / 1000)) {
            notConfirmed();
        }
    }

    /**
     * A link verified its peer (DONE). Remembers the address its EID answered
     * at; on a free outgoing keyed link to the scanned code's EID, sends the
     * token as the first sealed frame (ADR-019 decision 3.2).
     *
     * @param free whether the link carries nothing else (no consent item)
     * @return true when the token went out: the link waits for the echo
     */
    boolean offer(final String handle, final LinkSession link, final String address, final boolean free) {
        final byte[] eid = link.peer().fields().eid();
        if (address != null) {
            addressByEid.put(key(eid), address);
        }
        if (!free
                || link.role() != LinkSession.Role.CENTRAL
                || !link.encrypted()
                || scanned == null
                || !Arrays.equals(scanned.eid(), eid)
                || !seal(handle, link, scanned.token())) {
            return false;
        }
        awaitingEcho.add(handle);
        return true;
    }

    /**
     * A sealed QR_RENDEZVOUS frame (CR-019): on the scanning phone, the
     * shown phone's echo; on the shown phone, the scanner's token. A wrong,
     * used or expired token ends the link with nothing kept (ADR-019 decision 3.4).
     *
     * @return true to keep the link up (the shown phone waits for the scanner to hang up)
     */
    boolean onFrame(final String handle, final LinkSession link, final byte[] token, final long nowMillis) {
        if (awaitingEcho.remove(handle)) {
            if (scanned != null && MessageDigest.isEqual(scanned.token(), token)) {
                clearScanned();
                if (listener != null) {
                    listener.met(link.peer());
                }
            } else {
                notConfirmed();
            }
            return false;
        }
        if (link.role() != LinkSession.Role.PERIPHERAL
                || token.length != QrBootstrap.TOKEN_LEN
                || !shown.accept(token, nowMillis / 1000)
                || !seal(handle, link, token)) {
            return false;
        }
        if (listener != null) {
            listener.shownTo(link.peer());
        }
        return true;
    }

    /** A link ended (either side, or the listening time ran out): an awaited echo never came. */
    void linkGone(final String handle) {
        if (awaitingEcho.remove(handle)) {
            notConfirmed();
        }
    }

    private boolean seal(final String handle, final LinkSession link, final byte[] token) {
        final Frame.Header header = new Frame.Header();
        header.type = MessageClass.QR_RENDEZVOUS.code();
        header.flags = RoutePolicy.requiredFlags(header.type);
        header.expirySeconds = LumosConstants.MESH_FRAME_TTL_SEC_DEFAULT;
        try {
            radio.send(handle, link.seal(header, token));
            return true;
        } catch (final Frame.WireException unsealable) {
            return false;
        }
    }

    private void notConfirmed() {
        clearScanned();
        if (listener != null) {
            listener.notConfirmed();
        }
    }

    private void clearScanned() {
        scanned = null;
        dialDue = false;
        awaitingEcho.clear();
    }

    private static String key(final byte[] eid) {
        return Base64.getEncoder().encodeToString(eid);
    }
}
