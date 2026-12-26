---
name: animation-video-script-voice
description: >-
  Use this skill when the user requests an animation video script, storyboard,
  animated explainer, 9:16 Reels/Shorts script, or voiceover-directed video script
  in English, Hindi, or Hinglish with scene timing, WPM pacing validation, and SRT/TTS output.
---

# Animation Video Script Writing & Voice Skill

This skill produces structured, timing-verified animation video scripts paired with voiceover delivery cues, SRT subtitles, and optional local TTS preview inside PROJECT JARVIS.

## Inputs to Collect or Infer
- **Topic**: Subject or goal of the animated video.
- **Animation Style**: `2d_explainer`, `3d_pixar_motion`, `anime_motion_comic`, `whiteboard_sketch`, or `shorts_kinetic_reels`.
- **Voice Persona**: `jarvis_strategist`, `warm_storyteller`, `high_energy_creator`, `cinematic_trailer`, or `hinglish_guide`.
- **Language**: `English`, `Hinglish`, or `Hindi`.
- **Duration & Aspect Ratio**: `15s`, `30s`, `60s`, `90s`, or `180s`; `9:16`, `16:9`, or `1:1`.

## Required Output Structure
1. **3 Viral Hook Variants** tailored to the chosen language.
2. **Scene-by-Scene Table / Beats** summing cleanly to target duration:
   - `Timecode` (`00:00 - 00:05`)
   - `Visual & Animation Direction` + `Camera Motion`
   - `On-Screen Text` (short 3-6 word kinetic caption)
   - `Voiceover Line` (trimmed to persona WPM so speech never overflows the scene!)
   - `Delivery Cue` (tone, pace WPM, `[pause 0.3s]`)
   - `SFX / BGM`
3. **Clean Voiceover Narration Script** + **SRT Subtitles** (`HH:MM:SS,000 --> HH:MM:SS,000`).
4. **Voice Integration**: Route spoken lines safely through `09 VOICE` / `AnimationVoiceScriptSkill.synthesize_voice_preview` without continuous mic recording or shell execution.

## Verification
Run `python -c "from jarvis.skills.animation_voice_script import AnimationVoiceScriptSkill; s = AnimationVoiceScriptSkill().generate('AI Workflow', language='Hinglish'); print(s.title, len(s.scenes), s.actual_estimated_sec)"` to verify deterministic generation and pacing.
