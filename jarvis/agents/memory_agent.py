"""08 MEMORY — Stores only user-approved preferences, decisions, and project facts with provenance."""

from __future__ import annotations

from typing import Any

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.models import AgentId, MemoryOutput


class MemoryAgent(BaseAgent):
    agent_id = AgentId.MEMORY

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> MemoryOutput:
        params = params or {}
        op = str(params.get("operation", "read")).lower()
        status_msg = "Listed approved memory entries with provenance."

        if op == "propose":
            key = str(params.get("key") or "note").strip()
            content = str(params.get("content") or "").strip()
            category = str(params.get("category") or "fact").strip()
            source = str(params.get("source") or f"run:{ctx.run_id}").strip()
            user_confirmed = bool(params.get("user_confirmed", False))
            if content:
                if user_confirmed:
                    entry = ctx.storage.save_approved_memory(
                        key=key,
                        content=content,
                        category=category,
                        source=source,
                        approved=True,
                        approved_by="user-confirmed",
                    )
                    status_msg = f"Saved user-confirmed memory '{entry.key}'."
                else:
                    ctx.storage.queue_memory_confirmation(
                        key=key, content=content, category=category, source=source
                    )
                    status_msg = "Queued unconfirmed fact for explicit user approval (never auto-saved)."
        elif op == "delete" and params.get("entry_id"):
            deleted = ctx.storage.delete_memory(str(params["entry_id"]))
            status_msg = f"Deleted memory entry '{params['entry_id']}'." if deleted else "Memory entry not found."

        entries = ctx.storage.list_memory()
        pending = ctx.storage.list_pending_memory()
        return self.validate_output(
            MemoryOutput,
            MemoryOutput(
                data_mode="LOCAL_SQLITE",
                entries=entries,
                pending_confirmations=pending,
                status_message=status_msg,
            ),
        )
