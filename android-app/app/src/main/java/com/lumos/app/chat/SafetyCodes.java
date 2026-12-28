/*
 * Lumos - android-app/app / Showing and checking a chat's safety code (CR-020), and the Verified mark it sets.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, SRS-NFR-PRI-002
 * ADRs: ADR-005, ADR-019
 * Threading: worker (reads and writes the store)
 * Notes: WP-06 S11d2b. The store-backed half of the safety code; the iPhone's
 * SafetyCodes is the twin. show() makes a fresh code for one chat: a new
 * random nonce each time and an expiry QR_BOOTSTRAP_TTL_SEC ahead, tagged
 * with the pair's combined digest. scan() reads bytes from the camera for the
 * same chat: a QR that is not a safety code, an expired code, a match or a
 * mismatch. Only a match writes anything: the chat's Verified mark, kept
 * sealed in its conversation record and cleared if the identity is re-pinned.
 * A mismatch changes nothing; it is the person's call what to do next.
 */

package com.lumos.app.chat;

import com.lumos.app.store.StoreException;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.qr.QrBootstrap;
import com.lumos.protocol.qr.SafetyCode;
import java.security.SecureRandom;
import java.util.Optional;
import java.util.function.LongSupplier;

/** A chat's safety codes. */
public final class SafetyCodes {

    private static final long MILLIS_PER_SECOND = 1000L;

    /** What a scanned code says. */
    public enum Outcome {
        /** The other phone holds the same pair: the chat is now Verified. */
        MATCH,
        /** It does not: someone may be in between, or it is another chat's code. */
        MISMATCH,
        /** The code has run out: ask for a fresh one. */
        EXPIRED,
        /** The bytes are not a safety code (another QR, or a meet-by-code QR). */
        NOT_A_SAFETY_CODE,
        /** This phone has no conversation for the chat. */
        NO_CONVERSATION
    }

    /**
     * A code to show.
     *
     * @param payload the bytes to draw
     * @param expiresAtMillis when it runs out, in milliseconds
     */
    public record Shown(byte[] payload, long expiresAtMillis) {
        /**
         * Copies.
         *
         * @param payload see the record
         * @param expiresAtMillis see the record
         */
        public Shown {
            payload = payload.clone();
        }

        /** @return a copy of the bytes to draw */
        @Override
        public byte[] payload() {
            return payload.clone();
        }
    }

    private final ChatStore chat;
    private final SecureRandom random;
    private final LongSupplier clock;

    /**
     * @param chat the chat store
     * @param random the nonce source
     * @param clock the millisecond clock
     */
    public SafetyCodes(final ChatStore chat, final SecureRandom random, final LongSupplier clock) {
        this.chat = chat;
        this.random = random;
        this.clock = clock;
    }

    /**
     * A fresh code for a chat.
     *
     * @param matchId the conversation
     * @return the code, or empty for a conversation this device never accepted
     * @throws StoreException on engine failure
     */
    public Optional<Shown> show(final byte[] matchId) throws StoreException {
        final Optional<byte[]> digest = chat.checks().safetyDigest(matchId);
        if (digest.isEmpty()) {
            return Optional.empty();
        }
        final byte[] nonce = new byte[SafetyCode.NONCE_LEN];
        random.nextBytes(nonce);
        final long expiresAt =
                Math.floorDiv(clock.getAsLong(), MILLIS_PER_SECOND) + LumosConstants.QR_BOOTSTRAP_TTL_SEC_DEFAULT;
        final byte[] payload = SafetyCode.make(digest.get(), nonce, expiresAt).encode();
        return Optional.of(new Shown(payload, expiresAt * MILLIS_PER_SECOND));
    }

    /**
     * Checks a scanned code against a chat; a match marks the chat Verified.
     *
     * @param matchId the conversation
     * @param payload the scanned bytes
     * @return what the code says
     * @throws StoreException on engine failure
     */
    public Outcome scan(final byte[] matchId, final byte[] payload) throws StoreException {
        final SafetyCode.Decoded decoded = SafetyCode.decode(payload);
        if (decoded.result() != QrBootstrap.Result.OK) {
            return Outcome.NOT_A_SAFETY_CODE;
        }
        final Optional<byte[]> digest = chat.checks().safetyDigest(matchId);
        if (digest.isEmpty()) {
            return Outcome.NO_CONVERSATION;
        }
        return switch (decoded.code().check(digest.get(), Math.floorDiv(clock.getAsLong(), MILLIS_PER_SECOND))) {
            case MATCH -> chat.checks().markVerified(matchId) ? Outcome.MATCH : Outcome.NO_CONVERSATION;
            case MISMATCH -> Outcome.MISMATCH;
            case EXPIRED -> Outcome.EXPIRED;
        };
    }
}
