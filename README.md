<p align="center">
  <img src="https://raw.githubusercontent.com/ItzPhantomm/FluentFlow/main/branding/renders/fluentflow-mark.png" width="96" alt="FluentFlow Logo" />
</p>

<h1 align="center">FluentFlow</h1>

<p align="center">
  <strong>Fast, open-source, offline-first AI voice dictation &amp; text polishing for Android.</strong><br/>
  Native Rust core · On-device <code>whisper.cpp</code> · Multi-engine STT · Floating Pill &amp; Voice Keyboard · Zero bloat
</p>

<p align="center">
  <a href="https://github.com/ItzPhantomm/FluentFlow/releases/latest"><img src="https://img.shields.io/github/v/release/ItzPhantomm/FluentFlow?style=flat-square&color=1B6EF3" alt="Latest Release" /></a>
  <a href="https://github.com/ItzPhantomm/FluentFlow/blob/main/LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-00B4D8?style=flat-square" alt="License Apache-2.0" /></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Rust-0.2.0-orange?style=flat-square&logo=rust" alt="Rust Core" />
  <img src="https://img.shields.io/badge/whisper.cpp-1.9.6--dev-4f93ff?style=flat-square" alt="whisper.cpp" />
</p>

<p align="center">
  <a href="https://github.com/ItzPhantomm/FluentFlow/releases/latest"><strong>Download Latest APK (v2.4.0)</strong></a> ·
  <a href="./ARCHITECTURE.md">Architecture Deep-Dive</a> ·
  <a href="./llms.txt">AI / LLM Audit Index (llms.txt)</a>
</p>

---

## Why FluentFlow?

FluentFlow is a clean-room, Apache-2.0 Android alternative to paid AI dictation tools like Wispr Flow. You own your speech pipeline: run **100% locally** on your phone with Rust + `whisper.cpp`, plug in your own **zero-retention VPS**, deploy a **Cloudflare Worker**, bring a **Groq API key**, or use **Android's built-in SpeechRecognizer**—with no subscription required.

---

## Features (`v2.4.0`)

- **5 Interchangeable Speech Engines** (available in-app, Floating Pill, and Voice Keyboard):
  - **Local `whisper.cpp` (`libwhisper_jni.so`)**: on-device ARM64 GGML Whisper (`tiny`/`base`/`small`/`large-v3-turbo` `.bin` models)
  - **Self-Hosted VPS Whisper (`site/server.py`)**: bring your own HTTPS endpoint with `X-App-Key` auth, 3-thread CPU cap, and zero-retention RAM-only processing
  - **Cloudflare Workers AI (`cloudflare/worker.js`)**: deploy your own Worker with `env.AI` + `APP_API_KEY` secret
  - **Groq Whisper (`whisper-large-v3-turbo`)**: bring your own `gsk_...` key
  - **Android `SpeechRecognizer`**: system/offline speech with `Auto-detect` accent (API 34+), `EXTRA_MAX_RESULTS=5`, and biasing strings
- **Sub-Millisecond Native Rust Core (`rust/fluentflow-core`)**:
  - Filler word/phrase removal (`off` / `light` / `balanced` / `aggressive`), stutter collapsing, spoken self-corrections (`scratch that`, `wait no`, `never mind`, `let me rephrase`), punctuation commands, contractions, and longest-match custom dictionary
  - **8 Writing Styles**: `Auto`, `Clean`, `Professional`, `Concise`, `Bullets`, `Email`, **`Code` (Terminal/CLI mode)**, and `Verbatim`
  - **Code / Terminal Mode**: auto-activates for Termux (`dash m` → `-m`, `double dash` → `--`, `pipe` → `|`, `redirect` → `>`, `and and` → `&&`, `snake case`, `camel case`, `kebab case`, no trailing period)
  - **Dynamic Voice Snippets**: multi-line templates with local `{{date}}` and `{{time}}` expansion
  - **Per-App Style Rules**: map Android packages (`com.termux → code`, `com.discord → concise`, `com.google.android.gm → email`, or any custom package)
