# FluentFlow Architecture & Audit Guide

This document maps FluentFlow's subsystems directly to source files so developers and AI reviewers can inspect every claim against real code.

## 1. Speech Recognition Engines

| Engine ID | Implementation | Notes |
| :--- | :--- | :--- |
| `whisper` | [`WhisperController.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/audio/WhisperController.kt) + [`whisper_jni.cpp`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/cpp/whisper_jni.cpp) | On-device `whisper.cpp 1.9.6-dev` JNI (`arm64-v8a`), loads GGML `.bin` models downloaded via `ModelInstaller`. |
| `vps` | [`CloudWhisperController.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/audio/CloudWhisperController.kt) + [`site/server.py`](https://github.com/ItzPhantomm/FluentFlow/blob/main/site/server.py) | Records 16 kHz mono PCM16 WAV in memory, sends `POST` with `X-App-Key`. Server runs `whisper-cli` with `-t 3`, `nice -n 10`, semaphore=2, wipes audio immediately from `/dev/shm`. |
| `cloudflare` | [`CloudWhisperController.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/audio/CloudWhisperController.kt) + [`cloudflare/worker.js`](https://github.com/ItzPhantomm/FluentFlow/blob/main/cloudflare/worker.js) | Sends WAV to user-deployed Cloudflare Worker (`env.AI` Whisper binding + `APP_API_KEY` secret). |
| `groq` | [`CloudWhisperController.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/audio/CloudWhisperController.kt) | Multipart upload to `api.groq.com/openai/v1/audio/transcriptions` using `whisper-large-v3-turbo` and user's own `gsk_` key. |
| `android` | [`SpeechController.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/audio/SpeechController.kt) | Android `SpeechRecognizer` with strict `Handler` pause timer (ambient RMS never resets timeout), `sessionSeq` guard, `EXTRA_MAX_RESULTS=5`, `EXTRA_BIASING_STRINGS`, and `Auto-detect` accent (API 34+). |

### Fallback & Health Check
- `CloudWhisperController.testEndpoint()` performs a GET health/auth check against `/api/health` (VPS), `/health` (Cloudflare), or `/openai/v1/models` (Groq) and returns round-trip latency in `ms`.
- When `autoFallbackEngine` is enabled, remote STT failures automatically fall back to installed local Whisper or Android `SpeechRecognizer` in both `FloatingBubbleService` and `FluentFlowVoiceIme`.

---

## 2. Text Processing Pipeline (Rust + Optional On-Device LLM)

- **Rust core (`rust/fluentflow-core/src/`):**
  - [`pipeline.rs`](https://github.com/ItzPhantomm/FluentFlow/blob/main/rust/fluentflow-core/src/pipeline.rs): `WritingStyle` (`Auto`, `Clean`, `Professional`, `Concise`, `Bullets`, `Email`, `Code`, `Verbatim`), filler removal (`off`/`light`/`balanced`/`aggressive`), stutter collapsing, self-corrections (`scratch that`, `wait no`, `never mind`, `let me rephrase`), spoken punctuation commands, contractions, and `Code` / Terminal mode (`dash m`, `double dash`, `pipe`, `redirect`, `snake case`, `camel case`, `kebab case`, no trailing auto-period).
  - [`dictionary.rs`](https://github.com/ItzPhantomm/FluentFlow/blob/main/rust/fluentflow-core/src/dictionary.rs): longest-match-first word-boundary dictionary & multi-line snippet replacement.
  - [`audio.rs`](https://github.com/ItzPhantomm/FluentFlow/blob/main/rust/fluentflow-core/src/audio.rs): PCM16 dBFS / RMS speech activity analyzer.
  - [`model.rs`](https://github.com/ItzPhantomm/FluentFlow/blob/main/rust/fluentflow-core/src/model.rs): categorized model catalog (`core`, `stt`, `vad`, `text`) and prompt builder.
  - [`lib.rs`](https://github.com/ItzPhantomm/FluentFlow/blob/main/rust/fluentflow-core/src/lib.rs): Android JNI exports + unit tests (7/7 passing).
  - [`intent.rs`](https://github.com/ItzPhantomm/FluentFlow/blob/main/rust/fluentflow-core/src/intent.rs): Sub-ms offline Rust intent router for Flow assistant with phonetic app aliases and instant device utilities.
- **Android bridge:** [`NativeBridge.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/core/NativeBridge.kt) calls `libfluentflow_core.so`, expands local-timezone `{{date}}` / `{{time}}` snippet placeholders, and resolves per-app style rules (`resolveEffectiveStyle`).
- **Optional LLM pass:** When `unifiedPipeline` is enabled, `MainActivity.runActiveModelPolish()` invokes **MediaPipe GenAI** (`com.google.mediapipe:tasks-genai:0.10.27`) on downloaded `.task` models (e.g., Qwen 2.5, Gemma 3) with `Backend.CPU` fallback.

---

## 3. Injection, IME, Quick Settings & Safety

- **Accessibility auto-insert:** [`FluentAccessibilityService.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/overlay/FluentAccessibilityService.kt)
  - Detects focused editable fields (`rootInActiveWindow` first, then active/focused app windows, ignoring IMEs/overlays).
  - Strips placeholder hints (`isShowingHintText`, `hintText`, `Message @`, `Message #`, `Message ChatGPT`, `Ask anything`).
  - Tracks `onUnbind()` + `isStuckOff()` detection for Android's silently-killed Accessibility state and respects strict Auto-Copy OFF (snapshots & restores clipboard after `1.2s` on `ACTION_PASTE` fallback).
  - Returns `InjectResult.PASSWORD_PROTECTED` when `node.isPassword` is true (never injects or copies to clipboard).
- **Floating Pill:** [`FloatingBubbleService.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/overlay/FloatingBubbleService.kt)
  - Foreground microphone overlay service supporting all 5 engines, frosted Rose Red / Cobalt / Green states, rolling 5-bar voice-reactive waveform, transcribing spinner, main-thread callback dispatch, edge snapping, and smooth drag handling (`scaledTouchSlop` + cancelled in-flight animators).
- **Voice Keyboard (IME):** [`FluentFlowVoiceIme.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/ime/FluentFlowVoiceIme.kt)
  - Commits directly via `InputConnection.commitText()` for apps like Termux whose custom `Canvas` ignores Accessibility injection.
- **Quick Settings Tile & Shortcuts:** [`FluentTileService.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/overlay/FluentTileService.kt) and [`shortcuts.xml`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/res/xml/shortcuts.xml).

---

## 4. Storage, Privacy & Backup

- **Persistence:** [`AppRepository.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/data/AppRepository.kt) stores preferences, dictionary/snippets, per-app style rules, cumulative `FlowStats`, and up to 200 history clips locally in `SharedPreferences` (`fluentflow_store`).
- **Backups:** `exportBackupJson(includeKeys = false)` intentionally omits endpoint URLs and API keys by default.
- **Updates:** [`AppUpdater.kt`](https://github.com/ItzPhantomm/FluentFlow/blob/main/android/app/src/main/java/com/fluentflow/app/update/AppUpdater.kt) checks GitHub Releases for `ItzPhantomm/FluentFlow` and installs APKs via `FileProvider`.
- **No telemetry:** Zero analytics SDKs, zero ad networks, zero hardcoded personal credentials.
