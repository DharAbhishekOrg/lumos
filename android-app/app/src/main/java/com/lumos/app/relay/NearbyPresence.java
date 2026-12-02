/*
 * Lumos - android-app/app / Which matched people are near this phone right now, for the conversation screen.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-008, SRS-UX-002, SRS-RMT-018
 * ADRs: ADR-016
 * Threading: any (a concurrent map)
 * Notes: NearbyChat notes a conversation each time its matched person is
 * reachable on a consent link (their card showing, an item to them
 * landing). The conversation screen reads it to say "Here now" and, when
 * this phone is offline, that messages still reach them while they are near
 * each other - an outcome, never a transport (SRS-UX-002). A person counts as
 * near for the presence age-out after they were last seen, the same window a
 * card stays on the Nearby feed; Visible Nearby going off forgets everyone at
 * once. Memory only: nothing here is stored, logged or sent.
 */

package com.lumos.app.relay;

import com.lumos.protocol.LumosConstants;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** When each matched person was last reachable nearby. */
public final class NearbyPresence {

    /** As long as a card stays on the Nearby feed. */
    static final long WINDOW_MILLIS = LumosConstants.PRESENCE_AGEOUT_SEC_DEFAULT * 1000L;

    private final Map<String, Long> lastSeen = new ConcurrentHashMap<>();

    /**
     * Their matched person was reachable nearby now.
     *
     * @param matchId the conversation
     * @param nowMillis now
     */
    public void saw(final byte[] matchId, final long nowMillis) {
        lastSeen.put(Hex.encode(matchId), nowMillis);
    }

    /**
     * @param matchId the conversation
     * @param nowMillis now
     * @return whether its person was reachable nearby within the window
     */
    public boolean near(final byte[] matchId, final long nowMillis) {
        final Long seen = lastSeen.get(Hex.encode(matchId));
        return seen != null && nowMillis >= seen && nowMillis - seen <= WINDOW_MILLIS;
    }

    /** Visible Nearby went off: nobody is near any more. */
    public void clear() {
        lastSeen.clear();
    }
}
