/*
 * Lumos - android-app/app / Reading and writing the chat's message and outbox rows.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-RMT-004, SRS-RMT-005, SRS-RMT-010, TRS-LOC-004, TRS-PAT-004, TRS-CODE-004
 * ADRs: ADR-003
 * Threading: serial-executor
 * Notes: Moved verbatim out of ChatStore when the Java format gate
 * (TRS-CICD-001, 2026-11-30) re-wrapped that class past the TRS-CODE-004
 * 500-line budget. These are the row-level reads and writes ChatStore's
 * transactions are built from. Each method that changes several rows opens
 * its own transaction, exactly as it did inside ChatStore; the others run
 * inside the caller's. Nothing about them changed in the move.
 */

package com.lumos.app.chat;

import com.lumos.app.store.LocalStore;
import com.lumos.app.store.RecordKind;
import com.lumos.app.store.StoreException;
import com.lumos.protocol.chat.DeliveryMachine;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** The chat's message and outbox rows. */
final class ChatRows {

    private ChatRows() {
        throw new AssertionError("no instances");
    }

    /** A conversation's messages, in this device's order. */
    static List<ChatRecords.Message> messages(final LocalStore store, final byte[] matchId) throws StoreException {
        final List<ChatRecords.Message> out = new ArrayList<>();
        for (final byte[] row : store.findByNaturalKey(RecordKind.CHAT_MESSAGE, matchId)) {
            out.add(ChatRecords.Message.decode(row));
        }
        out.sort(Comparator.comparingLong(ChatRecords.Message::sequence));
        return out;
    }

    /** Every queued send, first in first out. */
    static List<ChatRecords.OutboxItem> pendingOutbox(final LocalStore store) throws StoreException {
        final List<ChatRecords.OutboxItem> out = new ArrayList<>();
        for (final LocalStore.Entry e : store.allOf(RecordKind.OUTBOX_ITEM)) {
            out.add(ChatRecords.OutboxItem.decode(e.content()));
        }
        out.sort(Comparator.comparingLong(ChatRecords.OutboxItem::sequence));
        return out;
    }

    /** The next position in a conversation: one past the highest, assigned inside the write's transaction. */
    static long nextSequence(final LocalStore store, final byte[] matchId) throws StoreException {
        return messages(store, matchId).stream()
                        .mapToLong(ChatRecords.Message::sequence)
                        .max()
                        .orElse(0)
                + 1;
    }

    static void putMessage(final LocalStore store, final ChatRecords.Message m) throws StoreException {
        store.put(RecordKind.CHAT_MESSAGE, ChatRecords.rowId(m.messageId()), m.encode(), m.matchId());
    }

    static Optional<ChatRecords.Message> message(final LocalStore store, final byte[] id) throws StoreException {
        final Optional<byte[]> row = store.get(RecordKind.CHAT_MESSAGE, ChatRecords.rowId(id));
        return row.isPresent() ? Optional.of(ChatRecords.Message.decode(row.get())) : Optional.empty();
    }

    /** A queued send is done, with the transport's verdict; the outbox item goes in the same transaction. */
    static void finishSend(final LocalStore store, final byte[] messageId, final DeliveryMachine.Event verdict)
            throws StoreException {
        store.transaction(() -> {
            final Optional<ChatRecords.Message> m = message(store, messageId);
            if (m.isPresent() && m.get().outgoing()) {
                final DeliveryMachine.State sending =
                        DeliveryMachine.step(m.get().state(), DeliveryMachine.Event.SEND_STARTED);
                putMessage(store, m.get().withState(DeliveryMachine.step(sending, verdict)));
            }
            store.delete(RecordKind.OUTBOX_ITEM, ChatRecords.rowId(messageId));
            return null;
        });
    }

    /** Removes one message from this device only; refused while it waits in the outbox. */
    static boolean deleteForMe(final LocalStore store, final byte[] messageId) throws StoreException {
        return store.transaction(() -> {
            final Optional<ChatRecords.Message> m = message(store, messageId);
            if (m.isEmpty()
                    || store.get(RecordKind.OUTBOX_ITEM, ChatRecords.rowId(messageId))
                            .isPresent()) {
                return false;
            }
            store.delete(RecordKind.CHAT_MESSAGE, ChatRecords.rowId(messageId));
            return true;
        });
    }
}
