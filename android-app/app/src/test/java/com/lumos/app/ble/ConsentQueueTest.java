/*
 * Lumos - android-app/app / The consent queue: one item each, waiting for an address if needed, gone at the deadline.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: SRS-MAT-001, SRS-NBY-005, TRS-TST-001
 * ADRs: ADR-016
 * Threading: test-only
 * Notes: The queue on its own, so the deadline is tested without a radio.
 */

package com.lumos.app.ble;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** ConsentQueue alone. */
final class ConsentQueueTest {

    @Test
    void oneItemEachWaitingForAnAddressIfNeededAndGoneAtTheDeadline() {
        final ConsentQueue queue = new ConsentQueue();
        final byte[] plaintext = {1, 2, 3};
        assertTrue(
                queue.offer(new ConsentQueue.Item("ravi", 3, new byte[16], plaintext, 100)),
                "not reached yet: it waits for the address");
        assertFalse(queue.token("ravi").isPresent(), "and has none to dial");
        queue.remember("ravi", "addr-r");
        assertEquals("addr-r", queue.token("ravi").orElseThrow());
        assertFalse(
                queue.offer(new ConsentQueue.Item("ravi", 4, new byte[16], plaintext, 100)), "one waiting per person");
        plaintext[0] = 9;
        assertArrayEquals(new byte[] {1, 2, 3}, queue.waiting().get(0).plaintext(), "copied in");

        assertTrue(queue.expire(99).isEmpty());
        final List<ConsentQueue.Item> gone = queue.expire(100);
        assertEquals(1, gone.size());
        assertTrue(queue.waiting().isEmpty());

        assertTrue(queue.offer(new ConsentQueue.Item("ravi", 3, new byte[16], plaintext, 200)));
        queue.dialled("k1", queue.waiting().get(0));
        assertFalse(
                queue.offer(new ConsentQueue.Item("ravi", 3, new byte[16], plaintext, 200)),
                "nor while one is on a link");
        assertTrue(queue.carries("k1"));
        assertTrue(queue.finish("k1").isPresent());
        assertFalse(queue.carries("k1"));

        queue.clear();
        assertFalse(queue.token("ravi").isPresent());
    }
}
