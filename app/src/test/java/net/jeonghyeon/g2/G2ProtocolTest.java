package net.jeonghyeon.g2;

import org.junit.Test;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class G2ProtocolTest {
    private final G2Protocol p = new G2Protocol();
    private static byte[] hex(String text) { return HexFormat.of().parseHex(text); }
    private static byte[] incoming(byte[] packet) {
        byte[] copy = packet.clone();
        copy[1] = 0x12;
        return copy;
    }
    private static byte[] ai(String payload) {
        return incoming(new G2Frames(247).encode(7, 1, 1, hex(payload)).get(0));
    }
    private static String payload(List<byte[]> packets) {
        assertEquals(1, packets.size());
        byte[] p = packets.get(0);
        return HexFormat.of().formatHex(p, 8, p.length - 2);
    }

    @Test public void sessionVectors() {
        assertArrayEquals(hex("aa21010c01018000080410011a0408011004cc56"), p.auth().get(0));
        assertEquals(2, p.auth().get(0)[2]);
        assertArrayEquals(hex("aa219213010101200802109c01220a1a081206120408001000a142"), p.prelude().get(0));
        assertArrayEquals(hex("aa210b0a0101e020080c1065720208005415"), p.heartbeat().get(0));
        assertArrayEquals(hex("aa210b0801018000080e10656a002743"), new G2Protocol().keepAlive().get(0));
        assertTrue(p.receive(hex("aa12010801018000080410011a007b4a")).authOk());
        // Authenticated-state notification from even-g2-protocol test_g2_device_settings.py.
        assertTrue(p.receive(hex("aa12520a01018001080410521a020801f321")).authOk());
        assertFalse(p.receive(incoming(p.auth().get(0))).authOk());
    }

    @Test public void nativeVoiceVectors() {
        G2Protocol.Event wake = p.receive(hex("aa12140a01010701080110141a020801b984"));
        assertTrue(wake.wake());
        assertEquals(20, wake.magic);
        assertArrayEquals(hex("aa210b0a01010720080110651a0208020d03"), p.enter().get(0));
        assertEquals("080910665a020801", payload(p.aiHeartbeat(1)));
        assertEquals("080310672a052203eab3a0", payload(p.ask("고")));
        assertEquals("080410683200", payload(p.analyse()));
        assertEquals("080510693a03220141", payload(p.reply("A", false)));
        assertEquals("0805106a3a052201423001", payload(p.reply("B", true)));
        assertEquals("0801106b1a020803", payload(p.exit()));
        assertTrue(p.receive(ai("0802100122020802")).vadEnd());
        assertTrue(p.receive(ai("0802100122020803")).vadTimeout());
        assertTrue(p.receive(ai("0808100152020802")).complete());
        assertTrue(p.receive(ai("080110011a020803")).exit());
        assertFalse(p.receive(ai("080110141a0408011001")).wake());
        assertEquals(4, p.receive(ai("08a101100162020804")).error);
    }

    @Test public void menuValidationAndAck() {
        assertEquals("080010651a21080512040800200112040800200412040800200512040800200712050800208a02",
                payload(p.menu(1, 4, 5, 7, 266)));
        byte[] ack = incoming(new G2Frames(247).encode(3, 0, 0, hex("080110652200")).get(0));
        assertEquals(p.lastMagic(), p.receive(ack).magic);
        assertEquals(0, p.receive(ack).value);
        assertThrows(IllegalArgumentException.class, () -> p.menu(1, 4, 5, 7, 7));
        assertThrows(IllegalArgumentException.class, () -> p.menu(1, 4, 5, 7, 224));
        assertThrows(IllegalArgumentException.class, () -> p.menu(1, 4, 5, 7));
    }

    @Test public void unicodeBoundaries() {
        String text = "뭐".repeat(170) + "🐳".repeat(128) + "안녕";
        List<String> parts = G2Protocol.chunks(text);
        assertEquals(List.of("뭐".repeat(170), "🐳".repeat(128), "안녕"), parts);
        assertEquals(text, String.join("", parts));
        for (String part : parts) assertTrue(part.getBytes(UTF_8).length <= 512);
        assertEquals(List.of(""), G2Protocol.chunks(""));
        assertThrows(IllegalArgumentException.class, () -> p.reply(text, true));
    }

    @Test public void smallMtuCanSplitCrc() {
        G2Protocol small = new G2Protocol(23);
        List<byte[]> packets = small.ask("ABC");
        assertEquals(2, packets.size());
        assertEquals(20, packets.get(0).length);
        assertEquals(9, packets.get(1).length);
        assertNull(p.receive(incoming(packets.get(0))));
        assertEquals(3, p.receive(incoming(packets.get(1))).cmd);
        assertThrows(IllegalArgumentException.class, () -> small.ask("X".repeat(3100)));
    }

    @Test public void fragmentsMustStayInOrderWithinEachMessage() {
        List<byte[]> a = p.reply("a".repeat(512), false);
        List<byte[]> b = p.reply("b".repeat(512), true);
        assertEquals(3, a.size());
        assertEquals(240, a.get(0).length);
        assertNull(p.receive(incoming(a.get(0))));
        assertNull(p.receive(incoming(b.get(0))));
        assertNull(p.receive(incoming(a.get(2))));
        assertNull(p.receive(incoming(a.get(1))));
        assertNull(p.receive(incoming(a.get(2))));
        assertNull(p.receive(incoming(b.get(1))));
        assertEquals(102, p.receive(incoming(b.get(2))).magic);
    }

    @Test public void invalidInputCannotTriggerWake() {
        byte[] wake = ai("080110141a020801");
        for (int i = 0; i < wake.length; i++) assertNull(p.receive(Arrays.copyOf(wake, i)));
        wake[9] ^= 1;
        assertNull(p.receive(wake));
        assertNull(p.receive(p.enter().get(0)));
        assertNull(p.receive(ai("080110141a050801")));
        assertNull(p.receive(ai("080110141a020880")));
        assertNull(p.receive(ai("080110141a02ff01")));
        assertNull(p.receive(ai("0801101422020801")));
        assertNull(p.receive(ai("080110141a0208011a020801")));
        assertNull(p.receive(ai("080110141affffffff07")));
        assertNull(p.receive(ai("080110ffffffff0f1a020801")));
    }

    @Test public void sequenceWrapDoesNotReuseMagic() {
        for (int n = 0; n < 512; n++) {
            byte[] packet = p.keepAlive().get(0);
            assertEquals((11 + n) & 255, packet[2] & 255);
            assertEquals(101 + n, p.receive(incoming(packet)).magic);
        }
    }
}
