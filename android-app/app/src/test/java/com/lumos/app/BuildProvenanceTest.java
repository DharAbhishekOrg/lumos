/*
 * Lumos - android-app/app / Tests: the build names its version, protocol, constants set and revision.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-REP-007
 * ADRs: ADR-004
 * Threading: test-only
 * Notes: The protocol version is decoded from the register's encoding
 * (major in the high nibble), and the constants set is the register's own
 * hash, so a register change shows in the summary by itself.
 */

package com.lumos.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.protocol.LumosConstants;
import org.junit.jupiter.api.Test;

class BuildProvenanceTest {

    @Test
    void theBuildNamesAllFourThings() {
        assertFalse(BuildProvenance.version().isEmpty());
        assertFalse(BuildProvenance.revision().isEmpty());
        assertEquals("1.0", BuildProvenance.protocolVersion(), "PROTOCOL_VERSION 1.0 is encoded 16");
        assertEquals(LumosConstants.CONSTANTS_HASH, BuildProvenance.constantsHash());
        final String line = BuildProvenance.summary();
        assertTrue(line.contains(BuildProvenance.version()), line);
        assertTrue(line.contains("protocol 1.0"), line);
        assertTrue(line.contains(LumosConstants.CONSTANTS_HASH.substring(7, 15)), line);
        assertTrue(line.endsWith("build " + BuildProvenance.revision()), line);
    }
}
