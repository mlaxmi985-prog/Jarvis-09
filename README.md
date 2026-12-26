# PROJECT JARVIS — Personal AI Operating System

> **Note:** PROJECT JARVIS starts cleanly offline with deterministic demo data and local SQLite persistence. External integrations (Gmail, Google Calendar, Whisper, TTS) remain disabled/read-only until individually authorized.

---

## 01 / What Is Included

- **Central Router (`jarvis/router.py`)**: Converts typed or voice-transcribed commands into dependency-tracked task DAGs with budget limits (`max_retries`, `max_tasks_per_run`, `max_runtime_seconds`, `max_api_spend_usd`) and live cancellation (**STOP** button).
- **Ten Specialist Agents (`jarvis/agents/`, `.claude/agents/`)**:
  1. **01 EMAIL** — Summarizes inbox messages, isolates untrusted prompt injections, drafts approval-gated replies.
  2. **02 CALENDAR** — Reads events in your configured IANA timezone, handles all-day events without drift, flags conflicts, proposes free slots.
  3. **03 RESEARCH** — Queries permitted curated sources and returns dated citations with links.
  4. **04 BUSINESS** — SQLite-backed projects, client tasks, deadlines, meeting prep using approved memory, and follow-up drafts.
  5. **05 FINANCE** — Deterministic `Decimal` CSV analyzer validating dates/currencies, computing category totals, and flagging missing/duplicate rows. Never initiates payments or trades.
  6. **06 CONTENT** — Generates 7-day content calendars, hooks, scripts, and runs the **Animation Video Script Writing & Voice Skill**.
  7. **07 BRIEFING** — Compiles daily morning intelligence with exactly 3 priorities and explicit missing/stale source indicators.
  8. **08 MEMORY** — Stores only user-confirmed preferences/facts with `source` & `timestamp` provenance; inspect, edit, and delete anytime.
  9. **09 VOICE** — Push-to-talk (manual only, never continuously recording) or uploaded audio preview, mandatory transcript review before routing, optional local Whisper & generic TTS.
  10. **10 GUARDIAN** — Deterministic policy engine enforcing read-only defaults, SHA-256 hash-bound expiring approvals, shell-injection blocking, path traversal guards, and secret redaction.
- **Animation Video Script Writing & Voice Skill (`jarvis/skills/animation_voice_script.py`, `.claude/skills/animation-video-script-voice/SKILL.md`)**:
  - Generates scene-by-scene visual & camera direction, kinetic captions, WPM-validated voiceover narration in **English**, **Hinglish**, or **Hindi**, `.srt` subtitles, and Voice Studio audio preview.
- **Premium Black & Orange Streamlit Dashboard (`app.py`)**:
  - Central command bar, emergency STOP button, 10 agent cards, Morning Briefing, Inbox, Calendar, Research, Projects, Finance, Content & Animation Studio, Voice Studio, Memory, Guardian Approval Queue + Audit Log, and Settings/Revocation.

---

## 02 / What Works Offline vs. Simulated vs. Requires Credentials

| Capability | Status Out of the Box | Notes |
|---|---|---|
| Central Router, Budgets, STOP Cancel | **Works 100% Offline** | Deterministic Python DAG orchestrator |
| Business Projects, Tasks, Memory, Audit Log | **Works 100% Offline** | Local SQLite (`workspace/db/jarvis.db`) |
| Finance CSV Import & Totals | **Works 100% Offline** | Uses `Decimal` arithmetic on sample or uploaded CSV |
| Animation Video Script & Voice Skill | **Works 100% Offline** | Generates scenes, WPM checks, `.srt`, `.md`, `.json`; optional WAV cue/TTS |
| GUARDIAN Security & Hash Approvals | **Works 100% Offline** | Independent deterministic policy rules (`config/policies.yaml`) |
| Inbox & Calendar | **Demo Data (Simulated)** | Uses `workspace/demo/*.json` until Gmail/Calendar OAuth is authorized |
| Research | **Curated Local Sources** | Live open-web crawling disabled by default |
| Voice Transcription (Whisper) | **Optional Dependency** | Requires `openai-whisper`; transcript edit box works offline |
| Text-to-Speech (TTS) | **Optional Local / Browser** | Uses `espeak-ng` / `pyttsx3` or browser generic Web Speech when enabled |
| Claude Code Subagents (`.claude/agents/`) | **Manual Handoff Only** | Dashboard does **not** auto-invoke `claude` CLI; run manually in Claude Code |

