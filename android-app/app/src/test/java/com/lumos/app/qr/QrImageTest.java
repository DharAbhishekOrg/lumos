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
 * the same file.
 */

package com.lumos.app.qr;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.zxing.LuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.qr.QrBootstrap;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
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
}
