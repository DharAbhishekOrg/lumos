/*
 * Lumos - android-app/app / What this build is: version, protocol version, constants set, source revision.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-REP-007
 * ADRs: ADR-004
 * Threading: any
 * Notes: TRS-REP-007 asks every release artefact to carry four things. The
 * version and the revision come from the build (versionName, and GITHUB_SHA
 * in CI or "local"); the protocol version and the constants set come from the
 * generated register, so they cannot drift from what the code speaks. The
 * Profile tab shows the one-line summary at its foot, so anyone holding the
 * phone can read which build it is.
 */

package com.lumos.app;

import com.lumos.protocol.LumosConstants;

/** This build's provenance. */
public final class BuildProvenance {

    private static final int MINOR_BITS = 4;
    private static final int MINOR_MASK = 0xF;
    private static final int SHORT_HASH = 8;

    private BuildProvenance() { }

    /** @return the application version */
    public static String version() {
        return BuildConfig.VERSION_NAME;
    }

    /** @return the source revision, or "local" for a build made outside CI */
    public static String revision() {
        return BuildConfig.LUMOS_REVISION;
    }

    /** @return the protocol version, as major.minor */
    public static String protocolVersion() {
        final int encoded = LumosConstants.PROTOCOL_VERSION_ENCODED;
        return (encoded >> MINOR_BITS) + "." + (encoded & MINOR_MASK);
    }

    /** @return the constants (configuration key) set this build carries */
    public static String constantsHash() {
        return LumosConstants.CONSTANTS_HASH;
    }

    /** @return one line naming all four */
    public static String summary() {
        final String hash = constantsHash().substring(constantsHash().indexOf(':') + 1);
        return "Lumos " + version() + " · protocol " + protocolVersion() + " · constants "
                + hash.substring(0, SHORT_HASH) + " · build " + revision();
    }
}
