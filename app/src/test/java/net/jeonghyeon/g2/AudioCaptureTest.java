package net.jeonghyeon.g2;

import java.util.HexFormat;
import org.junit.Test;
import static org.junit.Assert.*;

public final class AudioCaptureTest {
    private static final class Stub implements AudioCapture.Decoder {
        int calls, gaps, closes;
        @Override public int decode(byte[] packet, short[] pcm) {
            ++calls;
            if (packet == null) ++gaps;
            int level = packet == null ? 1200 : packet[0] * 100;
            for (int i = 0; i < pcm.length; i++) pcm[i] = (short) ((i % 2 == 0 ? level : -level) + 500);
            return packet == null ? 0 : 5;
        }
        @Override public void close() { ++closes; }
    }

    private static byte[] packet(int seq, int level) {
        byte[] result = new byte[205];
        result[0] = (byte) level;
        result[204] = (byte) seq;
        return result;
    }

    @Test public void trimsSilenceAndPreservesPcmFormat() {
        Stub decoder = new Stub();
        AudioCapture turn = new AudioCapture(decoder);
        for (int i = 0; i < 20; ++i) assertFalse(turn.accept(packet(i, i < 10 ? 1 : 10)));
        for (int i = 20; i < 32; ++i) assertFalse(turn.accept(packet(i, 1)));
        assertTrue(turn.accept(packet(32, 1)));
        byte[] pcm = turn.finish();
        assertEquals((5 + 10 + 3) * 1600, pcm.length);
        assertEquals((byte) 0xdc, pcm[8000]); // 1500, -500
        assertEquals(5, pcm[8001]);
        assertEquals(12, pcm[8002]);
        assertEquals(-2, pcm[8003]);
        assertTrue(turn.accept(packet(33, 10)));
        assertEquals(0, turn.finish().length);
        turn.close();
        assertEquals(1, decoder.closes);
    }

    @Test public void ignoresMalformedDuplicatesAndStaleAcrossWrap() {
        Stub decoder = new Stub();
        AudioCapture turn = new AudioCapture(decoder);
        for (int size : new int[] {0, 199, 204, 206}) assertFalse(turn.accept(new byte[size]));
        for (int seq : new int[] {254, 254, 255, 0, 255, 2}) assertFalse(turn.accept(packet(seq, 10)));
        assertEquals(5, decoder.calls);
        assertEquals(1, decoder.gaps);
        assertEquals(5 * 1600, turn.finish().length);
    }

    @Test public void stopsRatherThanSplicingAcrossLargeGap() {
        AudioCapture turn = new AudioCapture(new Stub());
        for (int i = 0; i < 10; ++i) assertFalse(turn.accept(packet(i, 10)));
        assertTrue(turn.accept(packet(14, 10)));
        assertEquals(0, turn.finish().length);
    }

    @Test public void rejectsClickDcAndConcealmentThenExpires() {
        AudioCapture turn = new AudioCapture(new Stub());
        assertFalse(turn.accept(packet(0, 10)));
        for (int i = 4; i < 119; ++i) assertFalse(turn.accept(packet(i, 0)));
        assertTrue(turn.accept(packet(119, 0)));
        assertEquals(0, turn.finish().length);
    }

    @Test public void boundsContinuousSpeechAndAcceptsHeaderlessAudio() {
        AudioCapture turn = new AudioCapture(new Stub());
        byte[] bare = new byte[200];
        bare[0] = 10;
        for (int i = 0; i < 399; ++i) assertFalse(turn.accept(bare));
        assertTrue(turn.accept(bare));
        assertEquals(640000, turn.finish().length);
    }

    @Test public void cancelDiscardsSpeech() {
        AudioCapture turn = new AudioCapture(new Stub());
        for (int i = 0; i < 10; ++i) turn.accept(packet(i, 10));
        turn.close();
        assertEquals(0, turn.finish().length);
    }

    // Run this opt-in integration test with the Linux JNI build (see cpp/README.md).
    @Test public void decodesActualLc3() {
        org.junit.Assume.assumeTrue(Boolean.getBoolean("g2.hostLc3"));
        // 50th frame of a 1 kHz test tone (amplitude 5000) and of digital silence.
        byte[] tone = HexFormat.of().parseHex(("395f18e5d04c275bc9aeb17ad233067af597c050"
                + "849b236f6a36822a304007f86a1d621549f54629").repeat(5));
        byte[] silence = HexFormat.of().parseHex(("00".repeat(32) + "0e093e5283400001").repeat(5));
        try (AudioCapture turn = new AudioCapture()) {
            for (int i = 0; i < 10; ++i) assertFalse(turn.accept(tone));
            int quiet = 0;
            while (++quiet < 20 && !turn.accept(silence)) { }
            assertTrue(quiet >= 13 && quiet <= 15);
            byte[] pcm = turn.finish();
            assertTrue(pcm.length >= 13 * 1600);
            long energy = 0;
            for (int i = 1600; i < 16000; i += 2) {
                int s = (pcm[i] & 255) | (pcm[i + 1] << 8);
                energy += s * s;
            }
            double rms = Math.sqrt(energy / 7200.0);
            assertTrue("rms=" + rms, rms > 2500 && rms < 4500);
        }
    }
}
