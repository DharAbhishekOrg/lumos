/*
 * Lumos - android-app/protocol-java / Reading a QR's bytes from its data codewords, whatever modes the drawing phone chose.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014
 * ADRs: ADR-019
 * Threading: any (no state)
 * Notes: WP-06 S11c, the Java twin of protocol/qr.ReadSegments. A QR's data
 * codewords (after error correction) are segments (ISO/IEC 18004 7.4): a
 * 4-bit mode, a character count whose width depends on the mode and the
 * symbol version, the data, and an end marker. The drawing phone chooses the
 * modes: ZXing writes one byte segment, Core Image may switch to numeric or
 * alphanumeric mode for a run of digits or capitals, or Kanji mode for
 * Shift-JIS pairs. All four data modes read back to the bytes they stand for,
 * so every phone gets the same bytes from every code. An ECI segment only says
 * how to show the bytes as text and never changes them (ZXing writes one
 * whenever a character set is named), so its one-to-three-byte designator is
 * read past. Structured append, FNC1, Hanzi, a cut stream, a designator of no
 * known form, a value outside its mode's range, no bytes or more than
 * QR_BOOTSTRAP_MAX_BYTES refuse the code. Fewer than four bits left is an
 * implied end marker (7.4.9). QrBootstrap judges the bytes next.
 */

package com.lumos.protocol.qr;

import com.lumos.protocol.LumosConstants;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Reads the bytes a QR's data codewords carry (transport/qr_segments.json). */
public final class QrSegments {

    private static final int MODE_END = 0b0000;
    private static final int MODE_ECI = 0b0111;
    private static final int MODE_NUMERIC = 0b0001;
    private static final int MODE_ALPHANUMERIC = 0b0010;
    private static final int MODE_BYTE = 0b0100;
    private static final int MODE_KANJI = 0b1000;
    private static final byte[] ALPHANUMERIC =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:".getBytes(StandardCharsets.US_ASCII);
    private static final int[] GROUP_BITS = {0, 4, 7, 10};
    // lumoslint:allow-literal - 10, 100 and 1000 are the ISO/IEC 18004 numeric group bounds, not register values.
    private static final int[] GROUP_LIMIT = {0, 10, 100, 1000};
    private static final byte[] NOTHING = new byte[0];

    private QrSegments() {}

    /**
     * Reads a QR's bytes.
     *
     * @param codewords the data codewords after error correction
     * @param version the symbol version, 1 to 40
     * @return the bytes, or none (an empty array) when the code is refused
     */
    public static byte[] read(final byte[] codewords, final int version) {
        if (version < 1 || version > 40) {
            return NOTHING;
        }
        final Bits bits = new Bits(codewords);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            final int mode = bits.read(4);
            if (mode < 0 || mode == MODE_END) {
                break;
            }
            if (mode == MODE_ECI) {
                if (!skipEci(bits)) {
                    return NOTHING;
                }
                continue;
            }
            if (mode != MODE_NUMERIC && mode != MODE_ALPHANUMERIC && mode != MODE_BYTE && mode != MODE_KANJI) {
                return NOTHING;
            }
            final int count = bits.read(countBits(mode, version));
            if (count < 0
                    || !segment(bits, mode, count, out)
                    || out.size() > LumosConstants.QR_BOOTSTRAP_MAX_BYTES_DEFAULT) {
                return NOTHING;
            }
        }
        return out.toByteArray();
    }

    /** Reads past an ECI designator: 0xxxxxxx, 10xxxxxx + 1 byte, or 110xxxxx + 2 bytes (7.4.2.1). */
    private static boolean skipEci(final Bits bits) {
        final int first = bits.read(8);
        final int more;
        if (first < 0) {
            return false;
        } else if ((first & 0x80) == 0) {
            more = 0;
        } else if ((first & 0xC0) == 0x80) {
            more = 8;
        } else if ((first & 0xE0) == 0xC0) {
            more = 16;
        } else {
            return false;
        }
        return bits.read(more) >= 0;
    }

    /** The character-count width for a mode at a version (table 3). */
    static int countBits(final int mode, final int version) {
        final int band = version >= 27 ? 2 : version >= 10 ? 1 : 0;
        return switch (mode) {
            case MODE_NUMERIC -> new int[] {10, 12, 14}[band];
            case MODE_ALPHANUMERIC -> new int[] {9, 11, 13}[band];
            case MODE_BYTE -> new int[] {8, 16, 16}[band];
            default -> new int[] {8, 10, 12}[band];
        };
    }

    private static boolean segment(final Bits bits, final int mode, final int count, final ByteArrayOutputStream out) {
        return switch (mode) {
            case MODE_NUMERIC -> numeric(bits, count, out);
            case MODE_ALPHANUMERIC -> alphanumeric(bits, count, out);
            case MODE_BYTE -> bytes(bits, count, out);
            default -> kanji(bits, count, out);
        };
    }

    private static boolean numeric(final Bits bits, final int count, final ByteArrayOutputStream out) {
        for (int left = count; left > 0; ) {
            final int digits = Math.min(left, 3);
            final int v = bits.read(GROUP_BITS[digits]);
            if (v < 0 || v >= GROUP_LIMIT[digits]) {
                return false;
            }
            final String group = String.valueOf(v);
            for (int pad = group.length(); pad < digits; pad++) {
                out.write('0');
            }
            final byte[] ascii = group.getBytes(StandardCharsets.US_ASCII);
            out.write(ascii, 0, ascii.length);
            left -= digits;
        }
        return true;
    }

    private static boolean alphanumeric(final Bits bits, final int count, final ByteArrayOutputStream out) {
        int left = count;
        for (; left >= 2; left -= 2) {
            final int v = bits.read(11);
            if (v < 0 || v >= 45 * 45) {
                return false;
            }
            out.write(ALPHANUMERIC[v / 45]);
            out.write(ALPHANUMERIC[v % 45]);
        }
        if (left == 1) {
            final int v = bits.read(6);
            if (v < 0 || v >= 45) {
                return false;
            }
            out.write(ALPHANUMERIC[v]);
        }
        return true;
    }

    private static boolean bytes(final Bits bits, final int count, final ByteArrayOutputStream out) {
        for (int i = 0; i < count; i++) {
            final int v = bits.read(8);
            if (v < 0) {
                return false;
            }
            out.write(v);
        }
        return true;
    }

    /** Kanji: 13 bits back to a Shift-JIS pair (8.4.5). */
    private static boolean kanji(final Bits bits, final int count, final ByteArrayOutputStream out) {
        for (int i = 0; i < count; i++) {
            final int v = bits.read(13);
            if (v < 0) {
                return false;
            }
            int sjis = (v / 0xC0) << 8 | v % 0xC0;
            sjis += sjis < 0x1F00 ? 0x8140 : 0xC140;
            out.write(sjis >> 8);
            out.write(sjis & 0xFF);
        }
        return true;
    }

    /** Reads bits most-significant first; -1 when the stream ends first. */
    private static final class Bits {
        private final byte[] b;
        private int pos;

        Bits(final byte[] b) {
            this.b = b;
        }

        int read(final int n) {
            if (pos + n > b.length * 8) {
                return -1;
            }
            int v = 0;
            for (int i = 0; i < n; i++) {
                v = v << 1 | (b[pos >> 3] >> (7 - (pos & 7))) & 1;
                pos++;
            }
            return v;
        }
    }
}
