"""Episode Series Tracker & Upload Schedule (local JSON store targeting 7:00 PM IST drops)."""

from __future__ import annotations

import json
import uuid
from pathlib import Path

from jarvis.config import PROJECT_ROOT, resolve_safe_path
from jarvis.models import EpisodeRecord


class EpisodeTracker:
    """JSON-backed tracker for Part 1 / Part 2 cliffhangers and multi-platform 7:00 PM IST schedule."""

    DEFAULT_PLATFORMS = ["YouTube Shorts", "Instagram Reels", "Facebook Reels"]

    def __init__(self, store_path: str | Path = "workspace/studio/episodes.json") -> None:
        raw = Path(store_path)
        self.store_path = raw if raw.is_absolute() else resolve_safe_path(store_path)
        self.store_path.parent.mkdir(parents=True, exist_ok=True)
        self._ensure_seeded()

    def _ensure_seeded(self) -> None:
        if self.store_path.exists() and self.store_path.stat().st_size > 2:
            return
        seed_path = PROJECT_ROOT / "workspace" / "demo" / "episodes_seed.json"
        if seed_path.exists():
            self.store_path.write_text(seed_path.read_text(encoding="utf-8"), encoding="utf-8")
        else:
            self.save_all([])

    def list_episodes(self) -> list[EpisodeRecord]:
        try:
            raw = json.loads(self.store_path.read_text(encoding="utf-8"))
            eps = [EpisodeRecord.model_validate(item) for item in raw]
            return sorted(eps, key=lambda e: e.episode_number)
        except Exception:
            return []

    def save_all(self, episodes: list[EpisodeRecord]) -> None:
        self.store_path.write_text(
            json.dumps([e.model_dump() for e in episodes], indent=2),
            encoding="utf-8",
        )

    def add_or_update_episode(
        self,
        episode_number: int,
        title: str,
        series_name: str = "Aarav & Sheru Adventures",
        part_type: str = "Part 1 (Cliffhanger)",
        cliffhanger_hook: str = "",
        status: str = "Scripted",
        scheduled_date: str = "2026-12-26",
        target_time_ist: str = "19:00 IST",
        platforms: list[str] | None = None,
        script_id: str | None = None,
        notes: str = "",
        episode_id: str | None = None,
    ) -> EpisodeRecord:
        eps = self.list_episodes()
        target_id = episode_id or f"ep-{episode_number:03d}-{uuid.uuid4().hex[:4]}"
        record = EpisodeRecord(
            episode_id=target_id,
            episode_number=int(episode_number),
            series_name=series_name.strip() or "Aarav & Sheru Adventures",
            title=title.strip(),
            part_type=part_type,
            cliffhanger_hook=cliffhanger_hook.strip(),
            status=status,
            scheduled_date=scheduled_date.strip(),
            target_time_ist=target_time_ist.strip() or "19:00 IST",
            platforms=platforms or list(self.DEFAULT_PLATFORMS),
            script_id=script_id,
            notes=notes.strip(),
        )

        replaced = False
        for idx, existing in enumerate(eps):
            if existing.episode_id == episode_id or existing.episode_number == int(episode_number):
                record.episode_id = existing.episode_id
                eps[idx] = record
                replaced = True
                break
        if not replaced:
            eps.append(record)
        self.save_all(eps)
        return record

    def update_status(self, episode_id: str, new_status: str) -> bool:
        eps = self.list_episodes()
        for ep in eps:
            if ep.episode_id == episode_id:
                ep.status = new_status
                self.save_all(eps)
                return True
        return False

    def delete_episode(self, episode_id: str) -> bool:
        eps = self.list_episodes()
        filtered = [e for e in eps if e.episode_id != episode_id]
        if len(filtered) == len(eps):
            return False
        self.save_all(filtered)
        return True

    def check_7pm_upload_readiness(self) -> dict[str, object]:
        """Summarize upcoming 7:00 PM IST drops and any blockers."""
        eps = self.list_episodes()
        upcoming = [e for e in eps if e.status != "Published"]
        ready = [e for e in upcoming if e.status in ("Rendered", "Scheduled")]
        needs_work = [e for e in upcoming if e.status not in ("Rendered", "Scheduled")]
        return {
            "total_episodes": len(eps),
            "ready_for_7pm_ist": [e.model_dump() for e in ready],
            "needs_production": [e.model_dump() for e in needs_work],
            "target_window": "19:00 IST (7:00 PM IST)",
        }
