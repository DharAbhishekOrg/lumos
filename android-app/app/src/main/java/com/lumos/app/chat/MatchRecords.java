/*
 * Lumos - android-app/app / The two records kept once per match: the conversation and its session.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-LOC-001, TRS-LOC-004, TRS-LOC-005, SRS-RMT-017, TRS-CODE-004
 * ADRs: ADR-003
 * Threading: any
 * Notes: Moved verbatim out of ChatRecords when the Java format gate
 * (TRS-CICD-001, 2026-11-30) re-wrapped that class past the TRS-CODE-004
 * 500-line budget. Encodings are unchanged: the same FORMAT byte and the same
 * length-prefixed fields, written and read through ChatRecords' helpers, so
 * rows stored before the move decode exactly as before.
 */

package com.lumos.app.chat;

import static com.lumos.app.chat.ChatRecords.FORMAT;
import static com.lumos.app.chat.ChatRecords.corrupt;
import static com.lumos.app.chat.ChatRecords.open;
import static com.lumos.app.chat.ChatRecords.readBytes;
import static com.lumos.app.chat.ChatRecords.writeLengthPrefixed;

import com.lumos.app.store.StoreException;
import java.io.ByteArrayOutputStream;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;

/** The conversation and session records, one of each per match. */
public final class MatchRecords {

    private MatchRecords() {
        throw new AssertionError("no instances");
    }

    /**
     * A conversation with a matched peer.
     *
     * @param matchId the match identifier
     * @param peerIdentityEd the peer's Ed25519 identity, pinned at the match
     */
    public record Conversation(byte[] matchId, byte[] peerIdentityEd) {

        /**
         * Copies.
         *
         * @param matchId see the record
         * @param peerIdentityEd see the record
         */
        public Conversation {
            matchId = matchId.clone();
            peerIdentityEd = peerIdentityEd.clone();
        }

        /** @return a copy of the match id */
        @Override
        public byte[] matchId() {
            return matchId.clone();
        }

        /** @return a copy of the peer identity */
        @Override
        public byte[] peerIdentityEd() {
            return peerIdentityEd.clone();
        }

        /** @return the record bytes */
        public byte[] encode() {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(FORMAT);
            writeLengthPrefixed(out, matchId);
            writeLengthPrefixed(out, peerIdentityEd);
            return out.toByteArray();
        }

        /**
         * @param b the record bytes
         * @return the conversation
         * @throws StoreException when the bytes are not one
         */
        public static Conversation decode(final byte[] b) throws StoreException {
            try {
                final ByteBuffer in = open(b);
                return new Conversation(readBytes(in), readBytes(in));
            } catch (final BufferUnderflowException e) {
                throw corrupt();
            }
        }
    }

    /**
     * A conversation's ratchet and, until the peer first replies, the PREKEY
     * fields every envelope must carry.
     *
     * @param ratchetState the exported ratchet state (key material; sealed at rest)
     * @param prekeyFields the encoded PREKEY fields, or empty once the peer replied
     */
    public record Session(byte[] ratchetState, byte[] prekeyFields) {

        /**
         * Copies.
         *
         * @param ratchetState see the record
         * @param prekeyFields see the record
         */
        public Session {
            ratchetState = ratchetState.clone();
            prekeyFields = prekeyFields.clone();
        }

        /** @return a copy of the ratchet state */
        @Override
        public byte[] ratchetState() {
            return ratchetState.clone();
        }

        /** @return a copy of the PREKEY fields, empty once the peer replied */
        @Override
        public byte[] prekeyFields() {
            return prekeyFields.clone();
        }

        /** @return the record bytes */
        public byte[] encode() {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(FORMAT);
            writeLengthPrefixed(out, ratchetState);
            writeLengthPrefixed(out, prekeyFields);
            return out.toByteArray();
        }

        /**
         * @param b the record bytes
         * @return the session
         * @throws StoreException when the bytes are not one
         */
        public static Session decode(final byte[] b) throws StoreException {
            try {
                final ByteBuffer in = open(b);
                return new Session(readBytes(in), readBytes(in));
            } catch (final BufferUnderflowException e) {
                throw corrupt();
            }
        }
    }
}
