package net.jeonghyeon.g2;

import android.content.Intent;
import android.os.Handler;
import android.os.SystemClock;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.ThreadPoolExecutor;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Drives the production service; no instrumentation or reflection into its session state. */
public final class HubSimulation implements AutoCloseable {
    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] AUTH = HEX.parseHex("aa12010801018000080410011a007b4a");
    private static final byte[] WAKE = HEX.parseHex("aa12140a01010701080110141a020801b984");
    // Same synthetic 1 kHz LC3 vector as AudioBench; not recorded speech.
    private static final byte[] TONE = HEX.parseHex(("395f18e5d04c275bc9aeb17ad233067af597c050"
            + "849b236f6a36822a304007f86a1d621549f54629").repeat(5));
    private final HubService hub = new HubService();
    private final Handler h;
    private final BleLink radio;
    private final ThreadPoolExecutor worker;
    private int startId;

    HubSimulation() throws Exception {
        // Only used to know when all callbacks from the real network worker have been posted.
        var field=HubService.class.getDeclaredField("worker");
        field.setAccessible(true);
        worker=(ThreadPoolExecutor)field.get(hub);
        hub.settings.put("left","02:00:00:00:00:01").put("right","02:00:00:00:00:02");
        hub.onCreate();
        h=Handler.current;
        command("CONNECT");
        radio=BleLink.current;
        assert radio.requested;
    }
    private void command(String action) { hub.onStartCommand(new Intent(action),0,++startId); h.tick(0); }
    private int count() { return radio.writes.size(); }
    private BleLink.Tx last() { return radio.writes.get(count()-1); }
    private void control(byte[] frame) { hub.onData(false,0x5402,frame); }
    private void ai(String payload) {
        byte[] packet=new G2Frames(247).encode(7,1,1,HEX.parseHex(payload)).get(0);
        packet[1]=0x12;
        control(packet);
    }
    private void ready() {
        hub.onReady(true,244);
        h.tick(300);
        assert count()==0;
        hub.onReady(false,244);
        auth();
    }
    private void auth() {
        int initial=count();
        h.tick(299); assert count()==initial;
        h.tick(1);
        assert count()==initial+1 && !last().left() && last().e().sid==128 && last().e().magic==1;
        assert HEX.formatHex(last().body()).equals("080410011a0408011004");
        hub.onData(true,0x5402,AUTH);
        control(WAKE);
        assert count()==initial+1;
        control(AUTH);
        assert count()==initial+2 && last().left() && last().e().magic==2;
        h.tick(300);
        assert count()==initial+3 && !last().left() && last().e().sid==1 && last().e().cmd==2;
    }
    private void idle() {
        int initial=count();
        long start=SystemClock.uptimeMillis();
        h.tick(3_600_000);
        int heart=0, alive=0;
        for (BleLink.Tx tx: radio.writes.subList(initial,count())) {
            if (tx.e().sid==224) {
                assert !tx.left() && tx.e().cmd==12;
                assert tx.time()-start==4000L*++heart;
            } else {
                assert tx.e().sid==128 && tx.e().cmd==14 && tx.left()==(alive%2==0);
                assert tx.time()-start==60000L*(1+alive++/2);
            }
        }
        assert heart==900 && alive==120 && !radio.active && radio.scans==0;
        assert h.pending()==2 : "idle timer leak";
        System.out.printf("idle 1h virtual: heartbeat=%d keepAlive=%d scans=0 AI=0 pending=2%n",heart,alive);
    }
    private void consent() {
        int initial=count();
        byte[] corrupt=WAKE.clone(); corrupt[10]^=1;
        control(corrupt);
        hub.onData(true,0x5402,WAKE);
        assert initial==count();
        control(WAKE);
        assert count()==initial+1 && last().e().exit() && !radio.active;
        hub.settings.put("voice",true);
    }
    private void wake() {
        int initial=count();
        long now=SystemClock.uptimeMillis();
        control(WAKE); control(WAKE);
        assert count()==initial+1 && radio.active && last().urgent() && !last().left();
        assert last().e().sid==7 && last().e().cmd==1 && last().e().value==2 && last().time()==now;
    }
    private VoiceClient listen() throws Exception {
        wake();
        VoiceClient.current=null;
        hub.onData(false,0x6402,new byte[13]); // invalid first packet must not claim the right arm
        for(int i=0;i<6;i++) {
            hub.onData(true,0x6402,TONE);
            if (i%2==0) hub.onData(false,0x6402,TONE); // duplicate side must not affect duration
            h.tick(50);
        }
        ai("0802100122020802"); // VAD end
        h.until(() -> VoiceClient.current!=null && VoiceClient.current.started && last().e().cmd==4);
        var ask=radio.writes.get(count()-2);
        assert ask.e().sid==7 && ask.e().cmd==3 && new String(ask.body(),UTF_8).endsWith(VoiceClient.question);
        assert ask.turn()!=0 && ask.turn()==last().turn();
        return VoiceClient.current;
    }
    private void resolve(VoiceClient client) throws Exception {
        client.release.countDown();
        h.until(() -> worker.getActiveCount()==0);
        h.tick(0);
    }
    private static int varint(ByteBuffer b) {
        int n=0;
        for (int shift=0;shift<=28;shift+=7) {
            int v=Byte.toUnsignedInt(b.get());
            n|=(v&127)<<shift;
            if (v<128) return n;
        }
        throw new AssertionError("invalid protobuf");
    }
    private void success() throws Exception {
        VoiceClient client=listen();
        int initial=count();
        resolve(client);
        h.tick(1000);
        StringBuilder text=new StringBuilder();
        boolean terminal=false;
        int parts=0, replies=0;
        long lastWrite=-1;
        for (var tx:radio.writes.subList(initial,count())) {
            if (tx.e().sid!=7) continue;
            assert !terminal && tx.e().cmd==5 && !tx.left();
            assert lastWrite==-1 || tx.time()-lastWrite>=150;
            lastWrite=tx.time();
            ByteBuffer b=ByteBuffer.wrap(tx.body());
            assert varint(b)==8 && varint(b)==5 && varint(b)==16 && varint(b)==tx.e().magic;
            assert varint(b)==58 && varint(b)==b.remaining() && varint(b)==34;
            int n=varint(b);
            assert n>0 && n<=512;
            byte[] bytes=new byte[n];
            b.get(bytes);
            text.append(new String(bytes,UTF_8));
            if (b.hasRemaining()) {
                assert varint(b)==48 && varint(b)==1 && !b.hasRemaining();
                terminal=true;
            }
            parts+=tx.parts(); replies++;
        }
        assert terminal && parts>replies && VoiceClient.answer.contentEquals(text) && !radio.active;
        ai("0808100152020802"); // stream complete
        assert h.pending()==2 && client.cancelled;
        System.out.printf("JNI LC3: 6 x 50ms mono; mock STT/model; reply %d UTF-8 bytes in %d chunks / %d frames%n",
                text.toString().getBytes(UTF_8).length,replies,parts);
    }
    private void aborted() throws Exception {
        VoiceClient client=listen();
        long turn=last().turn();
        command("CANCEL");
        assert last().e().exit() && client.cancelled && radio.cancelled.contains(turn) && !radio.active;
        wake();
        int initial=count();
        resolve(client);
        h.tick(500);
        assert radio.active && radio.writes.subList(initial,count()).stream().noneMatch(tx->tx.e().sid==7);
        ai("080110011a020803"); // exit
        assert !radio.active && h.pending()==2;
        client=listen();
        hub.onLost(false);
        assert client.cancelled && !radio.active && h.pending()==0;
        hub.onReady(false,244); auth();
        initial=count();
        resolve(client); h.tick(500);
        assert initial==count() && h.pending()==2;
    }
    private void timeouts() throws Exception {
        wake();
        VoiceClient.current=null;
        for(int i=0;i<5;++i) { h.tick(50); hub.onData(true,0x6402,TONE); }
        h.tick(3750); // A gap ≥2s on a 2s heartbeat; drop the incomplete command.
        assert !radio.active && last().e().exit() && VoiceClient.current==null;
        wake();
        int initial=count();
        h.tick(10000);
        assert !radio.active && last().e().exit();
        assert radio.writes.subList(initial,count()).stream().filter(t->t.e().sid==7 && t.e().cmd==9).count()==4;
        VoiceClient client=listen();
        h.tick(65000);
        assert !radio.active && client.cancelled && h.pending()==2;
        initial=count();
        resolve(client); h.tick(500);
        assert radio.writes.subList(initial,count()).stream().noneMatch(tx->tx.e().sid==7);
    }
    @Override public void close() {
        hub.onDestroy(); h.tick(0);
        assert radio.closed && !radio.active && !radio.requested && worker.isShutdown() && h.pending()==0;
    }
    private void menu() {
        hub.settings.put("menu","1,4,5,7,266");
        command("MENU");
        assert last().e().sid==3 && last().e().cmd==0 && last().e().magic==101;
        int initial=count();
        command("MENU"); assert initial==count();
        byte[] ack=new G2Frames(247).encode(3,0,0,HEX.parseHex("080110652200")).get(0);
        ack[1]=0x12; control(ack);
        assert h.pending()==2;
        command("MENU"); assert count()==initial+1;
        control(ack); assert h.pending()==3; // stale ACK ignored
        h.tick(5000); assert h.pending()==2;
    }
    public static void main(String[] args) throws Exception {
        if (!HubSimulation.class.desiredAssertionStatus()) throw new AssertionError("use -ea");
        try (var s=new HubSimulation()) {
            s.hub.onReady(false,244); s.hub.onReady(true,204);
            assert s.hub.stopped && s.count()==0;
        }
        try (var s=new HubSimulation()) {
            s.hub.onReady(false,244); s.hub.onReady(true,244);
            s.h.tick(5300);
            assert s.hub.stopped && s.count()==1 && !s.radio.requested;
        }
        try (var s=new HubSimulation()) {
            s.ready(); s.idle(); s.consent(); s.success(); s.aborted(); s.timeouts();
            s.radio.reject=true;
            s.control(WAKE);
            assert s.hub.stopped && !s.radio.active && s.h.pending()==0;
        }
        try (var s=new HubSimulation()) {
            s.ready(); s.menu(); s.consent(); s.wake(); s.command("STOP");
            int initial=s.count(); s.h.tick(120000);
            assert s.count()==initial && s.h.pending()==0 && !s.radio.active && !s.radio.requested;
        }
        System.out.println("PASS MTU/auth, menu ACK, consent, duplicate wake, stream, cancel, reconnect, stale reply, gap, timeouts, reject, stop");
    }
}
