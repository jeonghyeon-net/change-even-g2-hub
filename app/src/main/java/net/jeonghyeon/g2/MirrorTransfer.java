package net.jeonghyeon.g2;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Single notification (one block), never an OTA or whitelist file. Abort instead of replaying stale directions. */
final class MirrorTransfer {
    private final G2Frames codec = new G2Frames(247);
    private int seq, phase = -1;
    private byte[] json;

    static int checksum(byte[] bytes) {
        int crc = 0;
        for (byte b : bytes) {
            crc ^= b << 24;
            for (int i = 0; i < 8; i++) crc = (crc << 1) ^ (crc < 0 ? 0x1edc6f41 : 0);
        }
        return crc;
    }

    boolean busy() { return phase >= 0; }
    void reset() { json = null; phase = -1; }
    List<byte[]> begin(int sequence, byte[] data) {
        if (busy() || data.length == 0 || data.length > 4096) throw new IllegalArgumentException();
        seq = sequence & 255;
        phase = 0;
        json = data;
        byte[] meta = ByteBuffer.allocate(93).order(ByteOrder.LITTLE_ENDIAN).put((byte)0)
                .putInt(1).putInt(data.length).putInt(checksum(data))
                .put("user/notify_whitelist.json".getBytes(StandardCharsets.US_ASCII)).array();
        return codec.encode(0xc4,0,seq,meta);
    }

    // null = ignore; empty = completed or rejected. Require matching magic and command.
    List<byte[]> ack(byte[] packet) {
        if (!busy() || packet.length != 12 || packet[0] != (byte)0xaa || packet[1] != 0x12
                || (packet[2]&255) != seq || packet[3]!=4 || packet[4]!=1 || packet[5]!=1
                || (packet[6] != (byte)0xc4 && packet[6] != (byte)0xc5) || packet[8]!=phase) return null;
        byte[] check = codec.encode(0xc4,0,seq,new byte[]{packet[8],packet[9]}).get(0);
        if (check[10]!=packet[10] || check[11]!=packet[11]) return null;
        if (packet[9]!=0 || phase==2) { reset(); return List.of(); }
        seq = (seq + 1) & 255;
        if (++phase == 2) return codec.encode(0xc4,0,seq,new byte[]{2});
        List<byte[]> frames = new ArrayList<>(codec.encode(0xc4,0,seq,new byte[]{1}));
        frames.addAll(data(seq,json));
        return frames;
    }

    List<byte[]> data(int magic, byte[] bytes) {
        List<byte[]> packets = codec.encode(0xc5,0,magic,bytes);
        // Unlike the control-channel codec, EFS must not split the two CRC bytes.
        if (bytes.length%232 == 231) {
            int last = packets.size()-1;
            byte[] a = packets.get(last-1), b = packets.get(last);
            byte[] shortPacket = java.util.Arrays.copyOf(a,239);
            byte[] tail = java.util.Arrays.copyOf(b,10);
            shortPacket[3]=(byte)231;
            tail[3]=2; tail[8]=a[239]; tail[9]=b[8];
            packets.set(last-1,shortPacket); packets.set(last,tail);
        }
        return packets;
    }
}
