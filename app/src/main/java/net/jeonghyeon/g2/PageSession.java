package net.jeonghyeon.g2;

import java.util.List;
import java.util.function.Predicate;
import static java.nio.charset.StandardCharsets.UTF_8;
import net.jeonghyeon.g2.G2Protocol.Pb;

/** Right-temple EvenHub, single writer on the BLE looper. Cache describes enqueue, not display. */
final class PageSession {
    private static final byte[] NAME = "dashboard".getBytes(UTF_8);
    private static final int SID = 0xe0;
    private String queued;
    private boolean closed;

    void reset() { queued = null; closed = false; }
    boolean closed() { return closed; }

    boolean show(String text, G2Protocol p, Predicate<List<byte[]>> queue) {
        if (closed || text == null || text.length() > PageDeck.MAX_BYTES || text.isBlank()) return false;
        if (text.equals(queued)) return true;
        byte[] data = text.getBytes(UTF_8);
        if (data.length > PageDeck.MAX_BYTES) return false;
        List<byte[]> frames;
        if (queued == null) {
            Pb box = new Pb().num(1,0).num(2,0).num(3,576).num(4,288)
                    .num(9,1).bytes(10,NAME).num(11,1).bytes(12,data);
            Pb page = new Pb().num(1,1).sub(3,box).num(5,10000);
            frames = p.extra(SID,0,3,page.toByteArray());
        } else {
            Pb upgrade = new Pb().num(1,1).bytes(2,NAME).num(3,0).num(4,data.length).bytes(5,data);
            frames = p.extra(SID,5,9,upgrade.toByteArray());
        }
        if (!queue.test(frames)) return false;
        queued = text;
        return true;
    }

    boolean close(G2Protocol p, Predicate<List<byte[]>> queue) {
        if (closed || queued == null) return true;
        if (!queue.test(p.extra(SID,9,11,new Pb().num(1,0).toByteArray()))) return false;
        queued = null;
        closed = true;
        return true;
    }
}
