package net.jeonghyeon.g2;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.*;
import java.util.concurrent.*;

/** All link, protocol and turn state is confined to one looper. No timer polls the UI or mic. */
public final class HubService extends Service implements BleLink.Listener {
    private static final String CHANNEL = "connection";
    private Handler io;
    private BleLink link;
    private SharedPreferences prefs;
    private final ExecutorService worker = new ThreadPoolExecutor(0, 2, 20, TimeUnit.SECONDS,
            new SynchronousQueue<>());
    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (p,k) -> {
        if ("settingsRevision".equals(k)) io.post(() -> { cancel(true); stopIfIdle(); });
    };
    private boolean connected, requested, scanning, authenticating;
    private int leftMax, rightMax, lastStart, menuMagic = -1;
    private long counter;
    private G2Protocol protocol;
    private Turn turn;
    private final Object handshake = new Object();
    private final Object idle = new Object();
    private final Object scan = new Object();
    private final Object menuWait = new Object();
    private NotificationManager nm;
    private final PageSession pages = new PageSession();
    private static volatile java.lang.ref.WeakReference<HubService> current = new java.lang.ref.WeakReference<>(null);

    // Do not start the service, persist notification content, or replay across reconnects.
    static void mirror(byte[] json) {
        var session = current;
        HubService hub = session.get();
        if (hub != null) hub.io.post(() -> {
            if (current == session && hub.connected && hub.turn == null) hub.link.mirror(json,hub.protocol);
        });
    }
    private static final class Turn {
        final long id;
        final boolean glasses;
        final ReplyBuffer buffer = new ReplyBuffer();
        final Object capture = new Object();
        final long start = SystemClock.elapsedRealtime();
        AudioCapture mic;
        VoiceClient client;
        Boolean side;
        int count;
        long next, lastAudio;
        boolean pending;
        Turn(long id, boolean glasses) { this.id = id; this.glasses = glasses; }
    }
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public void onCreate() {
        super.onCreate();
        HandlerThread thread = new HandlerThread("g2-link");
        thread.start();
        io = new Handler(thread.getLooper());
        prefs = getSharedPreferences("hub", 0);
        prefs.registerOnSharedPreferenceChangeListener(changes);
        nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "안경 연결", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel("launch", "앱 바로가기", NotificationManager.IMPORTANCE_DEFAULT));
        io.post(() -> link = new BleLink(this, io, this));
    }
    private Notification notice() {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_whale)
                .setContentTitle("Whale G2").setContentText("안경 연결 서비스 실행 중")
                .setContentIntent(PendingIntent.getActivity(this,0,new Intent(this, MainActivity.class),flags))
                .addAction(new Notification.Action.Builder(null,"연결 종료",PendingIntent.getService(this,1,
                        new Intent(this,HubService.class).setAction("STOP"),flags)).build()).setOngoing(true).build();
    }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        try { startForeground(1, notice()); }
        catch (SecurityException e) { stopSelf(id); return START_NOT_STICKY; }
        io.post(() -> {
            lastStart = id;
            try { command(intent); }
            catch (RuntimeException e) { status("권한·설정 또는 연결 상태를 확인하세요"); }
            stopIfIdle();
        });
        return START_NOT_STICKY;
    }
    private void command(Intent i) {
        switch (Objects.toString(i.getAction(), "")) {
            case "SCAN" -> {
                if (requested || scanning) { status("연결 또는 검색 중이에요"); return; }
                link.scan(); scanning = true;
                io.postDelayed(() -> { scanning = false; link.stopScan(); stopIfIdle(); },scan,15000);
            }
            case "CONNECT" -> {
                String l = setting("left"), r = setting("right");
                if (l.equals(r) || !android.bluetooth.BluetoothAdapter.checkBluetoothAddress(l)
                        || !android.bluetooth.BluetoothAdapter.checkBluetoothAddress(r)) { status("좌우 주소 확인 필요"); return; }
                reset();
                requested = link.connect(l,r);
            }
            case "STOP" -> { reset(); status("연결 종료"); }
            case "PAGE" -> {
                if (!connected || turn != null) { status("연결 후 대기 중에 카드를 열어 주세요"); return; }
                if (pages.closed()) { status("카드를 다시 열려면 재연결하세요"); return; }
                String title = Objects.toString(i.getStringExtra("text"),"");
                boolean sent = !title.isBlank() && pages.show(title,protocol,frames -> link.write(false,frames,false));
                status(sent ? "카드 표시 요청" : "카드 전송 실패");
            }
            case "PAGE_CLOSE" -> {
                if (!connected || turn != null) { status("연결 후 대기 중에 종료하세요"); return; }
                boolean sent = pages.close(protocol,frames -> link.write(false,frames,false));
                status(sent ? "카드 종료 요청" : "카드 종료 불가");
            }
            case "MENU" -> {
                if (!connected || turn != null || menuMagic != -1) { status("연결 후 대기 중에 적용하세요"); return; }
                int[] ids = Arrays.stream(setting("menu").split(",")).map(String::trim).mapToInt(Integer::parseInt).toArray();
                if (send(false,protocol.menu(ids),false)) {
                    menuMagic = protocol.lastMagic(); status("메뉴 응답 대기 중");
                    io.postDelayed(() -> { menuMagic = -1; status("메뉴 적용 응답 미확인"); },menuWait,5000);
                }
            }
            case "CANCEL" -> { cancel(true); status("요청 취소"); }
            case "TEST" -> {
                String text = Objects.toString(i.getStringExtra("text"),"").trim();
                if (turn != null || text.isEmpty() || text.length()>1000) { status("질문 또는 요청 상태 확인 필요"); return; }
                turn = new Turn(++counter,false); runRequest(turn,null,text);
            }
        }
    }
    private void stopIfIdle() { if (!requested && !scanning && turn == null) stopSelf(lastStart); }
    private String setting(String key) { return prefs.getString(key, ""); }
    private Intent event() { return new Intent(getPackageName()+".STATE").setPackage(getPackageName()); }
    private void status(String text) {
        prefs.edit().putString("status",text).apply();
        sendBroadcast(event().putExtra("status",text));
    }
    @Override public void onDevice(String name,String address) {
        sendBroadcast(event().putExtra("name",name).putExtra("address",address));
    }
    @Override public void onState(String message) { status(message); }
    private void reset() {
        requested = scanning = false;
        io.removeCallbacksAndMessages(scan);
        cancel(false); dropSession(); leftMax = rightMax = 0;
        link.stopScan(); link.disconnect();
    }
    private void dropSession() {
        if (current.get() == this) current.clear();
        pages.reset();
        connected = authenticating = false;
        io.removeCallbacksAndMessages(idle); io.removeCallbacksAndMessages(handshake);
        io.removeCallbacksAndMessages(menuWait); menuMagic = -1;
        if (turn != null && turn.glasses) cancel(false);
        protocol = null;
    }
    @Override public void onLost(boolean left) {
        if (left) leftMax = 0; else rightMax = 0;
        dropSession();
    }
    private void fail(String message) { reset(); status(message); stopIfIdle(); }
    private boolean send(boolean left,List<byte[]> frames,boolean urgent) {
        if (link.write(left,frames,urgent)) return true;
        fail("전송 실패 · 다시 연결하세요"); return false;
    }
    @Override public void onReady(boolean left,int maxWrite) {
        if (!requested) return;
        if (left) leftMax=maxWrite; else rightMax=maxWrite;
        if (leftMax == 0 || rightMax == 0 || protocol != null) return;
        if (Math.min(leftMax,rightMax) < 205) { fail("음성 패킷용 MTU 부족 · 재연결 필요"); return; }
        protocol = new G2Protocol(Math.min(247, Math.min(leftMax,rightMax)+3));
        io.postDelayed(() -> {
            authenticating = true;
            if (send(false,protocol.auth(),true))
                io.postDelayed(() -> fail("오른쪽 연결 응답 시간 초과"),handshake,5000);
        },handshake,300);
    }
    private void ready() {
        if (!send(false,protocol.prelude(),true)) return;
        connected = true; status("G2 연결됨");
        current = new java.lang.ref.WeakReference<>(this);
        io.postDelayed(this::heartbeat,idle,4000);
        io.postDelayed(this::keepAlive,idle,60000);
    }
    private void heartbeat() {
        if (connected && send(false,protocol.heartbeat(),false)) io.postDelayed(this::heartbeat,idle,4000);
    }
    private void keepAlive() {
        if (connected && send(true,protocol.keepAlive(),false) && send(false,protocol.keepAlive(),false))
            io.postDelayed(this::keepAlive,idle,60000);
    }
    @Override public void onData(boolean left,int suffix,byte[] bytes) {
        if (protocol == null) return;
        if (suffix == 0x6402) {
            Turn t = turn;
            if (t == null || t.mic == null || (t.side != null && left != t.side)) return;
            if (bytes.length != 200 && bytes.length != 205) return;
            t.side = left;
            t.lastAudio = SystemClock.elapsedRealtime();
            try { if (t.mic.accept(bytes)) endCapture(t); }
            catch (RuntimeException e) { cancel(true); status("음성 형식 확인 필요"); }
            return;
        }
        if (left || suffix != 0x5402) return;
        G2Protocol.Event e;
        try { e = protocol.receive(bytes); } catch (IllegalArgumentException ex) { return; }
        if (e == null) return;
        if (authenticating && e.authOk() && (e.flag == 1 || e.magic == protocol.lastMagic())) {
            io.removeCallbacksAndMessages(handshake); authenticating = false;
            if (send(true,protocol.auth(),true)) io.postDelayed(this::ready,handshake,300);
        } else if (connected) {
            if (e.sid == 3 && menuMagic >= 0 && e.magic == menuMagic) {
                io.removeCallbacksAndMessages(menuWait); menuMagic = -1;
                status(e.error == 0 ? "메뉴 응답 수신" : "메뉴 적용 실패");
            } else if (e.wake()) wake();
            else if (turn != null && turn.glasses) {
                if (e.exit()) cancel(false);
                else if (e.complete() && turn.buffer.done()) { cancel(false); status("응답 완료"); }
                else if (e.vadTimeout() && turn.mic != null) cancel(true);
                else if (e.vadEnd() && turn.mic != null) endCapture(turn);
            }
        }
    }
    private void wake() {
        if (!prefs.getBoolean("voice",false)) { send(false,protocol.exit(),true); return; }
        if (turn != null && turn.glasses) return;
        cancel(false);
        Turn t = turn = new Turn(++counter,true);
        if (!send(false,protocol.enter(),true)) return;
        link.setActive(true);
        try { t.mic = new AudioCapture(); }
        catch (RuntimeException | LinkageError ex) { cancel(true); status("LC3 초기화 실패"); return; }
        status("듣는 중");
        io.postDelayed(() -> aiBeat(t),t,2000);
        io.postDelayed(() -> { if (t.side == null) endCapture(t); },t.capture,10000);
        io.postDelayed(() -> endCapture(t),t.capture,22000);
    }
    private void aiBeat(Turn t) {
        if (turn == t && t.mic != null && t.side != null && SystemClock.elapsedRealtime()-t.lastAudio >= 2000) {
            cancel(true); status("음성 전송이 끊겨 요청을 취소했어요"); return;
        }
        if (turn == t && send(false,protocol.aiHeartbeat(++t.count),true)) io.postDelayed(() -> aiBeat(t),t,2000);
    }
    private void endCapture(Turn t) {
        io.removeCallbacksAndMessages(t.capture);
        byte[] pcm = t.mic.finish(); t.mic = null;
        if (pcm.length == 0) { cancel(true); status("말소리를 감지하지 못했어요"); return; }
        runRequest(t,pcm,null);
    }
    private void runRequest(Turn t,byte[] pcm,String input) {
        status(pcm == null ? "질문 처리 중" : "음성 인식 중");
        io.postDelayed(() -> { cancel(true); status("요청 시간 초과"); stopIfIdle(); },t,65000);
        Map<String,?> settings = prefs.getAll();
        try {
            worker.execute(() -> {
                try {
                    String shortcuts = str(settings,"shortcuts");
                    VoiceClient c = new VoiceClient(str(settings,"sttUrl"), Vault.decode("sttKey",str(settings,"sttKey")),
                            str(settings,"sttModel"),str(settings,"whaleUrl"),Vault.decode("whaleKey",str(settings,"whaleKey")),shortcuts);
                    CountDownLatch registered = new CountDownLatch(1);
                    io.post(() -> { if (t == turn) t.client = c; else c.cancel(); registered.countDown(); });
                    if (!registered.await(2,TimeUnit.SECONDS)) return;
                    String question = pcm == null ? input : c.transcribe(pcm);
                    if (question == null || question.isBlank()) throw new IllegalArgumentException();
                    if (t.glasses) io.post(() -> {
                        if (t == turn && (!link.write(false,protocol.ask(G2Protocol.chunks(question).get(0)),false,t.id)
                                || !link.write(false,protocol.analyse(),false,t.id))) cancel(true);
                    });
                    String shortcut = VoiceClient.shortcut(question,shortcuts);
                    String card = shortcut == null ? PageActivity.voice(this,question) : null;
                    if (card != null) {
                        io.post(() -> result(t,card,true));
                    } else if (shortcut != null && shortcut.startsWith("app:")) {
                        io.post(() -> { if (t == turn) result(t,launch(shortcut.substring(4).trim()),true); });
                    } else {
                        String answer = c.answer(question, delta -> {
                            if (t.glasses) io.post(() -> result(t,delta,false));
                        });
                        io.post(() -> result(t,answer,true));
                    }
                } catch (Exception e) {
                    io.post(() -> { if (turn == t) { cancel(true); status("요청 실패 · 서버 주소·인증·연결 확인"); stopIfIdle(); } });
                } finally { if (pcm != null) Arrays.fill(pcm,(byte)0); }
            });
        } catch (RejectedExecutionException e) { cancel(true); status("이전 요청 종료 중 · 다시 시도하세요"); }
    }
    private static String str(Map<String,?> s,String key) { return Objects.toString(s.get(key),""); }
    private String launch(String pkg) {
        Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) return "등록된 앱을 찾을 수 없어요.";
        if (!nm.areNotificationsEnabled()) return "휴대폰의 알림 권한이 필요해요.";
        nm.notify(2,new Notification.Builder(this,"launch").setSmallIcon(R.drawable.ic_whale)
                .setContentTitle("눌러서 앱 열기").setContentText(pkg).setAutoCancel(true).setTimeoutAfter(30000)
                .setContentIntent(PendingIntent.getActivity(this,2,intent,PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_CANCEL_CURRENT)).build());
        return "휴대폰 알림을 눌러 앱을 여세요.";
    }
    private void result(Turn t,String text,boolean last) {
        if (turn != t) return;
        if (!t.glasses) {
            status("텍스트 테스트 완료");
            sendBroadcast(event().putExtra("result",text)); cancel(false); stopIfIdle(); return;
        }
        try {
            if (last) t.buffer.finish(text); else t.buffer.add(text);
            if (!t.pending) {
                t.pending = true;
                io.postDelayed(() -> pump(t),t,Math.max(last ? 0 : 45,t.next-SystemClock.uptimeMillis()));
            }
        } catch (IllegalArgumentException e) { cancel(true); status("응답 형식 또는 길이 초과"); }
    }
    private void pump(Turn t) {
        t.pending = false;
        String chunk = t.buffer.next();
        if (chunk == null) return;
        boolean last = t.buffer.done();
        if (!link.write(false,protocol.reply(chunk,last),false,t.id)) { cancel(true); status("응답 전송 실패"); return; }
        t.next = SystemClock.uptimeMillis()+150;
        if (last) {
            io.removeCallbacksAndMessages(t);
            link.setActive(false);
            status("답변 전송 요청 · 호출 후 "+(SystemClock.elapsedRealtime()-t.start)+" ms");
            io.postDelayed(() -> cancel(false),t,10000);
        } else {
            t.pending = true;
            io.postDelayed(() -> pump(t),t,150);
        }
    }
    private void cancel(boolean exit) {
        Turn t = turn;
        if (t == null) return;
        turn = null;
        io.removeCallbacksAndMessages(t); io.removeCallbacksAndMessages(t.capture);
        if (t.client != null) t.client.cancel();
        if (t.mic != null) t.mic.close();
        if (t.glasses) {
            link.cancel(t.id); link.setActive(false);
            if (exit && connected) link.write(false,protocol.exit(),true);
        }
    }
    @Override public void onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(changes);
        io.post(() -> { reset(); link.close(); worker.shutdownNow(); io.getLooper().quit(); });
        super.onDestroy();
    }
}
