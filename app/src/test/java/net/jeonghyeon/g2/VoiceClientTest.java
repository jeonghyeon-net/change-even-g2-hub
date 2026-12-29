package net.jeonghyeon.g2;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.Test;
import static org.junit.Assert.*;

import okhttp3.Interceptor;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

public class VoiceClientTest {
    private static final String KEY = "a".repeat(32);
    private static VoiceClient client(Interceptor fake) {
        return new VoiceClient("https://stt.invalid/transcribe", "stt", "whisper-1",
                "https://whale.invalid/ask", KEY, "내 메모 = 병원 예약\n내 지도=app:example.maps",
                new OkHttpClient.Builder().addInterceptor(fake).build());
    }
    private static Response reply(Interceptor.Chain c, String body) {
        return new Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").header("Content-Type", c.request().header("Accept"))
                .body(ResponseBody.create(body, null)).build();
    }

    @Test public void localKoreanDoesNotContactWhale() throws Exception {
        VoiceClient c = client(r -> { throw new AssertionError(); });
        assertEquals("병원 예약", c.answer("내메모?"));
        assertEquals("app:example.maps", c.answer("내 지도!"));
        assertTrue(c.answer("지금 몇 시야?").contains("시"));
        assertTrue(c.answer("오늘 무슨 요일이야").contains("요일"));
        assertNull(VoiceClient.shortcut("내 지도 열지 마", "내 지도=app:example.maps"));
    }

    @Test public void wavAndSttAuth() throws Exception {
        byte[] pcm = {1, 2, 3, 4};
        VoiceClient c = client(chain -> {
            assertEquals("Bearer stt", chain.request().header("Authorization"));
            MultipartBody m = (MultipartBody) chain.request().body();
            Buffer b = new Buffer();
            m.part(3).body().writeTo(b);
            assertEquals(48, b.size());
            assertEquals("RIFF", b.readUtf8(4));
            assertEquals(40, b.readIntLe());
            assertEquals("WAVEfmt ", b.readUtf8(8));
            assertEquals(16, b.readIntLe());
            assertEquals(1, b.readShortLe());
            assertEquals(1, b.readShortLe());
            assertEquals(16000, b.readIntLe());
            assertEquals(32000, b.readIntLe());
            assertEquals(2, b.readShortLe());
            assertEquals(16, b.readShortLe());
            assertEquals("data", b.readUtf8(4));
            assertEquals(pcm.length, b.readIntLe());
            assertArrayEquals(pcm, b.readByteArray());
            return reply(chain, "{\"text\":\"  지금 몇 시야?  \"}");
        });
        assertEquals("지금 몇 시야?", c.transcribe(pcm));
        assertThrows(IOException.class, () -> c.transcribe(new byte[3]));
        assertThrows(IOException.class, () -> c.transcribe(new byte[0]));
    }

    @Test public void streamsKoreanWithNoDuplicateEnd() throws Exception {
        VoiceClient c = client(chain -> {
            assertEquals("Bearer " + KEY, chain.request().header("Authorization"));
            Buffer body = new Buffer();
            chain.request().body().writeTo(body);
            assertEquals("{\"text\":\"인사해\"}", body.readUtf8());
            return reply(chain, "{\"delta\":\"안녕\"}\n{\"delta\":\"하세요\"}\n{\"text\":\"안녕하세요\"}\n");
        });
        List<String> received = new ArrayList<>();
        assertEquals("안녕하세요", c.answer("인사해", received::add));
        assertEquals(List.of("안녕", "하세요"), received);
    }

    @Test public void captionsAreOneTurnAndNeverRecursive() throws Exception {
        VoiceClient c = client(r -> { throw new AssertionError("caption posted to Whale"); });
        assertEquals("오늘 3시, A-101!", c.answer("받아 쓰기: 오늘 3시, A-101!"));
        assertEquals("내 지도", c.answer("자막. 내 지도"));
        assertEquals("영어로 번역해 줘 안녕", c.answer("받아쓰기 영어로 번역해 줘 안녕"));
        assertTrue(c.answer("받아쓰기!").contains("같은 발화"));
        assertTrue(c.answer("영어로 번역해주세요.").contains("같은 발화"));
        assertEquals("병원 예약", c.answer("내 메모"));
    }

