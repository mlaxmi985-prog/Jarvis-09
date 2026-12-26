"""JARVIS Cloud Super-Brain (FastAPI + Gemini API + Thread-Safe SQLite Vault)."""

from __future__ import annotations

import os
import sqlite3
import threading
import time
from pathlib import Path
from typing import Any

import httpx
from fastapi import FastAPI, HTTPException, Query
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel, Field

DEFAULT_DB_PATH = Path(
    os.getenv("JARVIS_CLOUD_DB_PATH", "workspace/db/jarvis_cloud_brain.db")
)
DEFAULT_GEMINI_MODEL = os.getenv("JARVIS_GEMINI_MODEL", "gemini-2.0-flash")


class ChatRequest(BaseModel):
    user_id: str = "default"
    message: str = Field(..., min_length=1)
    system_context: str = ""
    expert_mode: str = "general"
    language: str = "hi"
    gemini_api_key: str = ""
    model: str = ""


class MemoryCreate(BaseModel):
    user_id: str = "default"
    category: str = "general"
    fact_key: str = Field(..., min_length=1)
    fact_value: str = Field(..., min_length=1)
    source: str = "user"


class MacroCreate(BaseModel):
    user_id: str = "default"
    trigger_phrase: str = Field(..., min_length=1)
    actions_json: str = "[]"


class NoteCreate(BaseModel):
    user_id: str = "default"
    title: str = Field(..., min_length=1)
    body: str = Field(..., min_length=1)


