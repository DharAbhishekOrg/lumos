/*
 * Lumos - android-app/app / A conversation's safety number, safety digest and Verified mark.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-IDN-005, TRS-CRY-014, TRS-LOC-001, TRS-CODE-004
 * ADRs: ADR-005, ADR-019
 * Threading: worker (reads and writes the store)
 * Notes: WP-06 S11d1/S11d2b, split out of ChatStore to keep it within its
 * TRS-CODE-004 budget; ChatStore hands it out as checks(). Everything here
 * reads the conversation record, the one row per match that pins the peer's
 * identity. The safety number and digest come from this device's identity
 * and the pinned one, so both phones derive the same; the Verified mark is
 * the record's optional trailing byte (CR-020), kept when the same identity
 * is re-pinned and dropped when another is.
 */

package com.lumos.app.chat;

import com.lumos.app.store.LocalStore;
import com.lumos.app.store.RecordKind;
import com.lumos.app.store.StoreException;
import com.lumos.protocol.chat.RemoteSession;
import com.lumos.protocol.safety.SafetyNumber;
import java.security.MessageDigest;
import java.util.List;
import java.util.Optional;

/** One device's checks on its conversations. */
public final class ConversationChecks {

    private final LocalStore store;
    private final RemoteSession.Identity own;

    ConversationChecks(final LocalStore store, final RemoteSession.Identity own) {
        this.store = store;
        this.own = own;
    }

    /**
     * The safety number this person and the match compare (ADR-005).
     *
     * @param matchId the conversation
     * @return the number, or empty for a conversation this device never accepted
     * @throws StoreException on engine failure
     */
    public Optional<SafetyNumber> safetyNumber(final byte[] matchId) throws StoreException {
        return conversation(matchId).map(c -> SafetyNumber.derive(own.identityEd(), c.peerIdentityEd()));
    }

    /**
     * The pair's combined safety digest: what keys the safety code's tag (CR-020).
     *
     * @param matchId the conversation
     * @return the 32-byte digest, or empty for a conversation this device never accepted
     * @throws StoreException on engine failure
     */
    public Optional<byte[]> safetyDigest(final byte[] matchId) throws StoreException {
        return conversation(matchId).map(c -> SafetyNumber.combined(own.identityEd(), c.peerIdentityEd()));
    }

    /**
     * @param matchId the conversation
     * @return whether a scanned safety code matched for the identity pinned now
     * @throws StoreException on engine failure
     */
    public boolean verified(final byte[] matchId) throws StoreException {
        return conversation(matchId).map(MatchRecords.Conversation::verified).orElse(false);
    }

    /**
     * Marks a conversation Verified, after a scanned safety code matched.
     *
     * @param matchId the conversation
     * @return false for a conversation this device never accepted
     * @throws StoreException on engine failure
     */
    public boolean markVerified(final byte[] matchId) throws StoreException {
        final Optional<MatchRecords.Conversation> c = conversation(matchId);
        if (c.isEmpty()) {
            return false;
        }
        store.putByNaturalKey(RecordKind.CONVERSATION, c.get().asVerified().encode(), matchId);
        return true;
    }

    /** Whether re-pinning this identity keeps the mark: only the same identity does. */
    boolean keepsMark(final byte[] matchId, final byte[] peerIdentityEd) throws StoreException {
        return conversation(matchId)
                .map(c -> c.verified() && MessageDigest.isEqual(c.peerIdentityEd(), peerIdentityEd))
                .orElse(false);
    }

    Optional<MatchRecords.Conversation> conversation(final byte[] matchId) throws StoreException {
        final List<byte[]> rows = store.findByNaturalKey(RecordKind.CONVERSATION, matchId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(MatchRecords.Conversation.decode(rows.get(0)));
    }
}
