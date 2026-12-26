"""9:16 Scene Blueprint & Auto-Export Pack — bundles episode assets into a downloadable ZIP."""

from __future__ import annotations

import io
import json
import zipfile

from jarvis.models import AnimationVoiceScript, CharacterProfile


def build_episode_pack_files(
    script: AnimationVoiceScript,
    locked_characters: list[CharacterProfile] | None = None,
) -> dict[str, str]:
    """Generate the exact 5 file payloads required for the Episode Pack ZIP."""
    locked_characters = locked_characters or []

    # 1. script.txt
    script_lines = [
        f"TITLE: {script.title}",
        f"SERIES: {script.series_name or 'Standalone'} | EPISODE: {script.episode_number or 'N/A'}",
        f"STYLE: {script.animation_style} | ASPECT: {script.aspect_ratio} | LANGUAGE: {script.language}",
        f"VOICE PERSONA: {script.voice_persona} | TARGET: {script.target_duration_sec}s | EST SPEECH: {script.actual_estimated_sec}s",
        "",
        "=== HOOK VARIANTS ===",
    ]
    for i, hk in enumerate(script.hooks, start=1):
        script_lines.append(f"{i}. {hk}")
    script_lines.append("")
    script_lines.append("=== SCENE BREAKDOWN ===")
    for s in script.scenes:
        script_lines.extend(
            [
                f"\n[SCENE {s.scene_number}] {s.timecode} ({s.word_count} words, ~{s.estimated_speaking_sec}s)",
                f"VISUAL: {s.visual_direction}",
                f"9:16 3D PROMPT: {s.prompt_9x16_3d or s.visual_direction}",
                f"CAMERA: {s.camera_motion}",
                f"CAPTION: {s.on_screen_text}",
                f"VOICEOVER: {s.voiceover_line}",
                f"DELIVERY: {s.delivery_cue}",
                f"SFX/BGM: {s.sfx_music}",
            ]
        )

    # 2. visual_prompts_9x16.txt
    prompt_lines = [
        f"# 9:16 ENGLISH 3D VISUAL PROMPTS — {script.title}",
        f"# Locked Characters: {', '.join(script.injected_characters) or 'None'}",
        "",
    ]
    for s in script.scenes:
        prompt_lines.append(f"--- SCENE {s.scene_number} ({s.timecode}) ---")
        prompt_lines.append(s.prompt_9x16_3d or s.visual_direction)
        prompt_lines.append("")

    # 3. voiceover_lines.txt
    vo_lines = [
        f"# VOICEOVER LINES ({script.language} | {script.voice_persona})",
        "",
    ]
    for s in script.scenes:
        vo_lines.append(f"[Scene {s.scene_number} | {s.timecode}] {s.voiceover_line}")
        if s.clean_spoken_text and s.clean_spoken_text != s.voiceover_line:
            vo_lines.append(f"  Clean TTS Text: {s.clean_spoken_text}")
    vo_lines.extend(["", "=== FULL CONTINUOUS VOICEOVER ===", script.full_voiceover_text])

    # 4. sfx_bgm_cues.txt
    sfx_lines = [
        f"# SFX & BGM CUE SHEET — {script.title}",
        "",
    ]
    for s in script.scenes:
        sfx_lines.append(f"{s.timecode} | Scene {s.scene_number} | {s.sfx_music}")

    # 5. episode_data.json
    episode_json = json.dumps(
        {
            "script": script.model_dump(),
            "locked_characters": [c.model_dump() for c in locked_characters],
        },
        indent=2,
        ensure_ascii=False,
    )

    return {
        "script.txt": "\n".join(script_lines) + "\n",
        "visual_prompts_9x16.txt": "\n".join(prompt_lines),
        "voiceover_lines.txt": "\n".join(vo_lines) + "\n",
        "sfx_bgm_cues.txt": "\n".join(sfx_lines) + "\n",
        "episode_data.json": episode_json,
    }


def build_episode_zip_bytes(
    script: AnimationVoiceScript,
    locked_characters: list[CharacterProfile] | None = None,
) -> bytes:
    """Bundle all 5 episode blueprint files into an in-memory ZIP archive."""
    files = build_episode_pack_files(script=script, locked_characters=locked_characters)
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, mode="w", compression=zipfile.ZIP_DEFLATED) as zf:
        for filename, content in files.items():
            zf.writestr(filename, content.encode("utf-8"))
    return buf.getvalue()
