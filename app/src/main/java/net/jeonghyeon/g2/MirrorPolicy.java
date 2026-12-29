package net.jeonghyeon.g2;

import java.nio.charset.StandardCharsets;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;
import org.json.JSONObject;

final class MirrorPolicy {
    private static final Pattern CODE = Pattern.compile("(?i)인증|일회용|비밀번호|보안코드|verification|one.time|passcode|otp|\\p{Nd}{4,8}");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT);
    private long last = -60000;
    private int previous;

    static boolean allowed(String packages, String app, boolean ongoing, boolean nav, boolean directions) {
        if (app.isEmpty() || ongoing != nav || (nav && !directions)) return false;
        for (String name : packages.split("[\\s,]+")) if (app.equals(name)) return true;
        return false;
    }

    static String clean(CharSequence raw, int limit) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder(limit);
        for (int i = 0; i < raw.length() && i < limit;) {
            int c = Character.codePointAt(raw,i);
            i += Character.charCount(c);
            if (Character.isISOControl(c)) out.append(' ');
            else if (Character.getType(c) != Character.FORMAT && Character.getType(c) != Character.SURROGATE)
                out.appendCodePoint(c);
        }
        return out.toString().trim();
    }

    boolean accept(String app, String title, String text, long elapsed) {
        if ((title.isEmpty() && text.isEmpty()) || elapsed-last < 1200 || CODE.matcher(title+" "+text).find()) return false;
        int signature = java.util.Objects.hash(app,title,text);
        if (signature == previous && elapsed-last < 60000) return false;
        previous = signature;
        last = elapsed;
        return true;
    }

    static byte[] payload(String app, String label, String title, String text, long id, ZonedDateTime time) {
        String json = "{\"android_notification\":{\"msg_id\":" + (id & 0x7fffffffL)
                + ",\"action\":0,\"app_identifier\":" + JSONObject.quote(app)
                + ",\"title\":" + JSONObject.quote(title) + ",\"subtitle\":\"\",\"message\":" + JSONObject.quote(text)
                + ",\"time_s\":" + time.toEpochSecond() + ",\"date\":\"" + DATE.format(time)
                + "\",\"display_name\":" + JSONObject.quote(label) + "}}";
        return json.getBytes(StandardCharsets.UTF_8);
    }
}
