# Whale G2 · 독립 Android 허브 (실험판)

공식 앱을 통하지 않고 Even G2의 순정 메뉴와 AI 화면으로 질문하고 답변을 받기 위한 Android 12+ 클라이언트다. **실제 G2 연결 전**이며 공식 앱 전체의 대체품은 아니다. 이 앱에는 펌웨어 쓰기 기능이 없다. 기존 호출어나 안경의 AI 메뉴로 먼저 검증한다. [고래야 코덱 실험](https://github.com/jeonghyeon-net/change-even-g2-wake-word)은 별개이며 이 APK를 설치해도 호출어는 바뀌지 않는다.

## 설치와 첫 확인

[서명 APK와 SHA256SUMS](https://github.com/jeonghyeon-net/change-even-g2-hub/releases/tag/v0.2.0-lab)를 같은 폴더에 받아 `sha256sum -c SHA256SUMS`로 확인한 뒤 `adb install -r Whale-G2-lab.apk` 또는 폰 파일 앱으로 설치한다. 동일 패키지의 직접 빌드한 디버그 앱과 서명이 다르다. 제거 후 다시 설치하면 설정도 삭제된다. 안경의 펌웨어는 바꾸지 않는다.

- **메뉴 → [내 카드 · 발표 대본](PAGES.md)**: 저장·미리보기·수동 페이지 전송. `카드 회의`는 AI 화면에 첫 장만 보낸다. 별도 화면을 닫은 뒤 재연결이 필요할 수 있다.
- **메뉴 → [알림 · 길안내 전달](MIRROR.md)**: 선택한 앱 알림을 전달하는 실험 기능이다. 경로 계산이나 순정 내비가 아니므로 실제 운전 안내로 신뢰하지 않는다.
- **[받아쓰기와 10개 언어 번역 요청](TRANSLATE.md)**: 한 번의 발화 단위이며 연속 통역이 아니다.

### 직접 빌드

JDK 17, SDK 36, NDK 27.1.12297006, CMake 3.22.1, Android SDK의 adb가 필요하다. `ANDROID_HOME`을 설정한다. 지원 ABI는 arm64-v8a와 x86_64다.

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

1. 안경 없이 **음성 · AI → 내 바로가기**에 `인사해=안녕하세요`를 저장한다. 텍스트로 테스트에 `인사해` 또는 `지금 몇 시야`를 넣고 보낸다. 연결 기기용 포그라운드 서비스를 쓰므로 주변 기기 권한이 필요하다. 디버그 빌드에는 민감한 실사용 키를 넣지 않는 것을 권장한다.
2. 음성 인식은 OpenAI 호환 HTTPS `…/v1/audio/transcriptions` 전체 주소, 모델명과 키를 사용한다. [Whale 브리지](bridge/README.md)는 별도 설치 후 휴대폰에서 접근 가능한 신뢰된 HTTPS `…/ask` 주소와 전용 인증키를 입력한다. **기존 개발 세션을 공유하지 않는다.** 모델에 파일·셸·도구 권한을 주지 않는다. 휴대폰의 localhost는 PC가 아니다.
3. 공식 앱의 연결을 해제한다. **안경 연결 → 주변 안경 검색**에서 같은 한 쌍의 L/R을 지정하고 연결한다. 알림은 선택 사항이다. 연결 종료로 재연결까지 중단한다. 서비스가 OS에 의해 종료되면 직접 연결한다.
4. 음성 전송 허용은 기본 꺼짐이다. 켜고 저장한 뒤 순정 AI 메뉴를 열고 듣기 표시가 나오면 말한다. 오호출·주변 사람 발화도 전송될 수 있으므로 동의한 환경에서만 사용한다. 음성은 STT 서버에, 바로가기나 시간·날짜로 처리하지 못한 질문은 Whale 서버에 전달된다. 휴대폰 마이크는 쓰지 않는다. API 키는 Android Keystore 기반으로 암호화한다. 주소·바로가기·BLE 정보 등은 앱 로컬 설정에 평문 저장하므로 비밀을 바로가기에 넣지 않는다.
5. `지도 열어=app:com.google.android.apps.maps` 같은 명령은 설치된 앱으로 가는 **확인 알림**을 만든다. 알림을 눌러야 실행된다. 임의 앱 기능을 자동 실행하거나 G2에 앱을 설치하지 않는다.
6. 메뉴 변경은 **전체 목록 교체**다. 먼저 기존 순서와 플러그인을 기록한다. 내장 항목 5~9개만 전송하며 기존 플러그인이나 미지원 항목이 사라질 수 있다. 원래 구성은 공식 앱으로 재설정해야 할 수 있다. 응답 수신과 장치 반영은 다르다. 내장 이름·아이콘 변경, 커스텀 홈, 공식 플러그인 런타임, 순정 내비·번역·텔레프롬프터 서비스 자체는 구현하지 않았다.

## 상호운용 근거와 구현

공식 APK를 입수하거나 직접 디컴파일한 결과가 아니다. [공개 프로토콜](https://github.com/ithinkthisiscool/even-g2-protocol/tree/f352806135c1a892eb10ca4d616f9fa0c186fc83)의 `transport/session.py`, `apps/even_ai.py`, `apps/menu.py` 및 [같은 개발자의 호스트](https://github.com/ithinkthisiscool/open-g2-hub/tree/ffda9d6cbbd534d8ad0169c4876145171efb66e9)의 `hub/routes/even_ai.py`와 마이크 패킷 해석을 대조해 Java로 구현했다. 이는 독립적인 실기 검증 두 건이 아니다. [순정 펌웨어 문자열과 예제 확인](https://github.com/jeonghyeon-net/change-even-g2-wake-word/blob/main/COMPANION.md)은 보조 근거다. 코덱 내부 ID 100을 BLE 메시지로 사용하지 않는다.

- `BleLink`와 `BleOutbox`: 사용자 요청 때만 10초 스캔, 두 차례 직접 연결 시도 후 Android 자동 연결 대기. 좌우 GATT 독립 직렬화, 일반 48/총 64프레임 한도. 긴 응답도 패킷 단위로 우선순위를 바꾸며 전송 중인 분할 메시지는 중단하지 않는다. 분할 간격 50ms. MTU 208 이상 필요.
- `HubService`, `G2Protocol`, `G2Frames`: 오른쪽 제어 알림 5402 수신, 쓰기 5401. 오른쪽 인증 응답 뒤 왼쪽 인증, 300ms 뒤 오른쪽 prelude. 별도의 페이지를 덮지 않는다. 4초마다 오른쪽 연결 유지, 60초마다 좌→우 keepAlive, AI 중 2초 heartbeat. Android 절전 중 타이머 지연 가능. 무기한 wake lock은 사용하지 않는다.
- 서비스 07 WAKE_UP → 우선 ENTER → 먼저 도착한 한쪽의 6402만 [LC3 해제와 발화 종료 감지](app/src/main/cpp/README.md) → HTTPS STT → ASK·ANALYSE → 로컬 명령 또는 Whale → REPLY. 10초 동안 첫 패킷이 없거나 22초 경과 시 수집 종료. 전송 전 사용자 취소·연결 손실 시 대기 중인 해당 세션 메시지를 제거한다. 이미 외부로 나간 데이터는 회수할 수 없다.
- `VoiceClient`, `ReplyBuffer`: 네트워크는 별도 작업자에서 실행하고 TLS 연결을 재사용한다. NDJSON 증분을 모아 처음 약 45ms 후부터 최대 512 UTF-8 바이트씩 150ms 이상 간격으로 큐에 넣는다. 전체 화면이나 이미 보낸 본문을 반복 전송하지 않는다. 마지막 글자는 완료 표시와 함께 보낸다. 표시 시간은 실제 렌즈 표시가 아니라 큐 등록까지다.

## 검증 범위

[가상 G2 검증](simulation/README.md): `./simulation/run.sh`는 실제 서비스와 JNI를 가짜 시계·무선·모델에 연결한다. 가상 1시간 대기에 heartbeat 900건, 좌우 keepAlive 합계 120건, 스캔·AI 호출 0건. 1,520바이트 답변 3조각·9프레임, 중복 호출과 재연결 후 늦은 응답 차단을 검사한다. 음성 수신 중 2초 이상 공백은 2초 주기의 AI heartbeat에서 확인해 취소한다. 동일 카드 10,000회 요청 시 추가 프레임 0개는 큐 기준이다.

배포자는 Git 밖의 별도 `G2_SIGNING_DIR`에 `lab.p12`(별칭 `hub`)와 `password` 파일을 준비한 뒤 `./verify-release.sh`를 실행한다. R8·리소스 축소, 단위 검사, 린트, ZIP 정렬, APK 서명, ABI 및 라이선스 포함을 확인한다. 개인 키와 암호는 직접 백업하고 저장소로 보내지 않는다. 새로운 Android 16 가상 기기(1080×2400)에서는 `python3 smoke.py emulator-5582 app/build/outputs/apk/release/Whale-G2-lab.apk`로 설치와 기본 조작을 재현한다. 설정을 덮어쓰므로 폐기 가능한 가상 기기만 사용한다.

Android 16 x86_64 에뮬레이터에서 설치·시작, 권한 거부 시 서비스 미실행, 권한 허용 후 바로가기 저장과 `hello` → `OK`, 요청 후 서비스 종료를 확인했다. 서명 릴리스에서 카드·알림 설정 화면 진입도 확인했다. Android JVM 테스트 41개 중 40개 통과, JNI 1개는 일반 JVM에서 건너뛴다. 별도 Linux JNI 테스트에서는 음성 7개 모두 통과했다. 호스트 20,000패킷 `accept()` 중앙값 7.66µs, p95 7.97µs는 디코더 경로만의 수치다. 브리지 모의 제공자 테스트 6개는 `go test -race`로 확인했다. 상용 STT·AI 실호출이나 실기 성능을 뜻하지 않는다.

실기에서는 순정 메뉴 호출부터 양쪽 인증, 화면 잠금·절전 후 재연결, 중복 호출·취소, 마이크 방향·패킷 누락, 한국어 표시와 답변 종료, 메뉴 원복을 각각 확인해야 한다. 활성 세션 중 연결 해제·다시 연결 시 늦은 응답 유입도 점검한다. 대기/시간당 고정 횟수 호출/연속 발화 조건을 분리해 동일 밝기에서 안경 양쪽 및 폰 배터리 변화, 연결 끊김, 호출→ENTER와 발화 끝→첫 표시 지연의 중앙값·p95를 공식 앱과 비교한다. 아직 실측값이나 절감률은 없다.

자체 코드는 MIT. 포함한 Google liblc3는 [Apache 2.0 고지](app/src/main/cpp/notices/liblc3.txt)를 따른다.
