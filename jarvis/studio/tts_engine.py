"""One-Click Voice-Over & Audio Generator supporting ElevenLabs API, Google TTS, and inline emotion/pause tags."""

from __future__ import annotations

import base64
import importlib.util
import os
import re
from pathlib import Path
from typing import Any

import requests

from jarvis.config import redact_secrets, resolve_safe_path
from jarvis.models import ParsedVoiceCue

_TAG_RE = re.compile(r"\[([^\[\]]+)\]")
_PAUSE_RE = re.compile(r"^(?:pause|beat)\s*[:=]?\s*([0-9]+(?:\.[0-9]+)?)\s*s?$", re.IGNORECASE)


def parse_voice_tags(raw_text: str) -> tuple[str, list[ParsedVoiceCue], float]:
    """Parse inline [Whisper], [Suspenseful], [Pause 0.5s] cues cleanly from spoken script text."""
    text = str(raw_text or "")
    cues: list[ParsedVoiceCue] = []
    total_pause = 0.0

    for match in _TAG_RE.finditer(text):
        inner = match.group(1).strip()
        p_match = _PAUSE_RE.match(inner)
        if p_match:
            sec = float(p_match.group(1))
            total_pause += sec
            cues.append(ParsedVoiceCue(tag=inner, cue_type="pause", pause_seconds=sec))
        else:
            cues.append(ParsedVoiceCue(tag=inner, cue_type="emotion", pause_seconds=0.0))

    # Replace pause tags with subtle natural punctuation for TTS pacing, remove emotion tags cleanly
    def _replace_tag(m: re.Match[str]) -> str:
        inner = m.group(1).strip()
        if _PAUSE_RE.match(inner):
            return "... "
        return " "

    cleaned = _TAG_RE.sub(_replace_tag, text)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    return cleaned, cues, round(total_pause, 2)