    @Test public void translationSeparatesTargetFromSourceAndReturnsToOrdinaryChat() throws Exception {
        List<String> bodies = new ArrayList<>();
        VoiceClient c = client(chain -> {
            Buffer body = new Buffer();
            chain.request().body().writeTo(body);
            bodies.add(body.readUtf8());
            return reply(chain, "{\"delta\":\" Hello, \"}\n{\"text\":\" Hello, world!\"}\n");
        });
        for (String command : List.of("영어로 번역해 줘. 내 지도", "내 지도 영어로 번역해줘요!", "영어 번역: 내 지도",
                "일본어로 번역해 주세요: 안녕!", "자막이 왜 늦어?", "영어로 번역하는 법 알려 줘")) {
            List<String> received = new ArrayList<>();
            assertEquals(" Hello, world!", c.answer(command,received::add));
            assertEquals(List.of(" Hello, ", "world!"), received);
        }
        String en = "{\"text\":\"내 지도\",\"translate\":\"en\"}";
        assertEquals(List.of(en, en, en, "{\"text\":\"안녕!\",\"translate\":\"ja\"}",
                "{\"text\":\"자막이 왜 늦어?\"}", "{\"text\":\"영어로 번역하는 법 알려 줘\"}"), bodies);
    }

    @Test public void automaticSourceLanguageIsExplicitAndCaptionOnlyUsesStt() throws Exception {
        String settings = "인사해=안녕\n@stt = auto\n내 지도=app:maps";
        AtomicBoolean called = new AtomicBoolean();
        VoiceClient c = new VoiceClient("https://stt.invalid/transcribe", "", "whisper-1", "", "", settings,
                new OkHttpClient.Builder().addInterceptor(chain -> {
                    assertFalse(called.getAndSet(true));
                    MultipartBody m = (MultipartBody) chain.request().body();
                    assertEquals(3, m.size());
                    for (MultipartBody.Part p : m.parts()) assertFalse(p.headers().toString().contains("language"));
                    return reply(chain, "{\"text\":\"자막 Good morning!\"}");
                }).build());
        assertNull(VoiceClient.shortcut("@stt", settings));
        assertEquals("Good morning!", c.answer(c.transcribe(new byte[4])));
        assertTrue(called.get());
    }

    @Test public void cancellationStopsActiveAndSubsequentCalls() {
        AtomicBoolean seen = new AtomicBoolean();
        VoiceClient c = client(chain -> reply(chain, "{\"delta\":\"안녕\"}\n{\"text\":\"안녕!\"}\n"));
        assertThrows(IOException.class, () -> c.answer("인사해", s -> {
            assertFalse(seen.getAndSet(true)); c.cancel();
        }));
        assertTrue(seen.get());
        assertThrows(IOException.class, () -> c.answer("내 메모"));
    }

    @Test public void rejectsPartialInvalidAndOversizedResponses() {
        for (String body : List.of("{\"delta\":\"안\"}\n", "{\"delta\":\"안\"}\n{\"text\":\"녕\"}\n",
                "x".repeat(65537), "{\"text\":null}\n", "{\"text\":\"\"}\n")) {
            VoiceClient c = client(chain -> reply(chain, body));
            assertThrows(IOException.class, () -> c.answer("인사해", s -> {}));
        }
    }

    @Test public void unsafeConfigurationRejectedBeforeConnect() {
        for (String url : List.of("http://invalid", "https://foo:pass@invalid", "bogus")) {
            VoiceClient c = new VoiceClient(url,"","whisper-1",url,KEY,"",r -> {throw new AssertionError();});
            assertThrows(IOException.class, () -> c.answer("인사해"));
            assertThrows(IOException.class, () -> c.transcribe(new byte[2]));
        }
    }
}
