/*
 * Lumos - android-app/protocol-java / Frames back to back on a byte stream: the Wi-Fi link's reader.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-TRN-007, TRS-PROTO-007, TRS-PROTO-006, SRS-TRN-003
 * ADRs: ADR-018, ADR-007
 * Threading: serial-per-link
 * Notes: WP-06 S9a, the Java twin of the Go wire.StreamReader, decision for
 * decision (ADR-018 decision 3). Frames travel back to back on one TCP
 * connection exactly as encoded, with no prefix; a read can end anywhere, so
 * the reader buffers and returns each frame once whole. Each header is checked
 * as soon as its fixed bytes are present - magic, then Frame.validateHeader's
 * rule order, then the class bound - so an over-bound declaration is refused
 * before its payload is buffered. An unknown non-critical class passes for the
 * caller to skip, bounded by the largest bound any class has. The first bad
 * header ends the stream: frames returned before it stand, every later feed
 * returns the same error. Replayed against test-vectors/transport/lan_stream.json.
 */

package com.lumos.protocol.wire;

import com.lumos.protocol.LumosConstants;
import com.lumos.protocol.LumosErrors;
import com.lumos.protocol.MessageClass;
import com.lumos.protocol.MessageClassLimits;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Splits one connection's byte stream into whole encoded frames. */
public final class StreamReader {

    /** The biggest payload any defined class allows: the bound on an unknown class. */
    static final long LARGEST_CLASS_BOUND = largestClassBound();

    private byte[] buf = new byte[0];
    private int length;
    private Frame.WireException failed;

    /** What one feed returned: the frames now whole, and the stable code that ended the stream, if any. */
    public static final class Result {
        private final List<byte[]> frames;
        private final String errorCode;

        Result(final List<byte[]> frames, final Frame.WireException error) {
            this.frames = Collections.unmodifiableList(frames);
            this.errorCode = error == null ? null : error.code();
        }

        /** @return the whole encoded frames, in order */
        public List<byte[]> frames() {
            return frames;
        }

        /** @return the stable code that ended the stream (TRS-PROTO-013), or null while it is healthy */
        public String errorCode() {
            return errorCode;
        }
    }

    /**
     * Appends the bytes that arrived and returns every frame now whole.
     *
     * @param data the bytes, in arrival order
     * @return the frames, and the error if this feed (or an earlier one) ended the stream
     */
    public Result feed(final byte[] data) {
        if (failed != null) {
            return new Result(new ArrayList<>(), failed);
        }
        append(data);
        final List<byte[]> frames = new ArrayList<>();
        while (true) {
            final long total;
            try {
                total = nextFrameLength();
            } catch (final Frame.WireException ex) {
                failed = ex;
                buf = new byte[0];
                length = 0;
                return new Result(frames, ex);
            }
            if (total == 0 || length < total) {
                return new Result(frames, null);
            }
            final int whole = (int) total;
            frames.add(Arrays.copyOfRange(buf, 0, whole));
            System.arraycopy(buf, whole, buf, 0, length - whole);
            length -= whole;
        }
    }

    /** @return how many bytes wait for the rest of their frame */
    public int buffered() {
        return length;
    }

    private void append(final byte[] data) {
        if (length + data.length > buf.length) {
            buf = Arrays.copyOf(buf, Math.max(buf.length * 2, length + data.length));
        }
        System.arraycopy(data, 0, buf, length, data.length);
        length += data.length;
    }

    /** The whole length of the frame at the front, or 0 while its header is incomplete. */
    private long nextFrameLength() throws Frame.WireException {
        if (length >= 2 && u16(0) != LumosConstants.FRAME_MAGIC_DEFAULT) {
            throw new Frame.WireException(LumosErrors.ERR_FRAME_BAD_MAGIC, "magic");
        }
        if (length < Frame.HEADER_LEN) {
            return 0;
        }
        final Frame.Header h = new Frame.Header();
        h.version = buf[2] & 0xFF;
        h.type = buf[3] & 0xFF;
        h.flags = u16(4);
        final int declaredHeaderLen = u16(6);
        final long payloadLen = ((long) u16(48) << 16) | u16(50);
        Frame.validateHeader(h, declaredHeaderLen, buf[57] & 0xFF);
        long bound = LARGEST_CLASS_BOUND;
        final MessageClass mc = MessageClass.fromCode(h.type);
        if (mc != null) {
            final Long max = MessageClassLimits.maxPayloadBytes(mc);
            if (max != null) {
                bound = max;
            }
        }
        if (payloadLen > bound) {
            throw new Frame.WireException(LumosErrors.ERR_FRAME_PAYLOAD_TOO_LARGE, "declared payload on the stream");
        }
        return Frame.HEADER_LEN + payloadLen;
    }

    private int u16(final int at) {
        return ((buf[at] & 0xFF) << 8) | (buf[at + 1] & 0xFF);
    }

    private static long largestClassBound() {
        long largest = 0;
        for (final Long max : MessageClassLimits.MAX_PAYLOAD_BYTES.values()) {
            if (max > largest) {
                largest = max;
            }
        }
        return largest;
    }
}
