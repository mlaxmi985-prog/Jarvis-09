"""09 VOICE — Push-to-talk / uploaded audio transcription preview, voiceover synthesis, and strict command safety."""

from __future__ import annotations

from pathlib import Path
from typing import Any

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.config import resolve_safe_path
from jarvis.models import AgentId, AnimationVoiceScript, VoiceOutput
from jarvis.skills.animation_voice_script import AnimationVoiceScriptSkill


class VoiceAgent(BaseAgent):
    agent_id = AgentId.VOICE

    def __init__(self) -> None:
        self.anim_skill = AnimationVoiceScriptSkill()

    def transcribe_audio_file(
        self, audio_path: str | Path, whisper_enabled: bool, whisper_model: str = "base"
    ) -> tuple[str, str]:
        """Safely transcribe uploaded/recorded audio when Whisper is enabled & installed."""
        safe_path = resolve_safe_path(audio_path)
        if not safe_path.exists():
            return "", "AUDIO_FILE_MISSING"

        if not whisper_enabled:
            return (
                "",
                "WHISPER_DISABLED (Enable Whisper in Settings or type/edit transcript manually below)",
            )

        try:
            import whisper  # type: ignore

            model = whisper.load_model(whisper_model)
            result = model.transcribe(str(safe_path))
            text = str(result.get("text", "")).strip()
            return text, f"WHISPER_LOCAL ({whisper_model})"
        except ImportError:
            return (
                "",
                "WHISPER_NOT_INSTALLED (Install optional openai-whisper dependency from README to transcribe audio locally)",
            )
        except Exception as exc:
            return "", f"WHISPER_ERROR ({type(exc).__name__})"

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> VoiceOutput:
        params = params or {}
        transcript = str(params.get("transcript") or "").strip()
        engine = "MANUAL_PREVIEW"
        blocked_reason: str | None = None

        audio_path = params.get("audio_path")
        if audio_path:
            try:
                t_text, engine = self.transcribe_audio_file(
                    audio_path=audio_path,
                    whisper_enabled=ctx.settings.whisper_enabled,
                    whisper_model=ctx.settings.whisper_model,
                )
                if t_text:
                    transcript = t_text
            except Exception as exc:
                blocked_reason = str(exc)
                engine = "PATH_BLOCKED"

        if transcript:
            safe_ok, reason = ctx.guardian.check_command_safety(transcript, source="voice")
            if not safe_ok:
                blocked_reason = reason
                ctx.storage.log_audit(
                    ctx.run_id,
                    "VOICE+GUARDIAN",
                    "voice_command_blocked",
                    str(reason),
                    severity="critical",
                )

        # Optional TTS read-aloud for response or animation voiceover script
        audio_out: str | None = None
        tts_mode = "TTS_DISABLED"
        text_to_speak = str(params.get("text_to_speak") or "").strip()

        content_out = ctx.shared_outputs.get("CONTENT", {})
        anim_payload = content_out.get("animation_voice_script")
        if not text_to_speak and isinstance(anim_payload, dict):
            text_to_speak = str(anim_payload.get("full_voiceover_text", "")).strip()

        if text_to_speak and ctx.settings.tts_enabled:
            dummy_script = (
                AnimationVoiceScript.model_validate(anim_payload)
                if isinstance(anim_payload, dict)
                else AnimationVoiceScript(
                    script_id=f"tts-{ctx.run_id[:8]}",
                    title="Voice Read-Aloud",
                    topic="Voice Reply",
                    animation_style="Voiceover",
                    voice_persona=ctx.settings.tts_voice,
                    language="English",
                    aspect_ratio="N/A",
                    target_duration_sec=30,
                    actual_estimated_sec=15.0,
                    full_voiceover_text=text_to_speak,
                )
            )
            audio_out, tts_mode = self.anim_skill.synthesize_voice_preview(dummy_script, tts_enabled=True)
        elif text_to_speak:
            tts_mode = "TTS_DISABLED (Enable TTS in Settings for audio synthesis)"

        return self.validate_output(
            VoiceOutput,
            VoiceOutput(
                data_mode="LOCAL_VOICE",
                transcript=transcript,
                transcription_engine=engine,
                requires_confirmation=True,
                safety_checked=blocked_reason is None,
                blocked_reason=blocked_reason,
                audio_output_path=audio_out,
                tts_mode=tts_mode,
                continuous_recording=False,
            ),
        )
