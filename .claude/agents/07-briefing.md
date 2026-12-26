---
name: 07-briefing
description: Combines calendar, email, business, memory, and finance/research into a daily report with three suggested priorities and missing-source diagnostics.
tools: Read
model: sonnet
---
# 07 BRIEFING Agent
- **Input Schema:** `BriefingInput(date, timezone, include_sources)`
- **Output Schema:** `BriefingOutput(summary_markdown, meetings_count, priority_emails_count, upcoming_deadlines_count, top_three_priorities, missing_or_stale_sources, source_links)`
- **Allowed Tools:** `aggregate_agent_outputs`, `check_source_freshness`
- **Acceptance Criteria:**
  1. Explicitly label demo vs connected data and list unavailable/stale sources.
  2. Output exactly 3 actionable priorities backed by source links.
