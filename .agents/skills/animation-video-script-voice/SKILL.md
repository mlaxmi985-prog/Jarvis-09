---
name: animation-video-script-voice
description: >-
  Use this skill when the user asks to write an animation video script with
  voiceover direction, scene-by-scene visual cues, WPM pacing checks, SRT captions,
  or English/Hinglish/Hindi voice narration previews.
---

# Animation Video Script Writing & Voice Skill

## When to Activate
Activate whenever the user wants an animated explainer script, motion-comic/3D/2D storyboard script, or voiceover narration pack (`jarvis/skills/animation_voice_script.py`).

## Execution Workflow
1. Identify `topic`, `animation_style`, `voice_persona`, `language` (`English`, `Hinglish`, `Hindi`), `aspect_ratio`, and `duration_sec`.
2. Generate scene beats via `AnimationVoiceScriptSkill.generate(...)` ensuring each scene's spoken word count fits comfortably inside its timecode at the persona's WPM.
3. Produce:
   - 3 hook variants
   - Scene-by-scene Visual + Camera + On-Screen Text + Voiceover + Delivery Cue + SFX
   - Clean Voiceover transcript + `.srt` subtitles
4. Save exports safely under `workspace/exports/` using `resolve_safe_path`, and if TTS preview is explicitly enabled, synthesize via `09 VOICE` / `synthesize_voice_preview` (never invoking shell commands from user text).

## Validation
Run `pytest tests/test_jarvis.py -k animation` to verify scene timing, Hinglish generation, SRT formatting, and safe audio/export paths.
