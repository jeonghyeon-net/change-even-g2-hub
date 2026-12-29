package net.jeonghyeon.g2;

import java.util.Arrays;
import java.util.HexFormat;

/** Host throughput smoke check only, not a power or Android latency measurement. */
public final class AudioBench {
    public static void main(String[] args) {
        byte[] packet = Arrays.copyOf(HexFormat.of().parseHex(("395f18e5d04c275bc9aeb17ad233067af597c050"
                + "849b236f6a36822a304007f86a1d621549f54629").repeat(5)), 205);
        long[] nanos = new long[20000];
        for (int turn = -10; turn < 50; ++turn) {
            try (AudioCapture capture = new AudioCapture()) {
                for (int index = 0; index < 400; ++index) {
                    packet[204] = (byte) index;
                    long start = System.nanoTime();
                    boolean done = capture.accept(packet);
                    long elapsed = System.nanoTime() - start;
                    if (done != (index == 399)) throw new AssertionError("unexpected end");
                    if (turn >= 0) nanos[turn * 400 + index] = elapsed;
                }
                if (capture.finish().length != 640000) throw new AssertionError("lost PCM");
            }
        }
        Arrays.sort(nanos);
        System.out.printf("host JNI accept: count=%d p50=%.2f us p95=%.2f us p99=%.2f us%n",
                nanos.length, nanos[9999] / 1000., nanos[18999] / 1000., nanos[19799] / 1000.);
    }
}
