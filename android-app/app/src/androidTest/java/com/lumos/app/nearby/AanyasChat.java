/*
 * Lumos - android-app/app / The second person's chat in the two-person journey: her own chat store, relay client and nearby text.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TST-001, SRS-RMT-001, SRS-RMT-003, SRS-MAT-006, SRS-TRN-004
 * ADRs: ADR-001, ADR-012, ADR-016
 * Threading: her chat runs on its own single thread (the network is never touched on the main thread)
 * Notes: G5 step 3 (docs/plans/g5-chat-journey.md). Production classes only,
 * composed as ChatRuntime.assemble composes the app's: ChatStore, RelayRoutes,
 * RelayAccount, PrekeyPublisher, RelaySync, RelaySessions and RouteExchange
 * over her desk's sealed store, talking through the app's real
 * UrlConnectionTransport to the test relay inside the CI runner (reached at
 * 127.0.0.1 through adb reverse). Her chat identity is the one her HELLO
 * carries, so the relay, the match and the chat see one person. Her desk
 * gets the same two listeners the app's desk gets (NearbyRoutes, NearbyChat),
 * so her route swap and her nearby text are the app's own code.
 */

package com.lumos.app.nearby;

import com.lumos.app.chat.ChatRecords;
import com.lumos.app.chat.ChatStore;
import com.lumos.app.identity.LibsodiumIdentityCrypto;
import com.lumos.app.relay.NearbyChat;
import com.lumos.app.relay.NearbyRoutes;
import com.lumos.app.relay.PrekeyPublisher;
import com.lumos.app.relay.RelayAccount;
import com.lumos.app.relay.RelayClient;
import com.lumos.app.relay.RelayRoutes;
import com.lumos.app.relay.RelaySync;
import com.lumos.app.relay.RouteBook;
import com.lumos.app.relay.RouteExchange;
import com.lumos.app.relay.UrlConnectionTransport;
import com.lumos.app.store.LocalStore;
import com.lumos.protocol.TextEventKind;
import com.lumos.protocol.chat.RemoteSession;
import com.lumos.protocol.chat.RemoteText;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

/** Aanya's chat: registered with the test relay, matched over her desk, reading and replying. */
public final class AanyasChat implements AutoCloseable {

    private static final int KEY_BYTES = 32; // lumoslint:allow-literal - a ratchet key's size, as RelayClient.KEY_SIZE

    private final ExecutorService relay = Executors.newSingleThreadExecutor();
    private final ChatStore chat;
    private final RelaySync sync;
    private final RouteExchange exchange;
    private final RelayRoutes routes;

    AanyasChat(
            final LocalStore store,
            final RemoteSession.Identity identity,
            final PrekeyPublisher.Signer signer,
            final String relayBase,
            final LongSupplier clock)
            throws Exception {
        final SecureRandom random = new SecureRandom();
        final LocalStore.Clock utc = clock::getAsLong;
        chat = ChatStore.over(store, identity, utc, () -> {
            final byte[] b = new byte[KEY_BYTES];
            random.nextBytes(b);
            return b;
        });
        routes = RelayRoutes.over(store, random);
        final RelayAccount account = RelayAccount.over(store, LibsodiumIdentityCrypto.load());
        final PrekeyPublisher prekeys = PrekeyPublisher.over(store, chat, identity, signer, random);
        final RelayClient anonymous = RelayClient.anonymous(UrlConnectionTransport.to(new URL(relayBase)));
        sync = RelaySync.over(chat, routes, account, prekeys, anonymous, utc);
        exchange = RouteExchange.over(routes, account);
    }

    /** @return her route swap, for her desk (the app's NearbyRoutes) */
    NearbyRoutes routesFor(final ExecutorService desk, final NearbyRoutes.Sender sender) {
        return new NearbyRoutes(relay, desk, () -> exchange, sender);
    }

    /** @return her nearby text, for her desk (the app's NearbyChat) */
    NearbyChat chatFor(final ExecutorService desk, final NearbyChat.Sender sender, final LongSupplier clock) {
        return new NearbyChat(relay, desk, () -> chat, clock, () -> 0, sender, new RouteBook());
    }

    /** One relay pass, as her phone's background job makes: register, publish prekeys, send, receive. */
    public void relayPass() {
        AanyasDesk.ask(relay, () -> {
            final RelaySync.Report report = sync.run();
            if (report.stoppedBy() != null) {
                throw new AssertionError("her relay pass stopped: " + report.stoppedBy());
            }
            return null;
        });
    }

    /**
     * @param matchId the conversation
     * @return the texts in it, oldest first, as her chat screen would list them
     */
    public List<String> texts(final byte[] matchId) {
        return AanyasDesk.ask(relay, () -> {
            final List<String> out = new ArrayList<>();
            for (final ChatRecords.Message m : chat.messages(matchId)) {
                out.add(new String(m.body(), StandardCharsets.UTF_8));
            }
            return out;
        });
    }

    /**
     * She replies; her phone sends it nearby, or by the relay on her next pass.
     *
     * @param matchId the conversation
     * @param text what she writes
     */
    public void reply(final byte[] matchId, final String text) {
        AanyasDesk.ask(
                relay,
                () -> chat.send(
                        matchId,
                        new RemoteText.TextEvent(TextEventKind.TEXT, null, text.getBytes(StandardCharsets.UTF_8))));
    }

    /**
     * What her phone holds for a conversation, for a journey's failure message.
     *
     * @param matchId the conversation
     * @return conversation, session and outbox, in words
     */
    public String describe(final byte[] matchId) {
        return AanyasDesk.ask(
                relay,
                () -> "her conversation " + chat.peerIdentity(matchId).isPresent()
                        + ", her session " + chat.hasSession(matchId)
                        + ", her outbox " + chat.pendingOutbox().size()
                        + ", her texts " + chat.messages(matchId).size());
    }

    @Override
    public void close() {
        relay.shutdownNow();
    }
}
