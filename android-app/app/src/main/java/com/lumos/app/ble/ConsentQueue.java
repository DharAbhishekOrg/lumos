/*
 * Lumos - android-app/app / The interest requests and answers waiting for a consent link, and for the person's address (ADR-016).
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-MAT-002, SRS-NBY-005, SRS-NFR-PRI-002
 * ADRs: ADR-016
 * Threading: serial-executor (the discovery engine's)
 * Notes: ADR-016 option B. A request or answer is queued for one person
 * (their card key), with the sealed payload's plaintext and a deadline of
 * PRESENCE_AGEOUT_SEC; the engine dials that person's last radio address
 * for it, runs a fresh HELLO v2, seals it and closes. Only one item per
 * person may wait at a time, so a person cannot be flooded through the
 * queue (the interest layer's hourly limit applies before anything gets
 * here). The radio address of a person is learnt only from a link THIS
 * phone dialled that verified them, never from an unverified sighting. A
 * person who reached this phone first (their phone dialled, so this phone
 * has their card but no address yet) is not refused: the item waits,
 * undialled, until this phone's own link verifies them and teaches the
 * address, or gives up at its deadline as any waiting item does (the
 * two-person journey's finding, 2026-12-31). Everything here is in memory only and is dropped on stop: a preview never
 * waits on disk.
 */

package com.lumos.app.ble;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Consent items waiting for a link, and where each person was last reached. */
final class ConsentQueue {

    /**
     * One request or answer for one person.
     *
     * @param peerKey the person's card key
     * @param messageClass a class the consent link carries
     * @param messageId the 16-byte id the sealed header carries
     * @param plaintext the payload to seal on the link
     * @param deadlineMillis when it gives up
     */
    record Item(String peerKey, int messageClass, byte[] messageId, byte[] plaintext, long deadlineMillis) {
        Item {
            messageId = messageId.clone();
            plaintext = plaintext.clone();
        }

        @Override
        public byte[] messageId() {
            return messageId.clone();
        }

        @Override
        public byte[] plaintext() {
            return plaintext.clone();
        }
    }

    private final Map<String, String> tokenByPeer = new HashMap<>();
    private final Map<String, Item> waiting = new LinkedHashMap<>();
    private final Map<String, Item> inFlight = new HashMap<>();

    /**
     * Learns where a verified person was reached.
     *
     * @param peerKey their card key
     * @param linkToken the radio address this phone dialled
     */
    void remember(final String peerKey, final String linkToken) {
        tokenByPeer.put(peerKey, linkToken);
    }

    /**
     * @param peerKey a card key
     * @return the radio address to dial, if this phone ever reached them
     */
    Optional<String> token(final String peerKey) {
        return Optional.ofNullable(tokenByPeer.get(peerKey));
    }

    /**
     * Queues one item.
     *
     * @param item the item
     * @return false when one is already waiting for the person or on a link to them; an item for
     *     someone this phone has not reached yet waits for their address (see {@link #token})
     */
    boolean offer(final Item item) {
        if (waiting.containsKey(item.peerKey())
                || inFlight.values().stream().anyMatch(i -> i.peerKey().equals(item.peerKey()))) {
            return false;
        }
        waiting.put(item.peerKey(), item);
        return true;
    }

    /** @return the items waiting to be dialled, oldest first */
    List<Item> waiting() {
        return new ArrayList<>(waiting.values());
    }

    /**
     * Moves an item onto a link.
     *
     * @param handle the consent link
     * @param item the item it carries
     */
    void dialled(final String handle, final Item item) {
        waiting.remove(item.peerKey());
        inFlight.put(handle, item);
    }

    /**
     * @param handle a link
     * @return the item it carries, removed, if it is a consent link
     */
    Optional<Item> finish(final String handle) {
        return Optional.ofNullable(inFlight.remove(handle));
    }

    /**
     * @param handle a link
     * @return true when the link carries a consent item
     */
    boolean carries(final String handle) {
        return inFlight.containsKey(handle);
    }

    /**
     * Removes every waiting item past its deadline.
     *
     * @param nowMillis now
     * @return the items that gave up
     */
    List<Item> expire(final long nowMillis) {
        final List<Item> gone = new ArrayList<>();
        for (final Iterator<Item> it = waiting.values().iterator(); it.hasNext(); ) {
            final Item item = it.next();
            if (item.deadlineMillis() <= nowMillis) {
                gone.add(item);
                it.remove();
            }
        }
        return gone;
    }

    /** Forgets everything: the one-action stop. */
    void clear() {
        tokenByPeer.clear();
        waiting.clear();
        inFlight.clear();
    }
}
