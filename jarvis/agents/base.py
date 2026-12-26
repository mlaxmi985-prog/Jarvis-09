"""Base agent contract, execution context, and schema validation."""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, TypeVar

from pydantic import BaseModel, ValidationError

from jarvis.models import AgentId, IntegrationSettings
from jarvis.security.credentials import CredentialManager
from jarvis.security.guardian import GuardianEngine
from jarvis.storage import JarvisStorage

TModel = TypeVar("TModel", bound=BaseModel)


class MalformedAgentOutputError(ValueError):
    """Raised when an adapter or model produces output failing the agent's Pydantic schema."""


@dataclass
class AgentContext:
    run_id: str
    command: str
    storage: JarvisStorage
    guardian: GuardianEngine
    credentials: CredentialManager
    settings: IntegrationSettings
    shared_outputs: dict[str, dict[str, Any]] = field(default_factory=dict)


class BaseAgent:
    agent_id: AgentId

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> BaseModel:
        raise NotImplementedError

    @staticmethod
    def validate_output(schema_cls: type[TModel], data: dict[str, Any] | TModel) -> TModel:
        try:
            if isinstance(data, schema_cls):
                return data
            return schema_cls.model_validate(data)
        except ValidationError as exc:
            raise MalformedAgentOutputError(f"Output failed {schema_cls.__name__} validation: {exc}") from exc
