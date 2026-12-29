package net.jeonghyeon.g2;

import java.util.ArrayDeque;
import java.util.List;

/** One lens, one in-flight write. Priority changes only at message boundaries. */
final class BleOutbox {
    private static final int REGULAR_LIMIT = 48, LIMIT = 64;
    private record Batch(long session, byte[][] frames) {}
    private final ArrayDeque<Batch> regular = new ArrayDeque<>();
    private final ArrayDeque<Batch> urgent = new ArrayDeque<>();
    private Batch active;
    private int cursor, count;

    boolean offer(List<byte[]> frames, boolean priority, int maxWrite, long session) {
        if (frames == null || frames.isEmpty()
                || frames.size() > (priority ? LIMIT : REGULAR_LIMIT) - count) return false;
        byte[][] copy = new byte[frames.size()][];
        int i = 0;
        for (byte[] frame : frames) {
            if (frame == null || frame.length == 0 || frame.length > maxWrite) return false;
            copy[i++] = frame.clone();
        }
        (priority ? urgent : regular).addLast(new Batch(session, copy));
        count += copy.length;
        return true;
    }

    byte[] current() {
        if (active == null) active = urgent.isEmpty() ? regular.pollFirst() : urgent.pollFirst();
        return active == null ? null : active.frames[cursor];
    }

    boolean currentIs(long session) { return active != null && active.session == session; }

    /** True if more fragments of this same message are pending. */
    boolean sent() {
        count--;
        if (++cursor == active.frames.length) {
            active = null;
            cursor = 0;
            return false;
        }
        return true;
    }

    /** Also release a batch whose first write was busy, not yet accepted by Android. */
    boolean cancel(long session, boolean writing) {
        if (session == 0) return false;
        for (ArrayDeque<Batch> pending : List.of(regular, urgent)) {
            pending.removeIf(batch -> {
                if (batch.session != session) return false;
                count -= batch.frames.length;
                return true;
            });
        }
        if (!writing && cursor == 0 && active != null && active.session == session) {
            count -= active.frames.length;
            active = null;
            return true;
        }
        return false;
    }

    void clear() {
        urgent.clear();
        regular.clear();
        active = null;
        cursor = count = 0;
    }
}
