package net.jeonghyeon.g2;

import java.util.Arrays;

/** One voice turn. Supply 6402 notifications from ONE temple. The caller owns the
 * wall-clock/disconnection timeout; all thresholds here use audio time, not BLE jitter. */
public final class AudioCapture implements AutoCloseable {
    private static final int SAMPLES = 800; // 5 x 10 ms, 16 kHz mono
    private static final int BYTES = SAMPLES * 2;
    private static final int MAX_PACKETS = 400; // 20 s, including initial silence
    private static final int NO_SPEECH = 120, END_SILENCE = 13; // 6 s / 650 ms
    private static final int BEFORE = 5, AFTER = 3; // retain 250 ms lead, 150 ms tail
    private static final byte[] EMPTY = new byte[0];

    interface Decoder {
        /** Null requests loss concealment. Returns the number of valid 10 ms frames. */
        int decode(byte[] packet, short[] samples);
        void close();
    }

    private final Decoder decoder;
    private final short[] samples = new short[SAMPLES];
    private final byte[] pcm = new byte[MAX_PACKETS * BYTES];
    private boolean closed, done;
    private int sequence = -1, count, start = -1, lastSpeech, consecutive;
    private double noise = 100;

    public AudioCapture() { this(new AudioLc3()); }
    AudioCapture(Decoder decoder) { this.decoder = decoder; }

    /** Returns true once the capture should be finished. No per-packet Java allocations. */
    public synchronized boolean accept(byte[] packet) {
        if (closed || done) return true;
        if (packet == null || (packet.length != 205 && packet.length != 200)) return false;
        // Trailer: signal ratio (2), direction (2), modulo-256 packet number (1).
        int next = packet.length == 205 ? packet[204] & 255 : -1;
        if (next >= 0 && sequence >= 0) {
            int delta = (next - sequence) & 255;
            if (delta == 0 || delta > 127) return false; // duplicate or stale
            // Don't waste time synthesizing a long outage or splice unrelated commands.
            if (delta > 4) {
                start = -1;
                done = true;
                return true;
            }
            for (int i = 1; i < delta && !done; i++) consume(null);
        }
        sequence = next;
        if (!done) consume(packet);
        return done;
    }

    private void consume(byte[] packet) {
        int valid = decoder.decode(packet, samples);
        int pos = count * BYTES;
        long energy = 0;
        int sum = 0;
        for (short s : samples) {
            pcm[pos++] = (byte) s;
            pcm[pos++] = (byte) (s >> 8);
            energy += s * s;
            sum += s;
        }
        // AC RMS rejects DC offset. Adapt only on quiet, substantially intact blocks;
        // an LC3 concealment tail must never count as speech.
        double mean = (double) sum / SAMPLES;
        double rms = Math.sqrt(Math.max(0, (double) energy / SAMPLES - mean * mean));
        double threshold = start < 0 ? Math.max(320, noise * 2.5) : Math.max(220, noise * 1.8);
        if (valid >= 3 && rms >= threshold) {
            if (++consecutive == 3 && start < 0) start = Math.max(0, count - 2 - BEFORE);
            lastSpeech = count;
        } else {
            consecutive = 0;
            if (valid >= 3 && start < 0) noise += (rms - noise) * 0.2;
        }
        ++count;
        done = count >= MAX_PACKETS || (start < 0 ? count >= NO_SPEECH
                : count - 1 - lastSpeech >= END_SILENCE);
    }

    /** Raw little-endian mono PCM16 at 16 kHz; empty if cancelled or no speech. */
    public synchronized byte[] finish() {
        if (closed) return EMPTY;
        try {
            if (start < 0) return EMPTY;
            int end = Math.min(count, lastSpeech + 1 + AFTER);
            return Arrays.copyOfRange(pcm, start * BYTES, end * BYTES);
        } finally {
            close();
        }
    }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        Arrays.fill(samples, (short) 0);
        Arrays.fill(pcm, 0, count * BYTES, (byte) 0);
        decoder.close();
    }
}
