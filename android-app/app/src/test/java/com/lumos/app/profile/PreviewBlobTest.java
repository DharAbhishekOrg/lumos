/*
 * Lumos - android-app/app / The request-stage preview: only what the person chose, always fits, and a hostile one is refused.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-002, SRS-PRO-002, SRS-PRO-003, SRS-PRO-007, TRS-TST-001
 * ADRs: ADR-003
 * Threading: test-only
 * Notes: GOLDEN is pinned word for word in the iPhone suite too
 * (PreviewBlobTests.swift), so the two apps read each other's previews. The
 * hostile cases are the ways a peer could try to crash the reader or make
 * it show something the sender never wrote; random mutations of the golden
 * blob may only ever be refused, never throw anything else.
 */

package com.lumos.app.profile;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.match.InterestWire;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** PreviewBlob, both directions. */
final class PreviewBlobTest {

    /** Asha's profile: some fields shown to people she is interested in, some not. */
    static LocalProfile asha() {
        return LocalProfile.empty()
                .with(ProfileField.ALIAS, FieldValue.stated("Asha"))
                .with(ProfileField.AGE_BAND, FieldValue.stated("25–34"))
                .with(ProfileField.PRONOUNS, FieldValue.stated("she/her"))
                .with(ProfileField.GENDER_IDENTITY, FieldValue.preferNotToSay())
                .with(ProfileField.ORIENTATION, FieldValue.stated("queer"))
                .with(ProfileField.BIO, FieldValue.stated("Line one\nthen 100%\tdone"))
                .withMedia(List.of(new ProfileMedia("0123456789abcdef0123456789abcdef", "image/jpeg", 8, 8, 99)));
    }

    static ProfileFieldPolicy ashaPolicy() {
        return ProfileFieldPolicy.privateByDefault()
                .with(ProfileField.ALIAS, ProfileFieldPolicy.Audience.REQUESTER)
                .with(ProfileField.AGE_BAND, ProfileFieldPolicy.Audience.REQUESTER)
                .with(ProfileField.PRONOUNS, ProfileFieldPolicy.Audience.NEARBY)
                .with(ProfileField.GENDER_IDENTITY, ProfileFieldPolicy.Audience.REQUESTER)
                .with(ProfileField.BIO, ProfileFieldPolicy.Audience.REQUESTER)
                .with(ProfileField.MEDIA, ProfileFieldPolicy.Audience.REQUESTER);
    }

    /** The exact blob, pinned in both apps' suites. */
    static final String GOLDEN = "lumos-profile/1\n"
            + "lifecycle\tACTIVE\n"
            + "field\tALIAS\tSTATED\tAsha\n"
            + "field\tAGE_BAND\tSTATED\t25–34\n"
            + "field\tPRONOUNS\tSTATED\tshe/her\n"
            + "field\tGENDER_IDENTITY\tUNSET\t\n"
            + "field\tORIENTATION\tUNSET\t\n"
            + "field\tRELATIONSHIP_INTENT\tUNSET\t\n"
            + "field\tINTERESTS\tUNSET\t\n"
            + "field\tBIO\tSTATED\tLine one%0Athen 100%25%09done\n"
            + "field\tMEDIA\tUNSET\t\n";

    @Test
    void onlyWhatThePersonChoseIsInTheBlobAndBothAppsWriteTheSameBytes() {
        final PreviewBlob.Encoded encoded = PreviewBlob.encode(asha(), ashaPolicy());

        assertEquals(GOLDEN, new String(encoded.blob(), StandardCharsets.UTF_8));
        assertTrue(encoded.leftOut().isEmpty());
        final String text = new String(encoded.blob(), StandardCharsets.UTF_8);
        assertFalse(text.contains("queer"), "orientation is for matches only");
        assertFalse(text.contains("PREFER_NOT_TO_SAY"), "a decline is never shown to anyone (SRS-PRO-002)");
        assertFalse(text.contains("0123456789abcdef"), "a photo identifier means nothing on another phone");
    }

    @Test
    void aPeersPreviewReadsBackAsTheStatedFieldsOnly() throws Exception {
        final Map<ProfileField, String> shown = PreviewBlob.decode(GOLDEN.getBytes(StandardCharsets.UTF_8));

        assertEquals(
                Map.of(
                        ProfileField.ALIAS,
                        "Asha",
                        ProfileField.AGE_BAND,
                        "25–34",
                        ProfileField.PRONOUNS,
                        "she/her",
                        ProfileField.BIO,
                        "Line one\nthen 100%\tdone"),
                shown);
    }

