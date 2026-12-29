package net.jeonghyeon.g2;

import org.junit.Test;
import static org.junit.Assert.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class ReplyBufferTest {
    @Test public void streamingEveryUtf16Boundary() {
        String original = "고래🐳abc 🐚".repeat(420);
        ReplyBuffer b = new ReplyBuffer();
        StringBuilder seen = new StringBuilder();
        for (int i=0; i<original.length(); ++i) {
            b.add(original.substring(i,i+1));
            if (i%389 == 0) drain(b,seen);
            assertFalse(b.done());
        }
        drain(b,seen);
        assertTrue(seen.length()<original.length());
        b.finish(original);
        drain(b,seen);
        assertTrue(b.done());
        assertEquals(original,seen.toString());
    }
    private void drain(ReplyBuffer b,StringBuilder seen) {
        String part;
        while ((part=b.next())!=null) {
            assertTrue(part.getBytes(UTF_8).length<=512);
            assertEquals(part,new String(part.getBytes(UTF_8),UTF_8));
            seen.append(part);
        }
    }
    @Test public void singleAndBounded() {
        ReplyBuffer b=new ReplyBuffer();
        b.add("🐋"); assertNull(b.next()); b.finish("🐋");
        assertEquals("🐋", b.next()); assertTrue(b.done());
        assertThrows(IllegalArgumentException.class,()->b.add("more"));
        assertThrows(IllegalArgumentException.class,()->new ReplyBuffer().finish("x".repeat(8193)));
    }
}
