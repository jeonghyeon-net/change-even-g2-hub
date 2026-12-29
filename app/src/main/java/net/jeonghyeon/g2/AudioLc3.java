package net.jeonghyeon.g2;

import java.nio.ByteBuffer;

final class AudioLc3 implements AudioCapture.Decoder {
    private final ByteBuffer state;

    AudioLc3() {
        try {
            System.loadLibrary("g2audio");
            state = ByteBuffer.allocateDirect(stateSize());
            if (!init(state)) throw new IllegalStateException("LC3 initialization failed");
        } catch (LinkageError e) {
            throw new IllegalStateException("LC3 decoder unavailable", e);
        }
    }

    @Override public int decode(byte[] packet, short[] samples) {
        int valid = decodePacket(state, packet, samples);
        if (valid < 0) throw new IllegalStateException("LC3 decode failed");
        return valid;
    }

    @Override public void close() {
        state.clear();
        while (state.remaining() >= 8) state.putLong(0L);
        while (state.hasRemaining()) state.put((byte) 0);
    }

    private static native int stateSize();
    private static native boolean init(ByteBuffer state);
    private static native int decodePacket(ByteBuffer state, byte[] packet, short[] samples);
}
