package net.jeonghyeon.g2;

import android.os.Handler;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

final class MainActivity {}
final class R { static class drawable { static final int ic_whale=1; } }
final class Vault { static String decode(String key,String text) { return text; } }
final class PageActivity { static String voice(Object context,String text) { return null; } }
final class PageSession {
    void reset() {}
    boolean closed() { return true; }
    boolean close(G2Protocol p, Predicate<List<byte[]>> queue) { throw new AssertionError(); }
    boolean show(String text, G2Protocol p, Predicate<List<byte[]>> queue) { throw new AssertionError(); }
}

/** Fake Radio. Each accepted write records one whole message, not an ATT acknowledgement. */
final class BleLink {
    interface Listener {
        void onDevice(String name,String address);
        void onState(String message);
        void onReady(boolean left,int maxWrite);
        void onLost(boolean left);
        void onData(boolean left,int suffix,byte[] bytes);
    }
    record Tx(long time, boolean left, boolean urgent, long turn, int parts, G2Protocol.Event e, byte[] body) {}
    final List<Tx> writes = new ArrayList<>();
    final Set<Long> cancelled = new HashSet<>();
    static BleLink current;
    boolean active, closed, requested, reject;
    int scans;
    BleLink(HubService s, Handler h, Listener l) { current = this; }
    void close() { closed = true; }
    boolean connect(String left, String right) { requested = true; return true; }
    void disconnect() { requested = false; }
    void scan() { scans++; }
    void stopScan() {}
    void mirror(byte[] data,G2Protocol p) { throw new AssertionError(); }
    void setActive(boolean value) { active = value; }
    void cancel(long id) { cancelled.add(id); }
    boolean write(boolean left,List<byte[]> packets,boolean urgent) { return write(left,packets,urgent,0); }
    boolean write(boolean left,List<byte[]> packets,boolean urgent,long turn) {
        assert requested && !closed && !cancelled.contains(turn);
        if (reject) return false;
        G2Frames reader = new G2Frames(247);
        G2Protocol.Event event = null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] packet : packets) {
            assert event == null && packet[0] == (byte)0xaa && packet[1] == 0x21 && packet.length <= 240;
            byte[] copy = packet.clone();
            copy[1] = 0x12; // Loop back into the real assembler/CRC checker.
            event = reader.receive(copy);
            out.write(packet,8,packet.length-8);
        }
        assert event != null;
        writes.add(new Tx(SystemClock.uptimeMillis(),left,urgent,turn,packets.size(),event,
                Arrays.copyOf(out.toByteArray(),out.size()-2)));
        return true;
    }
}

/** The test controls delivery independently of cancellation, including deliberately late replies. */
final class VoiceClient {
    static volatile VoiceClient current;
    static final String question="오늘 날짜가 뭐야?";
    static final String answer="안녕하세요🐳".repeat(80);
    final CountDownLatch release = new CountDownLatch(1);
    volatile boolean started, cancelled;
    VoiceClient(String a,String b,String c,String d,String e,String f) { current=this; }
    void cancel() { cancelled=true; }
    String transcribe(byte[] pcm) {
        assert pcm.length == 6*1600 && !Arrays.equals(pcm,new byte[pcm.length]) : "PCM side/size";
        return question;
    }
    static String shortcut(String text,String shortcuts) { return null; }
    String answer(String q,Consumer<String> delta) throws InterruptedException {
        assert question.equals(q);
        started=true;
        if (!release.await(5,TimeUnit.SECONDS)) throw new AssertionError("test did not release reply");
        delta.accept(answer.substring(0,300));
        delta.accept(answer.substring(300));
        return answer;
    }
}
