package net.jeonghyeon.g2;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** AA framing, including the little-endian CCITT-FALSE trailer on the complete payload. */
final class G2Frames {
    private final int capacity;
    private final LinkedHashMap<Integer, Partial> pending = new LinkedHashMap<>();

    G2Frames(int mtu) {
        if (mtu < 23) throw new IllegalArgumentException("Invalid ATT MTU");
        capacity = Math.min(232, mtu - 3 - 8);
    }

    List<byte[]> encode(int sid, int flag, int seq, byte[] payload) {
        if (payload.length > 255 * capacity - 2) throw new IllegalArgumentException("Too many frames");
        int size = payload.length + 2;
        int total = (size + capacity - 1) / capacity;
        int checksum = crc(payload, 0, payload.length);
        List<byte[]> out = new ArrayList<>(total);
        for (int offset = 0; offset < size; offset += capacity) {
            int n = Math.min(capacity, size - offset);
            byte[] packet = new byte[8 + n];
            packet[0] = (byte) 0xaa;
            packet[1] = 0x21;
            packet[2] = (byte) seq;
            packet[3] = (byte) n;
            packet[4] = (byte) total;
            packet[5] = (byte) (out.size() + 1);
            packet[6] = (byte) sid;
            packet[7] = (byte) flag;
            int copied = Math.max(0, Math.min(n, payload.length - offset));
            if (copied > 0) System.arraycopy(payload, offset, packet, 8, copied);
            // The low and high CRC bytes can land on separate writes.
            for (int i = copied; i < n; i++) {
                packet[8 + i] = (byte) (checksum >>> (8 * (offset + i - payload.length)));
            }
            out.add(packet);
        }
        return out;
    }

    private static int crc(byte[] data, int offset, int end) {
        int c = 0xffff;
        for (int i = offset; i < end; i++) {
            c ^= (data[i] & 255) << 8;
            for (int bit = 0; bit < 8; bit++) c = (c << 1) ^ ((c & 0x8000) == 0 ? 0 : 0x1021);
        }
        return c & 0xffff;
    }

    private static final class Partial extends ByteArrayOutputStream {
        final int total, flag;
        int next = 1;
        Partial(int total, int flag) { this.total = total; this.flag = flag; }
    }

    G2Protocol.Event receive(byte[] p) {
        if (p == null || p.length <= 8 || p[0] != (byte) 0xaa || p[1] != 0x12
                || (p[3] & 255) != p.length - 8) return null;
        int sid = p[6] & 255, flag = p[7] & 255;
        int total = p[4] & 255, index = p[5] & 255;
        if (index < 1 || index > total) return null;
        int key = (sid << 8) | (p[2] & 255);
        if (total == 1) {
            if (!pending.isEmpty()) pending.remove(key);
            return decode(sid, flag, p, 8);
        }
        Partial a = pending.remove(key);
        if (index == 1) a = new Partial(total, flag);
        if (a == null || a.total != total || a.flag != flag || a.next != index
                || a.size() + p.length - 8 > 8192) return null;
        a.write(p, 8, p.length - 8);
        if (index == total) return decode(sid, flag, a.toByteArray(), 0);
        a.next++;
        if (pending.size() >= 8) pending.remove(pending.keySet().iterator().next());
        pending.put(key, a);
        return null;
    }

    private static G2Protocol.Event decode(int sid, int flag, byte[] data, int start) {
        int end = data.length - 2;
        if (end <= start || crc(data, start, end) != ((data[end] & 255) | ((data[end + 1] & 255) << 8))) {
            return null;
        }
        try {
            Fields outer = new Fields(data, start, end);
            int cmd = 0, magic = 0, field = 0;
            Fields body = null;
            while (outer.more()) {
                int tag = outer.tag();
                if (tag == 8) cmd = outer.number();
                else if (tag == 16) magic = outer.number();
                else if ((tag & 7) == 2 && tag >= 26) {
                    if (body != null) return null;
                    field = tag >>> 3;
                    body = outer.message();
                } else outer.skip(tag);
            }
            int value = 0, error = 0;
            boolean authOk = false;
            if (sid == 7 || (sid == 128 && cmd == 4) || (sid == 3 && cmd == 1)) {
                int expected = sid == 128 ? 3 : sid == 3 ? 4 : switch (cmd) {
                    case 1, 2, 3, 4, 5, 6, 7, 8, 9 -> cmd + 2;
                    case 10 -> 13;
                    case 161 -> 12;
                    default -> -1;
                };
                if (body == null || field != expected) return null;
                boolean empty = !body.more();
                while (body.more()) {
                    int tag = body.tag();
                    if (tag == 8) value = body.number();
                    else if (tag == 16) error = body.number();
                    else body.skip(tag);
                }
                if (sid == 7 && cmd == 161) error = value;
                // Plain empty AUTH ACK and unsolicited authenticated-state push differ.
                authOk = sid == 128 && error == 0 && ((flag == 0 && empty) || (flag == 1 && value == 1));
            }
            return new G2Protocol.Event(sid, flag, cmd, magic, value, error, authOk);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    /** Reads non-negative int32 fields and bounded submessages in place. */
    private static final class Fields {
        final byte[] data;
        final int end;
        int pos;
        Fields(byte[] data, int pos, int end) { this.data = data; this.pos = pos; this.end = end; }
        boolean more() { return pos < end; }
        int tag() {
            int tag = number();
            if (tag < 8) throw new IllegalArgumentException();
            return tag;
        }
        int number() {
            int result = 0;
            for (int shift = 0; shift <= 28 && more(); shift += 7) {
                int octet = data[pos++] & 255;
                if (shift == 28 && octet > 7) break;
                result |= (octet & 127) << shift;
                if (octet < 128) return result;
            }
            throw new IllegalArgumentException();
        }
        Fields message() {
            int size = number();
            advance(size);
            return new Fields(data, pos - size, pos);
        }
        void advance(int length) {
            if (length > end - pos) throw new IllegalArgumentException();
            pos += length;
        }
        void skip(int tag) {
            switch (tag & 7) {
                case 0 -> number();
                case 1 -> advance(8);
                case 2 -> advance(number());
                case 5 -> advance(4);
                default -> throw new IllegalArgumentException();
            }
        }
    }
}
