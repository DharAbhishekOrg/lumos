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
 * every byte to itself and needs no ECI header; reading takes the decoder's
 * raw byte segments, never its text, so a byte above 0x7F comes back exactly
 * as it went in. This layer only carries bytes: whether they are a valid code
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
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.lumos.protocol.LumosConstants;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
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
        hints.put(EncodeHintType.CHARACTER_SET, StandardCharsets.ISO_8859_1.name());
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
        final Object segments = metadata == null ? null : metadata.get(ResultMetadataType.BYTE_SEGMENTS);
        if (!(segments instanceof List<?> list) || list.isEmpty()) {
            return NOTHING;
        }
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (final Object segment : list) {
            if (!(segment instanceof byte[] part)) {
                return NOTHING;
            }
            bytes.write(part, 0, part.length);
        }
        return bytes.size() > LumosConstants.QR_BOOTSTRAP_MAX_BYTES_DEFAULT ? NOTHING : bytes.toByteArray();
    }
}
