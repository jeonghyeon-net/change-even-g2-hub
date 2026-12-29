package net.jeonghyeon.g2;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Two independent stock G2 GATT links. Call all methods on the supplied handler's
 * thread, after granting Nearby Devices. No polling, bonding UI or firmware writes. */
@SuppressLint("MissingPermission")
@SuppressWarnings("deprecation")
public final class BleLink implements AutoCloseable {
    public interface Listener {
        void onDevice(String name, String address);
        void onState(String message);
        void onReady(boolean left, int maxWrite);
        void onLost(boolean left);
        void onData(boolean left, int suffix, byte[] bytes);
    }

    private static final Pattern NAME = Pattern.compile("(?:Even )?G2_([a-zA-Z0-9]+)_([LR])_[a-fA-F0-9]{6}");
    private static final UUID TX = characteristic(0x5401), RX = characteristic(0x5402), AUDIO = characteristic(0x6402);
    private static final UUID FILE_TX = characteristic(0x7401), FILE_RX = characteristic(0x7402);
    private static final long MIRROR = Long.MIN_VALUE;
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static UUID characteristic(int suffix) {
        return UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e" + Integer.toHexString(suffix));
    }

    private final Context context;
    private final BluetoothAdapter adapter;
    private final Handler handler;
    private final Listener listener;
    private final Lens left = new Lens(true), right = new Lens(false);
    private final Map<String, Seen> seen = new HashMap<>();
    private record Seen(boolean left, String pairId, byte[] serial) {}
    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private boolean active, closed, watching;

    public BleLink(Context context, Handler handler, Listener listener) {
        this.context = context.getApplicationContext();
        this.handler = handler;
        this.listener = listener;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
    }

    private final Runnable scanEnd = this::finishScan;
    private void finishScan() {
        stopScan();
        listener.onState("G2 검색 종료");
    }

