/*
 * Lumos - android-app/app / The meet-by-code payload as a QR picture, and back.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014
 * ADRs: ADR-019
 * Threading: any (no state)
 * Notes: WP-06 S11c, the picture layer under the show-code and scan screens
 * (ADR-019 decision 4 A: ZXing core 3.5.4, Apache-2.0, owner-approved
 * 2026-12-19). The payload is binary (CR-018: no text wrapper), so it is
 * drawn as one QR byte-mode segment in ISO-8859-1, the QR default, which maps
 * every byte to itself. The character set is deliberately not named to ZXing:
 * naming it makes ZXing write an ECI header, eight bits of nothing every
 * reader must skip. Reading never takes the
 * decoder's text or its byte-segment list: an iPhone may draw a code with
 * numeric, alphanumeric or Kanji runs among the bytes (Core Image chooses),
 * and those are not byte segments. It reads the code's data codewords with
 * QrSegments, the reader every platform shares (transport/qr_segments.json),
 * so every byte comes back exactly as the drawing phone put it in, whatever
 * modes it used. This layer only carries bytes: whether they are a valid code
 * is QrBootstrap's question, asked after reading and before anything
 * connects. Medium error correction (about 15% of the code may be damaged or
 * glared) with the standard four-module quiet zone.
 */

package com.lumos.app.qr;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.decoder.Version;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.qr.QrSegments;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Draws a code's bytes as a QR, and reads them back from a picture. */
public final class QrImage {

    /** The standard quiet zone, in modules. */
    static final int QUIET_ZONE_MODULES = 4;

    /** What a picture with no usable code reads as; QrBootstrap refuses it as the wrong length. */
    private static final byte[] NOTHING = new byte[0];

    private QrImage() {}

    /**
     * Draws the payload as a QR: one module per matrix cell, quiet zone included.
     *
     * @param payload the code's bytes, 1 to QR_BOOTSTRAP_MAX_BYTES
     * @return the modules, true for dark
     * @throws IllegalArgumentException when the payload is empty or too long
     */
    public static BitMatrix draw(final byte[] payload) {
        if (payload.length == 0 || payload.length > LumosConstants.QR_BOOTSTRAP_MAX_BYTES_DEFAULT) {
            throw new IllegalArgumentException("a code is 1 to QR_BOOTSTRAP_MAX_BYTES bytes");
        }
        final Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.MARGIN, QUIET_ZONE_MODULES);
        try {
            return new QRCodeWriter()
                    .encode(new String(payload, StandardCharsets.ISO_8859_1), BarcodeFormat.QR_CODE, 0, 0, hints);
        } catch (final WriterException tooLong) {
            throw new IllegalArgumentException("the payload does not fit a QR", tooLong);
        }
    }

    /**
     * Reads one QR's raw bytes from a picture.
     *
     * @param picture the picture's brightness (a camera frame's Y plane, or a drawn code)
     * @return the bytes, or none (an empty array) when there is no readable QR, it holds
     *     no byte data, or more than QR_BOOTSTRAP_MAX_BYTES
     */
    public static byte[] read(final LuminanceSource picture) {
        final Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, List.of(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        final Result result;
        try {
            result = new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(picture)), hints);
        } catch (final ReaderException noCode) {
            return NOTHING;
        }
        final Map<ResultMetadataType, Object> metadata = result.getResultMetadata();
        final Object level = metadata == null ? null : metadata.get(ResultMetadataType.ERROR_CORRECTION_LEVEL);
        final byte[] codewords = result.getRawBytes();
        if (!(level instanceof String name) || codewords == null) {
            return NOTHING;
        }
        final int version = version(codewords.length, ErrorCorrectionLevel.valueOf(name));
        return version == 0 ? NOTHING : QrSegments.read(codewords, version);
    }

    /**
     * Reads a QR's bytes from one camera frame's brightness plane (CameraX's
     * YUV_420_888 Y plane). Camera buffers often pad each row, so the row
     * stride can be wider than the picture.
     *
     * @param luma the plane's bytes, rowStride per row
     * @param rowStride bytes from one row's start to the next
     * @param width the picture's width in pixels
     * @param height the picture's height in pixels
     * @return the bytes, or none (an empty array) as for read
     */
    public static byte[] readFrame(final byte[] luma, final int rowStride, final int width, final int height) {
        if (width <= 0 || height <= 0 || rowStride < width || luma.length < rowStride * (height - 1) + width) {
            return NOTHING;
        }
        final byte[] packed = luma.length >= rowStride * height ? luma : Arrays.copyOf(luma, rowStride * height);
        return read(new PlanarYUVLuminanceSource(packed, rowStride, height, 0, 0, width, height, false));
    }

    /**
     * The symbol version whose data-codeword count, at this error-correction
     * level, is the count read; ZXing reports the codewords but not the
     * version. Each level's count grows with every version, so it is unique.
     *
     * @return the version, or 0 when none matches
     */
    static int version(final int dataCodewords, final ErrorCorrectionLevel level) {
        for (int v = 1; v <= 40; v++) {
            final Version version = Version.getVersionForNumber(v);
            if (version.getTotalCodewords() - version.getECBlocksForLevel(level).getTotalECCodewords()
                    == dataCodewords) {
                return v;
            }
        }
        return 0;
    }
}
