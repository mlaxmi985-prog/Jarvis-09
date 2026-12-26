"""Central Router & Orchestrator — Converts commands to DAG tasks, enforces budgets, retries, and cancellation."""

from __future__ import annotations

import threading
import time
import uuid
from datetime import datetime, timezone
from typing import Any, Callable

from jarvis.agents.base import AgentContext, BaseAgent, MalformedAgentOutputError
from jarvis.agents.briefing_agent import BriefingAgent
from jarvis.agents.business_agent import BusinessAgent
from jarvis.agents.calendar_agent import CalendarAgent
from jarvis.agents.content_agent import ContentAgent
from jarvis.agents.email_agent import EmailAgent
from jarvis.agents.finance_agent import FinanceAgent
from jarvis.agents.guardian_agent import GuardianAgent
from jarvis.agents.memory_agent import MemoryAgent
from jarvis.agents.research_agent import ResearchAgent
from jarvis.agents.voice_agent import VoiceAgent
from jarvis.models import (
    AgentId,
    BudgetConfig,
    BudgetUsage,
    ExecutionPlan,
    GuardianDecision,
    TaskNode,
)
from jarvis.security.credentials import CredentialManager
from jarvis.security.guardian import GuardianEngine, canonical_payload_hash
from jarvis.storage import JarvisStorage


class CancellationToken:
    """Thread-safe stop signal triggered by the UI Stop button or timeout."""

    def __init__(self) -> None:
        self._event = threading.Event()

    def cancel(self) -> None:
        self._event.set()

    def is_cancelled(self) -> bool:
        return self._event.is_set()


