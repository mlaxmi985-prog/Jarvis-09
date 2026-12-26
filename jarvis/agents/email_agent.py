"""01 EMAIL — Summarizes inbox messages, detects prompt injections, and queues approval-gated reply drafts."""

from __future__ import annotations

import json
from typing import Any

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.config import PROJECT_ROOT
from jarvis.models import AgentId, EmailMessageSummary, EmailOutput, EmailReplyDraft


class EmailAgent(BaseAgent):
    agent_id = AgentId.EMAIL

    def _load_demo_messages(self) -> list[dict[str, Any]]:
        demo_file = PROJECT_ROOT / "workspace" / "demo" / "inbox.json"
        if not demo_file.exists():
            return []
        return json.loads(demo_file.read_text(encoding="utf-8"))

    def _load_gmail_readonly(self, ctx: AgentContext, max_messages: int = 10) -> tuple[list[dict[str, Any]], str | None]:
        """Optional read-only Gmail fetch; requires explicit flag, installed Google libs, and token."""
        if not ctx.settings.gmail_read_enabled:
            return [], None
        if not ctx.credentials.has_credentials("gmail"):
            return [], "Gmail read-only enabled in Settings, but no authorized OAuth token found. Using demo inbox."
        try:
            from google.oauth2.credentials import Credentials  # type: ignore
            from googleapiclient.discovery import build  # type: ignore

            token_file = ctx.credentials.token_dir / "gmail_token.json"
            creds = Credentials.from_authorized_user_file(
                str(token_file),
                scopes=["https://www.googleapis.com/auth/gmail.readonly"],
            )
            service = build("gmail", "v1", credentials=creds, cache_discovery=False)
            res = service.users().messages().list(userId="me", maxResults=max_messages).execute()
            msgs: list[dict[str, Any]] = []
            for item in res.get("messages", []):
                detail = service.users().messages().get(userId="me", id=item["id"], format="metadata").execute()
                headers = {h["name"].lower(): h["value"] for h in detail.get("payload", {}).get("headers", [])}
                msgs.append(
                    {
                        "id": item["id"],
                        "sender": headers.get("from", "Unknown"),
                        "subject": headers.get("subject", "(No subject)"),
                        "received_at": headers.get("date", ""),
                        "unread": "UNREAD" in detail.get("labelIds", []),
                        "priority_hint": "medium",
                        "source_link": f"https://mail.google.com/mail/u/0/#inbox/{item['id']}",
                        "snippet": detail.get("snippet", ""),
                        "body": detail.get("snippet", ""),
                    }
                )
            return msgs, None
        except ImportError:
            return [], "Google API client libraries not installed; falling back to synthetic demo inbox."
        except Exception as exc:
            return [], f"Gmail read-only unavailable ({type(exc).__name__}); falling back to synthetic demo inbox."

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> EmailOutput:
        params = params or {}
        unread_only = bool(params.get("unread_only", False))
        draft_reply = bool(params.get("draft_reply", False))
        max_messages = int(params.get("max_messages", 10))

        warnings: list[str] = []
        raw_messages, gmail_note = self._load_gmail_readonly(ctx, max_messages=max_messages)
        if gmail_note:
            warnings.append(gmail_note)

        if raw_messages:
            data_mode = "GMAIL_READONLY"
            account_label = "authorized-gmail-account"
        else:
            raw_messages = self._load_demo_messages()
            data_mode = "DEMO_DATA"
            account_label = "demo-local-inbox"

        if not raw_messages:
            warnings.append("No inbox messages found (missing or empty inbox source).")

        summaries: list[EmailMessageSummary] = []
        drafts: list[EmailReplyDraft] = []
        source_links: list[str] = []
        unread_count = 0

        for msg in raw_messages[:max_messages]:
            is_unread = bool(msg.get("unread", False))
            if is_unread:
                unread_count += 1
            if unread_only and not is_unread:
                continue

            subj_clean, subj_warn = ctx.guardian.scan_untrusted_text(msg.get("subject", ""), f"email:{msg.get('id')}:subject")
            body_clean, body_warn = ctx.guardian.scan_untrusted_text(msg.get("body", msg.get("snippet", "")), f"email:{msg.get('id')}:body")
            item_warnings = subj_warn + body_warn
            if item_warnings:
                warnings.extend(item_warnings)
                ctx.storage.log_audit(
                    ctx.run_id,
                    "GUARDIAN",
                    "prompt_injection_neutralized",
                    f"Neutralized untrusted pattern in email {msg.get('id')}",
                    severity="warning",
                )

            prio = str(msg.get("priority_hint", "medium")).lower()
            if any(k in subj_clean.lower() for k in ("sign-off", "urgent", "today", "invoice", "deadline")):
                prio = "high"

            first_line = " ".join(body_clean.splitlines()[:2]).strip()
            short_summary = first_line[:200] + ("..." if len(first_line) > 200 else "")
            src_link = str(msg.get("source_link", f"demo://email/{msg.get('id')}"))
            source_links.append(src_link)

            summaries.append(
                EmailMessageSummary(
                    id=str(msg.get("id", "")),
                    sender=str(msg.get("sender", "Unknown")),
                    subject=subj_clean,
                    received_at=str(msg.get("received_at", "")),
                    unread=is_unread,
                    priority=prio,
                    summary=short_summary or str(msg.get("snippet", "")),
                    source_link=src_link,
                    untrusted_warnings=item_warnings,
                )
            )

            if draft_reply and prio == "high":
                reply_subject = f"Re: {subj_clean}"
                draft_text = (
                    f"Hi {str(msg.get('sender', '')).split('<')[0].strip() or 'there'},\n\n"
                    f"Thanks for the update on '{subj_clean}'. I have reviewed the details and will confirm the next step shortly.\n\n"
                    f"Best regards,\n[Your Name]"
                )
                appr = ctx.storage.create_approval_request(
                    run_id=ctx.run_id,
                    agent_id=AgentId.EMAIL,
                    action_type="send_email",
                    target_account=account_label,
                    recipients=[str(msg.get("sender", ""))],
                    subject_or_title=reply_subject,
                    content_preview=draft_text,
                    event_details={"in_reply_to": str(msg.get("id", "")), "source_link": src_link},
                )
                drafts.append(
                    EmailReplyDraft(
                        message_id=str(msg.get("id", "")),
                        recipient=str(msg.get("sender", "")),
                        subject=reply_subject,
                        draft_body=draft_text,
                        approval_id=appr.approval_id,
                        requires_approval=True,
                    )
                )

        return self.validate_output(
            EmailOutput,
            EmailOutput(
                data_mode=data_mode,
                unread_count=unread_count,
                messages=summaries,
                draft_replies=drafts,
                warnings=warnings,
                source_links=source_links,
            ),
        )
