/*
 * Lumos - android-app/app / The second person's consent desk in the two-person journey: her own store, ledger and answers.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TST-001, SRS-MAT-001, SRS-MAT-002
 * ADRs: ADR-016
 * Threading: the desk lives on its own single thread, as the app's lives on
 *            its store executor; the engine is reached on hers.
 * Notes: G1 step 2b (docs/plans/g1-two-person-journey.md). Production classes
 * only: a sealed LocalStore over an in-memory Room database (opened as
 * LumosRoomDatabase.open opens the app's) and a software
 * KEK, the InterestLedger and PersistedBudget, and a ConsentDesk whose
 * courier is her DiscoveryEngine's consent link. What she sends nearby is
 * her first name, Aanya, and nothing else. The test reads what reached her
 * desk and answers as she would: interested back, or nothing at all.
 */

package com.lumos.app.nearby;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.sqlite.db.SupportSQLiteDatabase;
import com.lumos.app.ble.ConsentListener;
import com.lumos.app.ble.DiscoveryEngine;
import com.lumos.app.ble.PresenceTable;
import com.lumos.app.data.DataKeyHierarchy;
import com.lumos.app.keystore.SoftwareKekStore;
import com.lumos.app.match.ConsentDesk;
import com.lumos.app.match.InterestLedger;
import com.lumos.app.match.PersistedBudget;
import com.lumos.app.store.LocalSchema;
import com.lumos.app.store.LocalStore;
import com.lumos.app.store.room.LumosRoomDatabase;
import com.lumos.app.store.room.RoomSqlDatabase;
import com.lumos.protocol.hello.HelloExchange;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

/** Aanya's side of interest: what reached her, and her answer. */
public final class AanyasDesk implements AutoCloseable {

    /** What her phone shows someone nearby: her first name only. */
    private static final byte[] PREVIEW =
            "lumos-profile/1\nfield\tALIAS\tSTATED\tAanya\n".getBytes(StandardCharsets.UTF_8);

    private static final long WAIT_S = 10; // lumoslint:allow-literal - a test's bound on one hop between threads

    private final ExecutorService desk = Executors.newSingleThreadExecutor();
    private final LumosRoomDatabase room;
    private final ConsentDesk consent;

    AanyasDesk(
            final Context context,
            final byte[] peerId,
            final DiscoveryEngine engine,
            final ExecutorService engineThread,
            final LongSupplier clock)
            throws Exception {
        room = Room.inMemoryDatabaseBuilder(context, LumosRoomDatabase.class)
                .addCallback(new RoomDatabase.Callback() {
                    @Override
                    public void onCreate(@NonNull final SupportSQLiteDatabase database) {
                        // As LumosRoomDatabase.open does: Room made the tables, and the
                        // store's own meta table says so, so the store does not make them again.
                        database.execSQL("CREATE TABLE IF NOT EXISTS " + LocalSchema.TABLE_META + " ("
                                + LocalSchema.META_KEY + " TEXT PRIMARY KEY NOT NULL, "
                                + LocalSchema.META_VALUE + " TEXT NOT NULL)");
                        database.execSQL(
                                "INSERT OR REPLACE INTO " + LocalSchema.TABLE_META + " (" + LocalSchema.META_KEY + ", "
                                        + LocalSchema.META_VALUE + ") VALUES (?, ?)",
                                new Object[] {LocalSchema.META_SCHEMA_VERSION, String.valueOf(LocalSchema.VERSION)});
                    }
                })
                .build();
        final LocalStore store = on(
                desk,
                () -> LocalStore.open(
                        RoomSqlDatabase.wrapping(room),
                        DataKeyHierarchy.create(SoftwareKekStore.create())
                                .deriveKey(DataKeyHierarchy.DataDomain.DATABASE),
                        () -> Long.MAX_VALUE,
                        clock::getAsLong));
        consent = new ConsentDesk(
                new InterestLedger(store, new PersistedBudget(store), peerId),
                PREVIEW::clone,
                (peerKey, messageClass, messageId, payload) -> {
                    try {
                        return on(
                                engineThread,
                                () -> engine.sendConsent(peerKey, messageClass, messageId, payload, clock.getAsLong()));
                    } catch (final InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        return false;
                    } catch (final ExecutionException | TimeoutException notQueued) {
                        return false;
                    }
                },
                () -> {});
        final ConsentListener listener = new ConsentListener() {
            @Override
            public void delivered(final String peerKey, final int messageClass) {
                desk.execute(() -> consent.delivered(peerKey, messageClass));
            }

            @Override
            public void unreachable(final String peerKey, final int messageClass) {
                desk.execute(() -> consent.unreachable(peerKey, messageClass));
            }

            @Override
            public void received(final HelloExchange.Peer peer, final int messageClass, final byte[] plaintext) {
                final String peerKey = PresenceTable.keyFor(peer.id());
                final long now = clock.getAsLong();
                desk.execute(() -> consent.received(peerKey, messageClass, plaintext, now));
            }

            @Override
            public void received(
                    final HelloExchange.Peer peer,
                    final int messageClass,
                    final byte[] messageId,
                    final byte[] plaintext) {
                final String peerKey = PresenceTable.keyFor(peer.id());
                final long now = clock.getAsLong();
                final byte[] id = messageId.clone();
                desk.execute(() -> consent.received(peerKey, messageClass, id, plaintext, now));
            }
        };
        on(engineThread, () -> {
            engine.setOnConsent(listener);
            return null;
        });
    }

    /** @return the requests that reached her, as her screen would list them */
    public List<ConsentDesk.Incoming> incoming() {
        return ask(desk, () -> consent.snapshot().incoming());
    }

    /** @return the match moment her phone would show, or null */
    public ConsentDesk.Moment moment() {
        return ask(desk, () -> consent.snapshot().moment());
    }

    /**
     * She taps Interested on a request, or on that person's card.
     *
     * @param peerKey the person's card key on her phone
     */
    public void interestedIn(final String peerKey) {
        ask(desk, () -> {
            consent.interested(peerKey, System.currentTimeMillis());
            return null;
        });
    }

    @Override
    public void close() {
        desk.shutdownNow();
        room.close();
    }

    /** Runs on her thread; her phone not answering is a test failure. */
    static <T> T ask(final ExecutorService thread, final Callable<T> work) {
        try {
            return on(thread, work);
        } catch (final InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted waiting for Aanya's phone", stopped);
        } catch (final ExecutionException | TimeoutException unanswered) {
            throw new AssertionError("Aanya's phone did not answer", unanswered);
        }
    }

    private static <T> T on(final ExecutorService thread, final Callable<T> work)
            throws InterruptedException, ExecutionException, TimeoutException {
        return thread.submit(work).get(WAIT_S, TimeUnit.SECONDS);
    }
}
