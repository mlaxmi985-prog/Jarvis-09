"""07 BRIEFING — Aggregates available sources, detects stale/missing integrations, and outputs 3 priorities."""

from __future__ import annotations

from datetime import datetime, timezone
from typing import Any
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.models import AgentId, BriefingOutput, BriefingPriority


class BriefingAgent(BaseAgent):
    agent_id = AgentId.BRIEFING

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> BriefingOutput:
        tz_name = ctx.settings.timezone or "Asia/Kolkata"
        try:
            tz = ZoneInfo(tz_name)
        except ZoneInfoNotFoundError:
            tz = ZoneInfo("UTC")
            tz_name = "UTC"

        now_local = datetime.now(timezone.utc).astimezone(tz)

        email_data = ctx.shared_outputs.get("EMAIL", {})
        cal_data = ctx.shared_outputs.get("CALENDAR", {})
        biz_data = ctx.shared_outputs.get("BUSINESS", {})
        fin_data = ctx.shared_outputs.get("FINANCE", {})

        events = cal_data.get("events", [])
        timed_meetings = [e for e in events if not e.get("all_day")]
        conflicts = cal_data.get("conflicts", [])

        messages = email_data.get("messages", [])
        priority_emails = [m for m in messages if m.get("priority") == "high" or m.get("unread")]

        deadlines = biz_data.get("upcoming_deadlines", [])
        memory_entries = ctx.storage.list_memory()

        missing_or_stale: list[str] = []
        if not ctx.settings.gmail_read_enabled:
            missing_or_stale.append("Gmail Live API: NOT CONNECTED (showing synthetic demo inbox).")
        elif not ctx.credentials.has_credentials("gmail"):
            missing_or_stale.append("Gmail Live API: Enabled but missing local OAuth token (using demo fallback).")

        if not ctx.settings.calendar_read_enabled:
            missing_or_stale.append("Google Calendar Live API: NOT CONNECTED (showing synthetic demo calendar).")
        elif not ctx.credentials.has_credentials("calendar"):
            missing_or_stale.append("Google Calendar Live API: Enabled but missing local OAuth token (using demo fallback).")

        if not fin_data:
            missing_or_stale.append("Finance CSV Ledger: Not imported in this briefing run (available on Finance tab).")

        if not ctx.settings.whisper_enabled:
            missing_or_stale.append("Whisper Local Transcription: DISABLED (typed commands & transcript preview active).")

        source_links: list[str] = []
        priorities: list[BriefingPriority] = []

        # Priority 1: Highest urgency email or calendar conflict
        if conflicts:
            c = conflicts[0]
            link = next((e.get("source_link", "") for e in events if e.get("id") == c.get("event_a_id")), "demo://calendar")
            priorities.append(
                BriefingPriority(
                    rank=1,
                    title=f"Resolve calendar conflict: '{c.get('event_a_title')}' vs '{c.get('event_b_title')}'",
                    rationale=f"Overlaps for {c.get('overlap_minutes')} min starting {c.get('overlap_start')}.",
                    source_link=link,
                )
            )
            source_links.append(link)
        elif priority_emails:
            top_em = priority_emails[0]
            link = top_em.get("source_link", "demo://email")
            priorities.append(
                BriefingPriority(
                    rank=1,
                    title=f"Respond to priority email: {top_em.get('subject')}",
                    rationale=f"From {top_em.get('sender')} — {top_em.get('summary')}",
                    source_link=link,
                )
            )
            source_links.append(link)

        # Priority 2: Top email if conflict took slot 1, else top business deadline
        if len(priorities) < 2 and priority_emails and conflicts:
            top_em = priority_emails[0]
            link = top_em.get("source_link", "demo://email")
            priorities.append(
                BriefingPriority(
                    rank=2,
                    title=f"Review priority email: {top_em.get('subject')}",
                    rationale=f"From {top_em.get('sender')} — draft reply queued in Approval Queue if requested.",
                    source_link=link,
                )
            )
            source_links.append(link)

        for d in deadlines:
            if len(priorities) >= 3:
                break
            link = d.get("source_link", "demo://business")
            priorities.append(
                BriefingPriority(
                    rank=len(priorities) + 1,
                    title=f"Complete deadline: {d.get('title')}",
                    rationale=f"Due {d.get('due_date')} (priority: {str(d.get('priority', 'medium')).upper()}).",
                    source_link=link,
                )
            )
            source_links.append(link)

        while len(priorities) < 3:
            idx = len(priorities) + 1
            priorities.append(
                BriefingPriority(
                    rank=idx,
                    title="Verify approved memory & security approval queue",
                    rationale="Confirm stored preferences and inspect pending GUARDIAN approvals before enabling external writes.",
                    source_link="sqlite://memory",
                )
            )
            source_links.append("sqlite://memory")

        for e in events:
            if e.get("source_link") and e["source_link"] not in source_links:
                source_links.append(e["source_link"])
        for m in messages:
            if m.get("source_link") and m["source_link"] not in source_links:
                source_links.append(m["source_link"])

        data_mode = "DEMO_DATA" if (not ctx.settings.gmail_read_enabled and not ctx.settings.calendar_read_enabled) else "HYBRID"

        summary_lines = [
            f"### Morning Briefing — {now_local.strftime('%A, %d %b %Y • %H:%M %Z')}",
            f"- **Mode:** `{data_mode}` | **Meetings Today:** {len(timed_meetings)} timed ({len(conflicts)} conflict detected) | **Priority/Unread Emails:** {len(priority_emails)} | **Open Deadlines:** {len(deadlines)} | **Approved Memories:** {len(memory_entries)}",
            "",
            "#### Top 3 Suggested Priorities",
        ]
        for p in priorities:
            summary_lines.append(f"{p.rank}. **{p.title}** — {p.rationale} (`{p.source_link}`)")

        if missing_or_stale:
            summary_lines.append("")
            summary_lines.append("#### Missing / Disconnected Sources")
            for m in missing_or_stale:
                summary_lines.append(f"- {m}")

        return self.validate_output(
            BriefingOutput,
            BriefingOutput(
                data_mode=data_mode,
                generated_at=now_local.isoformat(),
                timezone=tz_name,
                meetings_count=len(timed_meetings),
                priority_emails_count=len(priority_emails),
                upcoming_deadlines_count=len(deadlines),
                summary_markdown="\n".join(summary_lines),
                top_three_priorities=priorities[:3],
                missing_or_stale_sources=missing_or_stale,
                source_links=source_links,
            ),
        )
