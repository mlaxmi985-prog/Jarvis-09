"""Character Consistency Vault — stores and locks 3D character descriptors across episodes."""

from __future__ import annotations

import json
import re
import uuid
from datetime import datetime, timezone
from pathlib import Path

from jarvis.config import PROJECT_ROOT, resolve_safe_path
from jarvis.models import CharacterProfile


class CharacterVault:
    """JSON-backed character consistency store pre-populated with Aarav and Sheru."""

    def __init__(self, vault_path: str | Path = "workspace/studio/characters.json") -> None:
        raw = Path(vault_path)
        self.vault_path = raw if raw.is_absolute() else resolve_safe_path(vault_path)
        self.vault_path.parent.mkdir(parents=True, exist_ok=True)
        self._ensure_seeded()

    def _ensure_seeded(self) -> None:
        if self.vault_path.exists() and self.vault_path.stat().st_size > 2:
            return
        seed_path = PROJECT_ROOT / "workspace" / "demo" / "characters_seed.json"
        if seed_path.exists():
            self.vault_path.write_text(seed_path.read_text(encoding="utf-8"), encoding="utf-8")
        else:
            defaults = [
                CharacterProfile(
                    id="char-aarav",
                    name="Aarav",
                    role="Young Inventor Protagonist",
                    visual_descriptor="9-year-old curious South Asian boy with messy dark-brown hair, warm amber eyes",
                    outfit_signature="burnt-orange zip hoodie, charcoal tee, indigo cargo joggers, white-and-orange sneakers",
                    locked=True,
                ),
                CharacterProfile(
                    id="char-sheru",
                    name="Sheru",
                    role="Loyal Animated Puppy Companion",
                    visual_descriptor="compact golden-amber Indian pariah puppy with floppy black-tipped ears and hazel eyes",
                    outfit_signature="black collar with glowing signal-orange smart tag",
                    locked=True,
                ),
            ]
            self.save_all(defaults)

    def list_characters(self) -> list[CharacterProfile]:
        try:
            raw = json.loads(self.vault_path.read_text(encoding="utf-8"))
            return [CharacterProfile.model_validate(item) for item in raw]
        except Exception:
            return []

    def save_all(self, profiles: list[CharacterProfile]) -> None:
        payload = [p.model_dump() for p in profiles]
        self.vault_path.write_text(json.dumps(payload, indent=2), encoding="utf-8")

    def get_locked_characters(self) -> list[CharacterProfile]:
        return [c for c in self.list_characters() if c.locked]

    def upsert_character(
        self,
        name: str,
        visual_descriptor: str,
        outfit_signature: str = "",
        role: str = "Supporting Character",
        style_tags: str = "Stylized 3D Pixar-inspired character design, soft rim lighting",
        locked: bool = True,
        char_id: str | None = None,
    ) -> CharacterProfile:
        chars = self.list_characters()
        now = datetime.now(timezone.utc).isoformat()
        clean_name = re.sub(r"\s+", " ", name.strip())
        target_id = char_id or f"char-{uuid.uuid4().hex[:8]}"

        updated = None
        for idx, existing in enumerate(chars):
            if existing.id == target_id or existing.name.lower() == clean_name.lower():
                updated = CharacterProfile(
                    id=existing.id,
                    name=clean_name,
                    role=role.strip() or existing.role,
                    visual_descriptor=visual_descriptor.strip(),
                    outfit_signature=outfit_signature.strip(),
                    style_tags=style_tags.strip() or existing.style_tags,
                    locked=locked,
                    updated_at=now,
                )
                chars[idx] = updated
                break

        if updated is None:
            updated = CharacterProfile(
                id=target_id,
                name=clean_name,
                role=role.strip() or "Supporting Character",
                visual_descriptor=visual_descriptor.strip(),
                outfit_signature=outfit_signature.strip(),
                style_tags=style_tags.strip(),
                locked=locked,
                updated_at=now,
            )
            chars.append(updated)

        self.save_all(chars)
        return updated

    def set_locked(self, char_id: str, locked: bool) -> bool:
        chars = self.list_characters()
        found = False
        now = datetime.now(timezone.utc).isoformat()
        for c in chars:
            if c.id == char_id:
                c.locked = locked
                c.updated_at = now
                found = True
                break
        if found:
            self.save_all(chars)
        return found

    def delete_character(self, char_id: str) -> bool:
        chars = self.list_characters()
        filtered = [c for c in chars if c.id != char_id]
        if len(filtered) == len(chars):
            return False
        self.save_all(filtered)
        return True

    def inject_locked_descriptors(
        self,
        scene_action: str,
        camera_motion: str,
        aspect_ratio: str = "9:16",
        selected_char_names: list[str] | None = None,
    ) -> tuple[str, list[str]]:
        """Build a 9:16 English 3D visual prompt with locked character consistency details injected."""
        locked = self.get_locked_characters()
        if selected_char_names:
            wanted = {n.strip().lower() for n in selected_char_names}
            chosen = [c for c in locked if c.name.lower() in wanted]
            if not chosen:
                chosen = locked
        else:
            chosen = locked

        ar_tag = "9:16 vertical aspect ratio" if "9:16" in aspect_ratio else aspect_ratio
        char_blocks = []
        names: list[str] = []
        for c in chosen:
            names.append(c.name)
            outfit_part = f", wearing {c.outfit_signature}" if c.outfit_signature else ""
            char_blocks.append(f"[{c.name}: {c.visual_descriptor}{outfit_part}; {c.style_tags}]")

        char_prefix = (
            "Consistent 3D Characters Locked: " + " | ".join(char_blocks) + ". "
            if char_blocks
            else ""
        )
        prompt = (
            f"{char_prefix}"
            f"Scene Action: {scene_action}. "
            f"Camera: {camera_motion}. "
            f"Framing: {ar_tag}, stylized 3D animated short film, volumetric orange-and-obsidian studio lighting, ultra-detailed fur/cloth textures, 24fps."
        )
        return prompt, names
