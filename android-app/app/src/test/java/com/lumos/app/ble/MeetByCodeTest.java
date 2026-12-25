/*
 * Lumos - android-app/app / One code, one outcome, over the Bluetooth and Wi-Fi desks.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014, SRS-NFR-PRI-002
 * ADRs: ADR-019, ADR-020
 * Threading: test (every executor runs in place)
 * Notes: WP-06 S11c2. Scripted desks stand in for the engines' Rendezvous
 * (whose radio behaviour ConsentLinkTest covers end to end), so each
 * combining rule is checked exactly. The iPhone's MeetByCodeTests are the twin.
 */

package com.lumos.app.ble;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.qr.QrBootstrap;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

final class MeetByCodeTest {

    private static final Executor NOW = Runnable::run;
    private static final long T0 = 1_766_000_000_000L;

    /** A desk that records what it was asked and lets the test report outcomes. */
    private static final class Desk implements MeetDesk {
        final List<String> calls = new ArrayList<>();
        RendezvousListener listener;
        boolean takesScans = true;
        byte[] token;

        @Override
        public long show(final byte[] shownToken, final long nowMillis) {
            token = shownToken.clone();
            calls.add("show");
            return nowMillis / 1000 + 180;
        }

        @Override
        public void clearShown() {
            calls.add("clearShown");
        }

        @Override
        public boolean scan(final QrBootstrap.Meet meet, final long nowMillis) {
            calls.add("scan");
            return takesScans;
        }

        @Override
        public void cancelScan() {
            calls.add("cancelScan");
        }

        @Override
        public void setListener(final RendezvousListener to) {
            listener = to;
        }
    }

    /** An identity whose current EID is fixed, or zeros when not visible. */
    private static final class Identity implements DiscoveryIdentity {
        byte[] eid = filled(0x5A);

        @Override
        public HelloExchange freshExchange() {
            throw new UnsupportedOperationException("no links here");
        }

        @Override
        public byte[] currentEid(final long nowMillis) {
            return eid.clone();
        }
    }

    private static byte[] filled(final int value) {
        final byte[] b = new byte[Hello.EID_LEN];
        java.util.Arrays.fill(b, (byte) value);
        return b;
    }

    private final Desk bluetooth = new Desk();
    private final Desk wifi = new Desk();
    private final Identity identity = new Identity();
    private final List<String> heard = new ArrayList<>();
    private long now = T0;

    private MeetByCode meet() {
        final MeetByCode code = new MeetByCode(identity, List.of(bluetooth, wifi), NOW, () -> now, new SecureRandom());
        code.setListener(
                new MeetByCode.Listener() {
                    @Override
                    public void met(final String peerKey) {
                        heard.add("met " + peerKey);
                    }

                    @Override
                    public void notConfirmed() {
                        heard.add("not confirmed");
                    }

                    @Override
                    public void shownTo(final String peerKey) {
                        heard.add("shown to " + peerKey);
                    }
                },
                NOW);
        return code;
    }

    private final java.util.Map<Integer, HelloExchange.Peer> peers = new java.util.HashMap<>();

    /** A verified peer, from a real HELLO exchange between two fixture identities (cached per index). */
    private HelloExchange.Peer peer(final int index) throws Exception {
        final HelloExchange.Peer known = peers.get(index);
        if (known != null) {
            return known;
        }
        final com.lumos.app.nearby.PeerFixtures fixtures = new com.lumos.app.nearby.PeerFixtures();
        final HelloExchange central = fixtures.peer(100, 0).freshExchange();
        final HelloExchange peripheral = fixtures.peer(index, 0).freshExchange();
        final HelloExchange.Peer found = central.onAck(peripheral.onHello(central.start(new byte[Hello.NONCE_LEN])));
        peers.put(index, found);
        return found;
    }

    private Optional<MeetByCode.Shown> show(final MeetByCode code) {
        final List<Optional<MeetByCode.Shown>> out = new ArrayList<>();
        code.show(NOW, out::add);
        return out.get(0);
    }

