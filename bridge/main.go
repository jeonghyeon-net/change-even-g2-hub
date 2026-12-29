// Command bridge connects a single private G2 client to a Whale model. Never
// run the CLI on microphone input: it has access to development tools and files.
package main

import (
	"context"
	"crypto/rand"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"io"
	"log"
	"mime"
	"net/http"
	"os"
	"regexp"
	"strings"
	"time"

	"github.com/jeonghyeon-net/whale/agent/loop"
	"github.com/jeonghyeon-net/whale/agent/provider/ollama"
	"github.com/jeonghyeon-net/whale/agent/provider/openai"
	"github.com/jeonghyeon-net/whale/agent/provider/opencode"
	"github.com/jeonghyeon-net/whale/agent/session"
)

func openModel(ctx context.Context, route, settings string) (loop.Model, error) {
	name, model, _ := strings.Cut(route, "/")
	if model == "" || settings == "" {
		return nil, errors.New("missing configuration")
	}
	var provider loop.Provider
	var err error
	switch name {
	case "ollama":
		provider, err = ollama.Open(settings)
	case "openai":
		provider, err = openai.Open(settings)
	case "opencode":
		provider, err = opencode.Open(settings)
	default:
		return nil, errors.New("unknown provider")
	}
	if err != nil {
		return nil, err
	}
	return provider.Model(ctx, loop.ModelChoice{ID: session.ModelID(model)})
}

func main() {
	token := os.Getenv("G2_TOKEN")
	if !regexp.MustCompile(`^[!-~]{32,256}$`).MatchString(token) {
		log.Fatal("G2_TOKEN must be 32–256 printable non-space ASCII characters")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	model, err := openModel(ctx, os.Getenv("G2_MODEL"), os.Getenv("G2_PROVIDER_FILE"))
	cancel()
	if err != nil {
		log.Fatal("cannot initialize Whale model; check G2_MODEL, dedicated G2_PROVIDER_FILE and provider access")
	}
	server := http.Server{Addr: "127.0.0.1:8765", Handler: handler(token, model), ReadTimeout: 5 * time.Second, WriteTimeout: 45 * time.Second, IdleTimeout: 60 * time.Second, MaxHeaderBytes: 8192}
	log.Println("Whale bridge listening at", server.Addr)
	log.Fatal(server.ListenAndServe())
}

const prompt = "당신은 스마트안경의 음성 비서 딥식쟝입니다. 주인님의 질문에 간결한 한국어 해요체로 두 문장 이내로 답하세요. 현재 외부 도구와 이전 대화에 접근할 수 없으며 작업을 실행했다고 주장하지 마세요."
const streamType = "application/x-ndjson"

type message struct {
	Text string `json:"text"`
}

func handler(token string, model loop.Model) http.Handler {
	// Avoid an unbounded queue of stale or duplicate questions.
	busy := make(chan struct{}, 1)
	mux := http.NewServeMux()
	mux.HandleFunc("POST /ask", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		if token == "" || subtle.ConstantTimeCompare([]byte(r.Header.Get("Authorization")), []byte("Bearer "+token)) != 1 {
			w.WriteHeader(401)
			return
		}
		media, _, _ := mime.ParseMediaType(r.Header.Get("Content-Type"))
		if media != "application/json" {
			w.WriteHeader(415)
			return
		}
		var in message
		decoder := json.NewDecoder(http.MaxBytesReader(w, r.Body, 16384))
		decoder.DisallowUnknownFields()
		if decoder.Decode(&in) != nil || decoder.Decode(new(any)) != io.EOF || strings.TrimSpace(in.Text) == "" || len(in.Text) > 4096 {
			w.WriteHeader(400)
			return
		}
		select {
		case busy <- struct{}{}:
			defer func() { <-busy }()
		default:
			w.WriteHeader(429)
			return
		}
		ctx, cancel := context.WithTimeout(r.Context(), 36*time.Second)
		defer cancel()
		stream := r.Header.Get("Accept") == streamType
		w.Header().Set("Content-Type", "application/json")
		if stream {
			w.Header().Set("Content-Type", streamType)
			w.Header().Set("X-Accel-Buffering", "no")
		}
		enc := json.NewEncoder(w)
		rc := http.NewResponseController(w)
		var sent strings.Builder
		show := func(d loop.Delta) {
			if !stream || ctx.Err() != nil {
				return
			}
			if (d.Restarted && sent.Len() > 0) || sent.Len()+len(d.Text) > 8192 {
				cancel()
				return
			}
			if d.Text == "" {
				return
			} // Do not forward provider reasoning.
			sent.WriteString(d.Text)
			if enc.Encode(map[string]string{"delta": d.Text}) != nil || rc.Flush() != nil {
				cancel()
			}
		}
		// No disk session, shared conversation, tools, credentials in the prompt,
		// or request-selected provider. Model stays warm between requests.
		request := loop.Request{SessionID: loop.SessionID(rand.Text()), MaxTokens: min(512, model.OutputTokens()), Show: show,
			Context: session.Context{Setup: session.Setup{System: prompt}, Messages: []session.Message{session.UserMessage{Content: []session.Content{{Text: in.Text}}}}}}
		reply, err := model.Reply(ctx, request)
		text := reply.Message.Text
		if err != nil || ctx.Err() != nil || len(reply.Message.ToolCalls) > 0 || reply.CutShort || strings.TrimSpace(text) == "" || len(text) > 8192 || !strings.HasPrefix(text, sent.String()) {
			if sent.Len() == 0 {
				w.WriteHeader(502)
			}
			return // EOF without final text means failure, not partial success.
		}
		_ = enc.Encode(message{Text: text})
	})
	return mux
}