    /** Short user-initiated foreground scan; do not start a new scan for reconnects. */
    public void scan() {
        if (closed || scanCallback != null) return;
        try {
            scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner == null) {
                listener.onState("블루투스를 켜 주세요");
                return;
            }
            seen.clear();
            scanCallback = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    ScanRecord record = result.getScanRecord();
                    String name = record == null ? null : record.getDeviceName();
                    if (name == null) return;
                    Matcher match = NAME.matcher(name);
                    if (!match.matches()) return;
                    String address = result.getDevice().getAddress();
                    byte[] manufacturer = record.getManufacturerSpecificData(0x5245);
                    byte[] serial = manufacturer == null || manufacturer.length <= 7 ? null
                            : Arrays.copyOf(manufacturer, manufacturer.length - 7);
                    Seen device = new Seen("L".equals(match.group(2)), match.group(1), serial);
                    handler.post(() -> {
                        if (scanCallback == this && seen.putIfAbsent(address, device) == null)
                            listener.onDevice(name, address);
                    });
                }
                @Override public void onScanFailed(int code) {
                    handler.post(() -> {
                        if (scanCallback != this) return;
                        stopScan();
                        listener.onState("G2 검색 오류 " + code);
                    });
                }
            };
            scanner.startScan(null, new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback);
            handler.postDelayed(scanEnd, 10_000);
            listener.onState("G2 검색 중");
        } catch (RuntimeException unavailable) {
            stopScan();
            listener.onState("블루투스 상태와 주변 기기 권한을 확인해 주세요");
        }
    }

    public void stopScan() {
        handler.removeCallbacks(scanEnd);
        if (scanCallback != null) {
            try { scanner.stopScan(scanCallback); } catch (RuntimeException ignored) { }
        }
        scanner = null;
        scanCallback = null;
    }

    public boolean connect(String leftAddress, String rightAddress) {
        if (closed) return false;
        String l = normalize(leftAddress), r = normalize(rightAddress);
        Seen a = seen.get(l), b = seen.get(r);
        if (!BluetoothAdapter.checkBluetoothAddress(l) || !BluetoothAdapter.checkBluetoothAddress(r)
                || l.equals(r) || (a != null && !a.left) || (b != null && b.left)
                || (a != null && b != null && (!a.pairId.equals(b.pairId)
                || (a.serial != null && b.serial != null && !Arrays.equals(a.serial, b.serial))))) {
            listener.onState("같은 G2의 왼쪽과 오른쪽을 선택해 주세요");
            return false;
        }
        stopScan();
        if (adapter == null) {
            listener.onState("블루투스 미지원");
            return false;
        }
        if (!watching) {
            IntentFilter filter = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
            // ACTION_STATE_CHANGED is a protected system broadcast sent by the Bluetooth process.
            if (Build.VERSION.SDK_INT >= 33)
                context.registerReceiver(radio, filter, null, handler, Context.RECEIVER_EXPORTED);
            else context.registerReceiver(radio, filter, null, handler);
            watching = true;
        }
        if (!l.equals(left.address) || !r.equals(right.address)) {
            left.stop();
            right.stop();
        }
        left.select(l);
        right.select(r);
        return true;
    }

    private static String normalize(String address) {
        return address == null ? "" : address.trim().toUpperCase(Locale.ROOT);
    }

    private final BroadcastReceiver radio = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!watching || !BluetoothAdapter.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_ON) {
                left.start();
                right.start();
            } else if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                stopScan();
                left.release();
                right.release();
                listener.onState("블루투스 켜짐 대기");
            }
        }
    };

    /** High priority only while streaming; balanced idle keeps wake latency low. */
    public void setActive(boolean active) {
        if (this.active == active) return;
        this.active = active;
        if (active) right.abortMirror();
        left.priority();
        right.priority();
    }

    public boolean write(boolean left, byte[] frame, boolean urgent) {
        return frame != null && write(left, List.of(frame), urgent);
    }

    /** Only small type-1 notifications are accepted; never upload configuration or firmware. */
    public void mirror(byte[] json, G2Protocol protocol) {
        if (active || left.stage != Stage.READY || right.stage != Stage.READY || json == null
                || json.length == 0 || json.length > 4096 || right.maxWrite < 240) return;
        right.beginMirror(json, protocol);
    }

    /** Enqueue a whole fragmented message or reject it. True is not a device ACK. */
    public boolean write(boolean left, List<byte[]> frames, boolean urgent) {
        return write(left, frames, urgent, 0);
    }

    public boolean write(boolean left, List<byte[]> frames, boolean urgent, long sessionId) {
        Lens lens = left ? this.left : right;
        if (lens.stage != Stage.READY || !lens.queue.offer(frames, urgent, lens.maxWrite, sessionId)) return false;
        lens.pump();
        return lens.stage == Stage.READY;
    }

    /** Drop queued batches for a stale session, not an in-flight fragmented message. */
    public void cancel(long sessionId) {
        left.cancel(sessionId);
        right.cancel(sessionId);
    }

    public void disconnect() {
        stopScan();
        if (watching) {
            watching = false;
            context.unregisterReceiver(radio);
        }
        active = false;
        left.stop();
        right.stop();
    }

    @Override public void close() {
        closed = true;
        disconnect();
        seen.clear();
    }

    private enum Stage { OFF, CONNECT, DISCOVER, MTU, CONTROL, MIC, READY }

    private final class Lens extends BluetoothGattCallback {
        final boolean isLeft;
        final String label;
        final BleOutbox queue = new BleOutbox();
        final Runnable retry = this::start;
        final Runnable timeout = () -> fail("응답 시간 초과");
        final Runnable retryWrite = () -> {
            waiting = false;
            pump();
        };
        String address;
        BluetoothGatt gatt;
        BluetoothGattCharacteristic tx, rx, audio;
        BluetoothGattCharacteristic fileTx, fileRx, inFlight;
        final MirrorTransfer transfer = new MirrorTransfer();
        final Runnable expireMirror = this::abortMirror;
        boolean fileOpening, fileReady;
        int fileType, fileSequence;
        List<byte[]> initialCtrl;
        byte[] initialNotification;
        Stage stage = Stage.OFF;
        int attempts, maxWrite, writeType, busyRetries;
        long readySince;
        boolean writing, waiting;

        Lens(boolean left) {
            isLeft = left;
            label = left ? "왼쪽 · " : "오른쪽 · ";
        }

        void select(String target) {
            address = target;
            if (stage != Stage.READY) {
                release();
                attempts = 0;
                start();
            }
        }

        void start() {
            if (closed || address == null || gatt != null) return;
            handler.removeCallbacks(retry);
            try {
                if (!adapter.isEnabled()) {
                    listener.onState(label + "블루투스 켜짐 대기");
                    return;
                }
                // After two direct attempts, let Android wait for advertisements in hardware.
                boolean background = attempts >= 2;
                stage = Stage.CONNECT;
                gatt = adapter.getRemoteDevice(address).connectGatt(context, background, this,
                        BluetoothDevice.TRANSPORT_LE);
                if (gatt == null) {
                    fail("연결 시작 실패");
                    return;
                }
                if (!background) arm(15_000);
                listener.onState(label + (background ? "근처에서 자동 연결 대기" : "연결 중"));
            } catch (SecurityException denied) {
                release();
                listener.onState(label + "주변 기기 권한이 필요해요");
            } catch (RuntimeException failure) {
                fail("블루투스 연결 오류");
            }
        }

        void arm(int millis) {
            handler.removeCallbacks(timeout);
            handler.postDelayed(timeout, millis);
        }

        void stop() {
            address = null;
            attempts = 0;
            release();
        }

        void release() {
            boolean wasReady = stage == Stage.READY;
            BluetoothGatt previous = gatt;
            gatt = null; // Discard callbacks from previous generations before any disconnect.
            stage = Stage.OFF;
            tx = rx = audio = null;
            fileTx = fileRx = inFlight = null;
            fileOpening = fileReady = false;
            initialCtrl = null;
            initialNotification = null;
            handler.removeCallbacks(expireMirror);
            transfer.reset();
            if (isLeft && wasReady) right.abortMirror();
            handler.removeCallbacks(timeout);
            handler.removeCallbacks(retry);
            handler.removeCallbacks(retryWrite);
            queue.clear();
            writing = waiting = false;
            busyRetries = maxWrite = 0;
            if (previous != null) {
                try { previous.disconnect(); } catch (RuntimeException ignored) { }
                try { previous.close(); } catch (RuntimeException ignored) { }
            }
            if (wasReady) listener.onLost(isLeft);
        }

        void fail(String reason) {
            // A short connect/disconnect loop must not keep restarting fast retries.
            if (stage == Stage.READY && SystemClock.elapsedRealtime() - readySince >= 30_000)
                attempts = 0;
            release();
            if (closed || address == null || gatt != null) return;
            long delay = 1_000L << Math.min(attempts++, 6);
            handler.postDelayed(retry, delay + (isLeft ? 0 : 175));
            listener.onState(label + reason + " · " + delay / 1000 + "초 후 재연결");
        }

        void dispatch(BluetoothGatt source, Runnable action) {
            handler.post(() -> {
                if (source != gatt) return;
                try { action.run(); }
                catch (SecurityException denied) {
                    release();
                    listener.onState(label + "주변 기기 권한이 필요해요");
                } catch (IllegalStateException unavailable) {
                    fail("블루투스 상태 오류");
                }
            });
        }

        @Override public void onConnectionStateChange(BluetoothGatt source, int status, int state) {
            dispatch(source, () -> {
                if (status != 0 || state == BluetoothProfile.STATE_DISCONNECTED) {
                    fail("연결 종료 " + status);
                } else if (state == BluetoothProfile.STATE_CONNECTED && stage == Stage.CONNECT) {
                    stage = Stage.DISCOVER;
                    arm(10_000);
                    if (!gatt.discoverServices()) fail("서비스 탐색 실패");
                }
            });
        }

        @Override public void onServicesDiscovered(BluetoothGatt source, int status) {
            dispatch(source, () -> {
                if (stage != Stage.DISCOVER) return;
                if (status == 0) {
                    for (BluetoothGattService service : gatt.getServices()) {
                        if (tx == null) tx = service.getCharacteristic(TX);
                        if (rx == null) rx = service.getCharacteristic(RX);
                        if (audio == null) audio = service.getCharacteristic(AUDIO);
                        if (!isLeft && fileTx == null) fileTx = service.getCharacteristic(FILE_TX);
                        if (!isLeft && fileRx == null) fileRx = service.getCharacteristic(FILE_RX);
                    }
                }
                if (tx == null || rx == null || audio == null) {
                    fail("G2 제어·음성 특성 없음");
                    return;
                }
                int flags = tx.getProperties();
                if ((flags & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)
                    writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
                else if ((flags & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0)
                    writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                else {
                    fail("쓰기 미지원");
                    return;
                }
                stage = Stage.MTU;
                arm(8_000);
                if (!gatt.requestMtu(517)) fail("MTU 요청 실패");
            });
        }

        @Override public void onMtuChanged(BluetoothGatt source, int mtu, int status) {
            dispatch(source, () -> {
                if (stage != Stage.MTU) return;
                if (status != 0 || mtu < 23) {
                    fail("MTU 협상 실패");
                    return;
                }
                maxWrite = Math.min(512, mtu - 3);
                subscribe(rx, Stage.CONTROL);
            });
        }

        void subscribe(BluetoothGattCharacteristic c, Stage next) {
            BluetoothGattDescriptor desc = c.getDescriptor(CCCD);
            if (desc == null || !gatt.setCharacteristicNotification(c, true)) {
                fail("알림 등록 실패");
                return;
            }
            stage = next;
            arm(8_000);
            byte[] enable = (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                    ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
            boolean sent = Build.VERSION.SDK_INT >= 33 ? gatt.writeDescriptor(desc, enable) == android.bluetooth.BluetoothStatusCodes.SUCCESS
                    : desc.setValue(enable) && gatt.writeDescriptor(desc);
            if (!sent) fail("알림 설정 실패");
        }

        @Override public void onDescriptorWrite(BluetoothGatt source, BluetoothGattDescriptor d, int status) {
            dispatch(source, () -> {
                if (fileOpening && d.getCharacteristic() == fileRx) {
                    handler.removeCallbacks(timeout);
                    fileOpening = false;
                    fileReady = status == 0;
                    if (fileReady && initialNotification != null && !active
                            && queue.offer(initialCtrl,false,maxWrite,0)) startFile(initialNotification);
                    initialNotification = null;
                    initialCtrl = null;
                    pump();
                    return;
                }
                if (stage != Stage.CONTROL && stage != Stage.MIC) return;
                if (d.getCharacteristic() != (stage == Stage.CONTROL ? rx : audio)) return;
                if (status != 0) {
                    fail("알림 설정 오류 " + status);
                } else if (stage == Stage.CONTROL) {
                    subscribe(audio, Stage.MIC);
                } else {
                    handler.removeCallbacks(timeout);
                    stage = Stage.READY;
                    readySince = SystemClock.elapsedRealtime();
                    priority();
                    listener.onReady(isLeft, maxWrite);
                }
            });
        }

        void beginMirror(byte[] json, G2Protocol protocol) {
            if (fileOpening || transfer.busy() || fileTx == null || fileRx == null) return;
            if (fileReady) { startFile(json); return; }
            if (writing || waiting) return;
            try {
                int flags = fileTx.getProperties();
                if ((flags & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)
                    fileType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
                else if ((flags & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0)
                    fileType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                else return;
                BluetoothGattDescriptor d = fileRx.getDescriptor(CCCD);
                if (d == null || !gatt.setCharacteristicNotification(fileRx,true)) return;
                byte[] enable = (fileRx.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                        ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
                boolean sent = Build.VERSION.SDK_INT >= 33
                        ? gatt.writeDescriptor(d,enable) == BluetoothStatusCodes.SUCCESS
                        : d.setValue(enable) && gatt.writeDescriptor(d);
                if (!sent) return;
                fileOpening = true;
                arm(5000);
                initialCtrl = protocol.extra(4,1,3,new byte[]{8,1,16,1,24,5});
                initialNotification = json;
            } catch (SecurityException denied) { release(); }
        }

        void startFile(byte[] json) {
            fileSequence += 3;
            sendFile(transfer.begin(fileSequence,json));
        }

        void sendFile(List<byte[]> frames) {
            if (frames == null) return;
            handler.removeCallbacks(expireMirror);
            if (frames.isEmpty()) return;
            if (!queue.offer(frames,false,maxWrite,MIRROR)) { abortMirror(); return; }
            handler.postDelayed(expireMirror,8000);
            pump();
        }

        void abortMirror() {
            handler.removeCallbacks(expireMirror);
            initialCtrl = null;
            initialNotification = null;
            transfer.reset();
            cancel(MIRROR);
        }

        void priority() {
            if (stage != Stage.READY) return;
            try {
                gatt.requestConnectionPriority(active ? BluetoothGatt.CONNECTION_PRIORITY_HIGH
                        : BluetoothGatt.CONNECTION_PRIORITY_BALANCED);
            } catch (RuntimeException ignored) { /* Optional hint, not a write failure. */ }
        }

        void cancel(long sessionId) {
            if (queue.cancel(sessionId, writing)) {
                handler.removeCallbacks(retryWrite);
                busyRetries = 0;
                waiting = false;
                pump();
            }
        }

        void pump() {
            if (writing || waiting || fileOpening || stage != Stage.READY) return;
            byte[] value = queue.current();
            if (value == null) return;
            boolean file = queue.currentIs(MIRROR);
            BluetoothGattCharacteristic target = file ? fileTx : tx;
            int type = file ? fileType : writeType;
            try {
                boolean sent;
                if (Build.VERSION.SDK_INT >= 33) {
                    sent = gatt.writeCharacteristic(target, value, type) == android.bluetooth.BluetoothStatusCodes.SUCCESS;
                } else {
                    target.setWriteType(type);
                    sent = target.setValue(value) && gatt.writeCharacteristic(target);
                }
                if (!sent) {
                    if (++busyRetries > 3) fail("쓰기 대기 초과");
                    else {
                        waiting = true;
                        handler.postDelayed(retryWrite, 10L << busyRetries);
                    }
                    return;
                }
                busyRetries = 0;
                writing = true;
                inFlight = target;
                arm(5_000);
            } catch (RuntimeException unavailable) {
                fail("블루투스 쓰기 오류");
            }
        }

        @Override public void onCharacteristicWrite(BluetoothGatt source, BluetoothGattCharacteristic c, int status) {
            dispatch(source, () -> {
                if (!writing || c != inFlight) return;
                if (status != 0) {
                    fail("쓰기 오류 " + status);
                    return;
                }
                handler.removeCallbacks(timeout);
                writing = false;
                if (queue.sent()) {
                    waiting = true;
                    handler.postDelayed(retryWrite, c == fileTx ? 10 : 50);
                } else pump();
            });
        }

        @Override public void onCharacteristicChanged(BluetoothGatt source, BluetoothGattCharacteristic c) {
            byte[] value = c.getValue();
            if (value != null) onCharacteristicChanged(source, c, value.clone());
        }

        @Override public void onCharacteristicChanged(BluetoothGatt source, BluetoothGattCharacteristic c, byte[] value) {
            handler.post(() -> {
                if (source == gatt && fileReady && c == fileRx && transfer.busy()) {
                    sendFile(transfer.ack(value));
                    return;
                }
                if (source != gatt || stage != Stage.READY || (c != audio && c != rx)) return;
                listener.onData(isLeft, c == audio ? 0x6402 : 0x5402, value);
            });
        }
    }
}
