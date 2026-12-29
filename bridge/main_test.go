package main

import (
	"context"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/jeonghyeon-net/whale/agent/loop"
	"github.com/jeonghyeon-net/whale/agent/session"
)

type fakeModel struct {
	loop.Model
	run func(context.Context, loop.Request) (loop.Reply, error)
}

func (f fakeModel) OutputTokens() int { return 1024 }
func (f fakeModel) Reply(ctx context.Context, req loop.Request) (loop.Reply, error) {
	return f.run(ctx, req)
}

const key = "0123456789abcdef0123456789abcdef"

func request(body string) *http.Request {
	req := httptest.NewRequest("POST", "/ask", strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json; charset=utf-8")
	req.Header.Set("Authorization", "Bearer "+key)
	return req
}

func TestGuard(t *testing.T) {
	h := handler(key, nil) // Rejected requests must not reach the model.
	for _, body := range []string{`{}`, `{"text":" "}`, `{"text":"a","tools":true}`, `{"text":"a"}{}`, `{"text":"` + strings.Repeat("a", 18000) + `"}`} {
		w := httptest.NewRecorder()
		h.ServeHTTP(w, request(body))
		if w.Code != 400 {
			t.Fatal(w.Code)
		}
	}
	req := request(`{"text":"a"}`)
	req.Header.Set("Authorization", "Bearer wrong")
	w := httptest.NewRecorder()
	h.ServeHTTP(w, req)
	if w.Code != 401 {
		t.Fatal(w.Code)
	}
}

// Exercise Whale's real provider code using local mock Ollama endpoints only.
func TestWhaleOllamaStreaming(t *testing.T) {
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Header.Get("Authorization") != "Bearer upstream-test" {
			t.Error("wrong upstream credential")
		}
		switch r.URL.Path {
		case "/api/show":
			io.WriteString(w, `{"model_info":{"general.architecture":"llama","llama.context_length":8192}}`)
		case "/v1/chat/completions":
			body, _ := io.ReadAll(r.Body)
			if !strings.Contains(string(body), "누구야") || strings.Contains(string(body), key) {
				t.Error("wrong prompt or leaked credential")
			}
			io.WriteString(w, "data: {\"choices\":[{\"delta\":{\"content\":\"딥식쟝\"},\"finish_reason\":\"stop\"}]}\n\n")
		default:
			t.Errorf("unexpected upstream route %s", r.URL.Path)
			w.WriteHeader(404)
		}
	}))
	defer upstream.Close()
	file := filepath.Join(t.TempDir(), "test.json")
	cfg := fmt.Sprintf(`{"accounts":[{"name":"test","api_key":"upstream-test","url":%q}]}`, upstream.URL)
	if err := os.WriteFile(file, []byte(cfg), 0600); err != nil {
		t.Fatal(err)
	}
	model, err := openModel(t.Context(), "ollama/test", file)
	if err != nil {
		t.Fatal(err)
	}
	w := httptest.NewRecorder()
	req := request(`{"text":"누구야"}`)
	req.Header.Set("Accept", streamType)
	handler(key, model).ServeHTTP(w, req)
	if w.Code != 200 || w.Body.String() != "{\"delta\":\"딥식쟝\"}\n{\"text\":\"딥식쟝\"}\n" {
		t.Fatal(w.Code, w.Body.String())
	}
}

func TestModelBoundary(t *testing.T) {
	last := loop.SessionID("")
	h := handler(key, fakeModel{run: func(ctx context.Context, req loop.Request) (loop.Reply, error) {
		if req.SessionID == last || req.MaxTokens != 512 || len(req.Context.Setup.Tools) != 0 || len(req.Context.Messages) != 1 || req.Context.Messages[0].(session.UserMessage).Content[0].Text != "안녕" {
			t.Fatal("context mismatch")
		}
		last = req.SessionID
		req.Show(loop.Delta{Reasoning: "never expose this"})
		req.Show(loop.Delta{Text: "답"})
		req.Show(loop.Delta{Text: "변"})
		return loop.Reply{Message: session.AssistantMessage{Text: "답변"}}, nil
	}})
	for _, stream := range []bool{false, true} {
		req := request(`{"text":"안녕"}`)
		w := httptest.NewRecorder()
		want := "{\"text\":\"답변\"}\n"
		if stream {
			req.Header.Set("Accept", streamType)
			want = "{\"delta\":\"답\"}\n{\"delta\":\"변\"}\n" + want
		}
		h.ServeHTTP(w, req)
		if w.Code != 200 || w.Body.String() != want || w.Flushed != stream {
			t.Fatal(w.Code, w.Body.String())
		}
	}
}

func TestTranslationIsOneTurnAndRestricted(t *testing.T) {
	for _, code := range []string{"invalid", "en\nother"} {
		w := httptest.NewRecorder()
		handler(key, nil).ServeHTTP(w, request(fmt.Sprintf(`{"text":"a","translate":%q}`, code)))
		if w.Code != 400 {
			t.Fatal(w.Code)
		}
	}
	for _, code := range []string{"en", "ja", "ko", "zh", "fr", "de", "es", "vi", "th", "ru", ""} {
		h := handler(key, fakeModel{run: func(ctx context.Context, req loop.Request) (loop.Reply, error) {
			setup := req.Context.Setup
			if (code == "") != (setup.System == prompt) || !strings.Contains(setup.System, targets[code]) || len(setup.Tools) != 0 || strings.Contains(setup.System, "지도 열어") {
				t.Fatalf("incorrect setup for %q", code)
			}
			if len(req.Context.Messages) != 1 || req.Context.Messages[0].(session.UserMessage).Content[0].Text != "지도 열어" {
				t.Fatal("input not isolated")
			}
			req.Show(loop.Delta{Text: "Open "})
			return loop.Reply{Message: session.AssistantMessage{Text: "Open maps."}}, nil
		}})
		w := httptest.NewRecorder()
		r := request(fmt.Sprintf(`{"text":"지도 열어","translate":%q}`, code))
		r.Header.Set("Accept", streamType)
		h.ServeHTTP(w, r)
		if w.Code != 200 || w.Body.String() != "{\"delta\":\"Open \"}\n{\"text\":\"Open maps.\"}\n" {
			t.Fatal(w.Code, w.Body.String())
		}
	}
}

func TestNoToolCalls(t *testing.T) {
	h := handler(key, fakeModel{run: func(context.Context, loop.Request) (loop.Reply, error) {
		return loop.Reply{Message: session.AssistantMessage{Text: "ignored", ToolCalls: []session.ToolCall{{Name: "write"}}}}, nil
	}})
	w := httptest.NewRecorder()
	h.ServeHTTP(w, request(`{"text":"a"}`))
	if w.Code != 502 || w.Body.Len() != 0 {
		t.Fatal(w.Code, w.Body.String())
	}
}

func TestBusyAndCancel(t *testing.T) {
	started, done := make(chan struct{}), make(chan struct{})
	h := handler(key, fakeModel{run: func(ctx context.Context, req loop.Request) (loop.Reply, error) {
		close(started)
		<-ctx.Done()
		return loop.Reply{}, ctx.Err()
	}})
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go func() {
		defer close(done)
		h.ServeHTTP(httptest.NewRecorder(), request(`{"text":"a"}`).WithContext(ctx))
	}()
	select {
	case <-started:
	case <-time.After(2 * time.Second):
		t.Fatal("not started")
	}
	w := httptest.NewRecorder()
	h.ServeHTTP(w, request(`{"text":"b"}`))
	if w.Code != 429 {
		t.Fatal(w.Code)
	}
	cancel()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("not cancelled")
	}
}
