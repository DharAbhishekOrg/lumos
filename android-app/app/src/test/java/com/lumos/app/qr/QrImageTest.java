/*
 * Lumos - android-app/app / Every committed code survives the trip through a QR picture.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-TRN-014, TRS-TRN-014
 * ADRs: ADR-019
 * Threading: test
 * Notes: WP-06 S11c. Every payload in transport/qr_bootstrap.json (the codec
 * cases and every decode case, malformed ones included) is drawn, rendered at
 * several pixel sizes and read back: the bytes must come back exactly, so
 * the picture layer never changes, fixes or drops a byte, and QrBootstrap
 * still decides validity after reading. The iPhone's QrImageTests replays
 * the same file. A code drawn with mixed modes (ZXing's compact encoder, as
 * Core Image draws on an iPhone) must read back exactly too: the case that
 * reading only the decoder's byte segments got wrong.
 */

package com.lumos.app.qr;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.EncodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.decoder.Version;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.qr.QrBootstrap;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class QrImageTest {

    private static JsonObject vectors() throws IOException {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("test-vectors"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IOException("test-vectors not found above " + Path.of("").toAbsolutePath());
        }
        final Path file = dir.resolve("test-vectors/transport/qr_bootstrap.json");
        return JsonParser.parseString(new String(Files.readAllBytes(file), StandardCharsets.UTF_8))
                .getAsJsonObject();
    }

    /** Every non-empty payload the file holds, named. */
    private static List<Object[]> payloads() throws IOException {
        final JsonObject file = vectors();
        final List<Object[]> all = new ArrayList<>();
        for (final String family : List.of("codec", "decode")) {
            final JsonArray cases = file.getAsJsonArray(family);
            for (int i = 0; i < cases.size(); i++) {
                final JsonObject c = cases.get(i).getAsJsonObject();
                final byte[] payload =
                        HexFormat.of().parseHex(c.get("payload_hex").getAsString());
                if (payload.length > 0) {
                    all.add(new Object[] {family + "/" + c.get("name").getAsString(), payload});
                }
            }
        }
        return all;
    }

    /** Renders the modules as a grey picture, pixelsPerModule square pixels each. */
    private static LuminanceSource render(final BitMatrix modules, final int pixelsPerModule) {
        final int width = modules.getWidth() * pixelsPerModule;
        final int height = modules.getHeight() * pixelsPerModule;
        final int[] pixels = new int[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                final boolean dark = modules.get(x / pixelsPerModule, y / pixelsPerModule);
                pixels[y * width + x] = dark ? 0xFF000000 : 0xFFFFFFFF;
            }
        }
        return new RGBLuminanceSource(width, height, pixels);
    }

    @Test
    void everyCommittedPayloadComesBackExactlyAtEverySize() throws IOException {
        final List<Object[]> all = payloads();
        assertTrue(all.size() >= 13, "an empty family proves nothing");
        for (final Object[] named : all) {
            final byte[] payload = (byte[]) named[1];
            final BitMatrix modules = QrImage.draw(payload);
            for (final int scale : new int[] {2, 4, 9}) {
                assertArrayEquals(payload, QrImage.read(render(modules, scale)), named[0] + " at " + scale + " px");
            }
        }
    }

    @Test
    void aReadCodeStillGoesThroughTheCodecsChecks() throws IOException {
        final JsonArray codec = vectors().getAsJsonArray("codec");
        for (int i = 0; i < codec.size(); i++) {
            final JsonObject c = codec.get(i).getAsJsonObject();
            final byte[] payload = HexFormat.of().parseHex(c.get("payload_hex").getAsString());
            final QrBootstrap.Decoded read = QrBootstrap.decode(QrImage.read(render(QrImage.draw(payload), 4)));
            assertEquals(QrBootstrap.Result.OK, read.result());
            final QrBootstrap.Meet meet = read.meet();
            // expires_at is unsigned 64-bit; expiry_max does not fit a signed long.
            assertEquals(
                    c.getAsJsonObject("fields")
                            .get("expires_at")
                            .getAsBigInteger()
                            .longValue(),
                    meet.expiresAt());
            assertArrayEquals(
                    HexFormat.of()
                            .parseHex(
                                    c.getAsJsonObject("fields").get("token_hex").getAsString()),
                    meet.token());
        }
    }

    @Test
    void theCodeHasAQuietZoneAndEveryByteValueSurvives() {
        final byte[] every = new byte[LumosConstants.QR_BOOTSTRAP_MAX_BYTES_DEFAULT];
        for (int i = 0; i < every.length; i++) {
            every[i] = (byte) (0xFF - i);
        }
        final BitMatrix modules = QrImage.draw(every);
        for (int i = 0; i < QrImage.QUIET_ZONE_MODULES; i++) {
            assertTrue(!modules.get(i, i) && !modules.get(modules.getWidth() - 1 - i, i), "quiet zone");
        }
        assertArrayEquals(every, QrImage.read(render(modules, 3)));
    }

    @Test
    void anEmptyOrOversizedPayloadIsNeverDrawn() {
        assertThrows(IllegalArgumentException.class, () -> QrImage.draw(new byte[0]));
        assertThrows(
                IllegalArgumentException.class,
                () -> QrImage.draw(new byte[LumosConstants.QR_BOOTSTRAP_MAX_BYTES_DEFAULT + 1]));
    }

    @Test
    void aPictureWithNoCodeReadsAsNothing() {
        final int[] blank = new int[64 * 64];
        Arrays.fill(blank, 0xFFFFFFFF);
        assertEquals(0, QrImage.read(new RGBLuminanceSource(64, 64, blank)).length);
    }

    @Test
    void aCameraFramesPaddedBrightnessPlaneReadsBackExactly() {
        final byte[] payload = new byte[QrImage.QUIET_ZONE_MODULES * 8];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) (i * 7 + 3);
        }
        final BitMatrix modules = QrImage.draw(payload);
        final int scale = 5;
        final int width = modules.getWidth() * scale;
        final int height = modules.getHeight() * scale;
        final int stride = width + 64;
        final byte[] luma = new byte[stride * (height - 1) + width];
        Arrays.fill(luma, (byte) 0x40);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                luma[y * stride + x] = modules.get(x / scale, y / scale) ? (byte) 0x10 : (byte) 0xF0;
            }
        }
        assertArrayEquals(payload, QrImage.readFrame(luma, stride, width, height));
        assertEquals(0, QrImage.readFrame(luma, width - 1, width, height).length);
        assertEquals(0, QrImage.readFrame(new byte[8], stride, width, height).length);
    }

    /** Draws with ZXing's compact encoder, which mixes modes as Core Image may. */
    private static BitMatrix drawMixed(final byte[] payload) throws Exception {
        final Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.CHARACTER_SET, StandardCharsets.ISO_8859_1.name());
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.QR_COMPACT, Boolean.TRUE);
        hints.put(EncodeHintType.MARGIN, 4);
        return new QRCodeWriter()
                .encode(new String(payload, StandardCharsets.ISO_8859_1), BarcodeFormat.QR_CODE, 0, 0, hints);
    }

    /** What reading only the decoder's byte segments would give (the first version of read). */
    private static byte[] byteSegmentsOnly(final LuminanceSource picture) throws Exception {
        final Object segments = new QRCodeReader()
                .decode(new BinaryBitmap(new HybridBinarizer(picture)))
                .getResultMetadata()
                .get(ResultMetadataType.BYTE_SEGMENTS);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (segments instanceof List<?> list) {
            for (final Object part : list) {
                out.writeBytes((byte[]) part);
            }
        }
        return out.toByteArray();
    }

    @Test
    void aCodeDrawnWithMixedModesReadsBackExactly() throws Exception {
        final JsonArray decode = vectors().getAsJsonArray("decode");
        byte[] wrapped = null;
        for (int i = 0; i < decode.size(); i++) {
            final JsonObject c = decode.get(i).getAsJsonObject();
            if ("text_wrapped".equals(c.get("name").getAsString())) {
                wrapped = HexFormat.of().parseHex(c.get("payload_hex").getAsString());
            }
        }
        final byte[] digits = Arrays.copyOf(wrapped, wrapped.length + 12);
        System.arraycopy("201912345678".getBytes(StandardCharsets.US_ASCII), 0, digits, wrapped.length, 12);
        for (final byte[] payload : List.of(wrapped, digits)) {
            final LuminanceSource picture = render(drawMixed(payload), 4);
            assertTrue(
                    byteSegmentsOnly(picture).length < payload.length,
                    "the drawing really mixes modes, so the byte segments alone lose bytes");
            assertArrayEquals(payload, QrImage.read(picture));
        }
    }

    @Test
    void theVersionIsFoundFromTheCodewordCountAtEveryLevel() {
        for (final ErrorCorrectionLevel level : ErrorCorrectionLevel.values()) {
            for (int v = 1; v <= 40; v++) {
                final Version version = Version.getVersionForNumber(v);
                final int data = version.getTotalCodewords()
                        - version.getECBlocksForLevel(level).getTotalECCodewords();
                assertEquals(v, QrImage.version(data, level), level + " v" + v);
            }
        }
        assertEquals(0, QrImage.version(17, ErrorCorrectionLevel.M), "no version has 17 data codewords at M");
    }

    @Test
    void aDrawnCodeIsOneByteSegmentWithNoEciHeader() throws Exception {
        for (final Object[] named : payloads()) {
            final byte[] codewords = new QRCodeReader()
                    .decode(new BinaryBitmap(new HybridBinarizer(render(QrImage.draw((byte[]) named[1]), 3))))
                    .getRawBytes();
            assertEquals(0b0100, (codewords[0] & 0xFF) >> 4, named[0] + ": starts in byte mode");
        }
    }
}
