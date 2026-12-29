package net.jeonghyeon.g2;

/** Single handler. Reserve one code point for a real LAST packet, even across SSE boundaries. */
final class ReplyBuffer {
    private final StringBuilder text = new StringBuilder();
    private int offset;
    private boolean ended;
    void add(String delta) {
        if (ended || delta.length() > 8192 - text.length()) throw new IllegalArgumentException();
        text.append(delta);
    }
    void finish(String full) {
        if (text.length() == 0) add(full);
        else if (!full.contentEquals(text)) {
            if (offset != 0 && !full.startsWith(text.substring(0, offset))) throw new IllegalArgumentException();
            text.setLength(offset);
            add(full.substring(offset));
        }
        if (text.length() == 0) throw new IllegalArgumentException();
        ended = true;
    }
    boolean done() { return ended && offset == text.length(); }
    String next() {
        int end = offset, bytes = 0;
        while (end < text.length()) {
            int cp = text.codePointAt(end), n = Character.charCount(cp);
            if (!ended && end + n == text.length()) break;
            int size = cp < 128 ? 1 : cp < 2048 ? 2 : cp < 65536 ? 3 : 4;
            if (bytes + size > 512) break;
            bytes += size;
            end += n;
        }
        if (end == offset) return null;
        String chunk = text.substring(offset, end);
        offset = end;
        return chunk;
    }
}
