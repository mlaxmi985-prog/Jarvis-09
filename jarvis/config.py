"""Configuration loader, safe workspace path guard, and secret redactor."""

from __future__ import annotations

import os
import re
from pathlib import Path
from typing import Any

import yaml
from dotenv import load_dotenv

PROJECT_ROOT = Path(__file__).resolve().parent.parent
CONFIG_DIR = PROJECT_ROOT / "config"

load_dotenv(PROJECT_ROOT / ".env")


class SecurityPathError(PermissionError):
    """Raised when a path attempts to escape an allowed workspace directory."""


_SECRET_PATTERNS = [
    re.compile(r"sk-[A-Za-z0-9_\-]{12,}"),
    re.compile(r"AIza[0-9A-Za-z\-_]{20,}"),
    re.compile(r"ya29\.[0-9A-Za-z\-_]{16,}"),
    re.compile(r"gh[pousr]_[A-Za-z0-9_]{16,}"),
    re.compile(r"xox[baprs]-[A-Za-z0-9\-]{10,}"),
    re.compile(r"(?i)(Bearer\s+)[A-Za-z0-9\-._~+/]+=*"),
    re.compile(r'(?i)("(?:access_token|refresh_token|client_secret|api_key|token)"\s*:\s*")[^"]+(")'),
    re.compile(r"(?i)((?:api_key|client_secret|access_token|refresh_token|password)\s*[=:]\s*)[^\s,;\"']+"),
]


def load_yaml_config(relative_path: str) -> dict[str, Any]:
    """Load a YAML config file from PROJECT_ROOT."""
    target = (PROJECT_ROOT / relative_path).resolve()
    if not target.exists():
        return {}
    with target.open("r", encoding="utf-8") as fh:
        data = yaml.safe_load(fh) or {}
    if not isinstance(data, dict):
        raise ValueError(f"Expected mapping in {relative_path}")
    return data


def get_settings_config() -> dict[str, Any]:
    return load_yaml_config("config/settings.yaml")


def get_policies_config() -> dict[str, Any]:
    return load_yaml_config("config/policies.yaml")


def get_agents_config() -> dict[str, Any]:
    return load_yaml_config("config/agents.yaml")


def get_animation_skill_config() -> dict[str, Any]:
    return load_yaml_config("config/skills/animation_video_script_voice.yaml")


def resolve_safe_path(
    user_path: str | Path,
    allowed_dirs: list[str | Path] | None = None,
    base_root: Path | None = None,
) -> Path:
    """Resolve a path and verify it stays strictly within allowed workspace directories."""
    raw = str(user_path or "").strip()
    if not raw or "\x00" in raw:
        raise SecurityPathError("Empty or invalid file path.")

    root = (base_root or PROJECT_ROOT).resolve()
    if allowed_dirs is None:
        policies = get_policies_config()
        allowed_dirs = policies.get(
            "allowed_workspace_dirs",
            ["workspace/demo", "workspace/uploads", "workspace/exports", "workspace/studio"],
        )

    allowed_resolved = []
    for d in allowed_dirs:
        p = Path(d)
        resolved = p.resolve() if p.is_absolute() else (root / p).resolve()
        allowed_resolved.append(resolved)

    candidate_input = Path(raw)
    candidate = candidate_input.resolve() if candidate_input.is_absolute() else (root / candidate_input).resolve()

    for allowed_base in allowed_resolved:
        try:
            candidate.relative_to(allowed_base)
            return candidate
        except ValueError:
            continue

    raise SecurityPathError(
        f"Path traversal blocked: '{raw}' resolves outside permitted workspace directories."
    )


def redact_secrets(text: str) -> str:
    """Scrub API keys, OAuth tokens, and sensitive env values from strings before logging."""
    if not text:
        return text
    sanitized = str(text)

    for env_key in (
        "OPENAI_API_KEY",
        "ANTHROPIC_API_KEY",
        "GEMINI_API_KEY",
        "GOOGLE_CLIENT_SECRET",
        "ELEVENLABS_API_KEY",
        "GOOGLE_TTS_API_KEY",
        "VEO_API_KEY",
        "LUMA_API_KEY",
        "KLING_API_KEY",
        "METRICOOL_API_TOKEN",
    ):
        val = os.environ.get(env_key, "").strip()
        if val and len(val) >= 6:
            sanitized = sanitized.replace(val, "[REDACTED]")

    for idx, pattern in enumerate(_SECRET_PATTERNS):
        if idx == 4:
            sanitized = pattern.sub("[REDACTED]", sanitized)
        elif idx == 5:
            sanitized = pattern.sub(r"\1[REDACTED]", sanitized)
        elif idx == 6:
            sanitized = pattern.sub(r"\1[REDACTED]\2", sanitized)
        elif idx == 7:
            sanitized = pattern.sub(r"\1[REDACTED]", sanitized)
        else:
            sanitized = pattern.sub("[REDACTED]", sanitized)

    return sanitized
