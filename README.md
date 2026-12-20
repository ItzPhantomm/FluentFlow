# FluentFlow

A fast, zero-bloat, open-source offline voice dictation and text-polishing app for Android, built with a **native Rust core (v0.2.0)** and a **Material You (Jetpack Compose)** UI.

## Features (v1.7.0)
- **650 ms 60 FPS startup animation**: GPU-accelerated spring-scaled **F** mark and sweeping cyan wave ribbon (`PathMeasure`).
- **Animated smart onboarding**: Minimal 3-step setup with a lively 2-column Material You accent selector (all 8 options fit cleanly on screen), spring dot indicators, and live permission checkmarks; automatically skipped when Microphone, Overlay & Accessibility are already granted.
- **Minimal animated floating pill + Accessibility auto-insert**: Compact `42dp` frosted pill that expands into a live 5-bar voice-reactive waveform, injects text into editable fields (`ACTION_SET_TEXT` + placeholder hint protection for Discord), and supports Termux clipboard + `ACTION_PASTE` fallback.
- **Strict pause timer & Auto-detect accent**: Configurable `2s` / `5s` / `10s` / `30s` / `Manual` pause tolerance (ambient noise never resets the clock), plus `Auto-detect` (Android 14+), `System`, `en-IN`, `en-US`, `en-GB`, `en-AU`, `en-PH`, `en-NG`.
- **In-app Model Installer & Validation**: Built-in Rust engine v0.2.0, **Silero VAD v5** (`.onnx`), **Whisper Tiny/Base/Small/Large-v3 Turbo** (`.bin`), **Qwen 2.5 0.5B/1.5B** (`.task`), and **Gemma 3 1B / Gemma 3n E2B** (`.task`), plus a **Work together (Unified AI pipeline)** toggle. Includes `.task` header validation (`PK` ZIP / `TFL3`), `Content-Length` integrity checks, and CPU backend fallback.
- **Zero-config GitHub Updater + Changelog Viewer**: Automatically checks `ItzPhantomm/FluentFlow` releases, displays a clean expandable/scrollable changelog modal with **Update App**, **View on GitHub**, and **Dismiss**, and installs APKs via `FileProvider`.

## Runtime Architecture Note
- **Text AI (`.task`) models** (`Qwen 2.5`, `Gemma 3`) execute directly on-device via the bundled **MediaPipe GenAI** runtime (`LlmInference`).
- **Voice (`.bin`)** and **VAD (`.onnx`)** models (`Whisper`, `Silero VAD v5`) download and manage cleanly in **Models**; live speech-to-text currently uses Android's `SpeechRecognizer` until native `whisper.cpp` / ONNX Runtime JNI bindings are added.

## Build
```bash
cd rust/fluentflow-core && cargo test
./scripts/build-apk.sh
```

Output APK: `android/app/build/outputs/apk/release/app-release.apk`

## License
Apache-2.0
