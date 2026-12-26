"""02 CALENDAR — Reads events, handles timezones and all-day events, detects conflicts, and proposes slots."""

from __future__ import annotations

import json
from datetime import datetime, time, timedelta, timezone
from typing import Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.config import PROJECT_ROOT
from jarvis.models import AgentId, CalendarConflict, CalendarEventItem, CalendarOutput


class CalendarAgent(BaseAgent):
    agent_id = AgentId.CALENDAR

    def _get_zone(self, tz_name: str) -> ZoneInfo:
        try:
            return ZoneInfo(tz_name)
        except (ZoneInfoNotFoundError, Exception):
            return ZoneInfo("UTC")

    def _load_demo_events(self) -> list[dict[str, Any]]:
        cal_file = PROJECT_ROOT / "workspace" / "demo" / "calendar.json"
        if not cal_file.exists():
            return []
        return json.loads(cal_file.read_text(encoding="utf-8"))

    def _load_gcal_readonly(self, ctx: AgentContext, max_events: int = 20) -> tuple[list[dict[str, Any]], str | None]:
        if not ctx.settings.calendar_read_enabled:
            return [], None
        if not ctx.credentials.has_credentials("calendar"):
            return [], "Google Calendar read-only enabled in Settings, but no authorized OAuth token found. Using demo calendar."
        try:
            from google.oauth2.credentials import Credentials  # type: ignore
            from googleapiclient.discovery import build  # type: ignore

            token_file = ctx.credentials.token_dir / "calendar_token.json"
            creds = Credentials.from_authorized_user_file(
                str(token_file),
                scopes=["https://www.googleapis.com/auth/calendar.readonly"],
            )
            service = build("calendar", "v3", credentials=creds, cache_discovery=False)
            now_iso = datetime.now(timezone.utc).isoformat()
            res = (
                service.events()
                .list(calendarId="primary", timeMin=now_iso, maxResults=max_events, singleEvents=True, orderBy="startTime")
                .execute()
            )
            events: list[dict[str, Any]] = []
            for item in res.get("items", []):
                start_obj = item.get("start", {})
                end_obj = item.get("end", {})
                all_day = "date" in start_obj and "dateTime" not in start_obj
                events.append(
                    {
                        "id": item.get("id", ""),
                        "title": item.get("summary", "(Untitled)"),
                        "start": start_obj.get("date") if all_day else start_obj.get("dateTime"),
                        "end": end_obj.get("date") if all_day else end_obj.get("dateTime"),
                        "all_day": all_day,
                        "timezone": start_obj.get("timeZone", ctx.settings.timezone),
                        "location": item.get("location", ""),
                        "description": item.get("description", ""),
                        "source_link": item.get("htmlLink", f"gcal://event/{item.get('id', '')}"),
                    }
                )
            return events, None
        except ImportError:
            return [], "Google Calendar API libraries not installed; falling back to synthetic demo calendar."
        except Exception as exc:
            return [], f"Google Calendar unavailable ({type(exc).__name__}); falling back to synthetic demo calendar."

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> CalendarOutput:
        params = params or {}
        tz_name = str(params.get("timezone") or ctx.settings.timezone or "Asia/Kolkata")
        tz = self._get_zone(tz_name)
        slot_minutes = int(params.get("find_free_slot_minutes", 30))

        warnings: list[str] = []
        raw_events, gcal_note = self._load_gcal_readonly(ctx)
        if gcal_note:
            warnings.append(gcal_note)

        if raw_events:
            data_mode = "GCAL_READONLY"
        else:
            raw_events = self._load_demo_events()
            data_mode = "DEMO_DATA"

        if not raw_events:
            warnings.append("No calendar events found (missing or empty calendar source).")

        items: list[CalendarEventItem] = []
        timed_intervals: list[tuple[str, str, datetime, datetime]] = []
        source_links: list[str] = []

        for evt in raw_events:
            all_day = bool(evt.get("all_day", False))
            raw_start = str(evt.get("start", ""))
            raw_end = str(evt.get("end", ""))
            desc_clean, desc_warns = ctx.guardian.scan_untrusted_text(
                str(evt.get("description", "")),
                f"calendar:{evt.get('id')}:description",
            )
            if desc_warns:
                warnings.extend(desc_warns)
                ctx.storage.log_audit(
                    ctx.run_id,
                    "GUARDIAN",
                    "prompt_injection_neutralized",
                    f"Neutralized untrusted directive in calendar event {evt.get('id')}",
                    severity="warning",
                )

            if all_day or (len(raw_start) == 10 and "T" not in raw_start):
                all_day = True
                start_local = f"{raw_start[:10]} (All Day)"
                end_local = f"{(raw_end or raw_start)[:10]} (All Day)"
            else:
                dt_start = datetime.fromisoformat(raw_start.replace("Z", "+00:00"))
                if dt_start.tzinfo is None:
                    dt_start = dt_start.replace(tzinfo=self._get_zone(str(evt.get("timezone", tz_name))))
                dt_end = datetime.fromisoformat(raw_end.replace("Z", "+00:00"))
                if dt_end.tzinfo is None:
                    dt_end = dt_end.replace(tzinfo=self._get_zone(str(evt.get("timezone", tz_name))))

                dt_start_local = dt_start.astimezone(tz)
                dt_end_local = dt_end.astimezone(tz)
                start_local = dt_start_local.isoformat()
                end_local = dt_end_local.isoformat()
                timed_intervals.append((str(evt.get("id")), str(evt.get("title")), dt_start_local, dt_end_local))

            src_link = str(evt.get("source_link", f"demo://calendar/{evt.get('id')}"))
            source_links.append(src_link)
            items.append(
                CalendarEventItem(
                    id=str(evt.get("id", "")),
                    title=str(evt.get("title", "Untitled")),
                    start_local=start_local,
                    end_local=end_local,
                    all_day=all_day,
                    timezone=tz_name,
                    location=str(evt.get("location", "")),
                    description_sanitized=desc_clean,
                    source_link=src_link,
                    untrusted_warnings=desc_warns,
                )
            )

        # Conflict detection on timed events
        timed_intervals.sort(key=lambda x: x[2])
        conflicts: list[CalendarConflict] = []
        for i in range(len(timed_intervals)):
            id_a, title_a, s_a, e_a = timed_intervals[i]
            for j in range(i + 1, len(timed_intervals)):
                id_b, title_b, s_b, e_b = timed_intervals[j]
                if s_b < e_a:
                    overlap_start = max(s_a, s_b)
                    overlap_end = min(e_a, e_b)
                    mins = int((overlap_end - overlap_start).total_seconds() // 60)
                    if mins > 0:
                        conflicts.append(
                            CalendarConflict(
                                event_a_id=id_a,
                                event_a_title=title_a,
                                event_b_id=id_b,
                                event_b_title=title_b,
                                overlap_start=overlap_start.isoformat(),
                                overlap_end=overlap_end.isoformat(),
                                overlap_minutes=mins,
                            )
                        )

        # Propose conflict-free slots within workday 09:00-18:00 on the primary event day
        proposed_slots: list[str] = []
        if timed_intervals:
            target_day = timed_intervals[0][2].date()
        else:
            target_day = datetime.now(tz).date()

        work_start = datetime.combine(target_day, time(9, 0), tzinfo=tz)
        work_end = datetime.combine(target_day, time(18, 0), tzinfo=tz)

        # Merge busy intervals on target_day
        busy = sorted(
            [(max(s, work_start), min(e, work_end)) for _, _, s, e in timed_intervals if s.date() == target_day and e > work_start and s < work_end],
            key=lambda x: x[0],
        )
        merged: list[tuple[datetime, datetime]] = []
        for s, e in busy:
            if not merged or s > merged[-1][1]:
                merged.append((s, e))
            else:
                merged[-1] = (merged[-1][0], max(merged[-1][1], e))

        cursor = work_start
        delta = timedelta(minutes=slot_minutes)
        for bs, be in merged:
            if bs - cursor >= delta:
                proposed_slots.append(f"{cursor.strftime('%Y-%m-%d %H:%M')} - {(cursor + delta).strftime('%H:%M')} ({tz_name})")
            cursor = max(cursor, be)
        if work_end - cursor >= delta:
            proposed_slots.append(f"{cursor.strftime('%Y-%m-%d %H:%M')} - {(cursor + delta).strftime('%H:%M')} ({tz_name})")

        return self.validate_output(
            CalendarOutput,
            CalendarOutput(
                data_mode=data_mode,
                timezone=tz_name,
                events=items,
                conflicts=conflicts,
                proposed_slots=proposed_slots[:4],
                warnings=warnings,
                source_links=source_links,
            ),
        )