class CloudVaultStore:
    """Thread-safe SQLite store for JARVIS Cloud Super-Brain."""

    def __init__(self, db_path: Path) -> None:
        self.db_path = Path(db_path)
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()
        self._conn = sqlite3.connect(str(self.db_path), check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._init_schema()

    def _init_schema(self) -> None:
        with self._lock:
            cur = self._conn.cursor()
            cur.executescript(
                """
                CREATE TABLE IF NOT EXISTS memories (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id TEXT NOT NULL,
                    category TEXT NOT NULL,
                    fact_key TEXT NOT NULL,
                    fact_value TEXT NOT NULL,
                    source TEXT NOT NULL,
                    created_at REAL NOT NULL
                );
                CREATE TABLE IF NOT EXISTS chat_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id TEXT NOT NULL,
                    role TEXT NOT NULL,
                    content TEXT NOT NULL,
                    engine TEXT NOT NULL,
                    expert_mode TEXT NOT NULL,
                    created_at REAL NOT NULL
                );
                CREATE TABLE IF NOT EXISTS macros (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id TEXT NOT NULL,
                    trigger_phrase TEXT NOT NULL,
                    actions_json TEXT NOT NULL,
                    created_at REAL NOT NULL
                );
                CREATE TABLE IF NOT EXISTS notes (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    body TEXT NOT NULL,
                    created_at REAL NOT NULL
                );
                """
            )
            self._conn.commit()

    def add_memory(self, payload: MemoryCreate) -> dict[str, Any]:
        now = time.time()
        with self._lock:
            cur = self._conn.execute(
                """
                INSERT INTO memories (user_id, category, fact_key, fact_value, source, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                (
                    payload.user_id,
                    payload.category,
                    payload.fact_key.strip(),
                    payload.fact_value.strip(),
                    payload.source.strip() or "user",
                    now,
                ),
            )
            self._conn.commit()
            row_id = int(cur.lastrowid)
        return {
            "id": row_id,
            "user_id": payload.user_id,
            "category": payload.category,
            "fact_key": payload.fact_key.strip(),
            "fact_value": payload.fact_value.strip(),
            "source": payload.source.strip() or "user",
            "created_at": now,
        }

    def list_memories(self, user_id: str = "default", limit: int = 50) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT id, user_id, category, fact_key, fact_value, source, created_at
                FROM memories
                WHERE user_id = ?
                ORDER BY id DESC
                LIMIT ?
                """,
                (user_id, max(1, min(limit, 500))),
            ).fetchall()
        return [dict(r) for r in rows]

    def delete_memory(self, item_id: int) -> bool:
        with self._lock:
            cur = self._conn.execute("DELETE FROM memories WHERE id = ?", (item_id,))
            self._conn.commit()
            return cur.rowcount > 0

    def add_chat(
        self, user_id: str, role: str, content: str, engine: str, expert_mode: str
    ) -> dict[str, Any]:
        now = time.time()
        with self._lock:
            cur = self._conn.execute(
                """
                INSERT INTO chat_history (user_id, role, content, engine, expert_mode, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                (user_id, role, content, engine, expert_mode, now),
            )
            self._conn.commit()
            row_id = int(cur.lastrowid)
        return {
            "id": row_id,
            "user_id": user_id,
            "role": role,
            "content": content,
            "engine": engine,
            "expert_mode": expert_mode,
            "created_at": now,
        }

    def list_history(self, user_id: str = "default", limit: int = 40) -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT id, user_id, role, content, engine, expert_mode, created_at
                FROM chat_history
                WHERE user_id = ?
                ORDER BY id DESC
                LIMIT ?
                """,
                (user_id, max(1, min(limit, 500))),
            ).fetchall()
        return [dict(r) for r in reversed(rows)]

    def add_macro(self, payload: MacroCreate) -> dict[str, Any]:
        now = time.time()
        with self._lock:
            cur = self._conn.execute(
                """
                INSERT INTO macros (user_id, trigger_phrase, actions_json, created_at)
                VALUES (?, ?, ?, ?)
                """,
                (payload.user_id, payload.trigger_phrase.strip(), payload.actions_json, now),
            )
            self._conn.commit()
            row_id = int(cur.lastrowid)
        return {
            "id": row_id,
            "user_id": payload.user_id,
            "trigger_phrase": payload.trigger_phrase.strip(),
            "actions_json": payload.actions_json,
            "created_at": now,
        }

    def list_macros(self, user_id: str = "default") -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT id, user_id, trigger_phrase, actions_json, created_at
                FROM macros
                WHERE user_id = ?
                ORDER BY id DESC
                """,
                (user_id,),
            ).fetchall()
        return [dict(r) for r in rows]

    def delete_macro(self, item_id: int) -> bool:
        with self._lock:
            cur = self._conn.execute("DELETE FROM macros WHERE id = ?", (item_id,))
            self._conn.commit()
            return cur.rowcount > 0

    def add_note(self, payload: NoteCreate) -> dict[str, Any]:
        now = time.time()
        with self._lock:
            cur = self._conn.execute(
                """
                INSERT INTO notes (user_id, title, body, created_at)
                VALUES (?, ?, ?, ?)
                """,
                (payload.user_id, payload.title.strip(), payload.body.strip(), now),
            )
            self._conn.commit()
            row_id = int(cur.lastrowid)
        return {
            "id": row_id,
            "user_id": payload.user_id,
            "title": payload.title.strip(),
            "body": payload.body.strip(),
            "created_at": now,
        }

    def list_notes(self, user_id: str = "default") -> list[dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT id, user_id, title, body, created_at
                FROM notes
                WHERE user_id = ?
                ORDER BY id DESC
                """,
                (user_id,),
            ).fetchall()
        return [dict(r) for r in rows]

    def delete_note(self, item_id: int) -> bool:
        with self._lock:
            cur = self._conn.execute("DELETE FROM notes WHERE id = ?", (item_id,))
            self._conn.commit()
            return cur.rowcount > 0


def _build_offline_fallback_reply(
    req: ChatRequest, memories: list[dict[str, Any]], reason: str
) -> str:
    """Graceful human-style fallback when GEMINI_API_KEY is unset or network is offline."""
    mem_hint = ""
    if memories:
        top = memories[0]
        mem_hint = f" मुझे याद है: {top['fact_key']} = {top['fact_value']}."
    msg = req.message.strip()
    if req.language.startswith("hi"):
        return (
            f"जी बॉस, मैंने '{msg}' नोट कर लिया है।{mem_hint} "
            f"अभी क्लाउड जेमिनी की सक्रिय नहीं है ({reason}), इसलिए सुरक्षित लोकल क्लाउड-ब्रेन मोड से जवाब दे रहा हूँ।"
        )
    return (
        f"Got it, noted '{msg}'.{mem_hint} "
        f"Gemini API is not configured ({reason}), so the FastAPI Cloud Brain responded in safe local fallback mode."
    )


