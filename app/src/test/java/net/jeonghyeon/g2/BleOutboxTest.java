package net.jeonghyeon.g2;

import org.junit.Test;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

public class BleOutboxTest {
    private final BleOutbox queue = new BleOutbox();
    private static byte[] frame(int id) { return new byte[]{(byte) id}; }

    @Test public void urgentBypassesWaitingMessagesButNeverSplitsFragments() {
        assertTrue(queue.offer(List.of(frame(1), frame(2)), false, 20, 0));
        assertArrayEquals(frame(1), queue.current());
        assertTrue(queue.offer(List.of(frame(4)), false, 20, 0));
        assertTrue(queue.offer(List.of(frame(3)), true, 20, 0));
        assertTrue(queue.sent());
        assertArrayEquals(frame(2), queue.current());
        assertFalse(queue.sent());
        assertArrayEquals(frame(3), queue.current());
        assertFalse(queue.sent());
        assertArrayEquals(frame(4), queue.current());
        assertFalse(queue.sent());
        assertNull(queue.current());
    }

    @Test public void cancellationPreservesActiveBatchAndOtherSessions() {
        assertTrue(queue.offer(List.of(frame(1), frame(2)), true, 20, 7));
        assertArrayEquals(frame(1), queue.current());
        assertTrue(queue.sent());
        assertTrue(queue.offer(List.of(frame(3)), false, 20, 7));
        assertTrue(queue.offer(List.of(frame(4)), true, 20, 7));
        assertTrue(queue.offer(List.of(frame(5)), false, 20, 8));
        assertFalse(queue.cancel(7, false));
        assertArrayEquals(frame(2), queue.current());
        assertFalse(queue.sent());
        assertArrayEquals(frame(5), queue.current());
        assertFalse(queue.sent());
        assertNull(queue.current());
        assertTrue(queue.offer(Collections.nCopies(64, frame(6)), true, 20, 9));
    }

    @Test public void cancelBusyWriteButNotAnAcceptedOne() {
        assertTrue(queue.offer(List.of(frame(1)), true, 20, 7));
        assertTrue(queue.offer(List.of(frame(2)), true, 20, 8));
        assertArrayEquals(frame(1), queue.current());
        assertTrue(queue.cancel(7, false));
        assertArrayEquals(frame(2), queue.current());
        assertFalse(queue.cancel(8, true));
        assertArrayEquals(frame(2), queue.current());
        assertFalse(queue.sent());
        assertNull(queue.current());
    }

    @Test public void boundedWithReservedUrgentCapacityAndResetOnDisconnect() {
        assertTrue(queue.offer(Collections.nCopies(48, frame(1)), false, 20, 1));
        assertFalse(queue.offer(List.of(frame(2)), false, 20, 1));
        assertTrue(queue.offer(Collections.nCopies(16, frame(3)), true, 20, 2));
        assertFalse(queue.offer(List.of(frame(4)), true, 20, 2));
        assertArrayEquals(frame(3), queue.current());
        queue.clear();
        assertNull(queue.current());
        assertTrue(queue.offer(Collections.nCopies(48, frame(1)), false, 20, 1));
    }

    @Test public void oversizedBatchHasNoSideEffectsAndInputIsCopied() {
        assertFalse(queue.offer(List.of(frame(1), new byte[21]), false, 20, 0));
        assertNull(queue.current());
        byte[] input = frame(5);
        assertTrue(queue.offer(List.of(input), false, 20, 0));
        input[0] = 123;
        assertFalse(queue.cancel(0, false));
        assertArrayEquals(frame(5), queue.current());
    }
}
