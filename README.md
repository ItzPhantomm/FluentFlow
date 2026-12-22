<p align="center">
  <img src="./branding/hero-banner.svg" width="900" alt="FluentFlow — Open-source voice dictation and AI assistant for Android" />
</p>

<p align="center">
  <a href="https://github.com/ItzPhantomm/FluentFlow/releases/latest"><img src="https://img.shields.io/github/v/release/ItzPhantomm/FluentFlow?style=flat-square&color=1B6EF3&label=release" alt="Latest release" /></a>
  <a href="./LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-00B4D8?style=flat-square" alt="Apache-2.0 license" /></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0 or newer" />
  <img src="https://img.shields.io/badge/core-Rust-orange?style=flat-square&logo=rust" alt="Rust core" />
  <img src="https://img.shields.io/badge/STT-whisper.cpp-4f93ff?style=flat-square" alt="whisper.cpp" />
</p>

<p align="center">
  <a href="https://github.com/ItzPhantomm/FluentFlow/releases/latest"><strong>Download APK</strong></a> ·
  <a href="https://rookieenough.github.io/Orion-Data/app/?id=fluentflow">Orion Store (screenshots)</a> ·
  <a href="./ARCHITECTURE.md">Architecture</a> ·
  <a href="./llms.txt">llms.txt</a>
</p>

<br/>

Talking on a phone is faster than typing on one. Most voice keyboards dump every "um" and false start straight into your message, while polished alternatives ask for a monthly subscription.

**FluentFlow** is a free, open-source Android dictation app with a small built-in assistant (**Flow**). Tap the floating pill, talk the way you normally think, and the cleaned text lands in whatever app is open. No account, no subscription, and no telemetry.

<p align="center">
  <img src="./branding/pill-flow.svg" width="900" alt="FluentFlow floating pill states: Listening, Rust cleanup, Edit Mode, and Field locked" />
</p>

---

## What it does

- **Floating pill anywhere:** A frosted pill stays along the edge of your screen. Tap it to talk; a rolling five-bar waveform reacts to your voice, switches to a spinner while cleaning, and inserts the result when done.
- **Rust text cleanup:** Strips fillers, stutters, and self-corrections (`scratch that`, `wait no`, `no actually`, `de fapt`, `perdón`), expands spoken punctuation and `{{date}}` / `{{time}}` snippets, and switches styles automatically (`Auto`, `Clean`, `Professional`, `Concise`, `Bullets`, `Email`, `Code`, `Verbatim`).
- **Edit Mode:** Highlight text in any app, tap the pill (the border turns amber), and say what to change, like *"turn into bullets"*, *"make it shorter"*, or *"uppercase"*. It replaces only the highlighted span. Works with your own AI key or offline through Rust for common edits.
- **Original-field lock and Paste again:** FluentFlow snapshots the active input field the moment you start speaking. If you switch apps mid-transcription, it saves the text instead of dropping it into the wrong chat. After writing, it reads the field back to verify before falling back to paste.
- **Multilingual Whisper hallucination guard:** An exact-match filter across 13 languages drops phantom silence phrases (like subtitle credits) and pairs with Groq `verbose_json` `no_speech_prob` segment checks.
- **Built-in voice keyboard for Termux:** Android blocks Accessibility typing in Termux's custom terminal canvas, so FluentFlow ships a compact IME (`FluentFlow Voice`) that commits text directly through `InputConnection`.
- **Paper drafting desk:** A quiet local notepad inside the app for longer voice drafts. Everything auto-saves on your phone as Markdown with one-tap formatting chips (`H1`, `Bullet`, `Task`, `Quote`, `Code`, `Date`).
- **Accessibility watchdog:** Detects when Android silently kills the Accessibility service in the background and surfaces a one-tap battery exemption shortcut.

---

## Speech engines

Pick whichever engine fits your phone, privacy preference, or connection. If a cloud engine fails and auto-fallback is on, FluentFlow switches to an installed local model or Android's built-in recognizer.

| Engine | Where audio runs | Notes |
| --- | --- | --- |
| `whisper.cpp` | On your phone | Loads GGML `.bin` models via JNI (`arm64-v8a`) |
| Android `SpeechRecognizer` | On-device / system | Fast zero-setup option with strict pause timer and accent auto-detect |
| Groq Whisper | Groq API (your key) | `whisper-large-v3-turbo` with `verbose_json` silence gating |
| Cloudflare Worker | Your own Worker | Deploy [`cloudflare/worker.js`](./cloudflare/worker.js) with `APP_API_KEY` |
| Self-hosted VPS | Your own server | Deploy [`site/server.py`](./site/server.py) — zero-retention RAM processing |

---

## Flow assistant

**Flow** is a separate, optional tab and overlay (`Hey Flow` wake word or pill long-press). It uses an obsidian-to-cobalt bottom deck and respects your own API keys.

| Layer | How it runs | Examples |
| --- | --- | --- |
| Offline Rust router | Local, under 1 ms, no API call | Timers, alarms, flashlight, volume, media, opening apps (including phonetic aliases), battery, clipboard, quick notes, local memory |
| Cloud or local AI | Your key (Groq, Gemini, NVIDIA NIM, OpenAI-compatible) or local `.task` model | Live model picker from `/models`, multi-turn chat, Markdown rendering, selectable reasoning effort with expandable trace, HTTP 429 cooldown tracking |
| Sensitive actions | Always asks first | Phone calls, SMS, and email drafts show a one-tap confirmation card |

Text-to-speech is muted by default.

---

## Privacy

- No FluentFlow servers, no accounts, and no analytics SDKs.
- No hardcoded URLs or API keys in the repository or APK.
- Password fields are blocked from both injection and clipboard copy.
- When **Auto-copy** is turned off, fallback pasting restores your previous clipboard afterward.
- Exported JSON backups exclude API keys and endpoint URLs unless you opt in.
- Opt-in **context-aware spelling** reads nearby non-password text to fix spoken names and never writes that screen text to history.

---

## Build from source

```bash
# 1. Run Rust core unit tests
cd rust/fluentflow-core && cargo test

# 2. Cross-compile Rust JNI libraries (requires cargo-ndk and Android NDK)
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 \
  -o ../../android/app/src/main/jniLibs build --release

# 3. Build the Android release APK
cd ../../android && ./gradlew --no-daemon assembleRelease
```

For a file-by-file map of every subsystem, see [ARCHITECTURE.md](./ARCHITECTURE.md).

## Credits & License

Licensed under [Apache-2.0](./LICENSE). Several reliability patterns — original-field insertion verification, Whisper subtitle-credit filtering, Edit Mode, and per-model rate-limit cooldowns — were adapted from ideas in [notype](https://github.com/nishant-Tiwari24/notype).
