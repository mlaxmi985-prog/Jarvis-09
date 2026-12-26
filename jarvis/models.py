"""Typed Pydantic schemas for all 10 specialist agents, router plans, approvals, and skills."""

from __future__ import annotations

from datetime import datetime, timezone
from enum import Enum
from typing import Any

from pydantic import BaseModel, Field


class AgentId(str, Enum):
    EMAIL = "EMAIL"
    CALENDAR = "CALENDAR"
    RESEARCH = "RESEARCH"
    BUSINESS = "BUSINESS"
    FINANCE = "FINANCE"
    CONTENT = "CONTENT"
    BRIEFING = "BRIEFING"
    MEMORY = "MEMORY"
    VOICE = "VOICE"
    GUARDIAN = "GUARDIAN"


class BudgetConfig(BaseModel):
    max_retries: int = Field(default=2, ge=0, le=5)
    max_tasks_per_run: int = Field(default=10, ge=1, le=25)
    max_runtime_seconds: float = Field(default=30.0, ge=1.0, le=300.0)
    max_api_spend_usd: float = Field(default=0.50, ge=0.0, le=50.0)


class BudgetUsage(BaseModel):
    tasks_executed: int = 0
    retries_used: int = 0
    elapsed_seconds: float = 0.0
    api_spend_usd: float = 0.0


class IntegrationSettings(BaseModel):
    mode: str = "demo"
    timezone: str = "Asia/Kolkata"
    retention_days: int = Field(default=30, ge=1, le=3650)
    gmail_read_enabled: bool = False
    gmail_send_enabled: bool = False
    calendar_read_enabled: bool = False
    calendar_write_enabled: bool = False
    research_web_enabled: bool = False
    whisper_enabled: bool = False
    whisper_model: str = "base"
    tts_enabled: bool = False
    tts_voice: str = "generic"
    scheduled_briefing_enabled: bool = False
    scheduled_briefing_cron: str = "0 8 * * 1-5"
    scheduled_briefing_timezone: str = "Asia/Kolkata"
    budgets: BudgetConfig = Field(default_factory=BudgetConfig)


class AgentSpec(BaseModel):
    id: AgentId
    number: str
    title: str
    summary: str
    input_schema: str
    output_schema: str
    allowed_tools: list[str]
    acceptance_criteria: list[str]
    read_only_default: bool = True


class EmailMessageSummary(BaseModel):
    id: str
    sender: str
    subject: str
    received_at: str
    unread: bool
    priority: str
    summary: str
    source_link: str
    untrusted_warnings: list[str] = Field(default_factory=list)


class EmailReplyDraft(BaseModel):
    message_id: str
    recipient: str
    subject: str
    draft_body: str
    approval_id: str | None = None
    requires_approval: bool = True


class EmailOutput(BaseModel):
    agent: AgentId = AgentId.EMAIL
    data_mode: str = "DEMO_DATA"
    unread_count: int = 0
    messages: list[EmailMessageSummary] = Field(default_factory=list)
    draft_replies: list[EmailReplyDraft] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)
    source_links: list[str] = Field(default_factory=list)


class CalendarEventItem(BaseModel):
    id: str
    title: str
    start_local: str
    end_local: str
    all_day: bool = False
    timezone: str
    location: str = ""
    description_sanitized: str = ""
    source_link: str
    untrusted_warnings: list[str] = Field(default_factory=list)


class CalendarConflict(BaseModel):
    event_a_id: str
    event_a_title: str
    event_b_id: str
    event_b_title: str
    overlap_start: str
    overlap_end: str
    overlap_minutes: int


class CalendarOutput(BaseModel):
    agent: AgentId = AgentId.CALENDAR
    data_mode: str = "DEMO_DATA"
    timezone: str = "Asia/Kolkata"
    events: list[CalendarEventItem] = Field(default_factory=list)
    conflicts: list[CalendarConflict] = Field(default_factory=list)
    proposed_slots: list[str] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)
    source_links: list[str] = Field(default_factory=list)


class ResearchFinding(BaseModel):
    id: str
    title: str
    summary: str
    url: str
    published_date: str
    tags: list[str] = Field(default_factory=list)


class ResearchOutput(BaseModel):
    agent: AgentId = AgentId.RESEARCH
    data_mode: str = "CURATED_PERMITTED_DEMO"
    query: str = ""
    findings: list[ResearchFinding] = Field(default_factory=list)
    missing_or_restricted: list[str] = Field(default_factory=list)
    source_links: list[str] = Field(default_factory=list)


