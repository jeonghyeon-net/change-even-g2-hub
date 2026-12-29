package android.os;

import java.util.*;
import java.util.function.BooleanSupplier;

/** Virtual time only advances under test control. Threads can post while time is paused. */
public class Handler {
    private record Task(long due, long seq, Object token, Runnable callback) {}
    private final Queue<Task> tasks = new PriorityQueue<>(Comparator.comparingLong(Task::due).thenComparingLong(Task::seq));
    private long index;
    private boolean closed;
    public static Handler current;
    public Handler(HandlerThread thread) { current = this; }
    public Handler getLooper() { return this; }
    public synchronized void quit() { closed = true; tasks.clear(); }
    public boolean post(Runnable r) { return postDelayed(r, null, 0); }
    public boolean postDelayed(Runnable r, long ms) { return postDelayed(r, null, ms); }
    public synchronized boolean postDelayed(Runnable r, Object token, long ms) {
        if (closed) return false;
        tasks.add(new Task(SystemClock.now + ms, ++index, token, r));
        notifyAll();
        return true;
    }
    public synchronized void removeCallbacksAndMessages(Object token) {
        tasks.removeIf(task -> token == null || task.token == token);
    }
    public synchronized int pending() { return tasks.size(); }
    public void tick(long ms) {
        long target = SystemClock.now + ms;
        for (int limit=100_000; limit>0; --limit) {
            Task task;
            synchronized (this) {
                if (tasks.isEmpty() || tasks.peek().due > target) { SystemClock.now = target; return; }
                task = tasks.remove();
                SystemClock.now = task.due;
            }
            task.callback.run();
        }
        throw new AssertionError("event loop storm");
    }
    /** Interleave the service's real worker with the handler without advancing virtual time. */
    public void until(BooleanSupplier ready) throws InterruptedException {
        long deadline = System.nanoTime() + 3_000_000_000L;
        for (;;) {
            tick(0);
            if (ready.getAsBoolean()) return;
            synchronized (this) {
                if (System.nanoTime() >= deadline) throw new AssertionError("worker timed out");
                if (tasks.isEmpty() || tasks.peek().due > SystemClock.now) wait(10);
            }
        }
    }
}
