<p align="center">
  <img src="https://raw.githubusercontent.com/ItzPhantomm/FluentFlow/main/branding/renders/fluentflow-mark.png" width="96" alt="FluentFlow Logo" />
</p>

<h1 align="center">FluentFlow</h1>

<p align="center">
  <strong>Open-source Android AI voice dictation &amp; Jarvis-style assistant (<code>Flow</code>).</strong><br/>
  Native Rust core · On-device <code>whisper.cpp</code> · Multi-engine STT · Reasoning-enabled AI assistant · Zero bloat
</p>

<p align="center">
  <a href="https://github.com/ItzPhantomm/FluentFlow/releases/latest"><img src="https://img.shields.io/github/v/release/ItzPhantomm/FluentFlow?style=flat-square&color=1B6EF3" alt="Latest Release" /></a>
  <a href="https://github.com/ItzPhantomm/FluentFlow/blob/main/LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-00B4D8?style=flat-square" alt="License Apache-2.0" /></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Rust-0.2.0-orange?style=flat-square&logo=rust" alt="Rust Core" />
  <img src="https://img.shields.io/badge/whisper.cpp-1.9.6--dev-4f93ff?style=flat-square" alt="whisper.cpp" />
</p>

<p align="center">
  <a href="https://github.com/ItzPhantomm/FluentFlow/releases/latest"><strong>Download Latest APK</strong></a> ·
  <a href="./ARCHITECTURE.md">Architecture Deep-Dive</a> ·
  <a href="./llms.txt">AI / LLM Audit Index (llms.txt)</a>
</p>

---

## Why FluentFlow?

FluentFlow combines a fast, Apache-2.0 **Wispr Flow alternative** with **Flow** — a built-in, action-executing **Jarvis-style AI assistant** for Android. Run **100% locally** with Rust + `whisper.cpp`, plug in your own **zero-retention VPS**, deploy a **Cloudflare Worker (`whisper-large-v3-turbo`)**, or bring your own **Groq / Gemini / NVIDIA NIM / Custom OpenAI-compatible** API key — zero subscriptions, zero hardcoded credentials.

---

## Meet `Flow` — Jarvis-Style Android AI Assistant

- **Custom `Flow` Assistant Deck & System-Wide Overlay:** Pure obsidian (`#000000`) rising into a deep cobalt bottom glow, hollow rotating blue/cyan ribbon orb, muted `Hello Flow` greeting, bold `How can I help you today?` headline, and frosted `Ask anything…` pill with a 5-bar voice waveform. Works over any app via `WindowManager.TYPE_APPLICATION_OVERLAY` (bypassing Android 10–15 background launch blocks).
- **Live Voice Mode:** Fullscreen hands-free conversation loop (**Listen → Think → Speak → Auto-Listen**).
- **Model Reasoning Effort & Clean Expandable Trace:** Select **`Off` / `Low` / `Medium` / `High`** reasoning inside Flow Settings. Replies with thinking traces show a flat, full-width **`Reasoning · 1.2s` / `Show` / `Hide`** row that expands `<think>`, `reasoning_content`, or Gemini `thought: true` traces cleanly.
- **Full Markdown Rendering:** Headings, bullet lists, **bold**, *italic*, `` `inline code` `` pills, and scrollable fenced code blocks render cleanly inside Flow chat & overlay.
- **Fetch Live Models Picker:** Pulls **only active, non-EOL models** directly from **NVIDIA NIM**, **Gemini**, **Groq**, or **Custom** `/models` endpoints — no dead hardcoded fallbacks.
- **Multi-Turn Memory:** Sends recent conversation turns so follow-ups work naturally.
- **Custom Wake Word & Multi-Sample Voiceprint:** Set any keyword (default `"Hey Flow"`), support one-shot commands (`"Hey Flow open YouTube"`), and enroll 3–5 spectral voiceprint samples across accents.
- **Tier 1 Offline Rust Intent Router (`<1 ms`, zero API calls):** Flashlight, timers, alarms, volume/mute, media playback, open apps (with phonetic alias fixes like `"you too"` → `YouTube`), URLs, Accessibility global actions (`home`/`back`/`recents`/`screenshot`/`lock`), battery, date/time, clipboard, quick notes, local Memory, and multi-command chaining.
- **Tier 2 Tools (with 1-tap Confirm Cards for sensitive actions):** Camera, Calendar events, Share sheet, Email drafts, Play Store search, Sound/DND settings, Navigation, Google/YouTube search, Calls & SMS.
- **Separate Flow Settings:** Muted TTS by default, optional `ACTION_ASSIST` default digital assistant support, inline Local `.task` AI model installer.

---

## Voice Dictation & Text Polishing

- **5 Speech Engines:** On-device `whisper.cpp`, Self-hosted VPS (`site/server.py`, zero-retention RAM), Cloudflare Workers AI (`@cf/openai/whisper-large-v3-turbo`), Groq Whisper (`whisper-large-v3-turbo`), and Android `SpeechRecognizer` — with **Auto-Fallback** and live **Test Connection** latency probes.
- **Native Rust Core (`rust/fluentflow-core`):** Filler removal, stutter collapsing, spoken self-corrections (`scratch that`, `wait no`), spoken punctuation, longest-match dictionary + dynamic `{{date}}`/`{{time}}` snippets, and **8 styles**: `Auto`, `Clean`, `Professional`, `Concise`, `Bullets`, `Email`, **`Code` (Termux/CLI mode)**, and `Verbatim`.
- **Everywhere Dictation:** Floating Pill (`FloatingBubbleService` — frosted Rose Red / Cobalt / Green states with rolling 5-bar voice-reactive waveform & transcribing spinner), **FluentFlow Voice Keyboard** (`InputConnection.commitText()` for Termux), **Accessibility Auto-Stop Guard** + 1-tap Battery Optimization exemption, **Quick Settings Tile**, App Shortcuts, and **Password Field Guard**.
- **Extras:** Per-app style rules, Flow Stats, Markdown history export, key-free JSON backup/restore, Brand Cobalt/Cyan + Material You theme switcher, and built-in GitHub updater.

---

## Privacy & Security Model

- **Zero hardcoded URLs, keys, or telemetry.**
- **Zero-retention VPS & Cloudflare Worker:** audio wiped immediately from memory; `X-App-Key` auth required.
- **Password field guard:** blocks both injection and clipboard copy inside password inputs.
- **Safe backups:** API keys excluded from exported JSON backups by default.

## Build from Source

```bash
# 1. Run Rust core unit tests (7/7)
cd rust/fluentflow-core && cargo test

# 2. Cross-compile Rust JNI libs for Android (requires cargo-ndk + Android NDK)
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 \
  -o ../../android/app/src/main/jniLibs build --release

# 3. Build Android release APK
cd ../../android && ./gradlew --no-daemon assembleRelease
```

## License

Licensed under the [Apache License 2.0](./LICENSE).
