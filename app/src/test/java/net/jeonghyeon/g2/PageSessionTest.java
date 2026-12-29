package net.jeonghyeon.g2;

import org.junit.Test;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Predicate;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class PageSessionTest {
    private final G2Protocol p = new G2Protocol();
    private final PageSession pages = new PageSession();
    private final List<byte[]> sent = new ArrayList<>();
    private final Predicate<List<byte[]>> queue = sent::addAll;

    @Test public void referenceFramesAndDuplicateSuppression() {
        // widgets/evenhub.py @ f352806: create_input_page(101), dashboard_text_upgrade(102),
        // wrap_even_hub(9,103,11,encode_varint_field(1,0)), framed with seq 11–13.
        assertTrue(pages.show("안녕",p,queue));
        for (int i=0; i<10000; ++i) assertTrue(pages.show("안녕",p,queue));
        assertEquals(1,sent.size());
        assertTrue(pages.show("🐋",p,queue));
        assertTrue(pages.close(p,queue));
        assertTrue(pages.close(p,queue));
        assertFalse(pages.show("새 화면",p,queue));
        assertEquals(3,sent.size());
        assertEquals("aa210b300101e020080010651a2808011a210800100018c00420a0024801520964617368626f61726458016206ec9588eb859528904ea6f1",HexFormat.of().formatHex(sent.get(0)));
        assertEquals("aa210c1f0101e020080510664a170801120964617368626f617264180020042a04f09f908b7f40",HexFormat.of().formatHex(sent.get(1)));
        assertEquals("aa210d0a0101e020080910675a020800fd9a",HexFormat.of().formatHex(sent.get(2)));
    }

    @Test public void queueRejectionRetryAndReconnect() {
        assertFalse(pages.show("글",p,x -> false));
        assertTrue(pages.show("글",p,queue));
        assertEquals(0,sent.get(0)[9]);
        assertFalse(pages.show("다음",p,x -> false));
        assertTrue(pages.show("다음",p,queue));
        assertEquals(5,sent.get(1)[9]);
        assertFalse(pages.close(p,x -> false));
        assertFalse(pages.closed());
        assertTrue(pages.close(p,queue));
        assertTrue(pages.closed());
        pages.reset();
        assertFalse(pages.closed());
        assertTrue(pages.show("다음",p,queue));
        assertEquals(0,sent.get(3)[9]);
    }

    @Test public void pageLimitsAndRoundTrip() {
        String original = "🐳발표ab".repeat(2600);
        StringBuilder back = new StringBuilder();
        for (String page:PageDeck.split(original)) {
            assertTrue(page.split("\n").length<=6);
            assertTrue(page.getBytes(UTF_8).length<=PageDeck.MAX_BYTES);
            back.append(new String(page.getBytes(UTF_8),UTF_8).replace("\n",""));
        }
        assertEquals(original,back.toString());
        assertEquals(List.of("a\nb\nc\nd\ne\nf","g"),PageDeck.split("a\rb\nc\nd\ne\nf\r\ng"));
        assertTrue(PageDeck.split("\t\n ").isEmpty());
        assertThrows(IllegalArgumentException.class,() -> PageDeck.split("x".repeat(PageDeck.MAX_CHARS+1)));
    }

    @Test public void worstCaseKoreanAndEmojiFitSmallMtu() {
        G2Protocol narrow = new G2Protocol(208);
        assertFalse(pages.show("  ",narrow,queue));
        assertFalse(pages.show("가".repeat(130),narrow,queue));
        String first = PageDeck.split("🐋".repeat(97)).get(0);
        assertEquals(PageDeck.MAX_BYTES,first.getBytes(UTF_8).length);
        assertTrue(pages.show(first,narrow,queue));
        assertEquals(3,sent.size());
        for (byte[] f:sent) assertTrue(f.length<=205);
    }

    @Test public void voiceCardNames() {
        assertEquals("오늘회의",PageDeck.voiceKey(" 카드 오늘 회의!"));
        assertEquals("abc",PageDeck.voiceKey("카드 ABC"));
        assertNull(PageDeck.voiceKey("회의 카드"));
        assertNull(PageDeck.voiceKey("카드"));
    }
}