class JarvisRouter:
    """Deterministic Central Command Router with optional adapter hooks and strict safety limits."""

    def __init__(
        self,
        storage: JarvisStorage | None = None,
        guardian: GuardianEngine | None = None,
        credentials: CredentialManager | None = None,
    ) -> None:
        self.storage = storage or JarvisStorage()
        self.storage.seed_demo_data()
        self.guardian = guardian or GuardianEngine()
        self.credentials = credentials or CredentialManager()
        self.agents: dict[AgentId, BaseAgent] = {
            AgentId.EMAIL: EmailAgent(),
            AgentId.CALENDAR: CalendarAgent(),
            AgentId.RESEARCH: ResearchAgent(),
            AgentId.BUSINESS: BusinessAgent(),
            AgentId.FINANCE: FinanceAgent(),
            AgentId.CONTENT: ContentAgent(),
            AgentId.BRIEFING: BriefingAgent(),
            AgentId.MEMORY: MemoryAgent(),
            AgentId.VOICE: VoiceAgent(),
            AgentId.GUARDIAN: GuardianAgent(),
        }

    def build_plan(
        self,
        command: str,
        params: dict[str, Any] | None = None,
        budget: BudgetConfig | None = None,
    ) -> ExecutionPlan:
        """Analyze command and construct a dependency-ordered TaskNode DAG."""
        params = params or {}
        settings = self.storage.get_settings()
        eff_budget = budget or settings.budgets
        run_id = f"run-{uuid.uuid4().hex[:10]}"
        lower = (command or "").lower()

        tasks: list[TaskNode] = []

        def add_task(agent: AgentId, desc: str, deps: list[str] | None = None, t_params: dict[str, Any] | None = None) -> str:
            tid = f"t{len(tasks) + 1}-{agent.value.lower()}"
            tasks.append(
                TaskNode(
                    task_id=tid,
                    agent_id=agent,
                    description=desc,
                    depends_on=deps or [],
                    params=t_params or {},
                )
            )
            return tid

        # 1. Briefing intent
        if any(kw in lower for kw in ("brief me", "morning briefing", "daily briefing", "daily report", "briefing")):
            t_em = add_task(AgentId.EMAIL, "Summarize inbox priorities", t_params={"unread_only": False, "draft_reply": False})
            t_cal = add_task(AgentId.CALENDAR, "Read calendar events & check conflicts")
            t_biz = add_task(AgentId.BUSINESS, "Gather active projects and open deadlines", deps=[t_cal])
            t_mem = add_task(AgentId.MEMORY, "Load approved user preferences & project notes")
            t_brf = add_task(AgentId.BRIEFING, "Compile morning briefing with 3 priorities", deps=[t_em, t_cal, t_biz, t_mem])
            add_task(AgentId.GUARDIAN, "Audit briefing execution & data boundaries", deps=[t_brf])

        # 2. Meeting prep intent
        elif any(kw in lower for kw in ("next meeting", "prepare me", "meeting prep")):
            t_cal = add_task(AgentId.CALENDAR, "Read next meeting details & conflicts")
            t_mem = add_task(AgentId.MEMORY, "Fetch approved project notes")
            t_biz = add_task(AgentId.BUSINESS, "Synthesize meeting prep brief", deps=[t_cal, t_mem])
            add_task(AgentId.GUARDIAN, "Verify read-only boundaries", deps=[t_biz])

        # 3. Episode upload schedule / 7 PM IST check
        elif any(kw in lower for kw in ("7 pm upload", "upload check", "upload schedule", "episode status", "cliffhanger")):
            t_cnt = add_task(
                AgentId.CONTENT,
                "Check 7:00 PM IST episode series & upload schedule",
                t_params={**params, "check_upload_schedule": True},
            )
            add_task(AgentId.GUARDIAN, "Verify local episode tracker access", deps=[t_cnt])

        # 4. Animation video script + voice skill intent (English / Hindi / Hinglish)
        elif any(
            kw in lower
            for kw in (
                "animation",
                "animated",
                "storyboard",
                "voiceover",
                "voice skill",
                "video script",
                "explainer",
                "script likho",
                "script banao",
                "episode",
                "sheru",
                "aarav",
            )
        ):
            t_cnt = add_task(
                AgentId.CONTENT,
                "Generate locked-character 9:16 animation script with voice cues",
                t_params={**params, "animation_mode": True},
            )
            t_voc = add_task(
                AgentId.VOICE,
                "Prepare voiceover pacing & optional TTS preview",
                deps=[t_cnt],
                t_params={"voice_persona": params.get("voice_persona", "jarvis_strategist")},
            )
            add_task(AgentId.GUARDIAN, "Verify voice safety & export path guard", deps=[t_voc])

        # 5. Content plan / hooks / scripts intent
        elif any(kw in lower for kw in ("content plan", "seven-day", "7-day", "hooks", "weekly calendar", "caption")):
            t_cnt = add_task(AgentId.CONTENT, "Create 7-day content plan, hooks, and scripts", t_params=params)
            add_task(AgentId.GUARDIAN, "Verify content output schema", deps=[t_cnt])

        # 5. Email summary + reply drafts
        elif any(kw in lower for kw in ("email", "inbox", "unread", "reply", "replies", "draft")):
            draft = any(kw in lower for kw in ("reply", "replies", "draft"))
            unread_only = "unread" in lower
            t_em = add_task(
                AgentId.EMAIL,
                "Summarize inbox & queue approval-gated reply drafts" if draft else "Summarize inbox messages",
                t_params={"unread_only": unread_only, "draft_reply": draft},
            )
            add_task(AgentId.GUARDIAN, "Audit email untrusted content & approval queue", deps=[t_em])

        # 6. Calendar / conflicts / schedule
        elif any(kw in lower for kw in ("calendar", "schedule", "conflict", "meeting time", "free slot")):
            t_cal = add_task(AgentId.CALENDAR, "Analyze calendar events, timezones, and conflicts", t_params=params)
            add_task(AgentId.GUARDIAN, "Audit calendar read-only boundary", deps=[t_cal])

        # 7. Research intent
        elif any(kw in lower for kw in ("research", "opportunities", "cite", "sources", "market")):
            t_res = add_task(AgentId.RESEARCH, "Search permitted sources with citations & dates", t_params={"query": command, "max_results": 5})
            add_task(AgentId.GUARDIAN, "Verify citation integrity & untrusted snippet isolation", deps=[t_res])

        # 8. Finance / CSV expenses
        elif any(kw in lower for kw in ("expense", "expenses", "csv", "finance", "budget", "ledger", "invoice", "spend")):
            t_fin = add_task(AgentId.FINANCE, "Validate CSV & compute deterministic financial summary", t_params={"csv_path": params.get("csv_path", "workspace/demo/sample_expenses.csv")})
            add_task(AgentId.GUARDIAN, "Verify read-only financial lock (no payments/trades)", deps=[t_fin])

        # 9. Memory intent
        elif any(kw in lower for kw in ("remember", "memory", "preference", "forget", "delete memory")):
            op = "delete" if "forget" in lower or "delete" in lower else ("propose" if "remember" in lower or "save" in lower else "read")
            t_mem = add_task(
                AgentId.MEMORY,
                f"Execute memory operation: {op}",
                t_params={
                    "operation": op,
                    "key": params.get("key", "user_preference"),
                    "content": params.get("content", command),
                    "user_confirmed": bool(params.get("user_confirmed", False)),
                    "entry_id": params.get("entry_id"),
                },
            )
            add_task(AgentId.GUARDIAN, "Verify memory confirmation requirement", deps=[t_mem])

        # 10. Voice / transcribe intent
        elif any(kw in lower for kw in ("voice", "transcribe", "audio", "speak", "read aloud")):
            t_voc = add_task(AgentId.VOICE, "Process voice transcript or TTS preview", t_params=params)
            add_task(AgentId.GUARDIAN, "Check voice command safety", deps=[t_voc])

        # 11. Business tasks / projects
        elif any(kw in lower for kw in ("project", "projects", "deadline", "deadlines", "client task", "business")):
            t_biz = add_task(AgentId.BUSINESS, "Inspect local projects, tasks, and follow-up drafts", t_params=params)
            add_task(AgentId.GUARDIAN, "Verify SQLite project audit", deps=[t_biz])

        # 12. Fallback multi-agent triage
        else:
            t_biz = add_task(AgentId.BUSINESS, "Check relevant active projects")
            t_mem = add_task(AgentId.MEMORY, "Check approved context notes")
            t_brf = add_task(AgentId.BRIEFING, "Synthesize command overview", deps=[t_biz, t_mem])
            add_task(AgentId.GUARDIAN, "Audit fallback run", deps=[t_brf])

        return ExecutionPlan(
            run_id=run_id,
            command=command,
            orchestration_mode="OFFLINE_DETERMINISTIC",
            tasks=tasks,
            budget=eff_budget,
        )

    def execute_command(
        self,
        command: str,
        params: dict[str, Any] | None = None,
        budget: BudgetConfig | None = None,
        cancellation_token: CancellationToken | None = None,
        per_task_estimated_cost_usd: float = 0.0,
        on_task_update: Callable[[TaskNode], None] | None = None,
    ) -> ExecutionPlan:
        """Execute a command end-to-end with GUARDIAN gatekeeping, retries, budgets, and cancellation."""
        params = params or {}
        settings = self.storage.get_settings()
        plan = self.build_plan(command=command, params=params, budget=budget)
        token = cancellation_token or CancellationToken()
        start_ts = time.monotonic()

        # Pre-flight GUARDIAN safety check
        safe_ok, blocked_reason = self.guardian.check_command_safety(command, source=str(params.get("input_source", "typed")))
        if not safe_ok:
            plan.status = "blocked"
            plan.warnings.append(str(blocked_reason))
            plan.combined_markdown = f"### GUARDIAN Blocked Request\n\n> {blocked_reason}"
            self.storage.log_audit(plan.run_id, "GUARDIAN", "command_blocked", str(blocked_reason), severity="critical")
            self.storage.save_run(plan.run_id, command, plan.status, plan.model_dump_json())
            return plan

        # Enforce max_tasks_per_run budget
        if len(plan.tasks) > plan.budget.max_tasks_per_run:
            msg = (
                f"Budget limit exceeded: planned {len(plan.tasks)} tasks > max_tasks_per_run ({plan.budget.max_tasks_per_run})."
            )
            plan.status = "budget_exceeded"
            plan.warnings.append(msg)
            plan.combined_markdown = f"### Budget Limit Reached\n\n{msg}"
            self.storage.log_audit(plan.run_id, "ROUTER", "budget_exceeded", msg, severity="warning")
            self.storage.save_run(plan.run_id, command, plan.status, plan.model_dump_json())
            return plan

        ctx = AgentContext(
            run_id=plan.run_id,
            command=command,
            storage=self.storage,
            guardian=self.guardian,
            credentials=self.credentials,
            settings=settings,
        )

        plan.status = "running"
        self.storage.log_audit(plan.run_id, "ROUTER", "run_started", f"Command: {command}")

        completed_ids: set[str] = set()
        for task in plan.tasks:
            if token.is_cancelled():
                task.status = "cancelled"
                plan.status = "cancelled"
                plan.warnings.append("Execution stopped by user cancellation.")
                self.storage.log_audit(plan.run_id, "ROUTER", "run_cancelled", f"Cancelled before {task.task_id}", severity="warning")
                continue

            elapsed = time.monotonic() - start_ts
            if elapsed > plan.budget.max_runtime_seconds:
                task.status = "cancelled"
                plan.status = "budget_exceeded"
                msg = f"Runtime budget exceeded ({elapsed:.2f}s > {plan.budget.max_runtime_seconds:.2f}s)."
                plan.warnings.append(msg)
                self.storage.log_audit(plan.run_id, "ROUTER", "runtime_budget_exceeded", msg, severity="warning")
                continue

            if plan.usage.api_spend_usd + per_task_estimated_cost_usd > plan.budget.max_api_spend_usd + 1e-9:
                task.status = "cancelled"
                plan.status = "budget_exceeded"
                msg = (
                    f"API spend budget exceeded (${plan.usage.api_spend_usd + per_task_estimated_cost_usd:.2f} > "
                    f"${plan.budget.max_api_spend_usd:.2f})."
                )
                plan.warnings.append(msg)
                self.storage.log_audit(plan.run_id, "ROUTER", "spend_budget_exceeded", msg, severity="warning")
                continue

            if any(dep not in completed_ids for dep in task.depends_on):
                task.status = "skipped"
                task.error = "Upstream dependency did not complete."
                continue

            task.status = "running"
            if on_task_update:
                on_task_update(task)

            agent = self.agents[task.agent_id]
            attempt = 0
            success = False
            while attempt <= plan.budget.max_retries:
                if token.is_cancelled():
                    task.status = "cancelled"
                    plan.status = "cancelled"
                    break
                try:
                    output_model = agent.run(ctx, task.params)
                    out_dict = output_model.model_dump()
                    task.output = out_dict
                    ctx.shared_outputs[task.agent_id.value] = out_dict
                    task.status = "done"
                    completed_ids.add(task.task_id)
                    plan.usage.tasks_executed += 1
                    plan.usage.api_spend_usd = round(plan.usage.api_spend_usd + per_task_estimated_cost_usd, 4)

                    for link in out_dict.get("source_links", []):
                        if link and link not in plan.source_links:
                            plan.source_links.append(link)
                    for w in out_dict.get("warnings", []):
                        if w and w not in plan.warnings:
                            plan.warnings.append(w)

                    success = True
                    break
                except MalformedAgentOutputError as exc:
                    attempt += 1
                    plan.usage.retries_used += 1
                    task.retries = attempt
                    task.error = str(exc)
                    self.storage.log_audit(
                        plan.run_id,
                        task.agent_id.value,
                        "malformed_output_retry",
                        f"Attempt {attempt}: {exc}",
                        severity="warning",
                    )
                except Exception as exc:
                    attempt += 1
                    plan.usage.retries_used += 1
                    task.retries = attempt
                    task.error = f"{type(exc).__name__}: {exc}"
                    self.storage.log_audit(
                        plan.run_id,
                        task.agent_id.value,
                        "task_error_retry",
                        f"Attempt {attempt}: {task.error}",
                        severity="warning",
                    )

            if not success and task.status not in ("cancelled", "skipped"):
                task.status = "failed"
                plan.warnings.append(f"Task {task.task_id} failed after {task.retries} retries: {task.error}")

            if on_task_update:
                on_task_update(task)

        plan.usage.elapsed_seconds = round(time.monotonic() - start_ts, 3)
        if plan.status == "running":
            plan.status = "completed" if all(t.status == "done" for t in plan.tasks) else "completed_with_warnings"

        plan.combined_markdown = self._render_combined_markdown(plan, ctx.shared_outputs)
        self.storage.log_audit(
            plan.run_id,
            "ROUTER",
            "run_finished",
            f"status={plan.status}, tasks={plan.usage.tasks_executed}, elapsed={plan.usage.elapsed_seconds}s",
        )
        self.storage.save_run(plan.run_id, command, plan.status, plan.model_dump_json())
        return plan

    def execute_approved_action(
        self,
        approval_id: str,
        override_payload: dict[str, Any] | None = None,
        now: datetime | None = None,
    ) -> GuardianDecision:
        """Execute an approved external action ONLY if GUARDIAN verifies opt-in, TTL, and exact payload hash."""
        approval = self.storage.get_approval(approval_id)
        settings = self.storage.get_settings()

        if not approval:
            return GuardianDecision(
                allowed=False,
                requires_approval=True,
                risk_level="high",
                policy_rule="approval_lookup",
                reason="Approval ID not found.",
                blocked_reason="Approval does not exist.",
            )

        payload = override_payload or {
            "target_account": approval.target_account,
            "recipients": approval.recipients,
            "content": approval.content_preview,
            "event_details": approval.event_details,
        }

        decision = self.guardian.evaluate_action(
            agent_id=approval.agent_id,
            action_type=approval.action_type,
            payload=payload,
            settings=settings,
            approval=approval,
            now=now,
        )

        if not decision.allowed:
            if decision.policy_rule in ("approval_ttl_expired", "approval_hash_mismatch"):
                self.storage.set_approval_status(
                    approval_id,
                    "expired" if decision.policy_rule == "approval_ttl_expired" else "invalidated",
                )
            self.storage.log_audit(
                approval.run_id,
                "GUARDIAN",
                "approval_execution_blocked",
                f"approval={approval_id}: {decision.reason}",
                severity="warning",
            )
            return decision

        # In local/demo setup we log execution cleanly without transmitting live messages unless external OAuth client is wired
        self.storage.set_approval_status(approval_id, "executed")
        self.storage.log_audit(
            approval.run_id,
            approval.agent_id.value,
            f"executed_approved_action:{approval.action_type}",
            f"Verified hash {decision.payload_hash[:12]}... for recipients={approval.recipients} on account={approval.target_account}",
            severity="info",
        )
        return decision

    def _render_combined_markdown(self, plan: ExecutionPlan, shared: dict[str, dict[str, Any]]) -> str:
        sections: list[str] = [f"### JARVIS Execution Report (`{plan.status.upper()}`)"]

        if "BRIEFING" in shared:
            sections.append(shared["BRIEFING"].get("summary_markdown", ""))

        if "EMAIL" in shared and "BRIEFING" not in shared:
            em = shared["EMAIL"]
            sections.append(f"#### 01 EMAIL (`{em.get('data_mode')}` • Unread: {em.get('unread_count')})")
            for m in em.get("messages", []):
                sections.append(f"- **[{m['priority'].upper()}] {m['subject']}** — {m['sender']}\n  {m['summary']} (`{m['source_link']}`)")
            if em.get("draft_replies"):
                sections.append("\n**Approval-Gated Reply Drafts Queued:**")
                for d in em["draft_replies"]:
                    sections.append(f"- To `{d['recipient']}` | Subject: *{d['subject']}* | Approval ID: `{d['approval_id']}`")

        if "CALENDAR" in shared and "BRIEFING" not in shared:
            cal = shared["CALENDAR"]
            sections.append(f"#### 02 CALENDAR (`{cal.get('data_mode')}` • TZ: `{cal.get('timezone')}`)")
            for e in cal.get("events", []):
                tag = "ALL-DAY" if e.get("all_day") else f"{e['start_local']} -> {e['end_local']}"
                sections.append(f"- **{e['title']}** ({tag}) (`{e['source_link']}`)")
            if cal.get("conflicts"):
                sections.append("\n**Conflicts Detected:**")
                for c in cal["conflicts"]:
                    sections.append(f"- `{c['event_a_title']}` overlaps `{c['event_b_title']}` by **{c['overlap_minutes']} min**")
            if cal.get("proposed_slots"):
                sections.append("\n**Suggested Conflict-Free Slots:** " + ", ".join(cal["proposed_slots"]))

        if "RESEARCH" in shared:
            res = shared["RESEARCH"]
            sections.append(f"#### 03 RESEARCH (`{res.get('data_mode')}`)")
            for idx, f in enumerate(res.get("findings", []), start=1):
                sections.append(f"{idx}. **{f['title']}** ({f['published_date']}) — {f['summary']}\n   Source: {f['url']}")

        if "BUSINESS" in shared and "BRIEFING" not in shared:
            biz = shared["BUSINESS"]
            sections.append("#### 04 BUSINESS (`LOCAL_SQLITE`)")
            if biz.get("meeting_prep"):
                sections.append(biz["meeting_prep"])

        if "FINANCE" in shared:
            fin = shared["FINANCE"]
            sections.append(f"#### 05 FINANCE (`{fin.get('data_mode')}` • Source: `{fin.get('csv_source')}`)")
            sections.append(
                f"- **Income:** {fin['total_income']} {fin['currency']} | **Expenses:** {fin['total_expenses']} {fin['currency']} | **Net:** {fin['net_balance']} {fin['currency']}"
            )
            if fin.get("anomalies") or fin.get("duplicate_rows"):
                sections.append(
                    f"- **Flagged Rows:** {len(fin.get('anomalies', []))} validation issue(s), {len(fin.get('duplicate_rows', []))} duplicate candidate(s)."
                )

        if "CONTENT" in shared:
            cnt = shared["CONTENT"]
            sections.append(f"#### 06 CONTENT (`{cnt.get('topic')}`)")
            if cnt.get("animation_voice_script"):
                av = cnt["animation_voice_script"]
                sections.append(
                    f"**Animation Video Script & Voice Cue Pack:** `{av['title']}` ({av['language']}, {av['target_duration_sec']}s, {len(av['scenes'])} scenes)\n\n"
                    + cnt.get("script_markdown", "")
                )
            elif cnt.get("episode_schedule_summary"):
                sections.append("**7:00 PM IST Episode Upload Schedule:**")
                for ep in cnt["episode_schedule_summary"]:
                    plats = ", ".join(ep.get("platforms", []))
                    sections.append(
                        f"- **Ep {ep['episode_number']}: {ep['title']}** (`{ep['part_type']}`) • Status: **{ep['status']}** • Target: `{ep['scheduled_date']} {ep['target_time_ist']}` ({plats})"
                    )
            elif cnt.get("weekly_calendar"):
                for day in cnt["weekly_calendar"]:
                    sections.append(f"- **{day['day_label']} [{day['format_type']}]:** {day['hook']}")

        if "MEMORY" in shared and "BRIEFING" not in shared:
            mem = shared["MEMORY"]
            sections.append(f"#### 08 MEMORY — {mem.get('status_message')}")

        if "VOICE" in shared:
            voc = shared["VOICE"]
            sections.append(f"#### 09 VOICE (`{voc.get('transcription_engine')}` | TTS: `{voc.get('tts_mode')}`)")
            if voc.get("transcript"):
                sections.append(f"- **Transcript Preview:** `{voc['transcript']}`")

        if plan.warnings:
            sections.append("#### Warnings & Guardrails\n" + "\n".join(f"- {w}" for w in plan.warnings))

        return "\n\n".join(s for s in sections if s)