    @Test
    void aCodeCarriesTheCurrentEidAndOneFreshTokenGivenToEveryDesk() throws Exception {
        final MeetByCode.Shown shown = show(meet()).orElseThrow();
        final QrBootstrap.Decoded read = QrBootstrap.decode(shown.payload());
        assertEquals(QrBootstrap.Result.OK, read.result());
        assertArrayEquals(identity.eid, read.meet().eid(), "the EID this phone's HELLO carries now");
        assertArrayEquals(bluetooth.token, read.meet().token());
        assertArrayEquals(bluetooth.token, wifi.token, "one token on both engines");
        assertEquals(T0 / 1000 + 180, read.meet().expiresAt());
        assertEquals(Math.min((T0 / 1000 + 180) * 1000, NearbyEid.epochEndsAt(T0)), shown.replaceAtMillis());
        assertFalse(
                java.util.Arrays.equals(
                        bluetooth.token, show(meet()).orElseThrow().payload()),
                "fresh each time");
    }

    @Test
    void theCodeIsReplacedAtTheEpochEndWhenThatComesFirst() {
        now = NearbyEid.epochEndsAt(T0) - 30_000;
        assertEquals(NearbyEid.epochEndsAt(T0), show(meet()).orElseThrow().replaceAtMillis(), "the EID changes first");
    }

    @Test
    void noCodeWhileVisibleNearbyIsOff() {
        identity.eid = new byte[Hello.EID_LEN];
        assertTrue(show(meet()).isEmpty());
        assertTrue(bluetooth.calls.isEmpty(), "no token was handed to any engine");
    }

    @Test
    void theFirstEngineToAcceptTakesTheCodeOffTheOther() throws Exception {
        final MeetByCode code = meet();
        show(code);
        wifi.listener.shownTo(peer(3));
        assertEquals(List.of("shown to " + PresenceTable.keyFor(peer(3).id())), heard);
        assertEquals(List.of("show", "clearShown"), bluetooth.calls, "it works exactly once");
        assertEquals(List.of("show"), wifi.calls);
    }

    @Test
    void theFirstMetWinsAndTheOtherEngineForgetsTheScanSilently() throws Exception {
        final MeetByCode code = meet();
        final List<Boolean> taken = new ArrayList<>();
        code.scan(new QrBootstrap.Meet(filled(1), new byte[QrBootstrap.TOKEN_LEN], T0 / 1000 + 60), NOW, taken::add);
        assertEquals(List.of(true), taken);
        bluetooth.listener.met(peer(5));
        wifi.listener.notConfirmed();
        assertEquals(List.of("met " + PresenceTable.keyFor(peer(5).id())), heard, "one outcome, the met");
        assertEquals(List.of("cancelScan", "scan", "cancelScan"), wifi.calls);
    }

    @Test
    void notConfirmedOnlyWhenEveryEngineThatTookTheScanGaveUp() {
        final MeetByCode code = meet();
        code.scan(new QrBootstrap.Meet(filled(1), new byte[QrBootstrap.TOKEN_LEN], T0 / 1000 + 60), NOW, ok -> {});
        bluetooth.listener.notConfirmed();
        assertTrue(heard.isEmpty(), "Wi-Fi may still reach them");
        wifi.listener.notConfirmed();
        assertEquals(List.of("not confirmed"), heard);
    }

    @Test
    void aScanNoEngineTakesIsRefusedAtOnceAndAnEngineThatDidNotTakeItIsIgnored() {
        final MeetByCode code = meet();
        bluetooth.takesScans = false;
        wifi.takesScans = false;
        final List<Boolean> taken = new ArrayList<>();
        code.scan(new QrBootstrap.Meet(filled(1), new byte[QrBootstrap.TOKEN_LEN], T0 / 1000 - 600), NOW, taken::add);
        assertEquals(List.of(false), taken);
        bluetooth.listener.notConfirmed();
        assertTrue(heard.isEmpty(), "a desk that never took the scan reports nothing");
    }
}
