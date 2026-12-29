# G2 음성 질문용 Whale 브리지

폰은 별도 STT 서비스로 발화를 문자로 바꾼 뒤, **질문 또는 번역할 원문과 목표 언어만** 이 서버로 보낸다. 서버는 Whale의 `loop.Model.Reply`를 직접 호출한다. 기존 CLI나 개발 세션에 원격 접속하지 않는다. 매번 새 대화에 시스템 지침과 질문 하나만 넣으며, 모델에 도구·셸·파일·기억을 제공하지 않는다. 모델의 대답으로 명령을 실행하지 않는다. 이 서버는 앱의 로컬 명령만 사용할 때는 필요 없다.

## 준비 및 실행

Go 1.28rc1 및 [Whale](https://github.com/jeonghyeon-net/whale) 소스 접근 권한이 필요하다. `go.mod`의 로컬 `replace`가 `change-even-g2-hub`와 같은 상위 폴더에 있는 `whale/agent`를 가리킨다. 검증한 Whale 리비전은 `c8b224b104c45be45ab6e7c2a29d15b7351956363ef21af015567255ea21f77a`이다. 기존 작업 트리 대신 이 리비전의 별도 체크아웃을 권장한다. Whale CLI 자체를 빌드할 필요는 없다.

`change-even-g2-hub/bridge`에서:

```sh
export GOWORK=off GOPROXY=off
go test -race ./...
go build -o "$HOME/g2-bridge" .
```

예를 들어 서버에 Ollama가 이미 실행 중이고 `qwen3:4b`가 설치되어 있다면, **저장소 밖에** 서비스 전용 설정 `~/.config/g2/ollama.json`을 만든다. 로컬 인증이 없는 경우에만 아래 예시를 그대로 사용한다.

```json
{"accounts":[{"name":"g2","api_key":"local","url":"http://127.0.0.1:11434"}]}
```

```sh
chmod 600 "$HOME/.config/g2/ollama.json"
export G2_PROVIDER_FILE="$HOME/.config/g2/ollama.json"
export G2_MODEL='ollama/qwen3:4b'
export G2_TOKEN="$(openssl rand -hex 32)"
"$HOME/g2-bridge" &
```

- `G2_MODEL`은 `ollama/모델명`, `openai/모델명`, `opencode/모델명` 중 하나다. `G2_PROVIDER_FILE`은 해당 Whale 제공자의 전용 JSON 설정이어야 한다. 계정 갱신 시 제공자가 파일을 수정할 수 있다. 전용 OS 계정과 최소 권한을 사용하고, 개인 CLI의 전체 계정 파일을 공유하지 않는다.
- `G2_TOKEN`은 폰과 브리지 사이의 별도 인증 키다. 공백 없는 출력 가능 ASCII 32~256자. 위 명령은 실행할 때마다 키를 교체하므로 실제 운영 시에는 비밀 저장소에서 같은 키를 주입하고 폰에도 안전하게 전달한다. 제공자 키나 STT 키를 재사용하지 않는다.
- 서버는 `127.0.0.1:8765`에서만 수신한다. 같은 셸에서 다음으로 테스트한다. 키와 질문을 로그로 남기지 않는다.

```sh
printf 'Authorization: Bearer %s\n' "$G2_TOKEN" | curl -fsSN -H @- \
  -H 'Content-Type: application/json' -H 'Accept: application/x-ndjson' \
  -d '{"text":"자기소개 해 줘"}' http://127.0.0.1:8765/ask
```

## 휴대폰 연결

1. 서버와 같은 장비에 HTTPS 역방향 프록시를 두고 사설 VPN을 통해서만 접근하도록 제한한다. 예: `https://g2.example.org/ask` → `http://127.0.0.1:8765/ask`. 폰이 신뢰하는 인증서를 사용하고 `Authorization`, `Accept`, `Content-Type`을 전달한다. 응답 버퍼링·캐시·본문 및 인증 로그를 끄고 클라이언트 연결 종료를 업스트림에 전달한다. `127.0.0.1`은 폰에서 폰 자신이므로 폰 설정에 넣지 않는다.
2. 앱의 Whale URL에 위 **전체 HTTPS 주소**, 키에 `G2_TOKEN` 값만 넣는다. 앱이 `Bearer `를 붙인다. 리다이렉트를 따라가지 않는다.
3. STT는 별도 서비스다. OpenAI 호환 HTTPS 전사 주소(예: `https://stt.example.org/v1/audio/transcriptions`), 해당 서버의 모델명과 필요 시 키를 지정한다. 발화가 끝나면 PCM16/16 kHz/모노를 WAV로 감싸 기본 `language=ko`, `response_format=json`으로 업로드하고 `{"text":"..."}`를 받는다. 내 바로가기 `@stt=auto`를 추가하면 `language`를 생략한다. 클라이언트가 녹음 파일을 만들지 않아도 외부 STT는 음성을, 모델 제공자는 질문을 보관할 수 있다.
4. 폰은 전사 후 `발화=응답` 형식의 사용자 바로가기와 시간·날짜 명령을 먼저 처리한다. 예: `내 메모=병원 예약`, `지금 몇 시야?`. 이 경우에도 **음성 전사 요청은 발생**하며 Whale 질문만 생략한다.

## 전송·오류·검증

[한 발화 번역](../TRANSLATE.md) 요청은 같은 경로로 `{"text":"안녕하세요","translate":"en"}`을 보낸다. 선택 필드 `translate`가 있으면 en/ja/zh/ko/fr/de/es/vi/th/ru 중 하나로 번역하도록 모델에 요청한다. 생략하거나 빈 문자열이면 일반 질문이다. 응답 형식은 같다.

`POST /ask`는 JSON `{"text":"질문"}`(질문 UTF-8 4,096바이트 이하)을 받는다. 기본 응답은 `{"text":"답변"}`이다. `Accept: application/x-ndjson`에서는 `{"delta":"답"}` 같은 증분을 한 줄씩 전송하고 마지막 줄에 `{"text":"답변"}` 전체를 보낸다. 마지막 줄이 없거나 앞서 보낸 내용과 다르면 실패다. `Reasoning` 필드는 전달하지 않는다. 모델이 답변 본문에 직접 쓴 내용까지 분리하지는 않는다.

- 400: 질문 형식·크기 오류. 401: 키 불일치. 415: JSON 아님. 429: 이미 한 건 처리 중. 502: 첫 출력 전 모델 오류·불완전 응답. 전송 중 실패 시 최종 줄 없이 종료된다.
- 모델은 시작 시 한 번 초기화하고 요청은 대기열 없이 하나씩 처리한다. 모델 제한 시간 36초, 최대 512 출력 토큰, 답변 8,192바이트 이하. 폰은 STT 20초, Whale 42초 제한과 공유 연결 풀을 사용한다. 취소는 현재 HTTP 호출을 중단하며 이미 제공자에 전송된 내용을 회수하지 못한다.
- `go test -race ./...`는 로컬 모의 Ollama에 실제 Whale 제공자 코드를 연결하고 인증·대화 분리·도구 호출 거부·스트리밍·동시 요청·취소를 검사한다. 앱 루트의 `./gradlew :app:testDebugUnitTest --tests '*VoiceClientTest'`는 모의 HTTP로 WAV·한국어 명령·스트리밍·실패·취소를 검사한다. 실계정, 실제 STT 정확도, 안경 표시 지연, 배터리 소비는 별도 실측이 필요하다.
