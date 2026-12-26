"""10 GUARDIAN — Agent wrapper surfacing deterministic security policy checks and approval gate status."""

from __future__ import annotations

from typing import Any

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.models import AgentId, GuardianDecision


class GuardianAgent(BaseAgent):
    agent_id = AgentId.GUARDIAN

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> GuardianDecision:
        params = params or {}
        action_type = str(params.get("action_type", "read_inbox"))
        target_agent = AgentId(str(params.get("target_agent", "GUARDIAN")))
        payload = dict(params.get("payload", {}))
        approval_id = params.get("approval_id")
        approval = ctx.storage.get_approval(approval_id) if approval_id else None

        decision = ctx.guardian.evaluate_action(
            agent_id=target_agent,
            action_type=action_type,
            payload=payload,
            settings=ctx.settings,
            approval=approval,
        )
        ctx.storage.log_audit(
            ctx.run_id,
            "GUARDIAN",
            f"policy_check:{action_type}",
            f"allowed={decision.allowed}, rule={decision.policy_rule}, reason={decision.reason}",
            severity="info" if decision.allowed else "warning",
        )
        return self.validate_output(GuardianDecision, decision)
