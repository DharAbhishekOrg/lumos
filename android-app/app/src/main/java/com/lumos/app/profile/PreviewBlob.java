/*
 * Lumos - android-app/app / The preview an interest request carries: what one person chose to show.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-002, SRS-PRO-002, SRS-PRO-003, SRS-PRO-007, SRS-PRO-008
 * ADRs: ADR-003
 * Threading: any
 * Notes: The register fixes the format (INTEREST_REQUEST_V1_LAYOUT): the blob
 * is exactly what the profile codec emits for the REQUESTER audience. So
 * encode() builds a profile holding only what that audience may see and
 * hands it to ProfileCodec, which iOS reproduces byte for byte (a golden blob
 * is pinned in both suites). Three things are left out on purpose: every
 * field the policy hides, every "Prefer not to say" (sent as not added, so a
 * decline is never shown to anyone, SRS-PRO-002), and every photo (a photo
 * identifier means nothing on another phone; photos travel as their own
 * class later). Hidden and not-added look the same on the wire.
 *
 * decode() is NOT ProfileCodec.decodeProfile. That parser reads sealed rows
 * this phone wrote itself; a preview is written by someone else, and a
 * hostile one must not crash the app or smuggle anything in. So this reader
 * is strict and bounded: the blob size is capped, the first line must be the
 * version, only "lifecycle" and "field" lines are allowed, a field line must
 * name a known field and a known kind, a value may only be one of the
 * edited fields and no longer than the editor allows, and nothing else
 * passes. Any breach rejects the whole blob: a half-read preview could show
 * someone a profile the sender never wrote.
 */

package com.lumos.app.profile;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.link.LinkCipher;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Encodes this person's request-stage preview and reads a peer's, defensively. */
public final class PreviewBlob {

    /**
     * The largest blob: the interest request's payload bound less its
     * version byte and length prefix (INTEREST_REQUEST_V1_LAYOUT), and less
     * the link's AEAD tag, because on a HELLO v2 link the bound covers the
     * sealed payload (CR-011).
     */
    public static final int MAX_BYTES = LumosConstants.QR_BOOTSTRAP_MAX_BYTES_DEFAULT
            - LumosConstants.INTEREST_REQUEST_V1_LAYOUT_VERSION_LEN
            - LumosConstants.INTEREST_REQUEST_V1_LAYOUT_PREVIEW_LEN_LEN
            - LinkCipher.TAG_LEN;

    /**
     * The fields left out, in this order, when a preview would not fit: the
     * long ones first, then the optional short ones. Name and age always fit
     * (a 60-character name is at most a few hundred bytes with the framing),
     * so they are never left out.
     */
    static final List<ProfileField> DROPPED_FIRST = List.of(
            ProfileField.BIO,
            ProfileField.INTERESTS,
            ProfileField.RELATIONSHIP_INTENT,
            ProfileField.PRONOUNS,
            ProfileField.ORIENTATION,
            ProfileField.GENDER_IDENTITY);

    /** An encoded preview, and the visible fields left out so it fits. */
    public static final class Encoded {
        private final byte[] blob;
        private final List<ProfileField> leftOut;

        Encoded(final byte[] blob, final List<ProfileField> leftOut) {
            this.blob = blob.clone();
            this.leftOut = List.copyOf(leftOut);
        }

        /** @return the bytes, never longer than MAX_BYTES (a copy) */
        public byte[] blob() {
            return blob.clone();
        }

        /** @return the fields left out, in the order they were dropped (unmodifiable) */
        public List<ProfileField> leftOut() {
            return leftOut;
        }
    }

