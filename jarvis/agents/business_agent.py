"""04 BUSINESS — Tracks SQLite local projects, client tasks, deadlines, meeting prep, and follow-up drafts."""

from __future__ import annotations

from typing import Any

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.models import AgentId, BusinessOutput


class BusinessAgent(BaseAgent):
    agent_id = AgentId.BUSINESS

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> BusinessOutput:
        params = params or {}
        projects = ctx.storage.list_projects()
        tasks = ctx.storage.list_tasks()
        open_tasks = [t for t in tasks if t.status != "done"]
        upcoming = sorted(open_tasks, key=lambda t: t.due_date)[:5]

        memory_entries = ctx.storage.list_memory()
        project_notes = [m for m in memory_entries if m.category in ("project_fact", "decision", "creative_preference", "preference")]

        cal_data = ctx.shared_outputs.get("CALENDAR", {})
        next_meeting = None
        for evt in cal_data.get("events", []):
            if not evt.get("all_day"):
                next_meeting = evt
                break

        prep_lines: list[str] = []
        if next_meeting:
            prep_lines.append(f"**Next Meeting:** {next_meeting.get('title')} ({next_meeting.get('start_local')})")
        else:
            prep_lines.append("**Next Meeting:** Project sync (check Calendar for exact time)")

        if project_notes:
            prep_lines.append("**Approved Project Notes Applied:**")
            for note in project_notes[:4]:
                prep_lines.append(f"- `{note.key}`: {note.content} *(source: {note.source})*")
        else:
            prep_lines.append("**Approved Project Notes:** None stored yet.")

        if upcoming:
            prep_lines.append("**Open Deadlines:**")
            for t in upcoming[:3]:
                prep_lines.append(f"- [{t.priority.upper()}] {t.title} (due {t.due_date})")

        follow_up_drafts = []
        if upcoming:
            top = upcoming[0]
            follow_up_drafts.append(
                {
                    "task_id": top.id,
                    "subject": f"Follow-up: {top.title}",
                    "draft": f"Quick check-in regarding '{top.title}' scheduled for {top.due_date}. Let me know if anything is blocking sign-off.",
                }
            )

        links = [t.source_link for t in open_tasks]
        return self.validate_output(
            BusinessOutput,
            BusinessOutput(
                data_mode="LOCAL_SQLITE",
                projects=projects,
                tasks=tasks,
                upcoming_deadlines=upcoming,
                meeting_prep="\n".join(prep_lines),
                follow_up_drafts=follow_up_drafts,
                source_links=links,
            ),
        )
