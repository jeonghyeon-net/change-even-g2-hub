package net.jeonghyeon.g2;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/** Preview layout, not actual firmware font metrics. Preserve Unicode code points. */
final class PageDeck {
    static final int MAX_CHARS = 16000, MAX_BYTES = 389;
    private static final int COLUMNS = 32, ROWS = 6;

    static String voiceKey(String command) {
        String key = VoiceClient.normalize(command);
        if (!key.startsWith("카드") || key.length() == 2) return null;
        return key.substring(2);
    }

    static List<String> split(String raw) {
        if (raw.length() > MAX_CHARS) throw new IllegalArgumentException("대본 길이 초과");
        String normalized = Normalizer.normalize(raw.replace("\r\n","\n").replace('\r','\n')
                .replace('\t',' '),Normalizer.Form.NFC);
        List<String> pages = new ArrayList<>();
        StringBuilder page = new StringBuilder();
        int row = 1, col = 0;
        for (int i = 0; i < normalized.length();) {
            int cp = normalized.codePointAt(i);
            i += Character.charCount(cp);
            boolean newline = cp == '\n';
            int cells = cp < 128 ? 1 : 2;
            if (newline || col + cells > COLUMNS) {
                if (++row > ROWS) {
                    flush(pages,page);
                    row = 1;
                } else page.append('\n');
                col = 0;
                if (newline) continue;
            }
            page.appendCodePoint(cp);
            col += cells;
        }
        flush(pages,page);
        return pages;
    }

    private static void flush(List<String> pages, StringBuilder page) {
        String s = page.toString().trim();
        if (!s.isEmpty()) pages.add(s);
        page.setLength(0);
    }
}