class BusinessProject(BaseModel):
    id: str
    name: str
    client: str
    status: str
    deadline: str
    owner: str
    notes: str = ""


class BusinessTask(BaseModel):
    id: str
    project_id: str
    title: str
    status: str
    priority: str
    due_date: str
    assignee: str
    source_link: str


class BusinessOutput(BaseModel):
    agent: AgentId = AgentId.BUSINESS
    data_mode: str = "LOCAL_SQLITE"
    projects: list[BusinessProject] = Field(default_factory=list)
    tasks: list[BusinessTask] = Field(default_factory=list)
    upcoming_deadlines: list[BusinessTask] = Field(default_factory=list)
    meeting_prep: str = ""
    follow_up_drafts: list[dict[str, str]] = Field(default_factory=list)
    source_links: list[str] = Field(default_factory=list)


class FinanceAnomaly(BaseModel):
    row_number: int
    issue_type: str
    detail: str
    raw_row: dict[str, Any] = Field(default_factory=dict)


class FinanceOutput(BaseModel):
    agent: AgentId = AgentId.FINANCE
    data_mode: str = "CSV_DETERMINISTIC"
    csv_source: str = ""
    currency: str = "USD"
    valid_row_count: int = 0
    total_income: str = "0.00"
    total_expenses: str = "0.00"
    net_balance: str = "0.00"
    by_category: dict[str, str] = Field(default_factory=dict)
    anomalies: list[FinanceAnomaly] = Field(default_factory=list)
    duplicate_rows: list[FinanceAnomaly] = Field(default_factory=list)
    payments_blocked: bool = True
    warnings: list[str] = Field(default_factory=list)


class CharacterProfile(BaseModel):
    id: str
    name: str
    role: str = "Protagonist"
    visual_descriptor: str
    outfit_signature: str = ""
    style_tags: str = "stylized 3D Pixar-inspired animation, crisp rim light, expressive face"
    locked: bool = True
    updated_at: str = Field(default_factory=lambda: datetime.now(timezone.utc).isoformat())


class ParsedVoiceCue(BaseModel):
    tag: str
    cue_type: str  # emotion | pause
    pause_seconds: float = 0.0


class AnimationScene(BaseModel):
    scene_number: int
    start_sec: int
    end_sec: int
    timecode: str
    visual_direction: str
    prompt_9x16_3d: str = ""
    locked_characters: list[str] = Field(default_factory=list)
    camera_motion: str
    on_screen_text: str
    voiceover_line: str
    clean_spoken_text: str = ""
    parsed_voice_cues: list[ParsedVoiceCue] = Field(default_factory=list)
    delivery_cue: str
    sfx_music: str
    word_count: int
    estimated_speaking_sec: float
    pacing_ok: bool
    audio_mp3_path: str | None = None
    video_job_status: str = "NOT_GENERATED"
    video_clip_url: str | None = None


class AnimationVoiceScript(BaseModel):
    script_id: str
    title: str
    topic: str
    episode_number: int | None = None
    series_name: str = ""
    animation_style: str
    voice_persona: str
    language: str
    aspect_ratio: str
    target_duration_sec: int
    actual_estimated_sec: float
    injected_characters: list[str] = Field(default_factory=list)
    hooks: list[str] = Field(default_factory=list)
    scenes: list[AnimationScene] = Field(default_factory=list)
    full_voiceover_text: str = ""
    annotated_voice_script: str = ""
    srt_subtitles: str = ""
    voice_audio_path: str | None = None
    tts_mode: str = "NOT_SYNTHESIZED"
    created_at: str = Field(default_factory=lambda: datetime.now(timezone.utc).isoformat())


class EpisodeRecord(BaseModel):
    episode_id: str
    episode_number: int
    series_name: str = "Aarav & Sheru Adventures"
    title: str
    part_type: str = "Part 1 (Cliffhanger)"  # Part 1 (Cliffhanger) | Part 2 (Payoff) | Standalone
    cliffhanger_hook: str = ""
    status: str = "Scripted"  # Idea | Scripted | Voice Ready | Clips Generated | Rendered | Scheduled | Published
    scheduled_date: str
    target_time_ist: str = "19:00 IST"
    platforms: list[str] = Field(default_factory=lambda: ["YouTube Shorts", "Instagram Reels", "Facebook Reels"])
    script_id: str | None = None
    notes: str = ""


class VideoClipResult(BaseModel):
    scene_number: int
    provider: str
    status: str
    prompt_used: str
    job_id: str | None = None
    clip_url: str | None = None
    launch_url: str = "https://labs.google/fx/tools/flow"
    message: str = ""


