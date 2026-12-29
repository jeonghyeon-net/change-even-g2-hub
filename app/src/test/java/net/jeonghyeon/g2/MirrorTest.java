package net.jeonghyeon.g2;

import java.time.ZonedDateTime;
import java.util.HexFormat;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class MirrorTest {
    private static String hex(byte[] bytes) { return HexFormat.of().formatHex(bytes); }
    private static byte[] ack(int magic,int id,int result) {
        byte[] packet = new G2Frames(247).encode(0xc4,0,magic,new byte[]{(byte)id,(byte)result}).get(0);
        packet[1] = 0x12;
        return packet;
    }

    @Test public void referenceFileExchange() {
        byte[] bytes = MirrorPolicy.payload("com.even.sg","Even Realities","Test","Hello",1,
                // The upstream fixture's date string runs 40 minutes behind time_s (1790000000).
                ZonedDateTime.parse("2026-09-21T13:33:20-00:40"));
        assertEquals(203,bytes.length);
        assertEquals(0xac7f53f1,MirrorTransfer.checksum(bytes));
        MirrorTransfer t = new MirrorTransfer();
        String start = hex(t.begin(16,bytes).get(0));
        assertTrue(start.startsWith("aa21105f0101c4000001000000cb000000f1537f"));
        assertTrue(start.endsWith("1b0d"));
        List<byte[]> contents = t.ack(ack(16,0,0));
        assertEquals(2,contents.size());
        assertEquals("aa2111030101c40001d1f1",hex(contents.get(0)));
        assertTrue(hex(contents.get(1)).startsWith("aa2111cd0101c500"));
        assertTrue(hex(contents.get(1)).endsWith("f322"));
        assertEquals("aa2112030101c40002b2c1",hex(t.ack(ack(17,1,0)).get(0)));
        assertTrue(t.ack(ack(18,2,0)).isEmpty());
        assertFalse(t.busy());
    }
    @Test public void abortOnRejectionNoReplay() {
        MirrorTransfer t = new MirrorTransfer();
        assertThrows(IllegalArgumentException.class,()->t.begin(0,new byte[4097]));
        t.begin(255,new byte[4]);
        assertNull(t.ack(ack(0,0,0)));
        assertNull(t.ack(ack(255,1,0)));
        byte[] corrupted = ack(255,0,0); corrupted[10]++;
        assertNull(t.ack(corrupted));
        assertEquals(2,t.ack(ack(255,0,0)).size());
        assertTrue(t.ack(ack(0,1,2)).isEmpty());
        assertFalse(t.busy());
        assertNull(t.ack(ack(0,1,0)));
    }
    @Test public void fragmentationBoundaries() {
        MirrorTransfer t = new MirrorTransfer();
        for (int n : new int[]{230,231,232,233,463,464,465,4096}) {
            List<byte[]> data = t.data(1,new byte[n]);
            assertEquals((n+233)/232,data.size());
            assertEquals(n+2,data.stream().mapToInt(p->p.length-8).sum());
            assertTrue(data.stream().allMatch(p->p.length<=240 && p.length>=10 && (p[3]&255)==p.length-8));
        }
    }
    @Test public void explicitExactOrdinaryAndNavigation() {
        assertFalse(MirrorPolicy.allowed("","com.nav",false,false,false));
        assertFalse(MirrorPolicy.allowed("com.nav","com.nav.attacker",false,false,false));
        assertFalse(MirrorPolicy.allowed("com.nav","com.nav",true,true,false));
        assertFalse(MirrorPolicy.allowed("com.nav","com.nav",true,false,true));
        assertTrue(MirrorPolicy.allowed("com.chat\ncom.nav","com.nav",true,true,true));
        assertTrue(MirrorPolicy.allowed("com.chat\ncom.nav","com.chat",false,false,false));
    }
    @Test public void privacyThrottleAndSanitization() {
        MirrorPolicy p = new MirrorPolicy();
        assertFalse(p.accept("pkg","인증","",100));
        assertFalse(p.accept("pkg","","123456",100));
        assertTrue(p.accept("pkg","한글","",100));
        assertFalse(p.accept("pkg","한글","",2000));
        assertTrue(p.accept("pkg","변경됨","",2500));
        assertFalse(p.accept("pkg","다른 내용","",2600));
        assertEquals("🐳 한국",MirrorPolicy.clean("🐳\n한\u202e국",9));
    }
}
