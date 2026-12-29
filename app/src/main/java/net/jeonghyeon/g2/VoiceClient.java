package net.jeonghyeon.g2;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Call;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;
import okio.BufferedSource;

/** One worker per utterance. cancel() may be called from any thread. */
public final class VoiceClient {
    private static final String NDJSON = "application/x-ndjson";
    private static final int MAX_RESPONSE = 64 * 1024;
    private static final Pattern SEPARATORS = Pattern.compile("[\\p{Z}\\s.,!?。！？]+");
    private static final String BREAK = "[\\p{Z}\\s:：.,!?，。！？]";
    private static final Pattern CAPTION = Pattern.compile("^(?:받아\\s*쓰기|자막)(?:" + BREAK + "+|$)");
    private static final String TRANSLATE = "(영어|일본어|중국어|한국어|프랑스어|독일어|스페인어|베트남어|태국어|러시아어)"
            + "\\s*(?:로\\s*)?번역(?:해(?:\\s*(?:줘요?|주세요))?)?";
    private static final Pattern PREFIX = Pattern.compile("^" + TRANSLATE + "(?:" + BREAK + "+|$)");
    private static final Pattern SUFFIX = Pattern.compile("[\\p{Z}\\s]" + TRANSLATE + BREAK + "*$");
    private static final Pattern AUTO_STT = Pattern.compile("(?m)^\\h*@stt\\h*=\\h*auto\\h*$");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("a h시 m분", Locale.KOREAN);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN);

    // Lazy, shared connection pool. A text shortcut need not start an HTTP client.
    private static final class Pool {
        static final OkHttpClient HTTP = new OkHttpClient.Builder()
                .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
                .connectTimeout(5, TimeUnit.SECONDS).writeTimeout(10, TimeUnit.SECONDS)
                .readTimeout(40, TimeUnit.SECONDS).build();
    }

    private final String sttUrl, sttKey, sttModel, whaleUrl, whaleKey, shortcuts;
    private final Call.Factory transport;
    private volatile boolean cancelled;
    private volatile Call active;

    public VoiceClient(String sttUrl, String sttKey, String sttModel, String whaleUrl,
                       String whaleKey, String shortcuts) {
        this(sttUrl, sttKey, sttModel, whaleUrl, whaleKey, shortcuts, r -> Pool.HTTP.newCall(r));
    }

    VoiceClient(String sttUrl, String sttKey, String sttModel, String whaleUrl,
                String whaleKey, String shortcuts, Call.Factory transport) {
        this.sttUrl = sttUrl;
        this.sttKey = sttKey;
        this.sttModel = sttModel;
        this.whaleUrl = whaleUrl;
        this.whaleKey = whaleKey;
        this.shortcuts = shortcuts;
        this.transport = transport;
    }

    public void cancel() {
        cancelled = true;
        Call call = active;
        if (call != null) call.cancel();
    }

    private void checkActive() throws InterruptedIOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("취소됨");
    }

    public static String normalize(String text) {
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        return SEPARATORS.matcher(nfc).replaceAll("");
    }

    public static String shortcut(String text, String shortcuts) {
        String key = normalize(text);
        if (key.isEmpty() || shortcuts == null || shortcuts.isEmpty()) return null;
        for (String line : shortcuts.split("\n")) {
            int at = line.indexOf('=');
            if (at > 0 && !line.substring(0, at).trim().equals("@stt") && key.equals(normalize(line.substring(0, at)))) {
                String result = line.substring(at + 1).trim();
                if (!result.isEmpty()) return result;
            }
        }
        return null;
    }

    public String answer(String text) throws IOException { return answer(text, null); }

    /** Local answers bypass Whale. A remote response may emit deltas before returning full text. */
    public String answer(String text, Consumer<String> onDelta) throws IOException {
        checkActive();
        if (text.length() > 4096 || text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 4096)
            throw new IOException("질문이 너무 길어요");
        String local = shortcut(text, shortcuts);
        if (local != null) return local;
        text = Normalizer.normalize(text.trim(), Normalizer.Form.NFC);
        Matcher caption = CAPTION.matcher(text);
        if (caption.find()) {
            String content = text.substring(caption.end()).trim();
            return content.isEmpty() ? "받아쓰기 뒤에 같은 발화로 내용을 말해 주세요." : content;
        }
        switch (normalize(text)) {
            case "": throw new IOException("질문이 비어 있어요");
            case "몇시야": case "지금몇시야": case "지금몇시예요": case "시간알려줘": case "현재시간":
                return CLOCK.format(LocalDateTime.now());
            case "오늘날짜": case "오늘며칠이야": case "오늘무슨요일이야": case "오늘날짜알려줘":
                return DATE.format(LocalDateTime.now());
            default:
                Matcher command = PREFIX.matcher(text);
                boolean prefix = command.find();
                String option = "";
                if (prefix || (command = SUFFIX.matcher(text)).find()) {
                    String target = switch (command.group(1)) {
                        case "영어" -> "en";
                        case "일본어" -> "ja";
                        case "중국어" -> "zh";
                        case "한국어" -> "ko";
                        case "프랑스어" -> "fr";
                        case "독일어" -> "de";
                        case "스페인어" -> "es";
                        case "베트남어" -> "vi";
                        case "태국어" -> "th";
                        case "러시아어" -> "ru";
                        default -> throw new IOException("지원하지 않는 번역 언어예요");
                    };
                    text = (prefix ? text.substring(command.end()) : text.substring(0,command.start())).trim();
                    if (text.isEmpty()) return "번역할 문장을 같은 발화로 말해 주세요.";
                    option = ",\"translate\":" + JSONObject.quote(target);
                }
                String json = "{\"text\":" + JSONObject.quote(text) + option + "}";
                RequestBody body = RequestBody.create(json, MediaType.get("application/json"));
                return post(whaleUrl, whaleKey, body, false, onDelta);
        }
    }

    /** Little-endian, signed mono PCM16 at 16 kHz. Caller owns the array until return. */
    public String transcribe(byte[] pcm) throws IOException {
        checkActive();
        if (pcm.length == 0 || (pcm.length & 1) != 0 || pcm.length > 32000 * 60)
            throw new IOException("PCM 길이를 확인하세요");
        if (sttModel == null || sttModel.trim().isEmpty()) throw new IOException("STT 모델이 필요해요");
        MultipartBody.Builder form = new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", sttModel.trim());
        if (shortcuts == null || !AUTO_STT.matcher(shortcuts).find()) form.addFormDataPart("language", "ko");
        MultipartBody body = form
                .addFormDataPart("response_format", "json")
                .addFormDataPart("file", "voice.wav", new RequestBody() {
                    @Override public MediaType contentType() { return MediaType.get("audio/wav"); }
                    @Override public long contentLength() { return 44L + pcm.length; }
                    @Override public void writeTo(BufferedSink out) throws IOException {
                        // Stream directly into OkHttp. No temporary recording or second PCM array.
                        out.writeUtf8("RIFF").writeIntLe(36 + pcm.length).writeUtf8("WAVEfmt ")
                                .writeIntLe(16).writeShortLe(1).writeShortLe(1).writeIntLe(16000)
                                .writeIntLe(32000).writeShortLe(2).writeShortLe(16)
                                .writeUtf8("data").writeIntLe(pcm.length).write(pcm);
                    }
                }).build();
        return post(sttUrl, sttKey, body, true, null);
    }

    private String post(String url, String key, RequestBody body, boolean stt,
                        Consumer<String> onDelta) throws IOException {
        HttpUrl endpoint = url == null ? null : HttpUrl.parse(url);
        if (endpoint == null || !endpoint.isHttps() || !endpoint.username().isEmpty()
                || !endpoint.password().isEmpty() || endpoint.fragment() != null)
            throw new IOException((stt ? "STT" : "Whale") + " HTTPS 주소를 확인하세요");
        if (key == null || !key.matches(stt ? "[!-~]{0,2048}" : "[!-~]{32,256}"))
            throw new IOException((stt ? "STT" : "Whale") + " 인증 키를 확인하세요");
        Request.Builder request = new Request.Builder().url(endpoint).post(body)
                .header("Cache-Control", "no-store").header("Accept", onDelta != null ? NDJSON : "application/json");
        if (!key.isEmpty()) request.header("Authorization", "Bearer " + key);
        Call call = transport.newCall(request.build());
        call.timeout().timeout(stt ? 20 : 42, TimeUnit.SECONDS);
        active = call;
        try {
            checkActive();
            try (Response response = call.execute()) {
                if (!response.isSuccessful() || response.body() == null)
                    throw new IOException((stt ? "STT" : "Whale") + " HTTP " + response.code());
                BufferedSource source = response.body().source();
                String value;
                if (onDelta != null && NDJSON.equals(response.header("Content-Type", "").split(";", 2)[0])) {
                    value = readStream(source, onDelta);
                } else {
                    if (source.request(MAX_RESPONSE + 1L)) throw new IOException("응답이 너무 길어요");
                    value = stringField(new JSONObject(source.readUtf8()), "text");
                }
                checkActive();
                if (value.trim().isEmpty()) throw new IOException("응답이 비어 있어요");
                // Preserve the exact streamed prefix used by the glasses' reply buffer.
                return onDelta == null ? value.trim() : value;
            }
        } catch (JSONException e) {
            // JSON exceptions sometimes include the entire server response.
            throw new IOException("잘못된 응답 형식");
        } finally {
            active = null;
        }
    }

    private static String stringField(JSONObject obj, String name) throws JSONException, IOException {
        Object value = obj.get(name);
        if (!(value instanceof String)) throw new IOException("문자열 응답이 필요해요");
        return (String) value;
    }

    private String readStream(BufferedSource source, Consumer<String> onDelta) throws IOException, JSONException {
        StringBuilder sent = new StringBuilder();
        int remaining = MAX_RESPONSE;
        while (remaining > 0) {
            checkActive();
            long bytes = source.indexOf((byte) '\n', 0L, remaining);
            if (bytes < 0) throw new IOException("응답이 너무 길거나 중단됐어요");
            String line = source.readUtf8(bytes);
            source.skip(1);
            remaining -= (int) bytes + 1;
            JSONObject obj = new JSONObject(line);
            if (obj.has("text")) {
                String full = stringField(obj, "text");
                if (obj.has("delta") || !full.startsWith(sent.toString())) throw new IOException("응답 불일치");
                checkActive();
                if (full.length() > sent.length()) onDelta.accept(full.substring(sent.length()));
                return full;
            }
            String delta = stringField(obj, "delta");
            sent.append(delta);
            checkActive();
            if (!delta.isEmpty()) onDelta.accept(delta);
        }
        throw new IOException("응답이 너무 길어요");
    }
}