class SocialPostDraft(BaseModel):
    platform: str
    title: str
    description: str
    hashtags: list[str] = Field(default_factory=list)
    thumbnail_suggestion: str
    scheduled_ist: str
    character_tags: list[str] = Field(default_factory=list)


class ContentDayPlan(BaseModel):
    day: int
    day_label: str
    format_type: str
    topic: str
    hook: str
    script_outline: str
    caption: str
    cta: str


class ContentOutput(BaseModel):
    agent: AgentId = AgentId.CONTENT
    data_mode: str = "LOCAL_GENERATOR"
    topic: str = ""
    weekly_calendar: list[ContentDayPlan] = Field(default_factory=list)
    hooks: list[str] = Field(default_factory=list)
    script_markdown: str = ""
    animation_voice_script: AnimationVoiceScript | None = None
    episode_schedule_summary: list[EpisodeRecord] = Field(default_factory=list)


class BriefingPriority(BaseModel):
    rank: int
    title: str
    rationale: str
    source_link: str


class BriefingOutput(BaseModel):
    agent: AgentId = AgentId.BRIEFING
    data_mode: str = "AGGREGATED"
    generated_at: str
    timezone: str
    meetings_count: int = 0
    priority_emails_count: int = 0
    upcoming_deadlines_count: int = 0
    summary_markdown: str = ""
    top_three_priorities: list[BriefingPriority] = Field(default_factory=list)
    missing_or_stale_sources: list[str] = Field(default_factory=list)
    source_links: list[str] = Field(default_factory=list)


class MemoryEntry(BaseModel):
    id: str
    key: str
    content: str
    category: str = "fact"
    source: str = "user-confirmed"
    approved: bool = True
    approved_by: str = "user"
    created_at: str
    updated_at: str


class MemoryOutput(BaseModel):
    agent: AgentId = AgentId.MEMORY
    data_mode: str = "LOCAL_SQLITE"
    entries: list[MemoryEntry] = Field(default_factory=list)
    pending_confirmations: list[dict[str, Any]] = Field(default_factory=list)
    status_message: str = ""


class VoiceOutput(BaseModel):
    agent: AgentId = AgentId.VOICE
    data_mode: str = "LOCAL_VOICE"
    transcript: str = ""
    transcription_engine: str = "MANUAL_PREVIEW"
    requires_confirmation: bool = True
    safety_checked: bool = True
    blocked_reason: str | None = None
    audio_output_path: str | None = None
    tts_mode: str = "UNAVAILABLE_BROWSER_SPEECH_FALLBACK"
    continuous_recording: bool = False


class GuardianDecision(BaseModel):
    agent: AgentId = AgentId.GUARDIAN
    allowed: bool
    requires_approval: bool = False
    risk_level: str = "low"
    policy_rule: str = "default"
    reason: str = ""
    payload_hash: str = ""
    blocked_reason: str | None = None


class ApprovalRequest(BaseModel):
    approval_id: str
    run_id: str
    agent_id: AgentId
    action_type: str
    target_account: str
    recipients: list[str] = Field(default_factory=list)
    subject_or_title: str = ""
    content_preview: str = ""
    event_details: dict[str, Any] = Field(default_factory=dict)
    payload_hash: str
    status: str = "pending"  # pending | approved | rejected | expired | executed | invalidated
    created_at: str
    expires_at: str


class AuditEvent(BaseModel):
    id: str
    run_id: str
    timestamp: str
    actor: str
    event_type: str
    details: str
    severity: str = "info"


class TaskNode(BaseModel):
    task_id: str
    agent_id: AgentId
    description: str
    depends_on: list[str] = Field(default_factory=list)
    params: dict[str, Any] = Field(default_factory=dict)
    status: str = "pending"  # pending | running | done | failed | cancelled | skipped
    retries: int = 0
    output: dict[str, Any] | None = None
    error: str | None = None


class ExecutionPlan(BaseModel):
    run_id: str
    command: str
    orchestration_mode: str = "OFFLINE_DETERMINISTIC"
    tasks: list[TaskNode] = Field(default_factory=list)
    budget: BudgetConfig = Field(default_factory=BudgetConfig)
    usage: BudgetUsage = Field(default_factory=BudgetUsage)
    status: str = "pending"  # pending | running | completed | cancelled | blocked | budget_exceeded | error
    combined_markdown: str = ""
    source_links: list[str] = Field(default_factory=list)
    created_at: str = Field(default_factory=lambda: datetime.now(timezone.utc).isoformat())
    warnings: list[str] = Field(default_factory=list)
