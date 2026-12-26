"""06 CONTENT — Weekly content calendars, episode schedules, and Animation Video Script & Voice Skill."""

from __future__ import annotations

import re
from typing import Any

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.models import AgentId, ContentDayPlan, ContentOutput
from jarvis.skills.animation_voice_script import AnimationVoiceScriptSkill
from jarvis.studio.episode_tracker import EpisodeTracker


class ContentAgent(BaseAgent):
    agent_id = AgentId.CONTENT

    def __init__(self) -> None:
        self.anim_skill = AnimationVoiceScriptSkill()
        self.episode_tracker = EpisodeTracker()

    def _extract_topic(self, command: str) -> str:
        cleaned = re.sub(
            r"(?i)\b(?:jarvis|create|write|make|build|generate|likho|banao|ka|ki|ke|a|an|7-day|seven-day|content\s+plan|with|hooks|and|scripts|animation|video|script|voice|skill|voiceover|for|about|on|hona|chahiye)\b",
            " ",
            command or "",
        )
        cleaned = re.sub(r"\s+", " ", cleaned).strip(" ,.-:")
        return cleaned if len(cleaned) >= 4 else "Aarav & Sheru 3D Adventure"

    def _extract_episode_number(self, command: str) -> int | None:
        m = re.search(r"(?i)\b(?:episode|ep)\s*#?\s*(\d+)\b", command or "")
        return int(m.group(1)) if m else None

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> ContentOutput:
        params = params or {}
        raw_cmd = str(params.get("topic") or ctx.command or "")
        cmd_lower = raw_cmd.lower()

        if params.get("check_upload_schedule") or any(
            kw in cmd_lower for kw in ("7 pm upload", "upload check", "upload schedule", "episode schedule", "cliffhanger")
        ):
            episodes = self.episode_tracker.list_episodes()
            return self.validate_output(
                ContentOutput,
                ContentOutput(
                    data_mode="LOCAL_JSON_TRACKER",
                    topic="7:00 PM IST Episode Upload Schedule",
                    episode_schedule_summary=episodes,
                ),
            )

        topic = params.get("explicit_topic") or self._extract_topic(raw_cmd)
        ep_num = params.get("episode_number") or self._extract_episode_number(raw_cmd)
        days = max(1, min(14, int(params.get("days", 7))))

        wants_animation = bool(
            params.get("animation_mode")
            or ep_num is not None
            or any(
                kw in cmd_lower
                for kw in (
                    "animation",
                    "animated",
                    "storyboard",
                    "voiceover",
                    "voice script",
                    "voice skill",
                    "explainer",
                    "video script",
                    "script likho",
                    "script banao",
                    "sheru",
                    "aarav",
                )
            )
        )

        day_formats = [
            ("Day 1 (Mon)", "9:16 Animated Hook Reel"),
            ("Day 2 (Tue)", "Carousel / Visual Breakdown"),
            ("Day 3 (Wed)", "60s 3D Episode + Voiceover"),
            ("Day 4 (Thu)", "Behind-the-Scenes Workflow Demo"),
            ("Day 5 (Fri)", "Cliffhanger Teaser Short"),
            ("Day 6 (Sat)", "Storytelling Part 2 Payoff"),
            ("Day 7 (Sun)", "Weekly Recap & Next-Step CTA"),
        ]

        calendar_items: list[ContentDayPlan] = []
        hooks: list[str] = []
        for idx in range(days):
            label, fmt = day_formats[idx % len(day_formats)]
            hook = f"Day {idx + 1}: Why {topic} grabs attention in the first 3 seconds."
            if idx < 4:
                hooks.append(hook)
            calendar_items.append(
                ContentDayPlan(
                    day=idx + 1,
                    day_label=label,
                    format_type=fmt,
                    topic=f"{topic} — Angle {idx + 1}",
                    hook=hook,
                    script_outline="0-5s 3D visual hook -> 5-40s story beats -> 40-60s cliffhanger & 7 PM CTA.",
                    caption=f"Part {idx + 1} of {topic}. Tune in at 7:00 PM IST!",
                    cta="Comment 'PART 2' and follow for daily 7 PM drops.",
                )
            )

        anim_script = None
        if wants_animation or params.get("include_animation_sample", True):
            is_hinglish_cmd = any(
                w in cmd_lower
                for w in ("hinglish", "hindi", "hona", "chahiye", "aur", "mein", "likho", "banao", "karo", "ka ", "sheru", "aarav")
            )
            lang = str(params.get("language") or ("Hinglish" if is_hinglish_cmd else "English"))
            style = str(params.get("animation_style") or ("3d_pixar_motion" if ("sheru" in cmd_lower or "aarav" in cmd_lower or ep_num) else "2d_explainer"))
            persona = str(params.get("voice_persona") or ("hinglish_guide" if lang == "Hinglish" else "jarvis_strategist"))
            aspect = str(params.get("aspect_ratio") or "9:16 (Reels / Shorts)")
            duration = int(params.get("duration_sec", 60))

            anim_script = self.anim_skill.generate(
                topic=topic,
                animation_style=style,
                voice_persona=persona,
                language=lang,
                aspect_ratio=aspect,
                duration_sec=duration,
                episode_number=ep_num,
                series_name="Aarav & Sheru Adventures" if ("sheru" in cmd_lower or "aarav" in cmd_lower) else "",
                selected_characters=params.get("selected_characters"),
            )
            if ctx.settings.tts_enabled and params.get("synthesize_audio", False):
                audio_path, tts_mode = self.anim_skill.synthesize_voice_preview(
                    anim_script, tts_enabled=True
                )
                anim_script.voice_audio_path = audio_path
                anim_script.tts_mode = tts_mode
            ctx.storage.save_animation_script(anim_script)

        script_md = self.anim_skill.to_markdown(anim_script) if anim_script else ""
        return self.validate_output(
            ContentOutput,
            ContentOutput(
                data_mode="LOCAL_GENERATOR",
                topic=topic,
                weekly_calendar=calendar_items,
                hooks=hooks,
                script_markdown=script_md,
                animation_voice_script=anim_script,
                episode_schedule_summary=self.episode_tracker.list_episodes(),
            ),
        )
