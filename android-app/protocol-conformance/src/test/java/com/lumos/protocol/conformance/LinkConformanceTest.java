/*
 * Lumos - protocol-conformance / Holds the Java link key and sealed frames to the committed vectors (CR-011).
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-PROTO-003, TRS-PROTO-017, TRS-CRY-011, TRS-CRY-013, TRS-CRY-014, TRS-TST-001, TRS-CONST-005
 * ADRs: ADR-015
 * Threading: test-only
 * Notes: The Go reference's family, replayed on the JCA: the HELLO v2
 * exchange from the committed seeds, nonces and ephemeral scalars must
 * reproduce every payload byte (Ed25519 is deterministic), both sides must
 * derive the committed keys, the committed frames must open to their
 * plaintexts and reseal byte for byte, the v1 step-down must replay, and
 * every negative must fail with its exact code through the mode it names.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.hello.Hello;
import com.lumos.protocol.hello.HelloExchange;
import com.lumos.protocol.link.LinkCipher;
import com.lumos.protocol.link.LinkKeys;
import com.lumos.protocol.wire.Frame;
import com.lumos.protocol.wire.LumosCrypto;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.NamedParameterSpec;
import org.junit.jupiter.api.Test;

/** The link_v2 family on the JCA. */
public class LinkConformanceTest {

    private static final String FILE = "test-vectors/session/link_v2.json";

    /** One side rebuilt from its committed seeds. */
    private static final class Party {
        final HelloExchange exchange;
        final byte[] idScalar;
        final byte[] ephScalar;
        final byte[] ephPublic;

        Party(final JsonObject p) throws java.security.GeneralSecurityException {
            final PrivateKey edPriv = KeyFactory.getInstance("Ed25519")
                    .generatePrivate(
                            new EdECPrivateKeySpec(NamedParameterSpec.ED25519, Vectors.hex(p, "testonly_ed_seed_hex")));
            final Hello.Signer signer = message -> {
                final Signature s = Signature.getInstance("Ed25519");
                s.initSign(edPriv);
                s.update(message);
                return s.sign();
            };
            idScalar = Vectors.hex(p, "testonly_x_scalar_hex");
            ephScalar = Vectors.hex(p, "testonly_eph_scalar_hex");
            ephPublic = LumosCrypto.x25519PublicFromPrivate(ephScalar);
            assertEquals(Vectors.str(p, "eph_public_hex"), Vectors.toHex(ephPublic));
            final Hello.Fields fields = new Hello.Fields(
                            LumosConstants.PROTOCOL_VERSION_ENCODED,
                            Vectors.i(p, "capability_bits"),
                            Vectors.l(p, "venue_hint"),
                            Vectors.hex(p, "eid_hex"),
                            Vectors.hex(p, "ed_public_hex"),
                            Vectors.hex(p, "x_public_hex"),
                            Vectors.hex(p, "binding_sig_hex"),
                            new byte[Hello.NONCE_LEN])
                    .asV2(ephPublic);
            exchange = new HelloExchange(signer, fields);
        }

        LinkKeys.Agreement identity() {
            return peer -> LumosCrypto.x25519(idScalar, peer);
        }

        LinkKeys.Agreement ephemeral() {
            return peer -> LumosCrypto.x25519(ephScalar, peer);
        }
    }

    /** Both sides after the replayed exchange. */
    private record Link(Party ini, Party res, LinkKeys.Side iSide, LinkKeys.Side rSide, byte[] iHello, byte[] rHello) {
        LinkKeys initiatorKeys() throws Frame.WireException {
            return LinkKeys.derive(iSide, rSide, rHello, ini.identity(), ini.ephemeral(), ini.ephPublic);
        }

        LinkKeys responderKeys() throws Frame.WireException {
            return LinkKeys.derive(rSide, iSide, iHello, res.identity(), res.ephemeral(), res.ephPublic);
        }
    }

    private static Link replay(final JsonObject root) throws Exception {
        final Party ini = new Party(root.getAsJsonObject("initiator"));
        final Party res = new Party(root.getAsJsonObject("responder"));
        final JsonObject ex = root.getAsJsonObject("exchange");
        final byte[] iHello = ini.exchange.start(Vectors.hex(ex, "initiator_nonce_hex"));
        assertEquals(Vectors.str(ex, "initiator_hello_hex"), Vectors.toHex(iHello));
        final byte[] rAck = res.exchange.onHello(iHello);
        assertEquals(Vectors.str(ex, "responder_ack_hex"), Vectors.toHex(rAck));
        final HelloExchange.Peer iPeer = ini.exchange.onAck(rAck);
        final byte[] rHello = res.exchange.start(Vectors.hex(ex, "responder_nonce_hex"));
        assertEquals(Vectors.str(ex, "responder_hello_hex"), Vectors.toHex(rHello));
        final byte[] iAck = ini.exchange.onHello(rHello);
        assertEquals(Vectors.str(ex, "initiator_ack_hex"), Vectors.toHex(iAck));
        final HelloExchange.Peer rPeer = res.exchange.onAck(iAck);
        return new Link(
                ini,
                res,
                new LinkKeys.Side(iPeer.helloBytes(), iAck, rPeer.id()),
                new LinkKeys.Side(rPeer.helloBytes(), rAck, iPeer.id()),
                iHello,
                rHello);
    }