class StudioTTSEngine:
    """Per-scene MP3 voice-over synthesis via ElevenLabs API or Google TTS (gTTS / Cloud TTS)."""

    DEFAULT_ELEVENLABS_VOICE = "21m00Tcm4TlvDq8ikWAM"

    def provider_status(self) -> dict[str, Any]:
        return {
            "elevenlabs_key_configured": bool(os.environ.get("ELEVENLABS_API_KEY", "").strip()),
            "gtts_installed": importlib.util.find_spec("gtts") is not None,
            "google_cloud_tts_key_configured": bool(os.environ.get("GOOGLE_TTS_API_KEY", "").strip()),
        }

    def synthesize_scene_mp3(
        self,
        script_id: str,
        scene_number: int,
        voiceover_line: str,
        provider: str = "gtts",
        language: str = "Hinglish",
        elevenlabs_api_key: str | None = None,
        elevenlabs_voice_id: str | None = None,
        google_tts_api_key: str | None = None,
        export_dir: str | Path = "workspace/exports",
    ) -> dict[str, Any]:
        """Generate an MP3 file for a single scene and return status metadata without leaking keys."""
        clean_text, parsed_cues, pause_sec = parse_voice_tags(voiceover_line)
        if not clean_text:
            return {
                "ok": False,
                "provider": provider,
                "mp3_path": None,
                "clean_text": "",
                "cues": [c.model_dump() for c in parsed_cues],
                "message": "Scene voiceover text is empty after tag parsing.",
            }

        safe_dir = resolve_safe_path(export_dir)
        safe_dir.mkdir(parents=True, exist_ok=True)
        out_path = safe_dir / f"{script_id}_scene_{scene_number:02d}.mp3"

        prov_norm = provider.strip().lower()
        if "eleven" in prov_norm:
            return self._run_elevenlabs(
                text=clean_text,
                cues=parsed_cues,
                pause_sec=pause_sec,
                out_path=out_path,
                api_key=elevenlabs_api_key or os.environ.get("ELEVENLABS_API_KEY", ""),
                voice_id=elevenlabs_voice_id or os.environ.get("ELEVENLABS_VOICE_ID", self.DEFAULT_ELEVENLABS_VOICE),
            )

        return self._run_google_tts(
            text=clean_text,
            cues=parsed_cues,
            pause_sec=pause_sec,
            out_path=out_path,
            language=language,
            google_api_key=google_tts_api_key or os.environ.get("GOOGLE_TTS_API_KEY", ""),
        )

    def _run_elevenlabs(
        self,
        text: str,
        cues: list[ParsedVoiceCue],
        pause_sec: float,
        out_path: Path,
        api_key: str,
        voice_id: str,
    ) -> dict[str, Any]:
        key = api_key.strip()
        if not key:
            return {
                "ok": False,
                "provider": "ElevenLabs API",
                "mp3_path": None,
                "clean_text": text,
                "pause_seconds": pause_sec,
                "cues": [c.model_dump() for c in cues],
                "message": (
                    "Missing ELEVENLABS_API_KEY. Add ELEVENLABS_API_KEY to .env or paste a session key in the Studio TTS panel "
                    "(never stored in git), or switch provider to Google TTS."
                ),
            }

        # Tune stability/style cleanly from parsed emotion cues
        emotions = {c.tag.lower() for c in cues if c.cue_type == "emotion"}
        stability = 0.42 if any(k in emotions for k in ("whisper", "suspenseful", "excited", "dramatic")) else 0.58
        style = 0.45 if emotions else 0.15

        url = f"https://api.elevenlabs.io/v1/text-to-speech/{voice_id.strip() or self.DEFAULT_ELEVENLABS_VOICE}"
        try:
            resp = requests.post(
                url,
                headers={
                    "xi-api-key": key,
                    "Content-Type": "application/json",
                    "Accept": "audio/mpeg",
                },
                json={
                    "text": text,
                    "model_id": "eleven_multilingual_v2",
                    "voice_settings": {
                        "stability": stability,
                        "similarity_boost": 0.78,
                        "style": style,
                    },
                },
                timeout=20,
            )
            if resp.status_code == 200 and resp.content:
                out_path.write_bytes(resp.content)
                return {
                    "ok": True,
                    "provider": "ElevenLabs API (eleven_multilingual_v2)",
                    "mp3_path": str(out_path),
                    "clean_text": text,
                    "pause_seconds": pause_sec,
                    "cues": [c.model_dump() for c in cues],
                    "message": f"Synthesized MP3 via ElevenLabs ({len(resp.content)} bytes).",
                }
            return {
                "ok": False,
                "provider": "ElevenLabs API",
                "mp3_path": None,
                "clean_text": text,
                "pause_seconds": pause_sec,
                "cues": [c.model_dump() for c in cues],
                "message": redact_secrets(f"ElevenLabs HTTP {resp.status_code}: {resp.text[:180]}"),
            }
        except Exception as exc:
            return {
                "ok": False,
                "provider": "ElevenLabs API",
                "mp3_path": None,
                "clean_text": text,
                "pause_seconds": pause_sec,
                "cues": [c.model_dump() for c in cues],
                "message": redact_secrets(f"ElevenLabs request failed ({type(exc).__name__}). Check network/key."),
            }

    def _run_google_tts(
        self,
        text: str,
        cues: list[ParsedVoiceCue],
        pause_sec: float,
        out_path: Path,
        language: str,
        google_api_key: str,
    ) -> dict[str, Any]:
        lang_code = "hi" if language.strip().lower() in ("hindi", "hinglish") else "en"

        # 1. Google Cloud Text-to-Speech API if API key is explicitly provided
        gkey = google_api_key.strip()
        if gkey:
            try:
                resp = requests.post(
                    f"https://texttospeech.googleapis.com/v1/text:synthesize?key={gkey}",
                    json={
                        "input": {"text": text},
                        "voice": {
                            "languageCode": "hi-IN" if lang_code == "hi" else "en-IN",
                            "ssmlGender": "NEUTRAL",
                        },
                        "audioConfig": {"audioEncoding": "MP3"},
                    },
                    timeout=15,
                )
                if resp.status_code == 200:
                    b64 = resp.json().get("audioContent", "")
                    if b64:
                        out_path.write_bytes(base64.b64decode(b64))
                        return {
                            "ok": True,
                            "provider": "Google Cloud TTS API",
                            "mp3_path": str(out_path),
                            "clean_text": text,
                            "pause_seconds": pause_sec,
                            "cues": [c.model_dump() for c in cues],
                            "message": f"Synthesized MP3 via Google Cloud TTS ({lang_code}).",
                        }
            except Exception:
                pass

        # 2. Optional gTTS library (zero API key required)
        if importlib.util.find_spec("gtts") is not None:
            try:
                from gtts import gTTS  # type: ignore

                tts = gTTS(text=text, lang=lang_code, slow=any("whisper" in c.tag.lower() for c in cues))
                tts.save(str(out_path))
                return {
                    "ok": True,
                    "provider": f"Google TTS (gTTS:{lang_code})",
                    "mp3_path": str(out_path),
                    "clean_text": text,
                    "pause_seconds": pause_sec,
                    "cues": [c.model_dump() for c in cues],
                    "message": f"Synthesized MP3 via gTTS ({lang_code}).",
                }
            except Exception as exc:
                return {
                    "ok": False,
                    "provider": "Google TTS (gTTS)",
                    "mp3_path": None,
                    "clean_text": text,
                    "pause_seconds": pause_sec,
                    "cues": [c.model_dump() for c in cues],
                    "message": f"gTTS synthesis error ({type(exc).__name__}); verify internet connectivity or use ElevenLabs/Browser voice.",
                }

        return {
            "ok": False,
            "provider": "Google TTS",
            "mp3_path": None,
            "clean_text": text,
            "pause_seconds": pause_sec,
            "cues": [c.model_dump() for c in cues],
            "message": (
                "Google TTS requires either `pip install gtts` (free MP3 export) or `GOOGLE_TTS_API_KEY` in .env. "
                "You can also use ElevenLabs API or the Browser Generic Voice Preview."
            ),
        }