    /** Why a peer's blob was refused. */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        /** @param detail what was wrong, for tests and logs that carry no content */
        public RejectedException(final String detail) {
            super(detail);
        }
    }

    private static final String VERSION_LINE = "lumos-profile/1";
    private static final int FIELD_PARTS = 4;
    private static final int SCALARS_PER_CHARACTER = 8;

    private PreviewBlob() {
        throw new AssertionError("no instances");
    }

    /**
     * This person's preview for someone they show interest in.
     *
     * <p>When everything visible would not fit the request, whole fields are
     * left out in DROPPED_FIRST order - never cut mid-word,
     * because a cut sentence says something the person did not write - and
     * the result says which, so the screen can tell them.
     *
     * @param profile the stored profile
     * @param policy who may see each field
     * @return the blob the interest request carries, and what was left out
     */
    public static Encoded encode(final LocalProfile profile, final ProfileFieldPolicy policy) {
        final ProfilePreview preview = ProfilePreview.derive(profile, policy, ProfileFieldPolicy.Audience.REQUESTER);
        LocalProfile shown = LocalProfile.empty();
        for (final Map.Entry<ProfileField, FieldValue> entry :
                preview.visibleValues().entrySet()) {
            if (entry.getValue().kind() == FieldValue.Kind.STATED) {
                shown = shown.with(entry.getKey(), entry.getValue());
            }
        }
        final List<ProfileField> leftOut = new ArrayList<>();
        byte[] blob = ProfileCodec.encodeProfile(shown);
        for (final ProfileField field : DROPPED_FIRST) {
            if (blob.length <= MAX_BYTES) {
                break;
            }
            if (shown.value(field).kind() == FieldValue.Kind.STATED) {
                shown = shown.with(field, FieldValue.unset());
                leftOut.add(field);
                blob = ProfileCodec.encodeProfile(shown);
            }
        }
        return new Encoded(blob, leftOut);
    }

    /**
     * A peer's preview: the answered fields they chose to show, in the editor's order.
     *
     * @param blob the bytes the interest request carried
     * @return field to text, only stated values of edited fields
     * @throws RejectedException when anything about the blob is out of bounds
     */
    public static Map<ProfileField, String> decode(final byte[] blob) throws RejectedException {
        if (blob.length > MAX_BYTES) {
            throw new RejectedException("blob over the request bound");
        }
        final String[] lines = utf8(blob).split("\n", -1);
        if (!VERSION_LINE.equals(lines[0])) {
            throw new RejectedException("not a lumos-profile/1 blob");
        }
        final Map<ProfileField, String> shown = new EnumMap<>(ProfileField.class);
        for (int i = 1; i < lines.length; i++) {
            final String line = lines[i];
            if (line.isEmpty()) {
                continue;
            }
            final String[] parts = line.split("\t", -1);
            if ("lifecycle".equals(parts[0]) && parts.length == 2) {
                continue;
            }
            if (!"field".equals(parts[0]) || parts.length != FIELD_PARTS) {
                throw new RejectedException("unexpected line " + i);
            }
            final ProfileField field = known(ProfileField.class, parts[1]);
            final FieldValue.Kind kind = known(FieldValue.Kind.class, parts[2]);
            if (kind != FieldValue.Kind.STATED) {
                continue;
            }
            if (!ProfileFields.EDITED.contains(field) || shown.containsKey(field)) {
                throw new RejectedException("a value for " + field + " cannot be shown");
            }
            final String text = unescape(parts[3]).trim();
            if (text.isEmpty() || text.codePointCount(0, text.length()) > scalarLimitOf(field)) {
                throw new RejectedException("a value out of bounds for " + field);
            }
            shown.put(field, text);
        }
        return Collections.unmodifiableMap(shown);
    }

    /**
     * The most Unicode scalars a peer's answer may hold. The editors count
     * what a person sees (Android: UTF-16 units, iPhone: characters), and one
     * visible emoji can be up to seven scalars, so the reader allows eight per
     * allowed character. It only has to stop absurd text; the blob itself is
     * already capped at MAX_BYTES.
     */
    static int scalarLimitOf(final ProfileField field) {
        return ProfileFields.limitOf(field) * SCALARS_PER_CHARACTER;
    }

    private static String utf8(final byte[] blob) throws RejectedException {
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(blob))
                    .toString();
        } catch (final CharacterCodingException notText) {
            throw new RejectedException("not UTF-8");
        }
    }

    private static <E extends Enum<E>> E known(final Class<E> type, final String name) throws RejectedException {
        for (final E value : type.getEnumConstants()) {
            if (value.name().equals(name)) {
                return value;
            }
        }
        throw new RejectedException("unknown " + type.getSimpleName());
    }

    /** ProfileCodec's escaping, reversed, refusing any escape it never writes. */
    private static String unescape(final String escaped) throws RejectedException {
        final StringBuilder out = new StringBuilder(escaped.length());
        for (int i = 0; i < escaped.length(); i++) {
            final char c = escaped.charAt(i);
            if (c != '%') {
                out.append(c);
                continue;
            }
            final String code = i + 3 <= escaped.length() ? escaped.substring(i + 1, i + 3) : "";
            switch (code) {
                case "25":
                    out.append('%');
                    break;
                case "0A":
                    out.append('\n');
                    break;
                case "09":
                    out.append('\t');
                    break;
                default:
                    throw new RejectedException("a stray escape");
            }
            i += 2;
        }
        return out.toString();
    }
}
