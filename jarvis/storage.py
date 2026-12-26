"""SQLite persistence layer for settings, projects, tasks, approved memory, approvals, scripts, and audit logs."""

from __future__ import annotations

import json
import sqlite3
import uuid
from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from pathlib import Path
from typing import Any, Iterator

from jarvis.config import PROJECT_ROOT, get_settings_config, redact_secrets
from jarvis.models import (
    AgentId,
    AnimationVoiceScript,
    ApprovalRequest,
    AuditEvent,
    BudgetConfig,
    BusinessProject,
    BusinessTask,
    IntegrationSettings,
    MemoryEntry,
)
from jarvis.security.guardian import canonical_payload_hash


class JarvisStorage:
    """Thread-safe SQLite manager with deterministic demo seeding and retention cleanup."""

    def __init__(self, db_path: str | Path | None = None) -> None:
        cfg = get_settings_config()
        default_path = cfg.get("paths", {}).get("db_path", "workspace/db/jarvis.db")
        raw = Path(db_path or default_path)
        self.db_path = raw if raw.is_absolute() else (PROJECT_ROOT / raw)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._init_schema()

    @contextmanager
    def _conn(self) -> Iterator[sqlite3.Connection]:
        conn = sqlite3.connect(str(self.db_path), timeout=15.0)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys = ON;")
        try:
            yield conn
            conn.commit()
        finally:
            conn.close()

    def _init_schema(self) -> None:
        with self._conn() as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS settings (
                    id INTEGER PRIMARY KEY CHECK (id = 1),
                    payload TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS projects (
                    id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    client TEXT NOT NULL,
                    status TEXT NOT NULL,
                    deadline TEXT NOT NULL,
                    owner TEXT NOT NULL,
                    notes TEXT NOT NULL DEFAULT ''
                );

                CREATE TABLE IF NOT EXISTS project_tasks (
                    id TEXT PRIMARY KEY,
                    project_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    status TEXT NOT NULL,
                    priority TEXT NOT NULL,
                    due_date TEXT NOT NULL,
                    assignee TEXT NOT NULL,
                    source_link TEXT NOT NULL,
                    FOREIGN KEY (project_id) REFERENCES projects(id) ON DELETE CASCADE
                );

                CREATE TABLE IF NOT EXISTS memory_entries (
                    id TEXT PRIMARY KEY,
                    key TEXT NOT NULL,
                    content TEXT NOT NULL,
                    category TEXT NOT NULL,
                    source TEXT NOT NULL,
                    approved INTEGER NOT NULL DEFAULT 1,
                    approved_by TEXT NOT NULL,
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS pending_memory_confirmations (
                    id TEXT PRIMARY KEY,
                    key TEXT NOT NULL,
                    content TEXT NOT NULL,
                    category TEXT NOT NULL,
                    source TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS approval_queue (
                    approval_id TEXT PRIMARY KEY,
                    run_id TEXT NOT NULL,
                    agent_id TEXT NOT NULL,
                    action_type TEXT NOT NULL,
                    target_account TEXT NOT NULL,
                    recipients_json TEXT NOT NULL,
                    subject_or_title TEXT NOT NULL,
                    content_preview TEXT NOT NULL,
                    event_details_json TEXT NOT NULL,
                    payload_hash TEXT NOT NULL,
                    status TEXT NOT NULL,
                    created_at TEXT NOT NULL,
                    expires_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS audit_log (
                    id TEXT PRIMARY KEY,
                    run_id TEXT NOT NULL,
                    timestamp TEXT NOT NULL,
                    actor TEXT NOT NULL,
                    event_type TEXT NOT NULL,
                    details TEXT NOT NULL,
                    severity TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS agent_runs (
                    run_id TEXT PRIMARY KEY,
                    command TEXT NOT NULL,
                    status TEXT NOT NULL,
                    plan_json TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS animation_scripts (
                    script_id TEXT PRIMARY KEY,
                    title TEXT NOT NULL,
                    topic TEXT NOT NULL,
                    payload_json TEXT NOT NULL,
                    created_at TEXT NOT NULL
                );
                """
            )

    def seed_demo_data(self, force: bool = False) -> None:
        """Seed synthetic business projects, tasks, and approved memory if empty."""
        demo_dir = PROJECT_ROOT / "workspace" / "demo"
        with self._conn() as conn:
            proj_count = conn.execute("SELECT COUNT(*) FROM projects").fetchone()[0]
            if (proj_count == 0 or force) and (demo_dir / "business_seed.json").exists():
                if force:
                    conn.execute("DELETE FROM project_tasks")
                    conn.execute("DELETE FROM projects")
                data = json.loads((demo_dir / "business_seed.json").read_text(encoding="utf-8"))
                for p in data.get("projects", []):
                    conn.execute(
                        "INSERT OR IGNORE INTO projects (id, name, client, status, deadline, owner, notes) VALUES (?, ?, ?, ?, ?, ?, ?)",
                        (p["id"], p["name"], p["client"], p["status"], p["deadline"], p["owner"], p.get("notes", "")),
                    )
                for t in data.get("tasks", []):
                    conn.execute(
                        "INSERT OR IGNORE INTO project_tasks (id, project_id, title, status, priority, due_date, assignee, source_link) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                        (t["id"], t["project_id"], t["title"], t["status"], t["priority"], t["due_date"], t["assignee"], t["source_link"]),
                    )

            mem_count = conn.execute("SELECT COUNT(*) FROM memory_entries").fetchone()[0]
            if (mem_count == 0 or force) and (demo_dir / "memory_seed.json").exists():
                if force:
                    conn.execute("DELETE FROM memory_entries")
                entries = json.loads((demo_dir / "memory_seed.json").read_text(encoding="utf-8"))
                for m in entries:
                    conn.execute(
                        """
                        INSERT OR IGNORE INTO memory_entries
                        (id, key, content, category, source, approved, approved_by, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                        (
                            m["id"],
                            m["key"],
                            m["content"],
                            m["category"],
                            m["source"],
                            1 if m.get("approved", True) else 0,
                            m.get("approved_by", "user"),
                            m["created_at"],
                            m["updated_at"],
                        ),
                    )

    # ------------------------------------------------------------------
    # Settings
    # ------------------------------------------------------------------
    def get_settings(self) -> IntegrationSettings:
        with self._conn() as conn:
            row = conn.execute("SELECT payload FROM settings WHERE id = 1").fetchone()
        if row:
            return IntegrationSettings.model_validate_json(row["payload"])

        cfg = get_settings_config()
        app_cfg = cfg.get("app", {})
        budgets_cfg = cfg.get("budgets", {})
        int_cfg = cfg.get("integrations", {})
        sched_cfg = app_cfg.get("scheduled_briefing", {})
        settings = IntegrationSettings(
            mode=app_cfg.get("mode", "demo"),
            timezone=app_cfg.get("timezone", "Asia/Kolkata"),
            retention_days=int(app_cfg.get("retention_days", 30)),
            gmail_read_enabled=bool(int_cfg.get("gmail_read_enabled", False)),
            gmail_send_enabled=bool(int_cfg.get("gmail_send_enabled", False)),
            calendar_read_enabled=bool(int_cfg.get("calendar_read_enabled", False)),
            calendar_write_enabled=bool(int_cfg.get("calendar_write_enabled", False)),
            research_web_enabled=bool(int_cfg.get("research_web_enabled", False)),
            whisper_enabled=bool(int_cfg.get("whisper_enabled", False)),
            whisper_model=str(int_cfg.get("whisper_model", "base")),
            tts_enabled=bool(int_cfg.get("tts_enabled", False)),
            tts_voice=str(int_cfg.get("tts_voice", "generic")),
            scheduled_briefing_enabled=bool(sched_cfg.get("enabled", False)),
            scheduled_briefing_cron=str(sched_cfg.get("cron", "0 8 * * 1-5")),
            scheduled_briefing_timezone=str(sched_cfg.get("timezone", "Asia/Kolkata")),
            budgets=BudgetConfig(
                max_retries=int(budgets_cfg.get("max_retries", 2)),
                max_tasks_per_run=int(budgets_cfg.get("max_tasks_per_run", 10)),
                max_runtime_seconds=float(budgets_cfg.get("max_runtime_seconds", 30.0)),
                max_api_spend_usd=float(budgets_cfg.get("max_api_spend_usd", 0.50)),
            ),
        )
        self.save_settings(settings)
        return settings

    def save_settings(self, settings: IntegrationSettings) -> None:
        now = datetime.now(timezone.utc).isoformat()
        with self._conn() as conn:
            conn.execute(
                """
                INSERT INTO settings (id, payload, updated_at) VALUES (1, ?, ?)
                ON CONFLICT(id) DO UPDATE SET payload = excluded.payload, updated_at = excluded.updated_at
                """,
                (settings.model_dump_json(), now),
            )

    # ------------------------------------------------------------------
    # Business Projects & Tasks
    # ------------------------------------------------------------------
    def list_projects(self) -> list[BusinessProject]:
        with self._conn() as conn:
            rows = conn.execute("SELECT * FROM projects ORDER BY deadline ASC").fetchall()
        return [BusinessProject(**dict(r)) for r in rows]

    def list_tasks(self, project_id: str | None = None) -> list[BusinessTask]:
        with self._conn() as conn:
            if project_id:
                rows = conn.execute(
                    "SELECT * FROM project_tasks WHERE project_id = ? ORDER BY due_date ASC",
                    (project_id,),
                ).fetchall()
            else:
                rows = conn.execute("SELECT * FROM project_tasks ORDER BY due_date ASC").fetchall()
        return [BusinessTask(**dict(r)) for r in rows]

    def add_project(self, name: str, client: str, deadline: str, owner: str = "Me", notes: str = "") -> BusinessProject:
        proj = BusinessProject(
            id=f"proj-{uuid.uuid4().hex[:8]}",
            name=name.strip(),
            client=client.strip() or "Internal",
            status="active",
            deadline=deadline.strip(),
            owner=owner.strip() or "Me",
            notes=notes.strip(),
        )
        with self._conn() as conn:
            conn.execute(
                "INSERT INTO projects (id, name, client, status, deadline, owner, notes) VALUES (?, ?, ?, ?, ?, ?, ?)",
                (proj.id, proj.name, proj.client, proj.status, proj.deadline, proj.owner, proj.notes),
            )
        return proj

    def add_task(
        self,
        project_id: str,
        title: str,
        due_date: str,
        priority: str = "medium",
        assignee: str = "Me",
    ) -> BusinessTask:
        tid = f"task-{uuid.uuid4().hex[:8]}"
        task = BusinessTask(
            id=tid,
            project_id=project_id,
            title=title.strip(),
            status="pending",
            priority=priority,
            due_date=due_date.strip(),
            assignee=assignee.strip() or "Me",
            source_link=f"sqlite://business/{tid}",
        )
        with self._conn() as conn:
            conn.execute(
                "INSERT INTO project_tasks (id, project_id, title, status, priority, due_date, assignee, source_link) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                (task.id, task.project_id, task.title, task.status, task.priority, task.due_date, task.assignee, task.source_link),
            )
        return task

    def update_task_status(self, task_id: str, status: str) -> None:
        with self._conn() as conn:
            conn.execute("UPDATE project_tasks SET status = ? WHERE id = ?", (status, task_id))

    # ------------------------------------------------------------------
    # Memory (strictly approved-only writes)
    # ------------------------------------------------------------------
    def list_memory(self) -> list[MemoryEntry]:
        with self._conn() as conn:
            rows = conn.execute(
                "SELECT * FROM memory_entries WHERE approved = 1 ORDER BY updated_at DESC"
            ).fetchall()
        return [
            MemoryEntry(
                id=r["id"],
                key=r["key"],
                content=r["content"],
                category=r["category"],
                source=r["source"],
                approved=bool(r["approved"]),
                approved_by=r["approved_by"],
                created_at=r["created_at"],
                updated_at=r["updated_at"],
            )
            for r in rows
        ]

    def save_approved_memory(
        self,
        key: str,
        content: str,
        category: str = "fact",
        source: str = "user-confirmed",
        approved: bool = False,
        approved_by: str = "user",
    ) -> MemoryEntry:
        if not approved:
            raise PermissionError(
                "MEMORY invariant violation: unapproved facts cannot be saved directly. Queue a confirmation instead."
            )
        now = datetime.now(timezone.utc).isoformat()
        entry = MemoryEntry(
            id=f"mem-{uuid.uuid4().hex[:8]}",
            key=key.strip(),
            content=redact_secrets(content.strip()),
            category=category.strip() or "fact",
            source=source.strip() or "user-confirmed",
            approved=True,
            approved_by=approved_by,
            created_at=now,
            updated_at=now,
        )
        with self._conn() as conn:
            conn.execute(
                """
                INSERT INTO memory_entries
                (id, key, content, category, source, approved, approved_by, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 1, ?, ?, ?)
                """,
                (
                    entry.id,
                    entry.key,
                    entry.content,
                    entry.category,
                    entry.source,
                    entry.approved_by,
                    entry.created_at,
                    entry.updated_at,
                ),
            )
        return entry

    def queue_memory_confirmation(
        self, key: str, content: str, category: str = "fact", source: str = "agent-suggestion"
    ) -> dict[str, Any]:
        cid = f"memconf-{uuid.uuid4().hex[:8]}"
        now = datetime.now(timezone.utc).isoformat()
        with self._conn() as conn:
            conn.execute(
                """
                INSERT INTO pending_memory_confirmations (id, key, content, category, source, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                (cid, key.strip(), redact_secrets(content.strip()), category, source, now),
            )
        return {"id": cid, "key": key, "content": content, "category": category, "source": source, "created_at": now}

    def list_pending_memory(self) -> list[dict[str, Any]]:
        with self._conn() as conn:
            rows = conn.execute("SELECT * FROM pending_memory_confirmations ORDER BY created_at DESC").fetchall()
        return [dict(r) for r in rows]

    def confirm_pending_memory(self, confirmation_id: str) -> MemoryEntry | None:
        with self._conn() as conn:
            row = conn.execute(
                "SELECT * FROM pending_memory_confirmations WHERE id = ?", (confirmation_id,)
            ).fetchone()
            if not row:
                return None
            conn.execute("DELETE FROM pending_memory_confirmations WHERE id = ?", (confirmation_id,))
        return self.save_approved_memory(
            key=row["key"],
            content=row["content"],
            category=row["category"],
            source=row["source"],
            approved=True,
            approved_by="user-confirmed",
        )

    def reject_pending_memory(self, confirmation_id: str) -> None:
        with self._conn() as conn:
            conn.execute("DELETE FROM pending_memory_confirmations WHERE id = ?", (confirmation_id,))

    def update_memory(self, entry_id: str, new_key: str, new_content: str, new_category: str) -> bool:
        now = datetime.now(timezone.utc).isoformat()
        with self._conn() as conn:
            cur = conn.execute(
                """
                UPDATE memory_entries
                SET key = ?, content = ?, category = ?, updated_at = ?
                WHERE id = ?
                """,
                (new_key.strip(), redact_secrets(new_content.strip()), new_category.strip(), now, entry_id),
            )
            return cur.rowcount > 0

    def delete_memory(self, entry_id: str) -> bool:
        with self._conn() as conn:
            cur = conn.execute("DELETE FROM memory_entries WHERE id = ?", (entry_id,))
            return cur.rowcount > 0

    # ------------------------------------------------------------------
    # Approvals
    # ------------------------------------------------------------------
    def create_approval_request(
        self,
        run_id: str,
        agent_id: AgentId,
        action_type: str,
        target_account: str,
        recipients: list[str],
        subject_or_title: str,
        content_preview: str,
        event_details: dict[str, Any] | None = None,
        ttl_minutes: int = 15,
    ) -> ApprovalRequest:
        now = datetime.now(timezone.utc)
        expires = now + timedelta(minutes=ttl_minutes)
        payload_hash = canonical_payload_hash(
            agent_id=agent_id,
            action_type=action_type,
            target_account=target_account,
            recipients=recipients,
            content=content_preview,
            event_details=event_details or {},
        )
        req = ApprovalRequest(
            approval_id=f"appr-{uuid.uuid4().hex[:8]}",
            run_id=run_id,
            agent_id=agent_id,
            action_type=action_type,
            target_account=target_account,
            recipients=recipients,
            subject_or_title=subject_or_title,
            content_preview=redact_secrets(content_preview),
            event_details=event_details or {},
            payload_hash=payload_hash,
            status="pending",
            created_at=now.isoformat(),
            expires_at=expires.isoformat(),
        )
        with self._conn() as conn:
            conn.execute(
                """
                INSERT INTO approval_queue
                (approval_id, run_id, agent_id, action_type, target_account, recipients_json,
                 subject_or_title, content_preview, event_details_json, payload_hash, status, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    req.approval_id,
                    req.run_id,
                    req.agent_id.value,
                    req.action_type,
                    req.target_account,
                    json.dumps(req.recipients),
                    req.subject_or_title,
                    req.content_preview,
                    json.dumps(req.event_details),
                    req.payload_hash,
                    req.status,
                    req.created_at,
                    req.expires_at,
                ),
            )
        return req

    def _row_to_approval(self, row: sqlite3.Row) -> ApprovalRequest:
        return ApprovalRequest(
            approval_id=row["approval_id"],
            run_id=row["run_id"],
            agent_id=AgentId(row["agent_id"]),
            action_type=row["action_type"],
            target_account=row["target_account"],
            recipients=json.loads(row["recipients_json"]),
            subject_or_title=row["subject_or_title"],
            content_preview=row["content_preview"],
            event_details=json.loads(row["event_details_json"]),
            payload_hash=row["payload_hash"],
            status=row["status"],
            created_at=row["created_at"],
            expires_at=row["expires_at"],
        )

    def get_approval(self, approval_id: str) -> ApprovalRequest | None:
        with self._conn() as conn:
            row = conn.execute("SELECT * FROM approval_queue WHERE approval_id = ?", (approval_id,)).fetchone()
        return self._row_to_approval(row) if row else None

    def list_approvals(self, status: str | None = None) -> list[ApprovalRequest]:
        with self._conn() as conn:
            if status:
                rows = conn.execute(
                    "SELECT * FROM approval_queue WHERE status = ? ORDER BY created_at DESC", (status,)
                ).fetchall()
            else:
                rows = conn.execute("SELECT * FROM approval_queue ORDER BY created_at DESC").fetchall()
        return [self._row_to_approval(r) for r in rows]

    def set_approval_status(self, approval_id: str, status: str) -> None:
        with self._conn() as conn:
            conn.execute("UPDATE approval_queue SET status = ? WHERE approval_id = ?", (status, approval_id))

    # ------------------------------------------------------------------
    # Audit Log & Retention
    # ------------------------------------------------------------------
    def log_audit(self, run_id: str, actor: str, event_type: str, details: str, severity: str = "info") -> AuditEvent:
        evt = AuditEvent(
            id=f"aud-{uuid.uuid4().hex[:10]}",
            run_id=run_id,
            timestamp=datetime.now(timezone.utc).isoformat(),
            actor=actor,
            event_type=event_type,
            details=redact_secrets(details),
            severity=severity,
        )
        with self._conn() as conn:
            conn.execute(
                """
                INSERT INTO audit_log (id, run_id, timestamp, actor, event_type, details, severity)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                (evt.id, evt.run_id, evt.timestamp, evt.actor, evt.event_type, evt.details, evt.severity),
            )
        return evt

    def list_audit_events(self, limit: int = 100) -> list[AuditEvent]:
        with self._conn() as conn:
            rows = conn.execute("SELECT * FROM audit_log ORDER BY timestamp DESC LIMIT ?", (limit,)).fetchall()
        return [AuditEvent(**dict(r)) for r in rows]

    def save_run(self, run_id: str, command: str, status: str, plan_json: str) -> None:
        now = datetime.now(timezone.utc).isoformat()
        with self._conn() as conn:
            conn.execute(
                """
                INSERT INTO agent_runs (run_id, command, status, plan_json, created_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(run_id) DO UPDATE SET status = excluded.status, plan_json = excluded.plan_json
                """,
                (run_id, redact_secrets(command), status, redact_secrets(plan_json), now),
            )

    def save_animation_script(self, script: AnimationVoiceScript) -> None:
        with self._conn() as conn:
            conn.execute(
                """
                INSERT INTO animation_scripts (script_id, title, topic, payload_json, created_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(script_id) DO UPDATE SET title = excluded.title, payload_json = excluded.payload_json
                """,
                (script.script_id, script.title, script.topic, script.model_dump_json(), script.created_at),
            )

    def list_animation_scripts(self, limit: int = 25) -> list[AnimationVoiceScript]:
        with self._conn() as conn:
            rows = conn.execute(
                "SELECT payload_json FROM animation_scripts ORDER BY created_at DESC LIMIT ?", (limit,)
            ).fetchall()
        return [AnimationVoiceScript.model_validate_json(r["payload_json"]) for r in rows]

    def purge_old_records(self, retention_days: int) -> dict[str, int]:
        cutoff = (datetime.now(timezone.utc) - timedelta(days=retention_days)).isoformat()
        with self._conn() as conn:
            a_del = conn.execute("DELETE FROM audit_log WHERE timestamp < ?", (cutoff,)).rowcount
            r_del = conn.execute("DELETE FROM agent_runs WHERE created_at < ?", (cutoff,)).rowcount
        return {"audit_deleted": a_del, "runs_deleted": r_del}
