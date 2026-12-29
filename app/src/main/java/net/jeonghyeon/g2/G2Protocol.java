package net.jeonghyeon.g2;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * G2 control channel only (not LC3). One instance per connection, confined to the BLE worker.
 * Wire reference: github.com/ithinkthisiscool/even-g2-protocol @ f352806, device, apps and widgets.
 * Return values are ordered ATT writes; finish one list before sending the next to that arm.
 */
public final class G2Protocol {
    private static final int DEVICE = 0x80, HUB = 0xe0, AI = 7, MENU = 3;
    private final G2Frames frames;
    private int authId, sequence = 10, request = 100, lastMagic;

    public G2Protocol() { this(247); }
    public G2Protocol(int mtu) { frames = new G2Frames(mtu); }
    public int lastMagic() { return lastMagic; }

    public List<byte[]> auth() {
        int id = ++authId;
        return packet(DEVICE, id, id, 4, 3, new Pb().num(1, 1).num(2, 4));
    }

    /** Launch without a page: leave the native UI in control. */
    public List<byte[]> prelude() {
        Pb config = new Pb().num(1, 0).num(2, 0);
        Pb launcher = new Pb().sub(3, new Pb().sub(2, new Pb().sub(2, config)));
        return packet(1, 0x92, 156, 2, 4, launcher);
    }

    public List<byte[]> heartbeat() { return send(HUB, 12, 14, new Pb().num(1, 0)); }
    public List<byte[]> keepAlive() { return send(DEVICE, 14, 13, new Pb()); }
    public List<byte[]> aiHeartbeat(int count) { return send(AI, 9, 11, new Pb().num(1, count)); }
    public List<byte[]> enter() { return send(AI, 1, 3, new Pb().num(1, 2)); }
    public List<byte[]> exit() { return send(AI, 1, 3, new Pb().num(1, 3)); }
    public List<byte[]> ask(String text) { return send(AI, 3, 5, new Pb().bytes(4, text.getBytes(UTF_8))); }
    public List<byte[]> analyse() { return send(AI, 4, 6, new Pb()); }

    public List<byte[]> reply(String chunk, boolean last) {
        byte[] data = chunk.getBytes(UTF_8);
        if (data.length > 512) throw new IllegalArgumentException("Use chunks() first");
        Pb reply = new Pb().bytes(4, data);
        if (last) reply.num(6, 1);
        return send(AI, 5, 7, reply);
    }

    /** Logical answer chunks, independent of ATT fragmentation. Include an empty final answer. */
    public static List<String> chunks(String text) {
        if (text.length() <= 512 / 3) return Collections.singletonList(text);
        List<String> parts = new ArrayList<>();
        int start = 0, bytes = 0;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            int size = cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4;
            if (bytes + size > 512) {
                parts.add(text.substring(start, i));
                start = i;
                bytes = 0;
            }
            bytes += size;
            i += Character.charCount(cp);
        }
        parts.add(text.substring(start));
        return parts;
    }

    /** Replace the entire built-in launcher list, never names, icons or plugins. */
    public List<byte[]> menu(int... ids) {
        if (ids.length < 5 || ids.length > 9) throw new IllegalArgumentException("Choose 5–9 apps");
        Pb items = new Pb().num(1, ids.length);
        for (int i = 0; i < ids.length; i++) {
            switch (ids[i]) {
                case 1, 4, 5, 6, 7, 8, 11, 48, 266 -> { }
                default -> throw new IllegalArgumentException("Unknown menu id");
            }
            for (int j = 0; j < i; j++) {
                if (ids[i] == ids[j]) throw new IllegalArgumentException("Duplicate menu id");
            }
            items.sub(2, new Pb().num(1, 0).num(4, ids[i]));
        }
        return send(MENU, 0, 3, items);
    }

    List<byte[]> extra(int sid, int cmd, int field, byte[] body) {
        if (body.length > 4096) throw new IllegalArgumentException("Oversize extension");
        Pb pb = new Pb();
        pb.write(body, 0, body.length);
        return send(sid, cmd, field, pb);
    }

    private List<byte[]> send(int sid, int cmd, int field, Pb body) {
        request = request == 65535 ? 1 : request + 1;
        return packet(sid, ++sequence, request, cmd, field, body);
    }

    private List<byte[]> packet(int sid, int seq, int magic, int cmd, int field, Pb body) {
        Pb envelope = new Pb().num(1, cmd).num(2, magic).sub(field, body);
        lastMagic = magic;
        return frames.encode(sid, sid == DEVICE ? 0 : 0x20, seq, envelope.toByteArray());
    }

    /** Input: one control notification from the right arm. Null = partial or invalid. */
    public Event receive(byte[] frame) { return frames.receive(frame); }

    public static final class Event {
        public final int sid, flag, cmd, magic, value, error;
        private final boolean authOk;

        Event(int sid, int flag, int cmd, int magic, int value, int error, boolean authOk) {
            this.sid = sid;
            this.flag = flag;
            this.cmd = cmd;
            this.magic = magic;
            this.value = value;
            this.error = error;
            this.authOk = authOk;
        }

        private boolean ai(int command, int status) {
            return sid == AI && cmd == command && value == status && error == 0;
        }
        public boolean authOk() { return authOk; }
        public boolean wake() { return ai(1, 1); }
        public boolean exit() { return ai(1, 3); }
        public boolean vadEnd() { return ai(2, 2); }
        public boolean vadTimeout() { return ai(2, 3); }
        public boolean complete() { return ai(8, 2); }
    }

    static final class Pb extends ByteArrayOutputStream {
        private void varint(int n) {
            while ((n & ~127) != 0) {
                write(128 | (n & 127));
                n >>>= 7;
            }
            write(n);
        }
        Pb num(int field, int value) {
            varint(field << 3);
            varint(value);
            return this;
        }
        Pb sub(int field, Pb child) { return blob(field, child.buf, child.count); }
        Pb bytes(int field, byte[] data) { return blob(field, data, data.length); }
        private Pb blob(int field, byte[] data, int length) {
            varint((field << 3) | 2);
            varint(length);
            write(data, 0, length);
            return this;
        }
    }
}