    @Test
    void theKeysAndFramesReplayByteForByte() throws Exception {
        final JsonObject root = Vectors.load(FILE);
        final Link link = replay(root);
        final LinkKeys iKeys = link.initiatorKeys();
        final LinkKeys rKeys = link.responderKeys();
        final JsonObject keys = root.getAsJsonObject("keys");
        final boolean initiatorLower = "initiator".equals(Vectors.str(keys, "lower"));
        final String lowToHigh = Vectors.str(keys, "key_lower_to_higher_hex");
        final String highToLow = Vectors.str(keys, "key_higher_to_lower_hex");
        assertEquals(initiatorLower ? lowToHigh : highToLow, Vectors.toHex(iKeys.send()));
        assertEquals(initiatorLower ? highToLow : lowToHigh, Vectors.toHex(iKeys.recv()));
        assertArrayEquals(iKeys.send(), rKeys.recv());
        assertArrayEquals(iKeys.recv(), rKeys.send());
        assertEquals(
                Vectors.str(keys, "transcript_hex"),
                Vectors.toHex(
                        initiatorLower
                                ? LinkKeys.transcript(link.iSide(), link.rSide())
                                : LinkKeys.transcript(link.rSide(), link.iSide())));

        final LinkCipher.Sealer iSeal = new LinkCipher.Sealer(iKeys.send());
        final LinkCipher.Sealer rSeal = new LinkCipher.Sealer(rKeys.send());
        final LinkCipher.Opener rOpen = new LinkCipher.Opener(rKeys.recv());
        final LinkCipher.Opener iOpen = new LinkCipher.Opener(iKeys.recv());
        for (final JsonElement e : root.getAsJsonArray("frames")) {
            final JsonObject fr = e.getAsJsonObject();
            final boolean fromInitiator = "initiator".equals(Vectors.str(fr, "from"));
            final byte[] committed = Vectors.hex(fr, "frame_hex");
            final Frame opened = (fromInitiator ? rOpen : iOpen).open(committed);
            assertEquals(Vectors.str(fr, "plaintext_hex"), Vectors.toHex(opened.payload()));
            assertEquals(Vectors.l(fr, "sequence"), opened.header().sequence);
            final byte[] resealed = (fromInitiator ? iSeal : rSeal).seal(opened.header(), opened.payload());
            assertEquals(Vectors.toHex(committed), Vectors.toHex(resealed), "frame reseals byte for byte");
        }
    }

    @Test
    void everyNegativeFailsWithItsCode() throws Exception {
        final JsonObject root = Vectors.load(FILE);
        final Link link = replay(root);
        final LinkKeys rKeys = link.responderKeys();
        int ran = 0;
        for (final JsonElement e : root.getAsJsonArray("negatives")) {
            final JsonObject n = e.getAsJsonObject();
            final String name = Vectors.str(n, "name");
            final String expected = Vectors.str(n, "expected_error");
            final Frame.WireException thrown = assertThrows(
                    Frame.WireException.class,
                    () -> {
                        switch (Vectors.str(n, "mode")) {
                            case "derive" -> {
                                byte[] ownHello = link.iSide().hello();
                                byte[] ownAck = link.iSide().ack();
                                byte[] peerAck = link.rSide().ack();
                                byte[] answered = link.rHello();
                                if (n.has("peer_ack_hex")) {
                                    peerAck = Vectors.hex(n, "peer_ack_hex");
                                }
                                if (n.has("peer_hello_answered_hex")) {
                                    answered = Vectors.hex(n, "peer_hello_answered_hex");
                                }
                                if (n.has("own_hello_hex")) {
                                    ownHello = Vectors.hex(n, "own_hello_hex");
                                }
                                if (n.has("own_ack_hex")) {
                                    ownAck = Vectors.hex(n, "own_ack_hex");
                                }
                                LinkKeys.derive(
                                        new LinkKeys.Side(
                                                ownHello, ownAck, link.iSide().peerId()),
                                        new LinkKeys.Side(
                                                n.has("peer_hello_answered_hex")
                                                        ? answered
                                                        : link.rSide().hello(),
                                                peerAck,
                                                link.rSide().peerId()),
                                        answered,
                                        link.ini().identity(),
                                        link.ini().ephemeral(),
                                        link.ini().ephPublic);
                            }
                            case "open" -> new LinkCipher.Opener(rKeys.recv()).open(Vectors.hex(n, "frame_hex"));
                            case "open_after" -> {
                                final LinkCipher.Opener o = new LinkCipher.Opener(rKeys.recv());
                                for (final JsonElement b : n.getAsJsonArray("before_hex")) {
                                    o.open(Vectors.hexToBytes(b.getAsString()));
                                }
                                o.open(Vectors.hex(n, "frame_hex"));
                            }
                            case "verify_ack" ->
                                Hello.verifyAck(Vectors.hex(n, "own_hello_hex"), Vectors.hex(n, "payload_hex"));
                            default -> fail(name + ": unknown mode");
                        }
                    },
                    name);
            assertEquals(expected, thrown.code(), name);
            ran++;
        }
        assertTrue(ran > 0, "a family without negatives proves nothing");
    }

    @Test
    void aV1PeerStepsTheLinkDown() throws Exception {
        final JsonObject root = Vectors.load(FILE);
        final Party ini = new Party(root.getAsJsonObject("initiator"));
        final JsonObject sd = root.getAsJsonObject("v1_step_down");
        ini.exchange.start(Vectors.hex(root.getAsJsonObject("exchange"), "initiator_nonce_hex"));
        final byte[] ack = ini.exchange.onHello(Vectors.hex(sd, "v1_peer_hello_hex"));
        assertEquals(Vectors.str(sd, "ack_hex"), Vectors.toHex(ack));
        assertTrue(ini.exchange.restart());
        assertFalse(ini.exchange.restart(), "reported once");
        assertEquals(
                Vectors.str(sd, "restart_hello_hex"),
                Vectors.toHex(ini.exchange.start(Vectors.hex(sd, "restart_nonce_hex"))));
        assertEquals(Hello.V1, ini.exchange.version());
    }
}
