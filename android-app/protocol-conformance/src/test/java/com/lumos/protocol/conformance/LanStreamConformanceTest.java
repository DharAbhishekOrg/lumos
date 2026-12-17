/*
 * Lumos - android-app/protocol-conformance / Java conformance to the Wi-Fi link's stream vectors.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, TRS-PROTO-007, TRS-PROTO-006, TRS-TST-001
 * ADRs: ADR-018
 * Threading: test-only
 * Notes: WP-06 S9a. Every case's chunks replay through a fresh StreamReader;
 * each step must return exactly the committed frames, buffered count and
 * stable code. A second test cuts the same back-to-back bytes at every point
 * and requires the same frames, so no split changes what comes out.
 */

package com.lumos.protocol.conformance;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lumos.protocol.wire.Frame;
import com.lumos.protocol.wire.StreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

final class LanStreamConformanceTest {

    private static final String FILE = "test-vectors/transport/lan_stream.json";

    @Test
    void everyStepReturnsTheCommittedFramesAndCode() {
        final JsonObject root = Vectors.load(FILE);
        assertEquals(Frame.HEADER_LEN, Vectors.i(root, "header_len"), "header length");
        final JsonArray cases = Vectors.arr(root, "cases");
        assertFalse(cases.isEmpty());
        for (final JsonElement e : cases) {
            final JsonObject c = Vectors.obj(e);
            final String name = Vectors.str(c, "name");
            final StreamReader reader = new StreamReader();
            int step = 0;
            for (final JsonElement s : Vectors.arr(c, "steps")) {
                final JsonObject st = Vectors.obj(s);
                final StreamReader.Result result = reader.feed(Vectors.hex(st, "chunk_hex"));
                final JsonArray want = Vectors.arr(st, "frames_hex");
                assertEquals(want.size(), result.frames().size(), name + " step " + step + ": frame count");
                for (int i = 0; i < want.size(); i++) {
                    assertArrayEquals(
                            Vectors.hexToBytes(want.get(i).getAsString()),
                            result.frames().get(i),
                            name + " step " + step + " frame " + i);
                }
                final String code = result.errorCode() == null ? "" : result.errorCode();
                final String expected = st.has("expected_error") ? Vectors.str(st, "expected_error") : "";
                assertEquals(expected, code, name + " step " + step + ": code");
                assertEquals(Vectors.i(st, "buffered_bytes"), reader.buffered(), name + " step " + step + ": buffered");
                step++;
            }
        }
    }

    @Test
    void everySplitOfTheSameBytesGivesTheSameFrames() {
        final JsonObject root = Vectors.load(FILE);
        byte[] stream = null;
        final List<byte[]> want = new ArrayList<>();
        for (final JsonElement e : Vectors.arr(root, "cases")) {
            final JsonObject c = Vectors.obj(e);
            if ("three_frames_one_read".equals(Vectors.str(c, "name"))) {
                final JsonObject st = Vectors.obj(Vectors.arr(c, "steps").get(0));
                stream = Vectors.hex(st, "chunk_hex");
                for (final JsonElement f : Vectors.arr(st, "frames_hex")) {
                    want.add(Vectors.hexToBytes(f.getAsString()));
                }
            }
        }
        assertFalse(stream == null, "three_frames_one_read is missing");
        for (int cut = 0; cut <= stream.length; cut++) {
            final StreamReader reader = new StreamReader();
            final StreamReader.Result a = reader.feed(Arrays.copyOfRange(stream, 0, cut));
            final StreamReader.Result b = reader.feed(Arrays.copyOfRange(stream, cut, stream.length));
            assertNull(a.errorCode(), "cut " + cut);
            assertNull(b.errorCode(), "cut " + cut);
            final List<byte[]> got = new ArrayList<>(a.frames());
            got.addAll(b.frames());
            assertEquals(want.size(), got.size(), "cut " + cut);
            for (int i = 0; i < want.size(); i++) {
                assertArrayEquals(want.get(i), got.get(i), "cut " + cut + " frame " + i);
            }
            assertEquals(0, reader.buffered(), "cut " + cut);
        }
    }
}
