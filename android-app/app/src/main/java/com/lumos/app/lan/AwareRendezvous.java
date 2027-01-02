/*
 * Lumos - android-app/app / Who dials whom over Wi-Fi Aware, and the two short messages that set a link up.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-005, SRS-TRN-003, SRS-NFR-REL-012
 * ADRs: ADR-018
 * Threading: confined to the caller's thread (AwareDirectory calls it on the link executor)
 * Notes: WP-06 S10 (owner ruling 2026-12-29, point 1). Both phones publish
 * and subscribe, so each finds the other; only one may start a data path,
 * or the two would race and Android would refuse the second. The phone
 * whose session instance name sorts lower dials. Dialling is two steps:
 * the dialler sends CONNECT and requests the data path; the other phone
 * requests its half and answers PORT with its link server's port, because
 * Android delivers a port inside the data path only on passphrase links and
 * this path is open (the Lumos link seals every frame itself, as on the
 * same-Wi-Fi path). A phone is reported found when both the dialler's data
 * path is up (with the peer's address) and the PORT answer has come. Pure
 * logic, so it is tested on the JVM; nothing here names a person.
 */

package com.lumos.app.lan;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** The Wi-Fi Aware rendezvous: tie-break, messages, and when a phone is ready to dial. */
public final class AwareRendezvous {

    /** The dialler's first message. */
    static final String CONNECT = "lumos-connect";

    /** The answer's prefix; the link server's port follows. */
    static final String PORT = "lumos-port:";

    private static final int MAX_PORT = 65_535; // lumoslint:allow-literal - the TCP port range

    private final Map<String, String> addresses = new HashMap<>();
    private final Map<String, Integer> ports = new HashMap<>();

    /**
     * @param own this phone's session instance name
     * @param theirs the other phone's
     * @return true when this phone starts the data path
     */
    public static boolean dials(final String own, final String theirs) {
        return own.compareTo(theirs) < 0;
    }

    /** @return the dialler's CONNECT message */
    public static byte[] connect() {
        return CONNECT.getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * @param port the link server's port
     * @return the answer carrying it
     */
    public static byte[] port(final int port) {
        return (PORT + port).getBytes(StandardCharsets.US_ASCII);
    }

    /**
     * @param message a message from a peer
     * @return true for CONNECT
     */
    public static boolean isConnect(final byte[] message) {
        return CONNECT.equals(new String(message, StandardCharsets.US_ASCII));
    }

    /**
     * @param message a message from a peer
     * @return the port it carries, or -1 when it is not a well-formed PORT answer
     */
    public static int portOf(final byte[] message) {
        final String text = new String(message, StandardCharsets.US_ASCII);
        if (!text.startsWith(PORT)) {
            return -1;
        }
        try {
            final int port = Integer.parseInt(text.substring(PORT.length()));
            return port > 0 && port <= MAX_PORT ? port : -1;
        } catch (final NumberFormatException notANumber) {
            return -1;
        }
    }

    /**
     * The dialler's data path to a phone came up.
     *
     * @param name the phone's instance name
     * @param address its address on the data path
     * @return true when the PORT answer is already here: the phone can be dialled
     */
    public boolean pathUp(final String name, final String address) {
        addresses.put(name, address);
        return ready(name);
    }

    /**
     * A phone's PORT answer came.
     *
     * @param name the phone's instance name
     * @param port its link server's port
     * @return true when its data path is already up: the phone can be dialled
     */
    public boolean portArrived(final String name, final int port) {
        ports.put(name, port);
        return ready(name);
    }

    /**
     * A phone went away, or its data path did.
     *
     * @param name the phone's instance name
     */
    public void gone(final String name) {
        addresses.remove(name);
        ports.remove(name);
    }

    /** Everything goes: Visible Nearby is off. */
    public void clear() {
        addresses.clear();
        ports.clear();
    }

    /**
     * @param name a phone's instance name
     * @return its address on the data path, or null
     */
    public String address(final String name) {
        return addresses.get(name);
    }

    /**
     * @param name a phone's instance name
     * @return its link server's port, or -1
     */
    public int portFor(final String name) {
        final Integer port = ports.get(name);
        return port == null ? -1 : port;
    }

    private boolean ready(final String name) {
        return addresses.containsKey(name) && ports.containsKey(name);
    }
}
