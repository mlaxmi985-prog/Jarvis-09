"""One-Click Social Upload & Metricool Scheduler Prep across YouTube Shorts, Instagram Reels, and Facebook Reels."""

from __future__ import annotations

import csv
import io
import json
import os
from typing import Any

import requests

from jarvis.config import redact_secrets
from jarvis.models import AnimationVoiceScript, SocialPostDraft


class SocialSchedulerPrep:
    """Generates viral platform metadata, thumbnail suggestions, CSV/JSON packs, and Metricool API/webhook stubs."""

    def build_platform_drafts(
        self,
        script: AnimationVoiceScript,
        scheduled_ist: str = "2026-12-26 19:00 IST",
    ) -> list[SocialPostDraft]:
        chars = script.injected_characters or ["Aarav", "Sheru"]
        char_str = " & ".join(chars)
        hook_primary = script.hooks[0] if script.hooks else script.topic
        scenes_count = len(script.scenes)
        hero_scene = script.scenes[min(2, max(0, scenes_count - 1))] if scenes_count else None
        thumb_cue = (
            f"Freeze frame at Scene {hero_scene.scene_number} ({hero_scene.timecode}): '{hero_scene.on_screen_text}' — close-up expressive {char_str} reaction with orange rim light."
            if hero_scene
            else f"Close-up 3D reaction frame featuring {char_str} with bold 3-word orange headline."
        )

        common_tags = [
            "#3DAnimation",
            "#HindiAnimation",
            "#HinglishShorts",
            "#AnimatedStory",
            "#AaravAndSheru",
            "#AIAnimation",
            "#StoryTime",
        ]

        yt_title = f"{script.topic[:62]} | {char_str} 3D Short #Shorts"
        yt_desc = (
            f"{hook_primary}\n\n"
            f"Watch {char_str} in this {script.target_duration_sec}s animated episode! "
            f"Part 2 drops tomorrow at 7:00 PM IST.\n\n"
            + " ".join(common_tags + ["#YouTubeShorts", "#Shorts"])
        )

        ig_desc = (
            f"{hook_primary}\n\n"
            f"Wait for the ending twist with {char_str}! Comment 'PART 2' if you're ready for tomorrow's 7 PM IST drop.\n\n"
            + " ".join(common_tags + ["#ReelsIndia", "#InstagramReels", "#3DShorts"])
        )

        fb_desc = (
            f"{char_str} New 3D Animated Episode: {script.title}\n"
            f"{hook_primary}\n"
            f"Follow the page for daily 7:00 PM IST animated episodes!\n\n"
            + " ".join(common_tags + ["#FacebookReels", "#AnimationReels"])
        )

        return [
            SocialPostDraft(
                platform="YouTube Shorts",
                title=yt_title[:100],
                description=yt_desc,
                hashtags=common_tags + ["#YouTubeShorts", "#Shorts"],
                thumbnail_suggestion=thumb_cue,
                scheduled_ist=scheduled_ist,
                character_tags=chars,
            ),
            SocialPostDraft(
                platform="Instagram Reels",
                title=f"{script.topic[:70]} — {char_str}",
                description=ig_desc,
                hashtags=common_tags + ["#ReelsIndia", "#InstagramReels", "#3DShorts"],
                thumbnail_suggestion=thumb_cue,
                scheduled_ist=scheduled_ist,
                character_tags=chars,
            ),
            SocialPostDraft(
                platform="Facebook Reels",
                title=f"{script.topic[:70]} | Daily 7 PM IST",
                description=fb_desc,
                hashtags=common_tags + ["#FacebookReels", "#AnimationReels"],
                thumbnail_suggestion=thumb_cue,
                scheduled_ist=scheduled_ist,
                character_tags=chars,
            ),
        ]

    def export_metricool_csv(self, drafts: list[SocialPostDraft]) -> str:
        """Export Metricool-compatible bulk scheduler CSV."""
        buf = io.StringIO()
        writer = csv.writer(buf)
        writer.writerow(
            ["Platform", "Scheduled_IST", "Title", "Caption_Description", "Hashtags", "Thumbnail_Frame_Cue", "Characters"]
        )
        for d in drafts:
            writer.writerow(
                [
                    d.platform,
                    d.scheduled_ist,
                    d.title,
                    d.description.replace("\n", " | "),
                    " ".join(d.hashtags),
                    d.thumbnail_suggestion,
                    ", ".join(d.character_tags),
                ]
            )
        return buf.getvalue()

    def export_json(self, drafts: list[SocialPostDraft]) -> str:
        return json.dumps([d.model_dump() for d in drafts], indent=2, ensure_ascii=False)

    def push_to_metricool_stub(
        self,
        drafts: list[SocialPostDraft],
        metricool_token: str = "",
        blog_id: str = "",
        webhook_url: str = "",
        dry_run: bool = True,
    ) -> dict[str, Any]:
        """Prepare or optionally dispatch scheduled posts via Metricool API/webhook."""
        token = (metricool_token or os.environ.get("METRICOOL_API_TOKEN", "")).strip()
        bid = (blog_id or os.environ.get("METRICOOL_BLOG_ID", "")).strip()
        hook = (webhook_url or os.environ.get("METRICOOL_WEBHOOK_URL", "")).strip()

        payload = {
            "blog_id": bid or "UNCONFIGURED",
            "posts": [d.model_dump() for d in drafts],
        }

        if dry_run or (not token and not hook):
            return {
                "ok": True,
                "mode": "DRY_RUN_PREVIEW",
                "message": (
                    "Metricool scheduler payload staged in safe dry-run mode. "
                    "Add METRICOOL_API_TOKEN + METRICOOL_BLOG_ID (or a Webhook URL) to dispatch live, or download the CSV/JSON below."
                ),
                "payload": payload,
            }

        target = hook or "https://app.metricool.com/api/v2/scheduler/posts"
        headers = {"Content-Type": "application/json"}
        if token:
            headers["X-Mc-Auth"] = token
        try:
            resp = requests.post(target, headers=headers, json=payload, timeout=15)
            return {
                "ok": resp.status_code in (200, 201, 202),
                "mode": "METRICOOL_API_DISPATCH",
                "status_code": resp.status_code,
                "message": redact_secrets(f"Metricool response HTTP {resp.status_code}: {resp.text[:160]}"),
            }
        except Exception as exc:
            return {
                "ok": False,
                "mode": "METRICOOL_API_ERROR",
                "message": redact_secrets(f"Metricool request error ({type(exc).__name__}); export CSV instead."),
            }