- **Everywhere Dictation**:
  - **Floating Pill (`FloatingBubbleService`)**: smooth edge-snapping `42dp` frosted pill with live 5-bar waveform and Accessibility auto-insert (`ACTION_SET_TEXT` + Discord/React Native fallback + `Message @`/`#` hint stripping)
  - **FluentFlow Voice Keyboard (`FluentFlowVoiceIme`)**: `InputMethodService` committing directly via `InputConnection.commitText()` (works natively inside Termux's Canvas `TerminalView`)
  - **Android Quick Settings Tile (`FluentTileService`)** & **App Shortcuts** (`Start Dictation`, `Toggle Floating Pill`, `Switch Voice Keyboard`)
- **Reliability, Privacy & Polish**:
  - **Test Connection Button** showing live round-trip latency (`ms`), engine name, and auth status for VPS/Cloudflare/Groq
  - **Auto-Fallback if Offline**: Cloud STT failure automatically falls back to local Whisper or Android STT
  - **Password Field Guard**: blocks both text injection and clipboard copy inside `isPassword` inputs
  - **Flow Stats & History Tools**: total words, estimated minutes saved, fillers removed, avg Rust latency (`µs`), search/style filters, Markdown (`.md`) export
  - **Backup & Restore**: export/import dictionary, snippets, per-app rules, and preferences as JSON (**API keys excluded by default**)
  - **Theme Switcher**: signature **FluentFlow Brand** (Cobalt `#1B6EF3` + Cyan `#00B4D8`), **Material You**, **Obsidian Dark**, and **Glacier Light**
  - **Built-in GitHub Updater**: auto-checks releases on startup, renders Markdown changelogs, and installs APKs via `FileProvider`

---

## Architecture Overview

```mermaid
flowchart TD
    UI["Jetpack Compose UI / Floating Pill / Voice IME / QS Tile"]
    STT["Speech Engines: whisper.cpp | VPS | Cloudflare | Groq | Android STT"]
    FB["Auto-Fallback (Cloud → Local Whisper → Android STT)"]
    RS["rust/fluentflow-core (JNI: arm64-v8a / armeabi-v7a / x86_64)"]
    LLM["Optional MediaPipe GenAI (.task: Qwen 2.5 / Gemma 3)"]
    OUT["AccessibilityService (Password Guard) / InputConnection.commitText()"]

    UI --> STT
    STT -. "on error/offline" .-> FB
    FB --> RS
    STT --> RS
    RS -. "if Unified Pipeline ON" .-> LLM
    LLM --> OUT
    RS --> OUT
```

For file-by-file technical details and source links, see **[ARCHITECTURE.md](./ARCHITECTURE.md)** and **[llms.txt](./llms.txt)**.

---

## Privacy & Security Model

- **Zero hardcoded endpoints or keys:** Neither the APK nor this repository contains any personal server URLs, API keys, or tokens.
- **Zero-retention self-hosted STT (`site/server.py`):** Audio is written to `/dev/shm` and deleted immediately after transcription, with `X-App-Key` authentication and a 3-thread CPU cap (`nice -n 10`, concurrency semaphore = 2).
- **Password field protection:** `FluentAccessibilityService` returns `PASSWORD_PROTECTED` before touching the clipboard or injecting text into password fields.
- **Safe backups:** Exported JSON backups exclude `vpsEndpointUrl`, `cloudflareWorkerUrl`, `apiKey`, and `groqApiKey` by default.
- **Local-only history & stats:** Stored strictly in Android `SharedPreferences` (`fluentflow_store`).

---

## Platform Support & Key Dependencies

| Component | Details |
| :--- | :--- |
| **Platform** | Android 8.0+ (API 26+), target/compile SDK modern AndroidX |
| **Native Rust Core** | `rust/fluentflow-core` (`v0.2.0`), built via `cargo-ndk` for `arm64-v8a`, `armeabi-v7a`, `x86_64` |
| **On-Device Whisper** | `whisper.cpp 1.9.6-dev` JNI (`android/app/src/main/cpp/whisper_jni.cpp`), bundled `libwhisper_jni.so` (`arm64-v8a` with ARM FMA) |
| **On-Device Text AI (optional)** | `com.google.mediapipe:tasks-genai:0.10.27` (`LlmInference`, CPU backend fallback) |
| **UI** | Kotlin + Jetpack Compose + Material 3 / Material You |
| **Optional Backends** | Self-hosted Python `site/server.py` (`whisper-cli`) or Cloudflare Workers (`cloudflare/worker.js`, `wrangler.toml`) |
| **License** | Apache-2.0 |

---

## Build from Source

```bash
# 1. Run Rust core unit tests (6/6)
cd rust/fluentflow-core && cargo test

# 2. Cross-compile Rust JNI libs for Android (requires cargo-ndk + Android NDK)
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 \
  -o ../../android/app/src/main/jniLibs build --release

# 3. Build Android release APK
cd ../../android && ./gradlew --no-daemon assembleRelease
```

Output APK: `android/app/build/outputs/apk/release/app-release.apk`

## License

Licensed under the [Apache License 2.0](./LICENSE).
