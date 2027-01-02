/*
 * Lumos - android-app/app / Tests: who dials over Wi-Fi Aware, the two messages, and when a phone is ready.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-005, SRS-TRN-003
 * ADRs: ADR-018
 * Threading: test-only
 * Notes: WP-06 S10. The Android side (AwareDirectory) is proven on real
 * phones by the owner; its decisions live here and are proven on the JVM.
 */

package com.lumos.app.lan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class AwareRendezvousTest {

    @Test
    void exactlyOneOfTwoPhonesDialsAndNeverItself() {
        assertTrue(AwareRendezvous.dials("lumos-aaaa", "lumos-bbbb"));
        assertFalse(AwareRendezvous.dials("lumos-bbbb", "lumos-aaaa"), "the other one waits to be dialled");
        assertFalse(AwareRendezvous.dials("lumos-aaaa", "lumos-aaaa"), "never itself");
    }

    @Test
    void connectAndPortRoundTripAndAnythingElseIsRefused() {
        assertTrue(AwareRendezvous.isConnect(AwareRendezvous.connect()));
        assertEquals(43_210, AwareRendezvous.portOf(AwareRendezvous.port(43_210)));
        assertEquals(-1, AwareRendezvous.portOf(AwareRendezvous.connect()), "CONNECT is not a port");
        assertEquals(-1, AwareRendezvous.portOf("lumos-port:0".getBytes(StandardCharsets.US_ASCII)));
        assertEquals(-1, AwareRendezvous.portOf("lumos-port:70000".getBytes(StandardCharsets.US_ASCII)));
        assertEquals(-1, AwareRendezvous.portOf("lumos-port:x".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(AwareRendezvous.isConnect("hello".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void aPhoneIsReadyOnlyWithItsPathAndItsPortInEitherOrder() {
        final AwareRendezvous r = new AwareRendezvous();
        assertFalse(r.pathUp("lumos-bbbb", "fe80::1%aware_data0"), "no port yet");
        assertTrue(r.portArrived("lumos-bbbb", 40_000), "path and port: dial");
        assertEquals("fe80::1%aware_data0", r.address("lumos-bbbb"));
        assertEquals(40_000, r.portFor("lumos-bbbb"));

        assertFalse(r.portArrived("lumos-cccc", 41_000), "no path yet");
        assertTrue(r.pathUp("lumos-cccc", "fe80::2%aware_data1"));
    }

    @Test
    void aLostPhoneAndVisibleNearbyOffForgetEverything() {
        final AwareRendezvous r = new AwareRendezvous();
        r.pathUp("lumos-bbbb", "fe80::1%aware_data0");
        r.portArrived("lumos-bbbb", 40_000);
        r.gone("lumos-bbbb");
        assertNull(r.address("lumos-bbbb"));
        assertEquals(-1, r.portFor("lumos-bbbb"));
        assertFalse(r.portArrived("lumos-bbbb", 40_000), "a new port alone is not enough after a loss");
        r.pathUp("lumos-cccc", "fe80::2%aware_data1");
        r.clear();
        assertNull(r.address("lumos-cccc"));
    }

    @Test
    void onlyAWifiAwareDataPathInterfaceIsLetIn() throws Exception {
        assertFalse(
                AwareSockets.onAwarePath(java.net.InetAddress.getLoopbackAddress()),
                "the loopback interface is not a Wi-Fi Aware data path");
    }
}
