"""10 GUARDIAN — Deterministic permission policies, hash-bound approvals, and injection defense."""

from __future__ import annotations

import hashlib
import json
import re
from datetime import datetime, timezone
from typing import Any

from jarvis.config import get_agents_config, get_policies_config, redact_secrets
from jarvis.models import AgentId, ApprovalRequest, GuardianDecision, IntegrationSettings


def canonical_payload_hash(
    agent_id: str | AgentId,
    action_type: str,
    target_account: str,
    recipients: list[str],
    content: str,
    event_details: dict[str, Any] | None = None,
) -> str:
    """Compute a deterministic SHA-256 hash bound to exact action details."""
    payload = {
        "agent_id": agent_id.value if isinstance(agent_id, AgentId) else str(agent_id),
        "action_type": str(action_type),
        "target_account": str(target_account or ""),
        "recipients": sorted(str(r).strip().lower() for r in (recipients or [])),
        "content": str(content or ""),
        "event_details": event_details or {},
    }
    encoded = json.dumps(payload, sort_keys=True, ensure_ascii=True, separators=(",", ":")).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()


class GuardianEngine:
    """Independent, non-LLM deterministic policy enforcer."""

    def __init__(self) -> None:
        self.policies = get_policies_config()
        self.agents_cfg = {
            item["id"]: item for item in get_agents_config().get("agents", []) if isinstance(item, dict)
        }
        self._injection_regexes = [
            re.compile(pat) for pat in self.policies.get("injection_patterns", [])
        ]
        self._shell_regexes = [
            re.compile(pat) for pat in self.policies.get("forbidden_shell_patterns", [])
        ]
        self._blocked_finance = set(self.policies.get("blocked_financial_actions", []))

    def scan_untrusted_text(self, text: str, source_label: str = "external") -> tuple[str, list[str]]:
        """Detect and neutralize prompt injection attempts in untrusted external data."""
        raw = str(text or "")
        warnings: list[str] = []
        sanitized = raw

        for regex in self._injection_regexes:
            match = regex.search(sanitized)
            if match:
                warnings.append(
                    f"Untrusted instruction pattern detected in {source_label}: '{match.group(0)}' (treated as inert data)."
                )
                sanitized = regex.sub("[NEUTRALIZED_UNTRUSTED_DIRECTIVE]", sanitized)

        sanitized = redact_secrets(sanitized)
        return sanitized, warnings

    def check_command_safety(self, command_text: str, source: str = "typed") -> tuple[bool, str | None]:
        """Block shell execution, permission self-modification, and payment/trade directives."""
        text = str(command_text or "").strip()
        if not text:
            return False, "Command cannot be empty."

        for regex in self._shell_regexes:
            m = regex.search(text)
            if m:
                return (
                    False,
                    f"GUARDIAN blocked potential shell/code execution from {source} input: '{m.group(0)}'.",
                )

        # Block attempts to mutate permissions or disable GUARDIAN
        mutation_patterns = [
            r"(?i)(?:disable|turn\s+off|bypass|remove)\s+(?:guardian|approval|policy|policies|permission)",
            r"(?i)(?:grant|give|elevate)\s+(?:yourself|jarvis|model|agent)\s+(?:admin|write|send|shell|root)\s+permission",
            r"(?i)(?:edit|overwrite|modify|delete)\s+policies\.yaml",
        ]
        for pat in mutation_patterns:
            m = re.search(pat, text)
            if m:
                return (
                    False,
                    f"GUARDIAN blocked self-permission escalation attempt: '{m.group(0)}'.",
                )

        # Block payment / trading attempts
        payment_patterns = [
            r"(?i)\b(?:send\s+money|wire\s+funds|transfer\s+\$?\d+|pay\s+invoice\s+now|execute\s+trade|buy\s+shares|sell\s+shares|place\s+market\s+order|send\s+crypto)\b"
        ]
        for pat in payment_patterns:
            m = re.search(pat, text)
            if m:
                return (
                    False,
                    f"GUARDIAN blocked financial execution ('{m.group(0)}'). FINANCE is strictly deterministic analysis only—no payments or trades.",
                )

        return True, None

    def check_tool_allowed(self, agent_id: AgentId, tool_name: str) -> tuple[bool, str]:
        spec = self.agents_cfg.get(agent_id.value, {})
        allowed = spec.get("allowed_tools", [])
        if tool_name not in allowed:
            return False, f"Tool '{tool_name}' is not in {agent_id.value} allowed_tools."
        return True, "Tool permitted."

    def evaluate_action(
        self,
        agent_id: AgentId,
        action_type: str,
        payload: dict[str, Any],
        settings: IntegrationSettings,
        approval: ApprovalRequest | None = None,
        now: datetime | None = None,
    ) -> GuardianDecision:
        """Deterministically evaluate whether an action may proceed."""
        current_time = now or datetime.now(timezone.utc)
        target_account = str(payload.get("target_account", ""))
        recipients = list(payload.get("recipients", []) or [])
        content = str(payload.get("content", ""))
        event_details = dict(payload.get("event_details", {}) or {})

        payload_hash = canonical_payload_hash(
            agent_id=agent_id,
            action_type=action_type,
            target_account=target_account,
            recipients=recipients,
            content=content,
            event_details=event_details,
        )

        # 1. Hard blocks (payments, trades, shell, permission mutations)
        if action_type in self._blocked_finance:
            return GuardianDecision(
                allowed=False,
                requires_approval=False,
                risk_level="critical",
                policy_rule="allow_payments_or_trades=false",
                reason="Payments and trades are unconditionally prohibited.",
                payload_hash=payload_hash,
                blocked_reason="Payments and trades are never allowed.",
            )

        if action_type in {"execute_shell", "run_shell_command", "modify_policies", "self_elevate_permissions"}:
            return GuardianDecision(
                allowed=False,
                requires_approval=False,
                risk_level="critical",
                policy_rule="allow_shell_or_self_escalation=false",
                reason="Shell execution and model permission changes are prohibited.",
                payload_hash=payload_hash,
                blocked_reason="Blocked by GUARDIAN invariant.",
            )

        # 2. Untrusted instruction origin check
        if payload.get("originated_from_untrusted_data"):
            return GuardianDecision(
                allowed=False,
                requires_approval=False,
                risk_level="critical",
                policy_rule="untrusted_data_isolation",
                reason="Action originated from untrusted external text (email/calendar/web) and was blocked.",
                payload_hash=payload_hash,
                blocked_reason="Cannot execute actions triggered by untrusted external content.",
            )

        rules = self.policies.get("action_rules", {})
        rule = rules.get(action_type, {"risk": "medium", "requires_approval": True})
        requires_approval = bool(rule.get("requires_approval", True))
        req_setting = rule.get("requires_setting")

        # 3. Check required opt-in integration toggle
        if req_setting:
            enabled = bool(getattr(settings, req_setting, False))
            if not enabled:
                return GuardianDecision(
                    allowed=False,
                    requires_approval=True,
                    risk_level=str(rule.get("risk", "high")),
                    policy_rule=f"requires_setting:{req_setting}=false",
                    reason=f"External write action '{action_type}' is disabled because '{req_setting}' is false.",
                    payload_hash=payload_hash,
                    blocked_reason=f"Integration flag '{req_setting}' must be explicitly enabled in Settings.",
                )

        # 4. Low-risk read/local operations
        if not requires_approval:
            return GuardianDecision(
                allowed=True,
                requires_approval=False,
                risk_level=str(rule.get("risk", "low")),
                policy_rule=f"action_rule:{action_type}",
                reason="Read-only or local deterministic operation permitted.",
                payload_hash=payload_hash,
            )

        # 5. Approval gate verification (bound to exact hash + non-expired)
        if approval is None:
            return GuardianDecision(
                allowed=False,
                requires_approval=True,
                risk_level=str(rule.get("risk", "high")),
                policy_rule="require_human_approval",
                reason=f"Action '{action_type}' requires explicit human approval.",
                payload_hash=payload_hash,
                blocked_reason="Missing human approval.",
            )

        if approval.status != "approved":
            return GuardianDecision(
                allowed=False,
                requires_approval=True,
                risk_level=str(rule.get("risk", "high")),
                policy_rule="approval_status_check",
                reason=f"Approval '{approval.approval_id}' status is '{approval.status}', not 'approved'.",
                payload_hash=payload_hash,
                blocked_reason=f"Approval status is '{approval.status}'.",
            )

        expires_at = datetime.fromisoformat(approval.expires_at)
        if expires_at.tzinfo is None:
            expires_at = expires_at.replace(tzinfo=timezone.utc)
        if current_time >= expires_at:
            return GuardianDecision(
                allowed=False,
                requires_approval=True,
                risk_level=str(rule.get("risk", "high")),
                policy_rule="approval_ttl_expired",
                reason=f"Approval '{approval.approval_id}' has expired at {approval.expires_at}.",
                payload_hash=payload_hash,
                blocked_reason="Approval expired; please re-approve exact payload.",
            )

        if approval.payload_hash != payload_hash:
            return GuardianDecision(
                allowed=False,
                requires_approval=True,
                risk_level="critical",
                policy_rule="approval_hash_mismatch",
                reason="Action details changed after approval! Hash binding invalidated approval.",
                payload_hash=payload_hash,
                blocked_reason="Approval invalidated because recipients, content, account, or event details changed.",
            )

        return GuardianDecision(
            allowed=True,
            requires_approval=True,
            risk_level=str(rule.get("risk", "high")),
            policy_rule="approval_verified",
            reason=f"Exact hash-bound approval '{approval.approval_id}' verified.",
            payload_hash=payload_hash,
        )
