"""03 RESEARCH — Gathers permitted public/curated information with explicit dates and source links."""

from __future__ import annotations

import json
import re
from typing import Any

from jarvis.agents.base import AgentContext, BaseAgent
from jarvis.config import PROJECT_ROOT
from jarvis.models import AgentId, ResearchFinding, ResearchOutput


class ResearchAgent(BaseAgent):
    agent_id = AgentId.RESEARCH

    def _load_curated_sources(self) -> list[dict[str, Any]]:
        path = PROJECT_ROOT / "workspace" / "demo" / "research_sources.json"
        if not path.exists():
            return []
        return json.loads(path.read_text(encoding="utf-8"))

    def run(self, ctx: AgentContext, params: dict[str, Any] | None = None) -> ResearchOutput:
        params = params or {}
        query = str(params.get("query") or ctx.command or "business opportunities").strip()
        max_results = int(params.get("max_results", 5))

        sources = self._load_curated_sources()
        tokens = set(re.findall(r"[a-z0-9]+", query.lower()))

        scored: list[tuple[int, dict[str, Any]]] = []
        for item in sources:
            haystack = " ".join(
                [
                    str(item.get("topic", "")),
                    str(item.get("title", "")),
                    str(item.get("summary", "")),
                    " ".join(item.get("tags", [])),
                ]
            ).lower()
            score = sum(1 for tok in tokens if len(tok) > 2 and tok in haystack)
            scored.append((score, item))

        scored.sort(key=lambda pair: (pair[0], pair[1].get("published_date", "")), reverse=True)
        selected = [item for _, item in scored[:max_results]]

        findings: list[ResearchFinding] = []
        links: list[str] = []
        for item in selected:
            clean_summary, _ = ctx.guardian.scan_untrusted_text(str(item.get("summary", "")), f"research:{item.get('id')}")
            url = str(item.get("url", ""))
            findings.append(
                ResearchFinding(
                    id=str(item.get("id", "")),
                    title=str(item.get("title", "")),
                    summary=clean_summary,
                    url=url,
                    published_date=str(item.get("published_date", "unknown")),
                    tags=list(item.get("tags", [])),
                )
            )
            if url:
                links.append(url)

        missing: list[str] = []
        if not ctx.settings.research_web_enabled:
            missing.append(
                "Live open-web crawling is disabled by default; showing permitted local curated research corpus with dates & links."
            )
        if not findings:
            missing.append("No matching records found in permitted research sources.")

        return self.validate_output(
            ResearchOutput,
            ResearchOutput(
                data_mode="CURATED_PERMITTED_DEMO",
                query=query,
                findings=findings,
                missing_or_restricted=missing,
                source_links=links,
            ),
        )
