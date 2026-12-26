"""Animation Video Script Writing & Voice Skill.

Generates scene-by-scene animation scripts with visual/camera cues, locked 9:16 3D character
consistency prompts, timing/WPM validation, inline voice tag parsing ([Whisper], [Suspenseful],
[Pause 0.5s]), SRT captions, and optional local/cloud TTS audio.
"""

from __future__ import annotations

import math
import re
import shutil
import struct
import subprocess
import uuid
import wave
from pathlib import Path
from typing import Any

from jarvis.config import get_animation_skill_config, resolve_safe_path
from jarvis.models import AnimationScene, AnimationVoiceScript
from jarvis.studio.character_vault import CharacterVault
from jarvis.studio.tts_engine import parse_voice_tags


def _format_mmss(sec: int) -> str:
    m, s = divmod(max(0, int(sec)), 60)
    return f"{m:02d}:{s:02d}"


def _format_srt_time(sec: int) -> str:
    h, rem = divmod(max(0, int(sec)), 3600)
    m, s = divmod(rem, 60)
    return f"{h:02d}:{m:02d}:{s:02d},000"


class AnimationVoiceScriptSkill:
    """Produces production-ready animation scripts paired with character consistency and voice cues."""

    def __init__(self, character_vault: CharacterVault | None = None) -> None:
        raw_cfg = get_animation_skill_config().get("skill", {})
        self.styles: dict[str, dict[str, Any]] = raw_cfg.get("animation_styles", {})
        self.personas: dict[str, dict[str, Any]] = raw_cfg.get("voice_personas", {})
        self.default_wpm: int = int(raw_cfg.get("default_wpm", 135))
        self.character_vault = character_vault or CharacterVault()

    def list_styles(self) -> dict[str, dict[str, Any]]:
        return self.styles

    def list_personas(self) -> dict[str, dict[str, Any]]:
        return self.personas

    def generate(
        self,
        topic: str,
        animation_style: str = "3d_pixar_motion",
        voice_persona: str = "jarvis_strategist",
        language: str = "English",
        aspect_ratio: str = "9:16 (Reels / Shorts)",
        duration_sec: int = 60,
        episode_number: int | None = None,
        series_name: str = "",
        selected_characters: list[str] | None = None,
        inject_locked_characters: bool = True,
    ) -> AnimationVoiceScript:
        clean_topic = re.sub(r"\s+", " ", (topic or "Aarav & Sheru Mystery")).strip()
        duration_sec = max(15, min(300, int(duration_sec)))

        style_meta = self.styles.get(
            animation_style,
            next(
                iter(self.styles.values()),
                {"label": animation_style, "visual_grammar": "Clean animated frames", "pacing_wpm": 140},
            ),
        )
        persona_meta = self.personas.get(
            voice_persona,
            next(
                iter(self.personas.values()),
                {"label": voice_persona, "tone": "Clear narrator", "rate_wpm": self.default_wpm, "ssml_style": "calm"},
            ),
        )

        style_label = style_meta.get("label", animation_style)
        visual_grammar = style_meta.get("visual_grammar", "Dynamic 3D motion")
        persona_label = persona_meta.get("label", voice_persona)
        persona_tone = persona_meta.get("tone", "Clear, crisp narration")
        wpm = int(persona_meta.get("rate_wpm", self.default_wpm))

        lang_norm = language.strip().lower()
        is_hinglish = "hinglish" in lang_norm
        is_hindi = lang_norm == "hindi"

        # Generate 3 strong hook options
        if is_hinglish:
            hooks = [
                f"[Suspenseful] Kya aapne dekha? {clean_topic} mein ek aisa twist aaya jo sab kuch badal dega!",
                f"Ek second ruko! {clean_topic} ka yeh 60-second animated secret miss mat karna.",
                f"Stop scrolling! Dekho {clean_topic} Part 1 mein aakhir hua kya tha.",
            ]
        elif is_hindi:
            hooks = [
                f"[Suspenseful] रुकिए! क्या {clean_topic} के इस रहस्य को आप सुलझा सकते हैं?",
                f"एक पल रुकिए! जानिए {clean_topic} की असली कहानी ६० सेकंड में।",
                f"आखिर क्या हुआ {clean_topic} में? अंत तक ज़रूर देखें!",
            ]
        else:
            hooks = [
                f"[Suspenseful] Wait—what if {clean_topic} hides a twist nobody saw coming?",
                f"Most creators overlook {clean_topic}—watch how it unfolds in three visual beats.",
                f"Stop scrolling! Look closely at what happens in {clean_topic}.",
            ]

        ratios = [0.12, 0.20, 0.28, 0.23, 0.17] if duration_sec >= 30 else [0.15, 0.30, 0.35, 0.20]
        raw_lengths = [max(3, round(duration_sec * r)) for r in ratios]
        diff = duration_sec - sum(raw_lengths)
        raw_lengths[-1] = max(3, raw_lengths[-1] + diff)

        beat_specs = self._build_beats(
            clean_topic, style_label, visual_grammar, is_hinglish, is_hindi, len(raw_lengths)
        )

        scenes: list[AnimationScene] = []
        cursor = 0
        total_est_sec = 0.0
        srt_blocks: list[str] = []
        all_injected_chars: list[str] = []

        for idx, (sec_len, beat) in enumerate(zip(raw_lengths, beat_specs), start=1):
            start_s = cursor
            end_s = cursor + sec_len
            cursor = end_s

            vo_line = beat["vo"]
            clean_spoken, parsed_cues, pause_sec = parse_voice_tags(vo_line)
            words = len(re.findall(r"\S+", clean_spoken))

            # Trim words if spoken portion exceeds scene duration
            max_words = max(4, math.floor((max(1.5, sec_len - pause_sec) * wpm / 60.0) * 1.05))
            if words > max_words:
                tokens = clean_spoken.split()
                clean_spoken = " ".join(tokens[:max_words]).rstrip(",;:") + "."
                # Keep original tag prefix if present
                prefix_tags = "".join(f"[{c.tag}] " for c in parsed_cues if c.cue_type == "emotion")
                vo_line = f"{prefix_tags}{clean_spoken}".strip()
                clean_spoken, parsed_cues, pause_sec = parse_voice_tags(vo_line)
                words = len(re.findall(r"\S+", clean_spoken))

            est_sec = round(((words / max(wpm, 80)) * 60.0) + pause_sec, 1)
            total_est_sec += est_sec
            pacing_ok = est_sec <= (sec_len + 0.9)

            # Inject locked Character Consistency Vault descriptors into 9:16 English 3D visual prompt
            if inject_locked_characters:
                prompt_9x16, injected_names = self.character_vault.inject_locked_descriptors(
                    scene_action=beat["visual_en_3d"],
                    camera_motion=beat["camera_en"],
                    aspect_ratio=aspect_ratio,
                    selected_char_names=selected_characters,
                )
            else:
                prompt_9x16 = f"Scene Action: {beat['visual_en_3d']}. Camera: {beat['camera_en']}. Framing: {aspect_ratio}."
                injected_names = []

            for n in injected_names:
                if n not in all_injected_chars:
                    all_injected_chars.append(n)

            scenes.append(
                AnimationScene(
                    scene_number=idx,
                    start_sec=start_s,
                    end_sec=end_s,
                    timecode=f"{_format_mmss(start_s)} - {_format_mmss(end_s)}",
                    visual_direction=beat["visual"],
                    prompt_9x16_3d=prompt_9x16,
                    locked_characters=injected_names,
                    camera_motion=beat["camera"],
                    on_screen_text=beat["caption"],
                    voiceover_line=vo_line,
                    clean_spoken_text=clean_spoken,
                    parsed_voice_cues=parsed_cues,
                    delivery_cue=f"[{persona_tone} | ~{wpm} WPM | {beat['cue']}]",
                    sfx_music=beat["sfx"],
                    word_count=words,
                    estimated_speaking_sec=est_sec,
                    pacing_ok=pacing_ok,
                )
            )
            srt_blocks.append(
                f"{idx}\n{_format_srt_time(start_s)} --> {_format_srt_time(end_s)}\n{clean_spoken}\n"
            )

        full_vo = " ".join(s.clean_spoken_text or s.voiceover_line for s in scenes)
        annotated_lines = [
            f"### Voice Persona: {persona_label} ({language}, ~{wpm} WPM)\n",
            f"**Delivery Guide:** {persona_tone}\n",
        ]
        for s in scenes:
            annotated_lines.append(
                f"- **Scene {s.scene_number} ({s.timecode})** `{s.delivery_cue}`\n  > {s.voiceover_line}"
            )

        ep_prefix = f"Ep {episode_number}: " if episode_number else ""
        return AnimationVoiceScript(
            script_id=f"anim-{uuid.uuid4().hex[:8]}",
            title=f"{ep_prefix}{clean_topic} — {style_label} ({duration_sec}s)",
            topic=clean_topic,
            episode_number=episode_number,
            series_name=series_name,
            animation_style=style_label,
            voice_persona=persona_label,
            language=language,
            aspect_ratio=aspect_ratio,
            target_duration_sec=duration_sec,
            actual_estimated_sec=round(total_est_sec, 1),
            injected_characters=all_injected_chars,
            hooks=hooks,
            scenes=scenes,
            full_voiceover_text=full_vo,
            annotated_voice_script="\n".join(annotated_lines),
            srt_subtitles="\n".join(srt_blocks),
            tts_mode="READY_FOR_STUDIO_TTS",
        )

    def _build_beats(
        self,
        topic: str,
        style_label: str,
        visual_grammar: str,
        is_hinglish: bool,
        is_hindi: bool,
        beat_count: int,
    ) -> list[dict[str, str]]:
        if is_hinglish:
            beats = [
                {
                    "visual": f"Opening 3D frame ({style_label}): glowing orange signal lights up as {topic} mystery begins ({visual_grammar}).",
                    "visual_en_3d": f"Mysterious dimly lit alley at dusk, glowing orange signal beam illuminates the characters reacting with wide-eyed curiosity to {topic}",
                    "camera": "Fast dolly push-in with slight Dutch tilt",
                    "camera_en": "Fast dynamic dolly push-in, subtle Dutch tilt",
                    "caption": f"{topic[:24].upper()}!",
                    "vo": f"[Suspenseful] Ruko! [Pause 0.4s] Kya {topic} ka yeh signal kisi bade raaz ki taraf ishara kar raha hai?",
                    "cue": "Tense whisper-hook, 0.4s pause",
                    "sfx": "Deep sub-bass drop + glowing energy hum",
                },
                {
                    "visual": "Characters inspect glowing clues amid shadowed doorways and floating amber dust motes.",
                    "visual_en_3d": f"Close-up over-the-shoulder shot as characters examine a glowing orange holographic clue related to {topic} in a detailed moonlit workshop",
                    "camera": "Slow tracking pan + shallow depth of field",
                    "camera_en": "Slow lateral tracking pan, shallow depth of field",
                    "caption": "CLUE DETECTED",
                    "vo": f"[Whisper] Dhyan se dekho... [Pause 0.5s] {topic} mein har chhota clue ek naya darwaza khol raha hai.",
                    "cue": "Intimate whisper building curiosity",
                    "sfx": "Soft footsteps + ticking pulse + chime",
                },
                {
                    "visual": f"Hero transformation moment: vibrant orange energy burst reveals the core mechanism of {topic}.",
                    "visual_en_3d": f"Heroic low-angle 3D shot as warm orange hologram rings swirl around the characters uncovering the core secret of {topic}",
                    "camera": "Orbital 180-degree arc shot",
                    "camera_en": "Smooth 180-degree orbital arc shot, low-angle hero framing",
                    "caption": "THE BIG REVEAL",
                    "vo": f"[Excited] Aur tabhi samajh aata hai ki {topic} sirf ek puzzle nahi, balki ek hidden rescue mission hai!",
                    "cue": "Rising excitement and crisp articulation",
                    "sfx": "Rising synth swell + metallic lock click",
                },
                {
                    "visual": "High-stakes countdown timer flashes amber while characters race toward the closing gate.",
                    "visual_en_3d": f"Dynamic action tracking shot, characters sprinting across sleek obsidian floor illuminated by amber warning strips during {topic}",
                    "camera": "Whip pan + energetic sprint follow-cam",
                    "camera_en": "Fast whip pan, energetic sprint follow-cam",
                    "caption": "CLOCK IS TICKING",
                    "vo": "[Urgent] Waqt kam hai! [Pause 0.3s] Agar gate band ho gaya, toh poora raaz yahin dafan ho jaayega.",
                    "cue": "Urgent rhythmic delivery",
                    "sfx": "Heartbeat thump + rising whoosh",
                },
                {
                    "visual": "Cliffhanger freeze frame: sudden orange silhouette appears behind the hatch with Part 2 prompt.",
                    "visual_en_3d": f"Dramatic cliffhanger silhouette frame, heavy glowing hatch closing with warm orange backlight on characters for {topic}",
                    "camera": "Dramatic slow zoom-out to cliffhanger slate",
                    "camera_en": "Dramatic slow pull-back zoom-out to centered cliffhanger frame",
                    "caption": "PART 2 @ 7 PM IST!",
                    "vo": "[Suspenseful] Darwaze ke peeche kaun tha? [Pause 0.5s] Part 2 ke liye kal shaam 7 baje milte hain!",
                    "cue": "Dramatic pause before 7 PM CTA",
                    "sfx": "Heavy vault slam + suspense sting",
                },
            ]
        elif is_hindi:
            beats = [
                {
                    "visual": f"शुरुआती 3D दृश्य ({style_label}): {topic} के रहस्यमय सिग्नल की नारंगी रोशनी चमकती है।",
                    "visual_en_3d": f"Mysterious dimly lit alley at dusk, glowing orange signal beam illuminates the characters reacting with wide-eyed curiosity to {topic}",
                    "camera": "तेज़ डॉली ज़ूम-इन",
                    "camera_en": "Fast dynamic dolly push-in, subtle Dutch tilt",
                    "caption": f"{topic[:22]}",
                    "vo": f"[Suspenseful] रुकिए! [Pause 0.4s] क्या {topic} का यह संकेत किसी बड़े रहस्य का हिस्सा है?",
                    "cue": "रोमांचक शुरुआत",
                    "sfx": "गहरा बेस ड्रॉप + ऊर्जा ध्वनि",
                },
                {
                    "visual": "किरदार अंधेरे कमरे में चमकते हुए सुराग को ध्यान से देखते हैं।",
                    "visual_en_3d": f"Close-up shot as characters examine a glowing orange holographic clue related to {topic} in a detailed moonlit workshop",
                    "camera": "धीमा ट्रैकिंग शॉट",
                    "camera_en": "Slow lateral tracking pan, shallow depth of field",
                    "caption": "नया सुराग",
                    "vo": f"[Whisper] ध्यान से देखिए... [Pause 0.5s] {topic} में हर सुराग एक नए मोड़ की ओर ले जा रहा है।",
                    "cue": "धीमा और रहस्यमयी स्वर",
                    "sfx": "हल्की पदचाप + टिक-टिक",
                },
                {
                    "visual": f"मुख्य दृश्य: चमकते हुए ऑरेंज होलोग्राम के बीच {topic} का बड़ा सच सामने आता है।",
                    "visual_en_3d": f"Heroic low-angle 3D shot as warm orange hologram rings swirl around characters uncovering {topic}",
                    "camera": "180-डिग्री ऑर्बिटल शॉट",
                    "camera_en": "Smooth 180-degree orbital arc shot",
                    "caption": "बड़ा खुलासा",
                    "vo": f"[Excited] और तभी पता चलता है कि {topic} एक गुप्त बचाव अभियान की शुरुआत है!",
                    "cue": "उत्साहपूर्ण स्वर",
                    "sfx": "बढ़ता सिंथ म्यूज़िक + क्लिक",
                },
                {
                    "visual": "खतरे की घंटी बजती है और दोनों किरदार बंद होते दरवाज़े की ओर दौड़ते हैं।",
                    "visual_en_3d": f"Dynamic action tracking shot of characters sprinting across sleek obsidian floor lit by amber warning lights during {topic}",
                    "camera": "तेज़ फॉलो-कैम",
                    "camera_en": "Fast whip pan, energetic sprint follow-cam",
                    "caption": "समय कम है!",
                    "vo": "[Urgent] समय बहुत कम है! [Pause 0.3s] दरवाज़ा बंद होने से पहले रास्ता खोजना होगा।",
                    "cue": "तेज़ और सटीक गति",
                    "sfx": "दिल की धड़कन + वूश",
                },
                {
                    "visual": "अंतिम क्लिफहैंगर फ्रेम: दरवाज़े के पीछे से रहस्यमयी परछाईं उभरती है।",
                    "visual_en_3d": f"Dramatic cliffhanger silhouette frame, heavy glowing hatch closing with warm orange backlight for {topic}",
                    "camera": "धीमा ज़ूम-आउट",
                    "camera_en": "Dramatic slow pull-back zoom-out",
                    "caption": "पार्ट 2 कल शाम 7 बजे!",
                    "vo": "[Suspenseful] परछाईं के पीछे कौन था? [Pause 0.5s] पार्ट 2 कल शाम 7 बजे ज़रूर देखें!",
                    "cue": "नाटकीय विराम",
                    "sfx": "भारी दरवाज़ा बंद होने की आवाज़",
                },
            ]
        else:
            beats = [
                {
                    "visual": f"Opening 3D stage ({style_label}): obsidian shadows part as a warm orange signal triggers {topic} ({visual_grammar}).",
                    "visual_en_3d": f"Mysterious dimly lit alley at dusk, glowing orange signal beam illuminates characters reacting with wide-eyed curiosity to {topic}",
                    "camera": "Snap dolly push-in with crisp ease-out",
                    "camera_en": "Fast dynamic dolly push-in, subtle ease-out",
                    "caption": f"{topic[:24].upper()}",
                    "vo": f"[Suspenseful] Hold on! [Pause 0.4s] Could {topic} hold the missing signal everyone overlooked?",
                    "cue": "Crisp hook with 0.4s beat",
                    "sfx": "Tight air-whoosh + warm sub-pulse",
                },
                {
                    "visual": "Characters crouch beside glowing amber schematics floating above a cluttered workbench.",
                    "visual_en_3d": f"Close-up over-the-shoulder shot as characters examine a glowing orange holographic clue related to {topic} in a moonlit studio",
                    "camera": "Lateral tracking pan across details",
                    "camera_en": "Slow lateral tracking pan, shallow depth of field",
                    "caption": "THE HIDDEN CLUE",
                    "vo": f"[Whisper] Look closer... [Pause 0.5s] Every tiny detail in {topic} points to a deeper pattern.",
                    "cue": "Soft inquisitive tone",
                    "sfx": "Soft mechanical clicks + muted tension pad",
                },
                {
                    "visual": f"Hero transformation: glowing orange 3D rings assemble the full blueprint for {topic}.",
                    "visual_en_3d": f"Heroic low-angle 3D shot as warm orange hologram rings swirl around characters revealing the core of {topic}",
                    "camera": "Orbital 180-degree dolly-in",
                    "camera_en": "Smooth 180-degree orbital arc shot, low-angle hero framing",
                    "caption": "CORE BREAKTHROUGH",
                    "vo": f"[Excited] And the moment everything snaps together, {topic} turns into an unstoppable rescue plan!",
                    "cue": "Confident emphasis on breakthrough",
                    "sfx": "Clean chime + harmonic synth swell",
                },
                {
                    "visual": "Countdown pulses orange while characters race across obsidian tiles toward the vault hatch.",
                    "visual_en_3d": f"Dynamic action tracking shot, characters sprinting across sleek obsidian floor lit by amber warning strips during {topic}",
                    "camera": "Whip pan + sprint follow-cam",
                    "camera_en": "Fast whip pan, energetic sprint follow-cam",
                    "caption": "SECONDS LEFT",
                    "vo": "[Urgent] The hatch is closing fast! [Pause 0.3s] One wrong move locks the entire signal out.",
                    "cue": "Urgent rhythmic delivery",
                    "sfx": "Subtle percussive ticks + riser",
                },
                {
                    "visual": "Cliffhanger freeze frame with Part 2 7:00 PM IST end slate glowing in warm orange.",
                    "visual_en_3d": f"Dramatic cliffhanger silhouette frame, heavy glowing hatch closing with warm orange backlight on characters for {topic}",
                    "camera": "Gentle pull-back to cliffhanger slate",
                    "camera_en": "Dramatic slow pull-back zoom-out to centered cliffhanger frame",
                    "caption": "PART 2 @ 7 PM IST",
                    "vo": "[Suspenseful] Who triggered the lock from inside? [Pause 0.5s] Tune in tomorrow at 7 PM for Part 2!",
                    "cue": "Warm decisive cliffhanger close",
                    "sfx": "Heavy vault lock + suspense resolve chord",
                },
            ]
        return beats[:beat_count]

    def synthesize_voice_preview(
        self,
        script: AnimationVoiceScript,
        tts_enabled: bool = False,
        export_dir: str | Path = "workspace/exports",
    ) -> tuple[str | None, str]:
        """Generate optional local TTS WAV audio safely without shell invocation."""
        if not tts_enabled:
            return None, "TTS_DISABLED (Enable TTS in Settings or use Studio MP3 / Browser Read-Aloud)"

        safe_dir = resolve_safe_path(export_dir)
        safe_dir.mkdir(parents=True, exist_ok=True)
        out_path = safe_dir / f"{script.script_id}_voiceover.wav"
        clean_text = re.sub(r"\[[^\]]+\]", " ", script.full_voiceover_text).strip()
        clean_text = re.sub(r"\s+", " ", clean_text)[:2500]

        for bin_name in ("espeak-ng", "espeak"):
            exe = shutil.which(bin_name)
            if exe:
                try:
                    subprocess.run(
                        [exe, "-w", str(out_path), "-s", "145", clean_text],
                        check=True,
                        capture_output=True,
                        timeout=15,
                    )
                    if out_path.exists() and out_path.stat().st_size > 44:
                        return str(out_path), f"LOCAL_TTS ({bin_name})"
                except Exception:
                    pass

        try:
            import pyttsx3  # type: ignore

            engine = pyttsx3.init()
            engine.setProperty("rate", 145)
            engine.save_to_file(clean_text, str(out_path))
            engine.runAndWait()
            if out_path.exists() and out_path.stat().st_size > 44:
                return str(out_path), "LOCAL_TTS (pyttsx3)"
        except Exception:
            pass

        self._write_cue_track_wav(out_path, len(script.scenes))
        return str(out_path), "DETERMINISTIC_TIMING_CUE_FALLBACK (No local speech binary; use Studio MP3 / Browser Voice)"

    def _write_cue_track_wav(self, out_path: Path, scene_count: int) -> None:
        sample_rate = 16000
        tone_dur = 0.14
        gap_dur = 0.25
        frames = bytearray()
        for idx in range(max(1, min(scene_count, 6))):
            freq = 440.0 + idx * 65.0
            n_tone = int(sample_rate * tone_dur)
            for i in range(n_tone):
                env = math.sin(math.pi * i / n_tone)
                val = int(10000 * env * math.sin(2.0 * math.pi * freq * i / sample_rate))
                frames.extend(struct.pack("<h", val))
            frames.extend(b"\x00\x00" * int(sample_rate * gap_dur))

        with wave.open(str(out_path), "wb") as wf:
            wf.setnchannels(1)
            wf.setsampwidth(2)
            wf.setframerate(sample_rate)
            wf.writeframes(bytes(frames))

    def to_markdown(self, script: AnimationVoiceScript) -> str:
        lines = [
            f"# {script.title}",
            f"- **Style:** {script.animation_style} | **Aspect:** {script.aspect_ratio} | **Language:** {script.language}",
            f"- **Locked Characters:** {', '.join(script.injected_characters) or 'None'}",
            f"- **Voice Persona:** {script.voice_persona} | **Target:** {script.target_duration_sec}s | **Estimated Speech:** {script.actual_estimated_sec}s",
            "",
            "## Hook Variants",
        ]
        for idx, h in enumerate(script.hooks, start=1):
            lines.append(f"{idx}. {h}")
        lines.append("")
        lines.append("## Scene-by-Scene Storyboard, 9:16 3D Prompts & Voice Direction")
        for s in script.scenes:
            pace_badge = "OK" if s.pacing_ok else "TIGHT"
            lines.extend(
                [
                    f"### Scene {s.scene_number} (`{s.timecode}`) [{pace_badge} • {s.word_count} words • ~{s.estimated_speaking_sec}s]",
                    f"- **Visual:** {s.visual_direction}",
                    f"- **9:16 3D Prompt:** `{s.prompt_9x16_3d}`",
                    f"- **Camera / Motion:** {s.camera_motion}",
                    f"- **On-Screen Text:** `{s.on_screen_text}`",
                    f"- **Voiceover:** {s.voiceover_line}",
                    f"- **Voice Delivery Cue:** {s.delivery_cue}",
                    f"- **SFX / Music:** {s.sfx_music}",
                    "",
                ]
            )
        lines.extend(["## Clean Spoken Narration", script.full_voiceover_text, ""])
        return "\n".join(lines)

    def save_exports(self, script: AnimationVoiceScript) -> dict[str, str]:
        exports_dir = resolve_safe_path("workspace/exports")
        exports_dir.mkdir(parents=True, exist_ok=True)
        md_path = exports_dir / f"{script.script_id}.md"
        srt_path = exports_dir / f"{script.script_id}.srt"
        json_path = exports_dir / f"{script.script_id}.json"

        md_path.write_text(self.to_markdown(script), encoding="utf-8")
        srt_path.write_text(script.srt_subtitles, encoding="utf-8")
        json_path.write_text(script.model_dump_json(indent=2), encoding="utf-8")
        return {"markdown": str(md_path), "srt": str(srt_path), "json": str(json_path)}
