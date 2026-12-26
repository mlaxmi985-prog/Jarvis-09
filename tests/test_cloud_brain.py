"""Tests for the FastAPI Cloud Super-Brain and SQLite Memory Vault."""

from __future__ import annotations

import os
from pathlib import Path
from typing import Any

from fastapi.testclient import TestClient

from cloud_brain import app as cloud_module


def _make_client(tmp_path: Path) -> TestClient:
    test_app = cloud_module.create_app(db_path=tmp_path / "cloud_test.db")
    return TestClient(test_app)


def test_health_and_cors(tmp_path: Path) -> None:
    client = _make_client(tmp_path)
    resp = client.get("/health", headers={"Origin": "http://localhost"})
    assert resp.status_code == 200
    body = resp.json()
    assert body["status"] == "ok"
    assert body["service"] == "jarvis-cloud-brain"
    assert resp.headers.get("access-control-allow-origin") == "*"


def test_chat_graceful_fallback_without_api_key(tmp_path: Path, monkeypatch: Any) -> None:
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    monkeypatch.delenv("JARVIS_CLOUD_DISABLE_NETWORK", raising=False)
    client = _make_client(tmp_path)

    mem_resp = client.post(
        "/memory",
        json={
            "user_id": "aarav",
            "category": "preference",
            "fact_key": "Tea",
            "fact_value": "Ginger chai without sugar",
        },
    )
    assert mem_resp.status_code == 200

    chat_resp = client.post(
        "/chat",
        json={
            "user_id": "aarav",
            "message": "Mera routine summarize karo",
            "expert_mode": "general",
            "language": "hi",
        },
    )
    assert chat_resp.status_code == 200
    data = chat_resp.json()
    assert data["engine"] == "fallback_local"
    assert data["memories_used"] == 1
    assert "Ginger chai" in data["reply"]

    hist_resp = client.get("/history", params={"user_id": "aarav"})
    assert hist_resp.status_code == 200
    items = hist_resp.json()["items"]
    assert len(items) == 2
    assert items[0]["role"] == "user"
    assert items[1]["role"] == "assistant"


def test_chat_gemini_path_and_error_fallback(tmp_path: Path, monkeypatch: Any) -> None:
    monkeypatch.delenv("JARVIS_CLOUD_DISABLE_NETWORK", raising=False)
    client = _make_client(tmp_path)

    def _fake_gemini(api_key: str, model: str, system_prompt: str, user_message: str) -> str:
        assert api_key == "test-key"
        assert "Aarav" in user_message
        return "Haan bilkul, Aarav ka scene ready hai."

    monkeypatch.setattr(cloud_module, "_call_gemini", _fake_gemini)
    ok_resp = client.post(
        "/chat",
        json={
            "user_id": "aarav",
            "message": "Aarav ke episode ka intro likho",
            "gemini_api_key": "test-key",
        },
    )
    assert ok_resp.status_code == 200
    assert ok_resp.json()["engine"].startswith("gemini:")
    assert "Aarav" in ok_resp.json()["reply"]

    def _boom(*args: Any, **kwargs: Any) -> str:
        raise RuntimeError("Upstream timeout")

    monkeypatch.setattr(cloud_module, "_call_gemini", _boom)
    err_resp = client.post(
        "/chat",
        json={
            "user_id": "aarav",
            "message": "Status check",
            "gemini_api_key": "test-key",
            "language": "en-in",
        },
    )
    assert err_resp.status_code == 200
    assert err_resp.json()["engine"] == "fallback_on_error"
    assert "RuntimeError" in err_resp.json()["reply"]


def test_memory_macros_and_notes_crud(tmp_path: Path) -> None:
    client = _make_client(tmp_path)

    m = client.post(
        "/memory",
        json={"fact_key": "StudioTime", "fact_value": "7:00 PM IST"},
    ).json()
    assert len(client.get("/memory").json()["items"]) == 1
    assert client.delete(f"/memory/{m['id']}").status_code == 200
    assert client.delete(f"/memory/{m['id']}").status_code == 404

    mc = client.post(
        "/macros",
        json={"trigger_phrase": "work mode", "actions_json": '["wifi_off","dnd_on"]'},
    ).json()
    assert len(client.get("/macros").json()["items"]) == 1
    assert client.delete(f"/macros/{mc['id']}").status_code == 200

    nt = client.post(
        "/notes",
        json={"title": "Episode 6", "body": "Rooftop rain chase scene"},
    ).json()
    assert len(client.get("/notes").json()["items"]) == 1
    assert client.delete(f"/notes/{nt['id']}").status_code == 200


def test_studio_storyboard_and_hindi_devanagari_fallback(tmp_path: Path, monkeypatch: Any) -> None:
    monkeypatch.delenv("GEMINI_API_KEY", raising=False)
    monkeypatch.delenv("JARVIS_CLOUD_DISABLE_NETWORK", raising=False)
    client = _make_client(tmp_path)

    hi_resp = client.post(
        "/chat",
        json={
            "user_id": "boss",
            "message": "आज का मौसम कैसा है?",
            "expert_mode": "tutor",
            "language": "hi-IN",
        },
    )
    assert hi_resp.status_code == 200
    assert hi_resp.json()["engine"] == "fallback_local"
    assert "जी बॉस" in hi_resp.json()["reply"]

    sb_resp = client.post("/studio/storyboard", json={"topic": "Aarav and Sheru Space Rescue"})
    assert sb_resp.status_code == 200
    sb = sb_resp.json()
    assert sb["aspect_ratio"] == "9:16"
    assert sb["character_bible_applied"] is False
    assert len(sb["scenes"]) == 3
    for scene in sb["scenes"]:
        assert scene["visual_prompt"]
        assert "voiceover_hi" in scene and scene["voiceover_hi"]
        assert scene["sfx"]

    bible_resp = client.post(
        "/studio/storyboard",
        json={
            "topic": "Aarav and Sheru Cyber Forest",
            "character_bible": "Aarav: 10yo boy wearing glowing neon-orange hoodie",
            "model": "gemini-omni-1.2-flash",
        },
    )
    assert bible_resp.status_code == 200
    bible_sb = bible_resp.json()
    assert bible_sb["character_bible_applied"] is True
    assert len(bible_sb["scenes"]) == 3
    for scene in bible_sb["scenes"]:
        assert "neon-orange hoodie" in scene["visual_prompt"]