---

## 03 / Setup & Launch Instructions

### Mac / Linux
```bash
python3 -m venv .venv
source .venv/bin/activate
python -m pip install --upgrade pip
python -m pip install -r requirements.txt
python -m streamlit run app.py
```

### Windows (Command Prompt)
```cmd
python -m venv .venv
.venv\Scripts\activate
python -m pip install --upgrade pip
python -m pip install -r requirements.txt
python -m streamlit run app.py
```

### Running the Test Suite
```bash
pytest -v
```

---

## 04 / Connect Gmail and Google Calendar (Optional, Read-Only First)

1. In [Google Cloud Console](https://console.cloud.google.com/), create a project and enable **Gmail API** and **Google Calendar API**.
2. Configure the **OAuth consent screen** (add your own account as a Test User if in testing mode).
3. Create an **OAuth Client ID** (Desktop app) and store the client secrets JSON **outside** this repository (e.g. `~/.config/jarvis/client_secret.json`).
4. Install optional Google libraries inside your `.venv`:
   ```bash
   python -m pip install google-api-python-client google-auth-httplib2 google-auth-oauthlib
   ```
5. Authorize **read-only scopes first**:
   - `https://www.googleapis.com/auth/gmail.readonly`
   - `https://www.googleapis.com/auth/calendar.readonly`
6. Save tokens only inside `workspace/tokens/` (mode `0600`, gitignored). Never share tokens or commit `.env` or JSON credentials.
7. Keep `gmail_send_enabled` and `calendar_write_enabled` **disabled** until you explicitly opt in from **11 // Settings & Credentials**. Even when enabled, every outbound email or calendar mutation requires an explicit, unexpired, SHA-256 hash-bound human approval in **10 // Guardian, Approvals & Audit**.

### Token Revocation & Deletion
- From the dashboard: open **11 // Settings & Credentials** and click **Revoke & Delete Gmail Token** / **Revoke & Delete Calendar Token**.
- In Google Account: visit [Google Account Third-Party Access](https://myaccount.google.com/permissions) and remove access for your local OAuth app.

---

## 05 / Optional Voice Dependencies (Whisper & Local TTS)

- **Transcription (`openai-whisper`)**:
  ```bash
  python -m pip install openai-whisper
  ```
  (Requires `ffmpeg` installed on your OS.) Then enable **Whisper Local Transcription** in **11 // Settings & Credentials**.
- **Local Offline TTS (`pyttsx3` or `espeak-ng`)**:
  ```bash
  python -m pip install pyttsx3
  ```
  or install `espeak-ng` via Homebrew/apt. Enable **TTS Read-Aloud** in Settings.

---

## 06 / Five Commands + Briefing + Animation Voice Skill to Try

1. `JARVIS, brief me`
2. `JARVIS, summarize my unread emails and draft replies for review`
3. `JARVIS, prepare me for my next meeting using approved project notes`
4. `JARVIS, research five business opportunities and cite sources`
5. `JARVIS, summarize this month's expenses from my uploaded CSV`
6. `JARVIS, create a seven-day content plan with hooks and scripts`
7. `JARVIS, create a 60s Hinglish animation video script with voiceover cues`
8. `Sheru Episode 6 ka script likho`
9. `7 PM upload check karo`

---

## 07 / 9:16 Animation Production Studio & Optional Dependencies

Inside **07 // Content & Animation Studio**:
- **Character Consistency Vault**: Pre-populated with **Aarav** and **Sheru**; locked characters inject automatically into every scene's 9:16 English 3D visual prompt (`jarvis/studio/character_vault.py`).
- **One-Click Scene Voice-Over (.mp3)**: Parses `[Whisper]`, `[Suspenseful]`, `[Pause 0.5s]` tags cleanly (`jarvis/studio/tts_engine.py`).
  - **Google TTS**: install `pip install gtts` (zero API key) or set `GOOGLE_TTS_API_KEY`.
  - **ElevenLabs**: set `ELEVENLABS_API_KEY` (and optional `ELEVENLABS_VOICE_ID`) in `.env` or session input.
- **Episode Pack Auto-Export (.zip)**: Single download button bundling `script.txt`, `visual_prompts_9x16.txt`, `voiceover_lines.txt`, `sfx_bgm_cues.txt`, and `episode_data.json`.
- **Episode Series Tracker**: Local JSON tracker (`workspace/studio/episodes.json`) for Part 1 / Part 2 cliffhangers and `19:00 IST` (7:00 PM IST) drops across YouTube Shorts, Instagram Reels, and Facebook Reels.
- **Direct Video Generator Bridge**: Supports optional `VEO_API_KEY`, `LUMA_API_KEY`, and `KLING_API_KEY`, or falls back to copy-ready 9:16 prompts + one-click **Google Flow** launch links.
- **Auto-Clip Stitcher & Subtitle Overlay**: Concatenates `.mp4` scene clips, mixes `.mp3` voice-over + optional BGM, and burns `.srt` captions into a `1080x1920` `.mp4`. Requires OS `ffmpeg` (`sudo apt-get install ffmpeg` / `brew install ffmpeg`) or `pip install moviepy` (otherwise emits a portable render manifest + SRT).
- **Social Upload & Metricool Prep**: Generates YouTube Shorts, Instagram Reels, and Facebook Reels viral titles, captions, hashtags, thumbnail cues, bulk Metricool CSV/JSON, and an optional `METRICOOL_API_TOKEN` / webhook stub.

---

## 08 / Heavyweight All-in-One Master Android AI OS (`android_app/` — Omega-Prime) & Download Guide

- **`android_app/`**: Modular Multi-Language System-Level Android AI Operating System (`android:largeHeap="true"`, uncompressed `noCompress` model loading) organized cleanly into Kotlin packages (`agents/`, `automation/`, `bridge/`, `core/`, `cyberlab/`, `data/`, `emotion/`, `llm/`, `model/`, `nativecore/`, `security/`, `ui/`, `videostudio/`, `vision/`, `voice/`) + C++ NDK/JNI + GLSL ES 3.0 + SQLite + Python FastAPI Cloud Super-Brain:
  - **Authentic Indian Hindi Voice (`hi-IN`) & Emotion Engine**: `TextToSpeech` defaults explicitly to `Locale("hi", "IN")` (`en-IN` secondary, strictly excludes foreign accents), includes a Settings Accent Selector (`hi-IN`, `en-IN`, `en-GB` + Test Voice) and adaptive room-noise volume. `EmotionEngine` detects 6 live mood states in SQLite (`mood_logs`), dynamically adjusts voice tone/prosody, and shifts the 60 FPS GLSL Arc-Reactor Orb color (`#00E5FF` Cyan, `#FFB300` Gold, `#7C4DFF` Violet, `#FF3D00` Crimson) + HUD Mood pill.
  - **Deep Hands-Free Automation & Multi-Step Chaining**: `DeviceAutomationEngine` + `JarvisAccessibilityEngine` support screen scroll (`Niche scroll karo`, `Next reel`, `Swipe left/right`), tap visible UI elements (`Skip ad`, `[text] par click karo`), Screenshot (`GLOBAL_ACTION_TAKE_SCREENSHOT`), Quick Settings, WhatsApp Smart Send, YouTube Play/Search, Media controls, Maps Navigation, Timer/Alarm, Brightness/Ringer, Speaker Call / Last Missed Call, and chained commands (`aur` / `and` / `phir` / `then`).
  - **Autonomous OS Modes & Self-Evolving Skills**: Switch between `OS Core`, `Coder / Terminal`, and `Guardian / Security` modes, run Multi-Persona **Council Mode** (`Coder + Strategist + Critic`), teach SQLite `custom_skills` by voice (`"Naya skill banao: ..."`), and get Hindi Shift/Driving notification announcements (`JarvisNotificationService`) with `RemoteInput` reply & offline UPI SMS ledger tracking.
  - **HUD UI Polish, Desk HUD & Survival Controls**: Window-inset safe header layout (`topHudHeader` & `bottomOsNavBar`), OLED pure-black Charging Desk HUD, synthesized sci-fi SFX + haptics, Quick Gesture Pad (`W` WhatsApp, `T` Torch, `C` Camera), Second Brain FTS5 note search + Hardware Thermal/Compass Radar + Focus Shield, Decoy Guest Mode, 1-word Protocols (`Stealth` / `Shift` / `Night`), and Zero-Network SOS Morse Torch Beacon.
  - **Local Cybersecurity Practice Lab (`127.0.0.1:8088` Only)**: Embedded loopback-only educational OWASP sandbox (`LocalOwaspSandboxServer` for parameterized SQLi, XSS HTML-escape/CSP, IDOR, local CTF flags & XP rank) paired with offline `DefensiveCryptoAudit` (AES-256-GCM, SHA-256/MD5, Base64/Hex, JWT decoder, Password Entropy, and `PackageManager` permission/debuggable/allowBackup auditor).
  - **3D Animation Video & Hindi Voice-Over Studio**: Voice-triggered `"3D animation video banao [idea]"` generates timed 9:16 scenes, synthesizes `hi-IN` WAV narration via `TextToSpeech.synthesizeToFile()`, renders vertical `720x1280` H.264 `.mp4` videos with Ken-Burns animation and captions via `MediaCodec` + `MediaMuxer`, and exports cleanly to `Movies/JARVIS_Studio/` with `FileProvider`-safe Play/Share.
  - **Offline LLM Brain, C++ NDK & Vision**: `Qwen2.5-0.5B-Instruct-Q4_K_M.gguf` via `llamacpp-kotlin`, Sherpa-ONNX Silero VAD + Whisper Tiny int8 STT + Piper Neural TTS + `3DSpeaker` Voice Biometrics Lock, `jarvis_native.cpp` C++17 JNI telemetry/DSP, CameraX + ML Kit Vision/OCR, Phishing Guard, Secret Voice SOS, Termux bridge, LAN PC Sync Bridge, and AES-256 encrypted backup/restore.
- **`app.py` Mobile CSS**: Uses **Inter** typography and responsive `@media (max-width: 768px)` / `@media (max-width: 480px)` rules while keeping Streamlit bound to `127.0.0.1` ([.streamlit/config.toml](.streamlit/config.toml)).

### Build & Download Heavyweight `app-debug.apk` on GitHub Mobile (No PC / Android Studio Needed)
1. Open the **`mlaxmi985-prog/Jarvis-09`** repository in the **GitHub mobile app** (or mobile browser).
2. Tap the **Actions** tab at the top/menu.
3. Select **Build JARVIS Android APK** (`.github/workflows/build-apk.yml`).
4. Tap **Run workflow** -> select branch **`main`** -> tap **Run workflow** (it also runs automatically on every `git push`).
5. Wait for the green checkmark (runs Python `pytest`, downloads offline AI models, compiles C++ NDK + Kotlin, runs unit tests, and builds the APK), scroll down to **Artifacts**, and tap **`jarvis-app-debug-apk`** to download the `.zip` containing **`app-debug.apk`**.
6. Extract the `.zip` in your phone's Files app and tap **`app-debug.apk`** to install (enable *Install unknown apps* if prompted).

---

## 09 / Python FastAPI Cloud Super-Brain (`cloud_brain/app.py`)

Run the optional LAN/Cloud Super-Brain API server (thread-safe SQLite memory vault, chat history, voice macros, notes, `/studio/storyboard` 9:16 generator, CORS enabled, and graceful Devanagari Hindi no-key fallback when `GEMINI_API_KEY` is unset):

```bash
export GEMINI_API_KEY="your-key-optional"
uvicorn cloud_brain.app:app --host 0.0.0.0 --port 8000
```

Then select **Python FastAPI Cloud Brain** in the Android app's Brain settings and enter your server URL (e.g. `http://<your-pc-lan-ip>:8000` or `http://127.0.0.1:8000`).

