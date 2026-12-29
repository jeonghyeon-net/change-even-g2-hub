# G2 마이크 → PCM

`0x6450` 서비스 `0x6402` notify 한쪽만 `AudioCapture.accept()`에 전달한다. 좌우 디코더 상태를 섞지 않는다. [참조한 패킷 형식](https://github.com/ithinkthisiscool/open-g2-hub/blob/ffda9d6cbbd534d8ad0169c4876145171efb66e9/lib/protocol/mic_audio.dart)은 타 개발자의 실기 관찰이며 자체 캡처가 아니다. BLE ATT MTU는 205바이트 notify 기준 최소 208이 필요하다.

- 205바이트 중 처음 200바이트만 40바이트 LC3 5개로 해석한다. 순번 없는 200바이트 형식도 허용한다. 그 외 길이는 버린다. 바이트 204가 순번이면 중복·역순을 무시하고 최대 3개 누락까지 LC3 손실 은닉(PLC)으로 채운다. 더 긴 순방향 손실은 불완전한 명령을 실행하지 않도록 해당 발화를 폐기한다.
- 세션당 640,000바이트 PCM 저장소와 재사용 버퍼를 둔다. 음성 도착 시에만 50ms 단위로 JNI를 한 번 호출하며, `accept()`에서 앱 코드가 패킷별 객체를 만들지 않는다. 상시 마이크 폴링·파일 기록·자체 스레드가 없다.
- DC 성분을 뺀 RMS 기반으로 150ms 연속 발성을 찾는다. 발성 전 6초 또는 발성 후 650ms 무음에 종료한다. 앞뒤 250/150ms를 남기고 `finish()`가 16kHz PCM16LE 모노를 돌려준다. 음성이 없으면 빈 배열이다. 총 오디오 상한은 20초다. 전송 중단은 수신 오디오 시간으로 감지할 수 없으므로 앱이 별도 타임아웃과 `close()`를 보장해야 한다.
- 음량 기반 추정은 화자 판별이 아니다. 지속 잡음·배경 대화가 발화로 잡히거나 작은 목소리·느린 발화가 잘릴 수 있다. 실기에서 이득과 잡음 조건을 측정하기 전에는 정확도와 소비전력을 보장할 수 없다.

## Linux 호스트 재현

앱 저장소 루트에서 JDK 17 `JAVA_HOME`, `JUNIT_JAR`(JUnit 4.13.2), `HAMCREST_JAR`(hamcrest-core 1.3)를 지정한다. 일반 JVM 테스트와 달리 이 명령은 실제 JNI까지 실행한다. 정현파는 자체 생성한 1kHz 테스트 톤이며 실제 음성 데이터가 아니다.

```sh
set -eu
out=$(mktemp -d)
src=app/src/main/cpp
cp="$out:${JUNIT_JAR:?}:${HAMCREST_JAR:?}"
cc -O2 -ffast-math -shared -fPIC -I"${JAVA_HOME:?}/include" -I"$JAVA_HOME/include/linux" \
  -I"$src/liblc3/include" -I"$src/liblc3/src" "$src/audio.c" "$src"/liblc3/src/*.c -lm -o "$out/libg2audio.so"
"$JAVA_HOME/bin/javac" -cp "$cp" -d "$out" app/src/main/java/net/jeonghyeon/g2/Audio*.java \
  app/src/test/java/net/jeonghyeon/g2/AudioCaptureTest.java "$src/bench/AudioBench.java"
"$JAVA_HOME/bin/java" -Xcheck:jni -Djava.library.path="$out" -Dg2.hostLc3=true -cp "$cp" \
  org.junit.runner.JUnitCore net.jeonghyeon.g2.AudioCaptureTest
"$JAVA_HOME/bin/java" -Djava.library.path="$out" -cp "$out" net.jeonghyeon.g2.AudioBench
```

마지막 명령은 예열 4,000개 후 20,000개 패킷의 `accept()` 소요 시간만 측정한다. BLE, 초기화, 최종 복사, STT, 추론, HUD 시간과 안드로이드 실기 전력은 포함하지 않는다.

`liblc3`에 Google liblc3의 C 소스와 필요한 헤더를 변경 없이 포함했다. 고정 버전과 Apache 2.0 전문은 [notices/liblc3.txt](notices/liblc3.txt)에 있다.