def _call_gemini(
    api_key: str,
    model: str,
    system_prompt: str,
    user_message: str,
) -> str:
    url = (
        f"https://generativelanguage.googleapis.com/v1beta/models/"
        f"{model}:generateContent?key={api_key}"
    )
    payload = {
        "systemInstruction": {"parts": [{"text": system_prompt}]},
        "contents": [{"role": "user", "parts": [{"text": user_message}]}],
        "generationConfig": {"temperature": 0.6, "maxOutputTokens": 900},
    }
    with httpx.Client(timeout=30.0) as client:
        resp = client.post(url, json=payload)
        resp.raise_for_status()
        data = resp.json()
    candidates = data.get("candidates") or []
    parts = ((candidates[0].get("content") or {}).get("parts") or []) if candidates else []
    text = "".join(str(p.get("text", "")) for p in parts).strip()
    if not text:
        raise ValueError("Empty response from Gemini API")
    return text


def create_app(db_path: Path | str | None = None) -> FastAPI:
    resolved_db = Path(db_path) if db_path is not None else DEFAULT_DB_PATH
    store = CloudVaultStore(resolved_db)

    app = FastAPI(title="JARVIS Cloud Super-Brain", version="2.0.0")
    app.add_middleware(
        CORSMiddleware,
        allow_origins=["*"],
        allow_credentials=False,
        allow_methods=["*"],
        allow_headers=["*"],
    )
    app.state.store = store

    @app.get("/health")
    def health() -> dict[str, Any]:
        return {
            "status": "ok",
            "service": "jarvis-cloud-brain",
            "gemini_configured": bool(os.getenv("GEMINI_API_KEY", "").strip()),
            "db_path": str(store.db_path),
        }

    @app.post("/chat")
    def chat(req: ChatRequest) -> dict[str, Any]:
        store.add_chat(req.user_id, "user", req.message, "user", req.expert_mode)
        memories = store.list_memories(user_id=req.user_id, limit=10)
        memory_lines = "\n".join(
            f"- [{m['category']}] {m['fact_key']}: {m['fact_value']}" for m in memories
        )
        lang_directive = (
            "हमेशा प्राकृतिक भारतीय हिंदी (देवनागरी लिपि, जैसे 'जी बॉस, ...') में स्पष्ट और आत्मीय उत्तर दें ताकि भारतीय उच्चारण साफ़ रहे।"
            if req.language.startswith("hi")
            else "Respond in natural, warm conversational English matching the requested accent."
        )
        system_prompt = "\n".join(
            part
            for part in [
                "You are a warm human personal companion. Never say 'I am an AI' or 'मैं एक AI हूँ'.",
                lang_directive,
                f"Expert mode: {req.expert_mode}.",
                req.system_context.strip(),
                f"Saved memories:\n{memory_lines}" if memory_lines else "",
            ]
            if part
        )

        api_key = (req.gemini_api_key or os.getenv("GEMINI_API_KEY", "")).strip()
        model = (req.model or DEFAULT_GEMINI_MODEL).strip()
        network_disabled = os.getenv("JARVIS_CLOUD_DISABLE_NETWORK", "") == "1"

        if api_key and not network_disabled:
            try:
                reply = _call_gemini(api_key, model, system_prompt, req.message)
                engine = f"gemini:{model}"
            except Exception as exc:  # noqa: BLE001
                reply = _build_offline_fallback_reply(req, memories, reason=type(exc).__name__)
                engine = "fallback_on_error"
        else:
            reason = "no_api_key" if not api_key else "network_disabled"
            reply = _build_offline_fallback_reply(req, memories, reason=reason)
            engine = "fallback_local"

        store.add_chat(req.user_id, "assistant", reply, engine, req.expert_mode)
        return {
            "reply": reply,
            "engine": engine,
            "memories_used": len(memories),
            "user_id": req.user_id,
        }

    @app.post("/studio/storyboard")
    def build_storyboard(payload: dict[str, Any]) -> dict[str, Any]:
        topic = str(payload.get("topic", "Aarav and Sheru Adventure")).strip() or "Aarav and Sheru"
        char_bible = str(payload.get("character_bible", "")).strip()
        prefix = f"Character & Style Bible Locked: [{char_bible}] | " if char_bible else ""
        model = str(payload.get("model", "")).strip() or os.getenv("JARVIS_STUDIO_MODEL", "gemini-omni-1.2-flash")
        api_key = str(payload.get("gemini_api_key", "") or os.getenv("GEMINI_API_KEY", "")).strip()
        network_disabled = os.getenv("JARVIS_CLOUD_DISABLE_NETWORK", "") == "1"

        if api_key and not network_disabled:
            try:
                sys_p = (
                    "Generate a 3-scene 9:16 3D anime storyboard JSON array with keys "
                    "scene, duration_sec, visual_prompt, voiceover_hi, sfx. "
                    "Include Devanagari Hindi voiceover with [excited]/[dramatic]/[calm]/[pause] tags."
                )
                user_p = f"Topic: {topic}\n{prefix}Keep concise and high impact."
                raw_ai = _call_gemini(api_key, model, sys_p, user_p)
                import json as _json
                start_i = raw_ai.find("[")
                end_i = raw_ai.rfind("]")
                if start_i != -1 and end_i > start_i:
                    parsed = _json.loads(raw_ai[start_i : end_i + 1])
                    if isinstance(parsed, list) and parsed:
                        return {
                            "topic": topic,
                            "aspect_ratio": "9:16",
                            "model": model,
                            "character_bible_applied": bool(char_bible),
                            "scenes": parsed,
                        }
            except Exception:
                pass

        return {
            "topic": topic,
            "aspect_ratio": "9:16",
            "model": "offline_storyboard",
            "character_bible_applied": bool(char_bible),
            "scenes": [
                {
                    "scene": 1,
                    "duration_sec": 4,
                    "visual_prompt": f"{prefix}Pixar-style 3D anime cinematic opening shot for {topic}, warm sunset rim light, 9:16 vertical",
                    "voiceover_hi": f"[excited] देखिए बॉस, {topic} की यह शानदार 3D कहानी अभी शुरू होती है!",
                    "sfx": "Cinematic bass riser",
                },
                {
                    "scene": 2,
                    "duration_sec": 5,
                    "visual_prompt": f"{prefix}Dynamic low-angle 3D anime tracking shot in glowing futuristic world for {topic}, 9:16 vertical",
                    "voiceover_hi": "[dramatic] अचानक स्क्रीन पर एक गुप्त सिग्नल चमक उठता है। [pause]",
                    "sfx": "Hologram pulse whoosh",
                },
                {
                    "scene": 3,
                    "duration_sec": 4,
                    "visual_prompt": f"{prefix}Emotional close-up 3D hero resolution shot for {topic}, volumetric cyan glow, 9:16 vertical",
                    "voiceover_hi": "[calm] और सही सोच के साथ हर मुश्किल आसान हो जाती है।",
                    "sfx": "Warm ambient resolve chord",
                },
            ],
        }

    @app.get("/memory")
    def get_memories(
        user_id: str = Query(default="default"), limit: int = Query(default=50, ge=1, le=500)
    ) -> dict[str, Any]:
        return {"items": store.list_memories(user_id=user_id, limit=limit)}

    @app.post("/memory")
    def create_memory(payload: MemoryCreate) -> dict[str, Any]:
        return store.add_memory(payload)

    @app.delete("/memory/{item_id}")
    def remove_memory(item_id: int) -> dict[str, Any]:
        if not store.delete_memory(item_id):
            raise HTTPException(status_code=404, detail="Memory item not found")
        return {"deleted": True, "id": item_id}

    @app.get("/history")
    def get_history(
        user_id: str = Query(default="default"), limit: int = Query(default=40, ge=1, le=500)
    ) -> dict[str, Any]:
        return {"items": store.list_history(user_id=user_id, limit=limit)}

    @app.get("/macros")
    def get_macros(user_id: str = Query(default="default")) -> dict[str, Any]:
        return {"items": store.list_macros(user_id=user_id)}

    @app.post("/macros")
    def create_macro(payload: MacroCreate) -> dict[str, Any]:
        return store.add_macro(payload)

    @app.delete("/macros/{item_id}")
    def remove_macro(item_id: int) -> dict[str, Any]:
        if not store.delete_macro(item_id):
            raise HTTPException(status_code=404, detail="Macro not found")
        return {"deleted": True, "id": item_id}

    @app.get("/notes")
    def get_notes(user_id: str = Query(default="default")) -> dict[str, Any]:
        return {"items": store.list_notes(user_id=user_id)}

    @app.post("/notes")
    def create_note(payload: NoteCreate) -> dict[str, Any]:
        return store.add_note(payload)

    @app.delete("/notes/{item_id}")
    def remove_note(item_id: int) -> dict[str, Any]:
        if not store.delete_note(item_id):
            raise HTTPException(status_code=404, detail="Note not found")
        return {"deleted": True, "id": item_id}

    return app


app = create_app()
