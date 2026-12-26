"""Secure local credential storage outside source control with token revocation & deletion."""

from __future__ import annotations

import json
import os
from pathlib import Path
from typing import Any

from jarvis.config import PROJECT_ROOT

READONLY_GMAIL_SCOPE = "https://www.googleapis.com/auth/gmail.readonly"
READONLY_CALENDAR_SCOPE = "https://www.googleapis.com/auth/calendar.readonly"
OPTIN_GMAIL_SEND_SCOPE = "https://www.googleapis.com/auth/gmail.send"
OPTIN_CALENDAR_WRITE_SCOPE = "https://www.googleapis.com/auth/calendar.events"


class CredentialManager:
    """Stores OAuth tokens outside git in workspace/tokens (0700/0600) or OS keyring."""

    def __init__(self, token_dir: str | Path | None = None) -> None:
        env_dir = os.environ.get("JARVIS_TOKEN_DIR", "workspace/tokens")
        base = Path(token_dir or env_dir)
        self.token_dir = base if base.is_absolute() else (PROJECT_ROOT / base)
        self.token_dir.mkdir(parents=True, exist_ok=True)
        try:
            os.chmod(self.token_dir, 0o700)
        except OSError:
            pass

    def _token_file(self, provider: str) -> Path:
        safe_name = "".join(c for c in provider.lower() if c.isalnum() or c in ("-", "_"))
        return self.token_dir / f"{safe_name}_token.json"

    def save_token_payload(self, provider: str, payload: dict[str, Any]) -> Path:
        path = self._token_file(provider)
        path.write_text(json.dumps(payload, indent=2), encoding="utf-8")
        try:
            os.chmod(path, 0o600)
        except OSError:
            pass
        return path

    def has_credentials(self, provider: str) -> bool:
        path = self._token_file(provider)
        return path.exists() and path.stat().st_size > 2

    def load_token_metadata(self, provider: str) -> dict[str, Any] | None:
        """Return safe non-secret metadata (scopes, account) without exposing secret tokens."""
        path = self._token_file(provider)
        if not path.exists():
            return None
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except json.JSONDecodeError:
            return {"status": "corrupted"}
        return {
            "provider": provider,
            "account": data.get("account", "configured-account"),
            "scopes": data.get("scopes", []),
            "stored_at": data.get("stored_at", "unknown"),
            "token_present": bool(data.get("token") or data.get("refresh_token")),
        }

    def revoke_and_delete(self, provider: str) -> dict[str, Any]:
        """Attempt remote OAuth revocation when applicable and securely delete local token file."""
        path = self._token_file(provider)
        deleted = False
        revoked_remotely = False
        notes: list[str] = []

        if path.exists():
            try:
                data = json.loads(path.read_text(encoding="utf-8"))
                token = data.get("refresh_token") or data.get("token")
                if token:
                    try:
                        import urllib.request
                        import urllib.parse

                        req = urllib.request.Request(
                            "https://oauth2.googleapis.com/revoke",
                            data=urllib.parse.urlencode({"token": token}).encode("utf-8"),
                            headers={"Content-Type": "application/x-www-form-urlencoded"},
                            method="POST",
                        )
                        with urllib.request.urlopen(req, timeout=5) as resp:
                            if resp.status == 200:
                                revoked_remotely = True
                    except Exception:
                        notes.append("Offline or remote revoke skipped; remove app access in Google Account Security.")
            except Exception:
                pass
            path.unlink(missing_ok=True)
            deleted = True
        else:
            notes.append(f"No local credential file found for '{provider}'.")

        return {
            "provider": provider,
            "local_deleted": deleted,
            "revoked_remotely": revoked_remotely,
            "notes": notes,
            "manual_revocation_url": "https://myaccount.google.com/permissions",
        }

    @staticmethod
    def get_required_scopes(gmail_read: bool, gmail_send: bool, cal_read: bool, cal_write: bool) -> list[str]:
        scopes: list[str] = []
        if gmail_read:
            scopes.append(READONLY_GMAIL_SCOPE)
        if gmail_send:
            scopes.append(OPTIN_GMAIL_SEND_SCOPE)
        if cal_read:
            scopes.append(READONLY_CALENDAR_SCOPE)
        if cal_write:
            scopes.append(OPTIN_CALENDAR_WRITE_SCOPE)
        return scopes