    @Test
    void theLargestPossiblePreviewStillFitsTheInterestRequest() throws Exception {
        final String bigEmoji = "👩‍👩‍👧";
        LocalProfile full = LocalProfile.empty();
        ProfileFieldPolicy everyone = ProfileFieldPolicy.privateByDefault();
        for (final ProfileField field : ProfileFields.EDITED) {
            full = full.with(
                    field, FieldValue.stated(bigEmoji.repeat(ProfileFields.limitOf(field) / bigEmoji.length())));
            everyone = everyone.with(field, ProfileFieldPolicy.Audience.NEARBY);
        }

        final PreviewBlob.Encoded encoded = PreviewBlob.encode(full, everyone);

        assertTrue(encoded.blob().length <= PreviewBlob.MAX_BYTES);
        assertEquals(ProfileField.BIO, encoded.leftOut().get(0), "the long text goes first");
        assertFalse(encoded.leftOut().contains(ProfileField.ALIAS));
        assertFalse(encoded.leftOut().contains(ProfileField.AGE_BAND));
        final byte[] request = InterestWire.encodeRequest(encoded.blob());
        assertTrue(
                request.length + com.lumos.protocol.link.LinkCipher.TAG_LEN
                        <= LumosConstants.QR_BOOTSTRAP_MAX_BYTES_DEFAULT,
                "fits once sealed on the link");
        final Map<ProfileField, String> shown = PreviewBlob.decode(encoded.blob());
        for (final ProfileField left : encoded.leftOut()) {
            assertFalse(shown.containsKey(left));
        }
    }

    private static void refused(final String blob) {
        assertThrows(
                PreviewBlob.RejectedException.class,
                () -> PreviewBlob.decode(blob.getBytes(StandardCharsets.UTF_8)),
                blob);
    }

    @Test
    void aHostilePreviewIsRefusedWhole() {
        final String head = "lumos-profile/1\nlifecycle\tACTIVE\n";
        refused("");
        refused("lumos-profile/2\n");
        refused(head + "media\t0123\timage/jpeg\t1\t1\t1\n");
        refused(head + "field\tALIAS\tSTATED\n");
        refused(head + "field\tNOT_A_FIELD\tSTATED\tx\n");
        refused(head + "field\tALIAS\tSHOUTED\tx\n");
        refused(head + "field\tMEDIA\tSTATED\tx\n");
        refused(head + "field\tALIAS\tSTATED\tA\nfield\tALIAS\tSTATED\tB\n");
        refused(head + "field\tALIAS\tSTATED\t   \n");
        refused(head + "field\tALIAS\tSTATED\t%41\n");
        refused(head + "field\tALIAS\tSTATED\t%\n");
        refused(head + "field\tALIAS\tSTATED\t" + "x".repeat(PreviewBlob.scalarLimitOf(ProfileField.ALIAS) + 1) + "\n");
        refused(head + "x".repeat(PreviewBlob.MAX_BYTES));
        assertThrows(
                PreviewBlob.RejectedException.class,
                () -> PreviewBlob.decode(new byte[] {'l', 'u', (byte) 0xC3, (byte) 0x28}));
    }

    @Test
    void aPreferNotToSayFromAnOlderPeerShowsNothing() throws Exception {
        final Map<ProfileField, String> shown = PreviewBlob.decode(
                ("lumos-profile/1\n" + "field\tORIENTATION\tPREFER_NOT_TO_SAY\t\nfield\tALIAS\tSTATED\tRavi\n")
                        .getBytes(StandardCharsets.UTF_8));
        assertEquals(Map.of(ProfileField.ALIAS, "Ravi"), shown);
    }

    @Test
    void randomDamageIsOnlyEverRefused() {
        final Random random = new Random(20261129L);
        final byte[] golden = GOLDEN.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < 5000; i++) {
            final byte[] damaged = golden.clone();
            for (int j = 0; j < 1 + random.nextInt(4); j++) {
                damaged[random.nextInt(damaged.length)] = (byte) random.nextInt(256);
            }
            try {
                PreviewBlob.decode(damaged);
            } catch (final PreviewBlob.RejectedException expected) {
                // Refusal is the only acceptable failure.
                assertTrue(expected.getMessage() != null);
            }
        }
        assertArrayEquals(golden, GOLDEN.getBytes(StandardCharsets.UTF_8));
    }
}
