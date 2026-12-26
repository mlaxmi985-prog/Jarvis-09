"""PROJECT JARVIS — Premium Black & Orange Command Dashboard (Streamlit)."""

from __future__ import annotations

import html
import json
import uuid
from pathlib import Path
from zoneinfo import available_timezones

import pandas as pd
import streamlit as st
import streamlit.components.v1 as components

from jarvis.config import PROJECT_ROOT, get_agents_config, resolve_safe_path
from jarvis.models import AgentId, AnimationVoiceScript, BudgetConfig, IntegrationSettings
from jarvis.router import CancellationToken, JarvisRouter
from jarvis.security.credentials import CredentialManager
from jarvis.skills.animation_voice_script import AnimationVoiceScriptSkill
from jarvis.studio.character_vault import CharacterVault
from jarvis.studio.episode_tracker import EpisodeTracker
from jarvis.studio.export_pack import build_episode_zip_bytes
from jarvis.studio.social_scheduler import SocialSchedulerPrep
from jarvis.studio.tts_engine import StudioTTSEngine, parse_voice_tags
from jarvis.studio.video_bridge import VideoGeneratorBridge
from jarvis.studio.video_stitcher import VideoStitcherEngine

st.set_page_config(
    page_title="PROJECT JARVIS // AI Command OS",
    page_icon="⚡",
    layout="wide",
    initial_sidebar_state="expanded",
)

# ------------------------------------------------------------------------------
# Custom Black & Orange Styling (Inter Font + Mobile-Responsive + Jarvis Orb)
# ------------------------------------------------------------------------------
st.markdown(
    """
<style>
  @import url('https://fonts.googleapis.com/css2?family=Inter:wght@400;500;600;700;800&display=swap');

  :root {
    --bg-root: #08080A;
    --bg-card: #111116;
    --bg-elev: #17171E;
    --border-hair: #252530;
    --orange: #FF6B00;
    --orange-soft: #FF8C2A;
    --text-main: #F4F4F6;
    --text-muted: #9A9AA6;
    --ok: #22C55E;
    --warn: #F59E0B;
    --danger: #EF4444;
  }

  html, body, [class*="css"], .stApp {
    font-family: 'Inter', -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
    background-color: var(--bg-root);
    color: var(--text-main);
  }

  section[data-testid="stSidebar"] {
    background-color: #0B0B0F;
    border-right: 1px solid var(--border-hair);
  }

  .jarvis-topbar {
    background: linear-gradient(135deg, #121218 0%, #0B0B0E 100%);
    border: 1px solid var(--border-hair);
    border-left: 3px solid var(--orange);
    border-radius: 10px;
    padding: 14px 18px;
    margin-bottom: 14px;
  }

  .jarvis-title {
    font-size: 1.35rem;
    font-weight: 700;
    letter-spacing: 0.04em;
    color: #FFFFFF;
    margin: 0;
  }

  .jarvis-sub {
    color: var(--text-muted);
    font-size: 0.85rem;
    margin-top: 2px;
  }

  .badge {
    display: inline-block;
    font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
    font-size: 0.72rem;
    font-weight: 600;
    letter-spacing: 0.05em;
    padding: 3px 8px;
    border-radius: 5px;
    margin-right: 6px;
    margin-bottom: 4px;
    border: 1px solid var(--border-hair);
    background: #181820;
    color: #D4D4DC;
  }

  .badge-orange {
    border-color: rgba(255, 107, 0, 0.55);
    background: rgba(255, 107, 0, 0.14);
    color: #FF9442;
  }

  .badge-demo {
    border-color: rgba(245, 158, 11, 0.5);
    background: rgba(245, 158, 11, 0.12);
    color: #FBBF24;
  }

  .badge-ok {
    border-color: rgba(34, 197, 94, 0.45);
    background: rgba(34, 197, 94, 0.12);
    color: #4ADE80;
  }

  .badge-danger {
    border-color: rgba(239, 68, 68, 0.5);
    background: rgba(239, 68, 68, 0.14);
    color: #F87171;
  }

  .agent-card {
    background: var(--bg-card);
    border: 1px solid var(--border-hair);
    border-radius: 10px;
    padding: 13px 14px;
    margin-bottom: 10px;
    transition: border-color 0.15s ease;
  }

  .agent-card:hover {
    border-color: var(--orange);
  }

  .agent-num {
    font-family: ui-monospace, monospace;
    color: var(--orange);
    font-size: 0.78rem;
    font-weight: 700;
    letter-spacing: 0.08em;
  }

  .agent-name {
    font-size: 1.0rem;
    font-weight: 700;
    color: #FFFFFF;
    margin: 2px 0 4px 0;
  }

  .agent-desc {
    font-size: 0.82rem;
    color: var(--text-muted);
    line-height: 1.38;
  }

  .scene-card {
    background: #121218;
    border: 1px solid #262632;
    border-left: 3px solid #FF6B00;
    border-radius: 8px;
    padding: 12px 14px;
    margin-bottom: 10px;
  }

  /* Animated Black & Orange Jarvis Orb */
  @keyframes jarvisPulse {
    0%, 100% {
      transform: scale(0.96);
      box-shadow: 0 0 14px rgba(255, 107, 0, 0.45), inset 0 0 14px rgba(255, 140, 42, 0.55);
    }
    50% {
      transform: scale(1.05);
      box-shadow: 0 0 28px rgba(255, 107, 0, 0.82), inset 0 0 22px rgba(255, 160, 60, 0.85);
    }
  }

  @keyframes jarvisRing {
    0% { transform: rotate(0deg); }
    100% { transform: rotate(360deg); }
  }

  .jarvis-orb-wrap {
    display: flex;
    align-items: center;
    gap: 14px;
    background: #101015;
    border: 1px solid #262632;
    border-radius: 12px;
    padding: 10px 14px;
    margin-bottom: 12px;
  }

  .jarvis-orb {
    position: relative;
    width: 48px;
    height: 48px;
    min-width: 48px;
    border-radius: 50%;
    background: radial-gradient(circle at 35% 35%, #FF9A3C 0%, #FF6B00 42%, #240D00 82%, #08080A 100%);
    animation: jarvisPulse 2.4s ease-in-out infinite;
    display: flex;
    align-items: center;
    justify-content: center;
  }

  .jarvis-orb::after {
    content: "";
    position: absolute;
    inset: -5px;
    border-radius: 50%;
    border: 1.5px dashed rgba(255, 107, 0, 0.55);
    animation: jarvisRing 12s linear infinite;
  }

  .jarvis-orb-listening {
    animation: jarvisPulse 1.05s ease-in-out infinite;
    box-shadow: 0 0 30px rgba(255, 107, 0, 0.95);
  }

  div.stButton > button[kind="primary"] {
    background-color: #FF6B00;
    color: #08080A;
    font-weight: 700;
    border: none;
  }

  div.stButton > button[kind="primary"]:hover {
    background-color: #FF852E;
    color: #08080A;
  }

  /* Mobile-Responsive Layout for Android WebView & Narrow Viewports */
  @media (max-width: 768px) {
    .block-container {
      padding: 0.75rem 0.75rem 2.5rem 0.75rem !important;
    }
    .jarvis-title {
      font-size: 1.08rem;
    }
    .jarvis-sub {
      font-size: 0.76rem;
    }
    div[data-testid="stHorizontalBlock"] {
      flex-direction: column !important;
      gap: 0.55rem !important;
    }
    div[data-testid="column"] {
      width: 100% !important;
      flex: 1 1 100% !important;
      min-width: 100% !important;
    }
    div.stButton > button,
    div.stDownloadButton > button {
      min-height: 44px !important;
      font-size: 0.92rem !important;
    }
    div[data-testid="stDataFrame"] {
      overflow-x: auto !important;
    }
  }

  @media (max-width: 480px) {
    .jarvis-topbar {
      padding: 10px 12px;
    }
    .jarvis-orb {
      width: 40px;
      height: 40px;
      min-width: 40px;
    }
    .badge {
      font-size: 0.66rem;
      padding: 2px 6px;
    }
  }
</style>
""",
    unsafe_allow_html=True,
)


# ------------------------------------------------------------------------------
# State & Core Initialization
# ------------------------------------------------------------------------------
@st.cache_resource
def get_router() -> JarvisRouter:
    return JarvisRouter()


router = get_router()
storage = router.storage
credentials = router.credentials
character_vault = CharacterVault()
anim_skill = AnimationVoiceScriptSkill(character_vault=character_vault)
tts_engine = StudioTTSEngine()
episode_tracker = EpisodeTracker()
video_bridge = VideoGeneratorBridge()
video_stitcher = VideoStitcherEngine()
social_prep = SocialSchedulerPrep()
settings = storage.get_settings()

if "last_plan" not in st.session_state:
    st.session_state.last_plan = None
if "cancel_token" not in st.session_state:
    st.session_state.cancel_token = CancellationToken()
if "command_input" not in st.session_state:
    st.session_state.command_input = ""
if "voice_transcript_draft" not in st.session_state:
    st.session_state.voice_transcript_draft = ""
if "orb_state" not in st.session_state:
    st.session_state.orb_state = "IDLE"
if "scene_tts_results" not in st.session_state:
    st.session_state.scene_tts_results = {}
if "scene_video_results" not in st.session_state:
    st.session_state.scene_video_results = {}
if "active_anim_script" not in st.session_state:
    saved_scripts = storage.list_animation_scripts(limit=1)
    st.session_state.active_anim_script = saved_scripts[0] if saved_scripts else None


def run_jarvis_command(cmd: str, extra_params: dict | None = None) -> None:
    st.session_state.orb_state = "PROCESSING"
    st.session_state.cancel_token = CancellationToken()
    plan = router.execute_command(
        command=cmd,
        params=extra_params or {},
        cancellation_token=st.session_state.cancel_token,
    )
    st.session_state.last_plan = plan
    st.session_state.orb_state = "SPEAKING" if plan.status == "completed" else "IDLE"
    for t in plan.tasks:
        if t.agent_id == AgentId.CONTENT and t.output and t.output.get("animation_voice_script"):
            st.session_state.active_anim_script = AnimationVoiceScript.model_validate(
                t.output["animation_voice_script"]
            )


# ------------------------------------------------------------------------------
# Top Command Header & Stop Control
# ------------------------------------------------------------------------------
gmail_badge = (
    '<span class="badge badge-ok">GMAIL: READ-ONLY</span>'
    if (settings.gmail_read_enabled and credentials.has_credentials("gmail"))
    else '<span class="badge badge-demo">INBOX: DEMO DATA</span>'
)
cal_badge = (
    '<span class="badge badge-ok">CALENDAR: READ-ONLY</span>'
    if (settings.calendar_read_enabled and credentials.has_credentials("calendar"))
    else '<span class="badge badge-demo">CALENDAR: DEMO DATA</span>'
)
write_badge = (
    '<span class="badge badge-danger">EXTERNAL WRITES: OPT-IN + APPROVAL</span>'
    if (settings.gmail_send_enabled or settings.calendar_write_enabled)
    else '<span class="badge badge-ok">EXTERNAL WRITES: LOCKED</span>'
)

pending_approvals = storage.list_approvals(status="pending")
pending_mem = storage.list_pending_memory()

st.markdown(
    f"""
<div class="jarvis-topbar">
  <div style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:8px;">
    <div>
      <div class="jarvis-title">⚡ PROJECT JARVIS // COMMAND CENTER</div>
      <div class="jarvis-sub">Local Personal AI OS • 10 Specialist Agents • Animation Script & Voice Studio • Deterministic GUARDIAN</div>
    </div>
    <div>
      <span class="badge badge-orange">ROUTER: OFFLINE DETERMINISTIC</span>
      {gmail_badge}
      {cal_badge}
      {write_badge}
      <span class="badge">TZ: {html.escape(settings.timezone)}</span>
    </div>
  </div>
</div>
""",
    unsafe_allow_html=True,
)


# ------------------------------------------------------------------------------
# Sidebar Navigation & Emergency Stop
# ------------------------------------------------------------------------------
with st.sidebar:
    st.markdown("### ⚡ JARVIS NAVIGATION")
    nav_pages = [
        "00 // Command Center & Agents",
        "01 // Morning Briefing",
        "02 // Inbox",
        "03 // Calendar",
        "04 // Research",
        "05 // Projects & Business",
        "06 // Finance",
        "07 // Content & Animation Studio",
        "08 // Voice Studio",
        "09 // Memory",
        "10 // Guardian, Approvals & Audit",
        "11 // Settings & Credentials",
    ]
    selected_page = st.radio("Command Rail", nav_pages, label_visibility="collapsed")

    st.divider()
    st.markdown("#### 🟣 Live Jarvis Orb" if False else "#### ⚡ Live Jarvis Orb")
    orb_cls = "jarvis-orb jarvis-orb-listening" if st.session_state.orb_state in ("LISTENING", "PROCESSING") else "jarvis-orb"
    st.markdown(
        f"""
<div class="jarvis-orb-wrap">
  <div class="{orb_cls}"></div>
  <div>
    <div style="font-weight:700;font-size:0.86rem;color:#FF8C2A;">ORB // {html.escape(st.session_state.orb_state)}</div>
    <div style="font-size:0.74rem;color:#9A9AA6;">Hindi / Hinglish / EN Ready</div>
  </div>
</div>
""",
        unsafe_allow_html=True,
    )
    sb_mic_on = st.checkbox("Mic Toggle (Push-to-Talk)", value=False, key="sb_mic_toggle")
    if sb_mic_on and hasattr(st, "audio_input"):
        st.session_state.orb_state = "LISTENING"
        sb_audio = st.audio_input("Speak command", key="sb_ptt_audio")
        if sb_audio is not None:
            up_dir = resolve_safe_path("workspace/uploads")
            up_dir.mkdir(parents=True, exist_ok=True)
            aud_p = up_dir / f"orb_ptt_{uuid.uuid4().hex[:6]}.wav"
            aud_p.write_bytes(sb_audio.getvalue())
            t_txt, t_eng = router.agents[AgentId.VOICE].transcribe_audio_file(
                aud_p, whisper_enabled=settings.whisper_enabled, whisper_model=settings.whisper_model
            )
            st.caption(f"Engine: `{t_eng}`")
            if t_txt:
                st.session_state.command_input = t_txt
                st.info(f"Transcript: {t_txt}")

    st.divider()
    st.markdown("#### 🛑 Emergency Control")
    if st.button("STOP / CANCEL ACTIVE RUN", type="secondary", width="stretch"):
        st.session_state.cancel_token.cancel()
        st.session_state.orb_state = "IDLE"
        storage.log_audit("ui-stop", "USER", "emergency_stop_clicked", "User triggered STOP button.", severity="warning")
        st.warning("Cancellation signal sent. Active/queued tasks halt cleanly.")

    st.divider()
    st.markdown("#### Telemetry")
    st.caption(f"Pending Approvals: **{len(pending_approvals)}**")
    st.caption(f"Pending Memory Confirms: **{len(pending_mem)}**")
    st.caption(
        f"Budgets: {settings.budgets.max_tasks_per_run} tasks • "
        f"{settings.budgets.max_retries} retries • "
        f"{settings.budgets.max_runtime_seconds:.0f}s • "
        f"${settings.budgets.max_api_spend_usd:.2f}"
    )
    st.caption("Claude Code CLI Auto-Invoke: **OFF** (Manual Handoff Documented)")


# ------------------------------------------------------------------------------
# PAGE 00: Command Center & 10 Agents
# ------------------------------------------------------------------------------
if selected_page == "00 // Command Center & Agents":
    st.markdown("#### Live Jarvis Orb & Central Command Box")
    orb_c1, orb_c2 = st.columns([3, 2])
    with orb_c1:
        cc_orb_cls = "jarvis-orb jarvis-orb-listening" if st.session_state.orb_state in ("LISTENING", "PROCESSING") else "jarvis-orb"
        st.markdown(
            f"""
<div class="jarvis-orb-wrap">
  <div class="{cc_orb_cls}"></div>
  <div>
    <div style="font-weight:700;font-size:0.98rem;color:#FFFFFF;">JARVIS VOICE &amp; TEXT CORE <span class="badge badge-orange">{html.escape(st.session_state.orb_state)}</span></div>
    <div style="font-size:0.80rem;color:#9A9AA6;">Try Hinglish / Hindi or English commands: <em>"Sheru Episode 6 ka script likho"</em>, <em>"7 PM upload check karo"</em></div>
  </div>
</div>
""",
            unsafe_allow_html=True,
        )
    with orb_c2:
        cc_mic_on = st.checkbox("Command Center Mic (Push-to-Talk)", value=False, key="cc_mic_toggle")
        cc_audio_feedback = st.checkbox("Optional Audio Feedback", value=settings.tts_enabled, key="cc_audio_fb")
        if cc_mic_on and hasattr(st, "audio_input"):
            cc_aud = st.audio_input("Record Hindi / Hinglish / English command", key="cc_ptt_audio")
            if cc_aud is not None:
                up_dir = resolve_safe_path("workspace/uploads")
                up_dir.mkdir(parents=True, exist_ok=True)
                aud_p = up_dir / f"cc_ptt_{uuid.uuid4().hex[:6]}.wav"
                aud_p.write_bytes(cc_aud.getvalue())
                t_txt, t_eng = router.agents[AgentId.VOICE].transcribe_audio_file(
                    aud_p, whisper_enabled=settings.whisper_enabled, whisper_model=settings.whisper_model
                )
                st.caption(f"Voice Engine: `{t_eng}`")
                if t_txt:
                    st.session_state.command_input = t_txt

    cmd_col, btn_col = st.columns([5, 1])
    with cmd_col:
        cmd_val = st.text_input(
            "Enter command for JARVIS",
            value=st.session_state.command_input,
            placeholder="e.g., Sheru Episode 6 ka script likho  |  7 PM upload check karo  |  JARVIS, brief me",
            label_visibility="collapsed",
        )
    with btn_col:
        run_clicked = st.button("EXECUTE", type="primary", width="stretch")

    st.caption("Quick Commands to Try (English & Hinglish):")
    preset_cols = st.columns(4)
    presets = [
        ("Morning Briefing", "JARVIS, brief me"),
        ("Sheru Ep 6 Script", "Sheru Episode 6 ka script likho"),
        ("7 PM Upload Check", "7 PM upload check karo"),
        ("Unread Emails + Drafts", "JARVIS, summarize my unread emails and draft replies for review"),
        ("Next Meeting Prep", "JARVIS, prepare me for my next meeting using approved project notes"),
        ("5 Business Opportunities", "JARVIS, research five business opportunities and cite sources"),
        ("Analyze Expense CSV", "JARVIS, summarize this month's expenses from my uploaded CSV"),
        ("7-Day Content + Animation", "JARVIS, create a seven-day content plan with hooks and animation video script"),
    ]
    for idx, (label, preset_cmd) in enumerate(presets):
        with preset_cols[idx % 4]:
            if st.button(label, key=f"preset_{idx}", width="stretch"):
                st.session_state.command_input = preset_cmd
                run_jarvis_command(preset_cmd)
                st.rerun()

    if run_clicked and cmd_val.strip():
        st.session_state.command_input = cmd_val.strip()
        run_jarvis_command(cmd_val.strip())

    if cc_audio_feedback and st.session_state.last_plan is not None:
        summary_speech = f"Jarvis execution {st.session_state.last_plan.status}. {st.session_state.last_plan.usage.tasks_executed} tasks completed."
        escaped_fb = json.dumps(summary_speech)
        components.html(
            f"""
            <button onclick="const u = new SpeechSynthesisUtterance({escaped_fb}); window.speechSynthesis.cancel(); window.speechSynthesis.speak(u);"
              style="background:#17171E;color:#FF8C2A;border:1px solid #FF6B00;padding:6px 12px;border-radius:6px;font-size:12px;font-weight:600;cursor:pointer;">
              🔊 Play Jarvis Audio Feedback
            </button>
            """,
            height=42,
        )

    # Show Last Execution Plan
    if st.session_state.last_plan is not None:
        plan = st.session_state.last_plan
        st.markdown("---")
        m1, m2, m3, m4 = st.columns(4)
        m1.metric("Run Status", plan.status.upper())
        m2.metric("Tasks Executed", f"{plan.usage.tasks_executed}/{len(plan.tasks)}")
        m3.metric("Elapsed Time", f"{plan.usage.elapsed_seconds:.3f}s")
        m4.metric("API Spend", f"${plan.usage.api_spend_usd:.2f}")

        st.markdown("##### Task Dependency DAG")
        dag_rows = [
            {
                "Task ID": t.task_id,
                "Agent": t.agent_id.value,
                "Description": t.description,
                "Depends On": ", ".join(t.depends_on) or "—",
                "Status": t.status.upper(),
                "Retries": t.retries,
            }
            for t in plan.tasks
        ]
        st.dataframe(pd.DataFrame(dag_rows), width="stretch", hide_index=True)

        st.markdown(plan.combined_markdown)

        if plan.source_links:
            with st.expander("Source Links & Provenance"):
                for lnk in plan.source_links:
                    st.write(f"- `{lnk}`")

    st.markdown("---")
    st.markdown("#### The Ten Specialist Agents")
    agents_list = get_agents_config().get("agents", [])
    cols = st.columns(2)
    for idx, ag in enumerate(agents_list):
        with cols[idx % 2]:
            ro_badge = (
                '<span class="badge badge-ok">READ-ONLY DEFAULT</span>'
                if ag.get("read_only_default", True)
                else '<span class="badge badge-orange">LOCAL WRITE (GATED)</span>'
            )
            st.markdown(
                f"""
<div class="agent-card">
  <div class="agent-num">AGENT {html.escape(str(ag['number']))} // {html.escape(str(ag['id']))}</div>
  <div class="agent-name">{html.escape(str(ag['title']))}</div>
  <div class="agent-desc">{html.escape(str(ag['summary']))}</div>
  <div style="margin-top:8px;">
    {ro_badge}
    <span class="badge">TOOLS: {len(ag.get('allowed_tools', []))}</span>
  </div>
</div>
""",
                unsafe_allow_html=True,
            )

    with st.expander("Manual Claude Code Subagent Orchestration Fallback"):
        st.info(
            "This dashboard executes the local Python router (`jarvis/router.py`). It does **not** automatically invoke Claude Code CLI. "
            "To run the same workflow manually inside Claude Code, use the agent definitions in `.claude/agents/` and skill `.claude/skills/animation-video-script-voice/SKILL.md`."
        )
        st.code(
            f'claude "Use .claude/agents/07-briefing.md and .claude/skills/animation-video-script-voice/SKILL.md to execute: {st.session_state.command_input or "JARVIS, brief me"}"',
            language="bash",
        )


# ------------------------------------------------------------------------------
# PAGE 01: Morning Briefing
# ------------------------------------------------------------------------------
elif selected_page == "01 // Morning Briefing":
    st.markdown("#### 07 BRIEFING // Morning Intelligence Report")
    if st.button("Generate Fresh Morning Briefing", type="primary"):
        run_jarvis_command("JARVIS, brief me")
    elif not st.session_state.last_plan or "BRIEFING" not in [t.agent_id.value for t in st.session_state.last_plan.tasks]:
        run_jarvis_command("JARVIS, brief me")

    plan = st.session_state.last_plan
    brief_task = next((t for t in plan.tasks if t.agent_id == AgentId.BRIEFING and t.output), None) if plan else None
    if brief_task and brief_task.output:
        b = brief_task.output
        c1, c2, c3, c4 = st.columns(4)
        c1.metric("Data Mode", b.get("data_mode", "DEMO_DATA"))
        c2.metric("Meetings Today", b.get("meetings_count", 0))
        c3.metric("Priority / Unread Emails", b.get("priority_emails_count", 0))
        c4.metric("Open Deadlines", b.get("upcoming_deadlines_count", 0))
        st.markdown(b.get("summary_markdown", ""))


# ------------------------------------------------------------------------------
# PAGE 02: Inbox
# ------------------------------------------------------------------------------
elif selected_page == "02 // Inbox":
    st.markdown("#### 01 EMAIL // Inbox Triage & Approval-Gated Drafts")
    c1, c2 = st.columns(2)
    unread_only = c1.checkbox("Unread messages only", value=False)
    if c2.button("Summarize & Draft Replies for Review", type="primary"):
        run_jarvis_command(
            "JARVIS, summarize my unread emails and draft replies for review",
            {"unread_only": unread_only, "draft_reply": True},
        )

    plan = router.execute_command(
        "summarize emails",
        params={"unread_only": unread_only, "draft_reply": False},
    )
    em_out = next((t.output for t in plan.tasks if t.agent_id == AgentId.EMAIL and t.output), None)
    if em_out:
        st.caption(f"Source Mode: **{em_out['data_mode']}** • Unread: **{em_out['unread_count']}**")
        for w in em_out.get("warnings", []):
            st.warning(w)
        for msg in em_out.get("messages", []):
            with st.container(border=True):
                st.markdown(f"**[{msg['priority'].upper()}] {msg['subject']}** — `{msg['sender']}`")
                st.write(msg["summary"])
                st.caption(f"Received: {msg['received_at']} • Source: `{msg['source_link']}`")
                if msg.get("untrusted_warnings"):
                    st.error("GUARDIAN Alert: " + " | ".join(msg["untrusted_warnings"]))


# ------------------------------------------------------------------------------
# PAGE 03: Calendar
# ------------------------------------------------------------------------------
elif selected_page == "03 // Calendar":
    st.markdown("#### 02 CALENDAR // Schedule, Time Zones & Conflict Guard")
    plan = router.execute_command("check calendar conflicts")
    cal_out = next((t.output for t in plan.tasks if t.agent_id == AgentId.CALENDAR and t.output), None)
    if cal_out:
        st.caption(f"Source Mode: **{cal_out['data_mode']}** • Active Time Zone: **{cal_out['timezone']}**")
        for w in cal_out.get("warnings", []):
            st.warning(w)
        if cal_out.get("conflicts"):
            st.error(f"{len(cal_out['conflicts'])} Schedule Conflict(s) Detected!")
            for c in cal_out["conflicts"]:
                st.write(
                    f"- **{c['event_a_title']}** overlaps **{c['event_b_title']}** by **{c['overlap_minutes']} min** (`{c['overlap_start']}` -> `{c['overlap_end']}`)"
                )
        st.markdown("##### Events")
        st.dataframe(pd.DataFrame(cal_out.get("events", [])), width="stretch", hide_index=True)
        if cal_out.get("proposed_slots"):
            st.success("Conflict-Free Meeting Proposals: " + " • ".join(cal_out["proposed_slots"]))


# ------------------------------------------------------------------------------
# PAGE 04: Research
# ------------------------------------------------------------------------------
elif selected_page == "04 // Research":
    st.markdown("#### 03 RESEARCH // Permitted Sources & Dated Citations")
    q = st.text_input("Research topic", value="five business opportunities in AI automation and animation")
    if st.button("Run Permitted Research", type="primary"):
        plan = router.execute_command(f"research {q}")
        res_out = next((t.output for t in plan.tasks if t.agent_id == AgentId.RESEARCH and t.output), None)
        if res_out:
            st.caption(f"Source Mode: **{res_out['data_mode']}**")
            for m in res_out.get("missing_or_restricted", []):
                st.info(m)
            for f in res_out.get("findings", []):
                with st.container(border=True):
                    st.markdown(f"**{f['title']}** • *Published: {f['published_date']}*")
                    st.write(f["summary"])
                    st.caption(f"Source URL: {f['url']}")


# ------------------------------------------------------------------------------
# PAGE 05: Projects & Business
# ------------------------------------------------------------------------------
elif selected_page == "05 // Projects & Business":
    st.markdown("#### 04 BUSINESS // Local SQLite Projects, Tasks & Meeting Prep")
    col_p, col_t = st.columns(2)
    with col_p:
        with st.form("add_project_form"):
            st.markdown("##### New Project")
            pname = st.text_input("Project Name")
            pclient = st.text_input("Client", value="Internal")
            pdeadline = st.text_input("Deadline (YYYY-MM-DD)", value="2027-01-10")
            if st.form_submit_button("Add Project") and pname.strip():
                storage.add_project(pname, pclient, pdeadline)
                st.success(f"Added project '{pname}'.")
                st.rerun()

    projects = storage.list_projects()
    with col_t:
        with st.form("add_task_form"):
            st.markdown("##### New Task")
            if projects:
                proj_map = {p.name: p.id for p in projects}
                psel = st.selectbox("Project", list(proj_map.keys()))
                ttitle = st.text_input("Task Title")
                tdue = st.text_input("Due Date (YYYY-MM-DD)", value="2026-12-30")
                tprio = st.selectbox("Priority", ["high", "medium", "low"])
                if st.form_submit_button("Add Task") and ttitle.strip():
                    storage.add_task(proj_map[psel], ttitle, tdue, tprio)
                    st.success(f"Added task '{ttitle}'.")
                    st.rerun()
            else:
                st.info("Create a project first.")

    st.markdown("##### Active Projects")
    st.dataframe(pd.DataFrame([p.model_dump() for p in projects]), width="stretch", hide_index=True)

    st.markdown("##### Tasks")
    for t in storage.list_tasks():
        c1, c2, c3 = st.columns([4, 2, 1])
        c1.write(f"**[{t.priority.upper()}]** {t.title} *(Due: {t.due_date})*")
        c2.caption(f"Status: `{t.status}`")
        next_status = "done" if t.status != "done" else "pending"
        if c3.button("Toggle", key=f"tog_{t.id}"):
            storage.update_task_status(t.id, next_status)
            st.rerun()

    if st.button("Generate Next Meeting Prep Brief (with Approved Memory)", type="primary"):
        plan = router.execute_command("JARVIS, prepare me for my next meeting using approved project notes")
        biz_out = next((t.output for t in plan.tasks if t.agent_id == AgentId.BUSINESS and t.output), None)
        if biz_out:
            st.markdown(biz_out.get("meeting_prep", ""))


# ------------------------------------------------------------------------------
# PAGE 06: Finance
# ------------------------------------------------------------------------------
elif selected_page == "06 // Finance":
    st.markdown("#### 05 FINANCE // Deterministic CSV Analyzer (No Payments or Trades)")
    st.info("GUARDIAN Lock Active: Finance agent performs deterministic `Decimal` CSV calculations only. Payments & trades are blocked.")

    uploaded_csv = st.file_uploader("Upload Ledger CSV (saved safely in workspace/uploads/)", type=["csv"])
    csv_path = "workspace/demo/sample_expenses.csv"
    if uploaded_csv is not None:
        safe_up_dir = resolve_safe_path("workspace/uploads")
        safe_up_dir.mkdir(parents=True, exist_ok=True)
        safe_name = "".join(c for c in uploaded_csv.name if c.isalnum() or c in (".", "-", "_")) or "uploaded_ledger.csv"
        dest = safe_up_dir / safe_name
        dest.write_bytes(uploaded_csv.getvalue())
        csv_path = f"workspace/uploads/{safe_name}"
        st.success(f"CSV staged safely at `{csv_path}`")

    plan = router.execute_command("summarize this month's expenses from CSV", params={"csv_path": csv_path})
    fin_out = next((t.output for t in plan.tasks if t.agent_id == AgentId.FINANCE and t.output), None)
    if fin_out:
        m1, m2, m3, m4 = st.columns(4)
        m1.metric("Total Income", f"{fin_out['total_income']} {fin_out['currency']}")
        m2.metric("Total Expenses", f"{fin_out['total_expenses']} {fin_out['currency']}")
        m3.metric("Net Balance", f"{fin_out['net_balance']} {fin_out['currency']}")
        m4.metric("Valid Rows", fin_out["valid_row_count"])

        for w in fin_out.get("warnings", []):
            st.warning(w)

        if fin_out.get("by_category"):
            st.markdown("##### Expenses by Category")
            cat_df = pd.DataFrame(
                [{"Category": k, "Amount": float(v)} for k, v in fin_out["by_category"].items()]
            )
            st.bar_chart(cat_df.set_index("Category"))
            st.dataframe(cat_df, width="stretch", hide_index=True)

        if fin_out.get("anomalies") or fin_out.get("duplicate_rows"):
            st.markdown("##### Flagged Missing / Invalid / Duplicate Records")
            flagged = fin_out.get("anomalies", []) + fin_out.get("duplicate_rows", [])
            st.dataframe(pd.DataFrame(flagged), width="stretch", hide_index=True)


# ------------------------------------------------------------------------------
# PAGE 07: Content & Animation Video Script + Production Studio
# ------------------------------------------------------------------------------
elif selected_page == "07 // Content & Animation Studio":
    st.markdown("#### 06 CONTENT // 9:16 Animation Production Studio & Voice Suite")
    (
        tab_anim,
        tab_vault,
        tab_series,
        tab_stitch,
        tab_social,
        tab_cal,
    ) = st.tabs(
        [
            "🎬 Script & Scene Blueprint",
            "🧬 Character Consistency Vault",
            "📅 Episode Series & 7 PM Tracker",
            "🎞️ Auto-Clip Stitcher (9:16)",
            "🚀 Social & Metricool Prep",
            "🗓️ 7-Day Calendar",
        ]
    )

    all_chars = character_vault.list_characters()
    locked_chars = [c for c in all_chars if c.locked]
    tts_status = tts_engine.provider_status()
    video_keys_status = video_bridge.provider_keys_present()

    # --------------------------------------------------------------------------
    # TAB 1: Script, Locked Character Injection, Per-Scene TTS, Video Bridge & ZIP
    # --------------------------------------------------------------------------
    with tab_anim:
        st.caption(
            "Generates 9:16 3D prompts with locked Character Vault descriptors, parsed [Whisper]/[Pause] TTS MP3 voiceovers, Video Bridge triggers, and one-click ZIP Episode Packs."
        )
        styles_map = anim_skill.list_styles()
        personas_map = anim_skill.list_personas()

        with st.expander("Optional Session TTS & Video API Keys (kept in memory only, never saved to git)"):
            sk1, sk2, sk3 = st.columns(3)
            sess_eleven_key = sk1.text_input("ElevenLabs API Key", type="password", key="sess_eleven_key")
            sess_eleven_voice = sk2.text_input("ElevenLabs Voice ID", value="21m00Tcm4TlvDq8ikWAM", key="sess_eleven_voice")
            sess_gtts_key = sk3.text_input("Google Cloud TTS Key (optional if gTTS installed)", type="password", key="sess_gtts_key")

            vk1, vk2, vk3 = st.columns(3)
            sess_veo_key = vk1.text_input("Veo / Gemini Key (optional)", type="password", key="sess_veo_key")
            sess_luma_key = vk2.text_input("Luma Key (optional)", type="password", key="sess_luma_key")
            sess_kling_key = vk3.text_input("Kling Key (optional)", type="password", key="sess_kling_key")

        with st.form("anim_script_form"):
            top_c1, top_c2, top_c3 = st.columns([3, 1, 2])
            a_topic = top_c1.text_input("Episode Topic / Concept", value="Sheru Finds the Hidden Signal Tower")
            a_ep_num = top_c2.number_input("Episode #", min_value=1, max_value=999, value=6)
            a_series = top_c3.text_input("Series Name", value="Aarav & Sheru Adventures")

            c1, c2, c3 = st.columns(3)
            style_keys = list(styles_map.keys())
            default_style_idx = style_keys.index("3d_pixar_motion") if "3d_pixar_motion" in style_keys else 0
            a_style = c1.selectbox(
                "Animation Style",
                style_keys,
                index=default_style_idx,
                format_func=lambda k: styles_map[k]["label"],
            )
            a_persona = c2.selectbox(
                "Voice Persona",
                list(personas_map.keys()),
                format_func=lambda k: personas_map[k]["label"],
            )
            a_lang = c3.selectbox("Language", ["Hinglish", "Hindi", "English"])

            c4, c5, c6 = st.columns(3)
            a_aspect = c4.selectbox("Aspect Ratio", ["9:16 (Reels / Shorts)", "16:9 (YouTube / Explainer)", "1:1 (Social Feed)"])
            a_dur = c5.select_slider("Target Duration (sec)", options=[15, 30, 60, 90, 180], value=60)
            locked_names = [c.name for c in locked_chars]
            a_chars = c6.multiselect(
                "Inject Locked Characters",
                options=[c.name for c in all_chars],
                default=locked_names,
            )

            gen_anim = st.form_submit_button("Generate 9:16 Scene Blueprint + Voice Cues", type="primary")

        if gen_anim:
            script = anim_skill.generate(
                topic=a_topic,
                animation_style=a_style,
                voice_persona=a_persona,
                language=a_lang,
                aspect_ratio=a_aspect,
                duration_sec=int(a_dur),
                episode_number=int(a_ep_num),
                series_name=a_series,
                selected_characters=a_chars,
                inject_locked_characters=bool(a_chars),
            )
            storage.save_animation_script(script)
            st.session_state.active_anim_script = script
            st.session_state.voice_transcript_draft = script.full_voiceover_text
            st.session_state.scene_tts_results = {}
            st.session_state.scene_video_results = {}

        active_script: AnimationVoiceScript | None = st.session_state.active_anim_script
        if active_script:
            char_badges = ", ".join(active_script.injected_characters) or "None"
            st.success(
                f"Active Script: **{active_script.title}** • Locked Characters: **{char_badges}** • Est. Speech: **{active_script.actual_estimated_sec}s** / {active_script.target_duration_sec}s ({active_script.language})"
            )

            # Top Auto-Export Pack Bar (Feature 3)
            zip_bytes = build_episode_zip_bytes(active_script, locked_characters=locked_chars)
            ex1, ex2, ex3, ex4 = st.columns(4)
            ex1.download_button(
                "📦 Export Episode Pack (.zip)",
                data=zip_bytes,
                file_name=f"{active_script.script_id}_episode_pack.zip",
                mime="application/zip",
                type="primary",
                width="stretch",
            )
            ex2.download_button(
                "Download Script (.md)",
                data=anim_skill.to_markdown(active_script),
                file_name=f"{active_script.script_id}.md",
                mime="text/markdown",
                width="stretch",
            )
            ex3.download_button(
                "Download Captions (.srt)",
                data=active_script.srt_subtitles,
                file_name=f"{active_script.script_id}.srt",
                mime="text/plain",
                width="stretch",
            )
            if ex4.button("Send Voiceover to Voice Studio", width="stretch"):
                st.session_state.voice_transcript_draft = active_script.full_voiceover_text
                st.info("Voiceover queued in **08 // Voice Studio**.")

            st.markdown("##### Hook Variants")
            for idx, hk in enumerate(active_script.hooks, start=1):
                st.write(f"{idx}. {hk}")

            st.markdown("##### Scene-by-Scene Blueprint, Per-Scene TTS & Video Bridge")
            for sc in active_script.scenes:
                pace_badge = (
                    '<span class="badge badge-ok">PACING OK</span>'
                    if sc.pacing_ok
                    else '<span class="badge badge-danger">TIGHT PACING</span>'
                )
                lock_tags = "".join(
                    f'<span class="badge badge-orange">🔒 {html.escape(cn)}</span>'
                    for cn in sc.locked_characters
                )
                st.markdown(
                    f"""
<div class="scene-card">
  <div style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:6px;">
    <strong style="color:#FF8C2A;">SCENE {sc.scene_number} // {html.escape(sc.timecode)}</strong>
    <div>{lock_tags}{pace_badge}<span class="badge">{sc.word_count} words • ~{sc.estimated_speaking_sec}s</span></div>
  </div>
  <div style="margin-top:6px; font-size:0.88rem;"><strong>Visual:</strong> {html.escape(sc.visual_direction)}</div>
  <div style="font-size:0.84rem; color:#B0B0BC;"><strong>Camera:</strong> {html.escape(sc.camera_motion)} &nbsp;|&nbsp; <strong>On-Screen:</strong> <code>{html.escape(sc.on_screen_text)}</code></div>
  <div style="margin-top:6px; padding:8px; background:#0A0A0D; border-radius:6px; border:1px solid #22222B;">
    <strong>🎙️ Voiceover:</strong> {html.escape(sc.voiceover_line)}<br>
    <span style="font-size:0.78rem; color:#FF9442;">{html.escape(sc.delivery_cue)} • SFX: {html.escape(sc.sfx_music)}</span>
  </div>
</div>
""",
                    unsafe_allow_html=True,
                )

                with st.expander(f"Scene {sc.scene_number} Tools — 9:16 3D Prompt, TTS MP3 & Video Bridge"):
                    st.markdown("**Locked 9:16 English 3D Visual Prompt**")
                    st.code(sc.prompt_9x16_3d or sc.visual_direction, language="text")

                    # Parsed inline emotion & pause tags
                    clean_spoken, cues, pause_total = parse_voice_tags(sc.voiceover_line)
                    if cues:
                        cue_labels = " • ".join(
                            f"{'⏸' if c.cue_type == 'pause' else '🎭'} [{c.tag}]" for c in cues
                        )
                        st.caption(f"Parsed Tags: {cue_labels} (Total Pauses: {pause_total}s)")
                        st.caption(f"Clean Spoken TTS Text: `{clean_spoken}`")

                    # Per-Scene TTS Panel + Video Bridge Panel side-by-side
                    tts_col, vid_col = st.columns(2)

                    with tts_col:
                        st.markdown("**🎙️ Scene Voice-Over Generator (.mp3)**")
                        tts_provider = st.selectbox(
                            "TTS Provider",
                            ["Google TTS (gTTS / Cloud)", "ElevenLabs API"],
                            key=f"tts_prov_{active_script.script_id}_{sc.scene_number}",
                        )
                        if st.button(
                            f"Generate Scene {sc.scene_number} Audio (.mp3)",
                            key=f"btn_tts_{active_script.script_id}_{sc.scene_number}",
                            width="stretch",
                        ):
                            res = tts_engine.synthesize_scene_mp3(
                                script_id=active_script.script_id,
                                scene_number=sc.scene_number,
                                voiceover_line=sc.voiceover_line,
                                provider=tts_provider,
                                language=active_script.language,
                                elevenlabs_api_key=sess_eleven_key,
                                elevenlabs_voice_id=sess_eleven_voice,
                                google_tts_api_key=sess_gtts_key,
                            )
                            st.session_state.scene_tts_results[sc.scene_number] = res

                        tts_res = st.session_state.scene_tts_results.get(sc.scene_number)
                        if tts_res:
                            if tts_res.get("ok") and tts_res.get("mp3_path") and Path(tts_res["mp3_path"]).exists():
                                st.success(tts_res["message"])
                                st.audio(tts_res["mp3_path"])
                                st.download_button(
                                    f"Download Scene {sc.scene_number} (.mp3)",
                                    data=Path(tts_res["mp3_path"]).read_bytes(),
                                    file_name=Path(tts_res["mp3_path"]).name,
                                    mime="audio/mpeg",
                                    key=f"dl_mp3_{active_script.script_id}_{sc.scene_number}",
                                    width="stretch",
                                )
                            else:
                                st.warning(tts_res.get("message", "TTS unavailable."))

                    with vid_col:
                        st.markdown("**🎥 Direct Video Generator Bridge**")
                        vid_provider = st.selectbox(
                            "Video Generator",
                            [
                                "Google Flow (Manual Bridge)",
                                "Veo API",
                                "Luma Dream Machine",
                                "Kling AI",
                            ],
                            key=f"vid_prov_{active_script.script_id}_{sc.scene_number}",
                        )
                        if st.button(
                            "Generate Video Clip",
                            key=f"btn_vid_{active_script.script_id}_{sc.scene_number}",
                            width="stretch",
                        ):
                            override_k = (
                                sess_veo_key
                                if "Veo" in vid_provider
                                else (sess_luma_key if "Luma" in vid_provider else sess_kling_key)
                            )
                            v_res = video_bridge.generate_clip(
                                scene_number=sc.scene_number,
                                prompt_9x16_3d=sc.prompt_9x16_3d or sc.visual_direction,
                                provider=vid_provider,
                                duration_sec=max(3, sc.end_sec - sc.start_sec),
                                api_key_override=override_k,
                            )
                            st.session_state.scene_video_results[sc.scene_number] = v_res.model_dump()

                        v_res = st.session_state.scene_video_results.get(sc.scene_number)
                        if v_res:
                            st.info(f"[{v_res['status']}] {v_res['message']}")
                            st.link_button(
                                "Open Google Flow (9:16 Generator)",
                                url=v_res.get("launch_url", "https://labs.google/fx/tools/flow"),
                                width="stretch",
                            )

    # --------------------------------------------------------------------------
    # TAB 2: Character Consistency Vault (Feature 1)
    # --------------------------------------------------------------------------
    with tab_vault:
        st.markdown("##### Locked Character Consistency Vault")
        st.caption(
            "Locked characters are automatically injected into every scene's 9:16 English 3D visual prompt to keep faces, outfits, and fur/colors identical across episodes."
        )

        for char in all_chars:
            with st.container(border=True):
                vc1, vc2 = st.columns([4, 1])
                lock_label = "🔒 LOCKED" if char.locked else "🔓 UNLOCKED"
                vc1.markdown(f"**{char.name}** ({char.role}) — `{lock_label}`")
                vc1.write(f"**Visual:** {char.visual_descriptor}")
                if char.outfit_signature:
                    vc1.caption(f"Outfit / Signature: {char.outfit_signature}")
                vc1.caption(f"3D Style Tags: {char.style_tags}")

                if vc2.button("Unlock" if char.locked else "Lock", key=f"lock_tog_{char.id}", width="stretch"):
                    character_vault.set_locked(char.id, not char.locked)
                    st.rerun()
                if vc2.button("Delete", key=f"del_char_{char.id}", width="stretch"):
                    character_vault.delete_character(char.id)
                    st.rerun()

        with st.form("add_character_form"):
            st.markdown("##### Add / Update Character Profile")
            nc1, nc2 = st.columns(2)
            ch_name = nc1.text_input("Character Name", placeholder="e.g., Meera / Villain Bot")
            ch_role = nc2.text_input("Role", value="Supporting Character")
            ch_desc = st.text_area("Visual Descriptor (face, hair, age/breed, colors)", height=70)
            ch_outfit = st.text_input("Outfit / Signature Props")
            ch_style = st.text_input(
                "3D Style Tags",
                value="Stylized 3D Pixar-inspired character design, soft warm rim lighting, expressive face",
            )
            ch_lock = st.checkbox("Lock character into 9:16 prompts automatically", value=True)
            if st.form_submit_button("Save Character to Vault", type="primary") and ch_name.strip() and ch_desc.strip():
                character_vault.upsert_character(
                    name=ch_name,
                    visual_descriptor=ch_desc,
                    outfit_signature=ch_outfit,
                    role=ch_role,
                    style_tags=ch_style,
                    locked=ch_lock,
                )
                st.success(f"Saved '{ch_name}' to Character Consistency Vault.")
                st.rerun()

    # --------------------------------------------------------------------------
    # TAB 3: Episode Series Tracker & 7:00 PM IST Schedule (Feature 4)
    # --------------------------------------------------------------------------
    with tab_series:
        st.markdown("##### Episode Series Tracker & 7:00 PM IST Upload Schedule")
        readiness = episode_tracker.check_7pm_upload_readiness()
        er1, er2, er3 = st.columns(3)
        er1.metric("Total Tracked Episodes", readiness["total_episodes"])
        er2.metric("Ready for 7:00 PM IST", len(readiness["ready_for_7pm_ist"]))
        er3.metric("In Production", len(readiness["needs_production"]))

        episodes = episode_tracker.list_episodes()
        if episodes:
            ep_rows = [
                {
                    "Ep #": e.episode_number,
                    "Series": e.series_name,
                    "Title": e.title,
                    "Part / Cliffhanger": e.part_type,
                    "Status": e.status,
                    "Date": e.scheduled_date,
                    "Time": e.target_time_ist,
                    "Platforms": ", ".join(e.platforms),
                }
                for e in episodes
            ]
            st.dataframe(pd.DataFrame(ep_rows), width="stretch", hide_index=True)

        for ep in episodes:
            with st.expander(f"Ep {ep.episode_number}: {ep.title} [{ep.status} • {ep.scheduled_date} {ep.target_time_ist}]"):
                st.write(f"**Part Type:** {ep.part_type} | **Cliffhanger Hook:** {ep.cliffhanger_hook or '—'}")
                st.caption(f"Platforms: {', '.join(ep.platforms)} | Notes: {ep.notes or '—'}")
                ep_c1, ep_c2, ep_c3 = st.columns([2, 1, 1])
                new_st = ep_c1.selectbox(
                    "Status",
                    ["Idea", "Scripted", "Voice Ready", "Clips Generated", "Rendered", "Scheduled", "Published"],
                    index=["Idea", "Scripted", "Voice Ready", "Clips Generated", "Rendered", "Scheduled", "Published"].index(ep.status)
                    if ep.status in ["Idea", "Scripted", "Voice Ready", "Clips Generated", "Rendered", "Scheduled", "Published"]
                    else 1,
                    key=f"ep_st_{ep.episode_id}",
                )
                if ep_c2.button("Update Status", key=f"ep_upd_{ep.episode_id}", width="stretch"):
                    episode_tracker.update_status(ep.episode_id, new_st)
                    st.rerun()
                if ep_c3.button("Delete Ep", key=f"ep_del_{ep.episode_id}", width="stretch"):
                    episode_tracker.delete_episode(ep.episode_id)
                    st.rerun()

        with st.form("add_episode_form"):
            st.markdown("##### Add / Schedule Episode")
            f1, f2, f3 = st.columns([1, 2, 2])
            f_num = f1.number_input("Ep #", min_value=1, max_value=999, value=(episodes[-1].episode_number + 1) if episodes else 1)
            f_title = f2.text_input("Episode Title", value="Sheru Decodes the Amber Signal")
            f_series = f3.text_input("Series", value="Aarav & Sheru Adventures")

            f4, f5, f6 = st.columns(3)
            f_part = f4.selectbox("Cliffhanger Part", ["Part 1 (Cliffhanger)", "Part 2 (Payoff)", "Standalone"])
            f_date = f5.text_input("Upload Date (YYYY-MM-DD)", value="2026-12-28")
            f_time = f6.text_input("Target IST Time", value="19:00 IST")

            f_hook = st.text_input("Cliffhanger Hook / Continuity Note")
            f_plats = st.multiselect(
                "Target Platforms",
                ["YouTube Shorts", "Instagram Reels", "Facebook Reels"],
                default=["YouTube Shorts", "Instagram Reels", "Facebook Reels"],
            )
            if st.form_submit_button("Save Episode Schedule", type="primary") and f_title.strip():
                cur_sid = st.session_state.active_anim_script.script_id if st.session_state.active_anim_script else None
                episode_tracker.add_or_update_episode(
                    episode_number=int(f_num),
                    title=f_title,
                    series_name=f_series,
                    part_type=f_part,
                    cliffhanger_hook=f_hook,
                    status="Scripted",
                    scheduled_date=f_date,
                    target_time_ist=f_time,
                    platforms=f_plats,
                    script_id=cur_sid,
                )
                st.success(f"Episode {int(f_num)} scheduled for {f_date} {f_time}.")
                st.rerun()

    # --------------------------------------------------------------------------
    # TAB 4: Auto-Clip Stitcher & Subtitle Overlay Engine (Feature 7)
    # --------------------------------------------------------------------------
    with tab_stitch:
        st.markdown("##### Auto-Clip Stitcher & Subtitle Overlay Engine (9:16 Vertical MP4)")
        caps = video_stitcher.check_capabilities()
        st.caption(
            f"Renderer Status: `ffmpeg`: **{'AVAILABLE' if caps['ffmpeg_available'] else 'NOT INSTALLED'}** • "
            f"`moviepy`: **{'AVAILABLE' if caps['moviepy_available'] else 'NOT INSTALLED'}**"
        )
        if not caps["can_render"]:
            st.warning(
                "Local video rendering requires `ffmpeg` (`sudo apt-get install ffmpeg` / `brew install ffmpeg`) or `pip install moviepy`. "
                "You can still upload clips and generate a complete render manifest + timed SRT caption bundle."
            )

        up_clips = st.file_uploader("Upload Generated Scene Clips (.mp4)", type=["mp4"], accept_multiple_files=True, key="stitch_mp4s")
        up_vos = st.file_uploader("Upload Scene Voice-Overs (.mp3 / .wav)", type=["mp3", "wav"], accept_multiple_files=True, key="stitch_vos")
        up_bgm = st.file_uploader("Optional Background Music (.mp3 / .wav)", type=["mp3", "wav"], key="stitch_bgm")

        # Also offer existing exported MP3s from workspace/exports
        exports_dir = resolve_safe_path("workspace/exports")
        exports_dir.mkdir(parents=True, exist_ok=True)
        existing_mp3s = sorted(str(p.relative_to(PROJECT_ROOT)) for p in exports_dir.glob("*.mp3"))
        selected_existing_mp3s = st.multiselect("Or select generated scene MP3s in workspace/exports/", options=existing_mp3s)

        default_srt = st.session_state.active_anim_script.srt_subtitles if st.session_state.active_anim_script else ""
        srt_input = st.text_area("Timed Hindi / Hinglish Captions (.srt)", value=default_srt, height=130)
        bgm_vol = st.slider("Background Music Volume", min_value=0.05, max_value=0.50, value=0.18, step=0.02)
        out_name = st.text_input("Output Filename", value="aarav_sheru_9x16_final.mp4")

        if st.button("Render Final 9:16 Video", type="primary", width="stretch"):
            up_dir = resolve_safe_path("workspace/uploads")
            up_dir.mkdir(parents=True, exist_ok=True)

            clip_paths: list[Path] = []
            for f in up_clips or []:
                safe_n = "".join(c for c in f.name if c.isalnum() or c in (".", "-", "_")) or "clip.mp4"
                dest = up_dir / safe_n
                dest.write_bytes(f.getvalue())
                clip_paths.append(dest)

            vo_paths: list[Path] = [PROJECT_ROOT / p for p in selected_existing_mp3s]
            for vf in up_vos or []:
                safe_n = "".join(c for c in vf.name if c.isalnum() or c in (".", "-", "_")) or "vo.mp3"
                dest = up_dir / safe_n
                dest.write_bytes(vf.getvalue())
                vo_paths.append(dest)

            bgm_dest = None
            if up_bgm is not None:
                safe_n = "".join(c for c in up_bgm.name if c.isalnum() or c in (".", "-", "_")) or "bgm.mp3"
                bgm_dest = up_dir / safe_n
                bgm_dest.write_bytes(up_bgm.getvalue())

            render_res = video_stitcher.render_final_9x16(
                clip_paths=clip_paths,
                voiceover_paths=vo_paths,
                bgm_path=bgm_dest,
                srt_text=srt_input,
                output_filename=out_name,
                bgm_volume=bgm_vol,
            )
            if render_res.get("ok") and render_res.get("output_path") and Path(render_res["output_path"]).exists():
                st.success(render_res["message"])
                st.video(render_res["output_path"])
                st.download_button(
                    "Download Final 9:16 Video (.mp4)",
                    data=Path(render_res["output_path"]).read_bytes(),
                    file_name=Path(render_res["output_path"]).name,
                    mime="video/mp4",
                )
            else:
                st.warning(render_res.get("message", "Render skipped."))
                if render_res.get("manifest_path") and Path(render_res["manifest_path"]).exists():
                    st.download_button(
                        "Download Render Manifest (.json)",
                        data=Path(render_res["manifest_path"]).read_bytes(),
                        file_name=Path(render_res["manifest_path"]).name,
                        mime="application/json",
                    )

    # --------------------------------------------------------------------------
    # TAB 5: One-Click Social Upload & Metricool Scheduler Prep (Feature 9)
    # --------------------------------------------------------------------------
    with tab_social:
        st.markdown("##### Viral Metadata & Metricool Scheduler Prep")
        cur_script = st.session_state.active_anim_script
        if not cur_script:
            st.info("Generate a script in **🎬 Script & Scene Blueprint** first to populate platform metadata.")
        else:
            sched_str = st.text_input("Scheduled Drop (IST)", value="2026-12-26 19:00 IST")
            drafts = social_prep.build_platform_drafts(cur_script, scheduled_ist=sched_str)

            for d in drafts:
                with st.container(border=True):
                    st.markdown(f"**{d.platform}** • Drop: `{d.scheduled_ist}`")
                    st.text_input("Title", value=d.title, key=f"soc_t_{d.platform}")
                    st.text_area("Caption / Description", value=d.description, height=110, key=f"soc_d_{d.platform}")
                    st.caption(f"**Thumbnail Frame Cue:** {d.thumbnail_suggestion}")
                    st.caption(f"**Hashtags:** {' '.join(d.hashtags)}")

            sc1, sc2 = st.columns(2)
            sc1.download_button(
                "Download Metricool Bulk CSV",
                data=social_prep.export_metricool_csv(drafts),
                file_name=f"{cur_script.script_id}_metricool.csv",
                mime="text/csv",
                type="primary",
                width="stretch",
            )
            sc2.download_button(
                "Download Social Pack (.json)",
                data=social_prep.export_json(drafts),
                file_name=f"{cur_script.script_id}_social.json",
                mime="application/json",
                width="stretch",
            )

            with st.expander("Metricool API / Webhook Integration Stub"):
                mc_tok = st.text_input("Metricool API Token (optional)", type="password")
                mc_bid = st.text_input("Metricool Blog ID (optional)")
                mc_hook = st.text_input("Webhook URL (optional)")
                mc_dry = st.checkbox("Dry-Run Preview Only (GUARDIAN safe default)", value=True)
                if st.button("Stage / Dispatch to Metricool"):
                    mc_res = social_prep.push_to_metricool_stub(
                        drafts,
                        metricool_token=mc_tok,
                        blog_id=mc_bid,
                        webhook_url=mc_hook,
                        dry_run=mc_dry,
                    )
                    st.info(f"[{mc_res['mode']}] {mc_res['message']}")

    # --------------------------------------------------------------------------
    # TAB 6: 7-Day Content Calendar
    # --------------------------------------------------------------------------
    with tab_cal:
        topic_cal = st.text_input("7-Day Content Topic", value="Building a Local Personal AI Operating System")
        if st.button("Generate 7-Day Content Plan", type="primary"):
            plan = router.execute_command(
                f"create a seven-day content plan for {topic_cal}",
                params={"include_animation_sample": False},
            )
            cnt_out = next((t.output for t in plan.tasks if t.agent_id == AgentId.CONTENT and t.output), None)
            if cnt_out:
                st.dataframe(pd.DataFrame(cnt_out.get("weekly_calendar", [])), width="stretch", hide_index=True)


# ------------------------------------------------------------------------------
# PAGE 08: Voice Studio
# ------------------------------------------------------------------------------
elif selected_page == "08 // Voice Studio":
    st.markdown("#### 09 VOICE // Push-to-Talk, Audio Upload & Read-Aloud")
    st.info("Privacy Guard: Microphone records ONLY when you explicitly click Push-to-Talk below. Never continuously records. Transcripts are always previewed before routing.")

    col_mic, col_up = st.columns(2)
    uploaded_audio_path: str | None = None

    with col_mic:
        st.markdown("##### Push-to-Talk Recording")
        if hasattr(st, "audio_input"):
            mic_audio = st.audio_input("Click mic to record a single voice command")
            if mic_audio is not None:
                up_dir = resolve_safe_path("workspace/uploads")
                up_dir.mkdir(parents=True, exist_ok=True)
                target = up_dir / f"ptt_{uuid.uuid4().hex[:6]}.wav"
                target.write_bytes(mic_audio.getvalue())
                uploaded_audio_path = f"workspace/uploads/{target.name}"
                st.audio(mic_audio)
        else:
            st.caption("Browser push-to-talk requires Streamlit >= 1.40; use audio file upload.")

    with col_up:
        st.markdown("##### Or Upload Short Audio Recording")
        audio_file = st.file_uploader("Upload WAV / MP3 / M4A / OGG", type=["wav", "mp3", "m4a", "ogg", "webm"])
        if audio_file is not None:
            up_dir = resolve_safe_path("workspace/uploads")
            up_dir.mkdir(parents=True, exist_ok=True)
            safe_name = "".join(c for c in audio_file.name if c.isalnum() or c in (".", "-", "_")) or "voice_upload.wav"
            target = up_dir / safe_name
            target.write_bytes(audio_file.getvalue())
            uploaded_audio_path = f"workspace/uploads/{safe_name}"
            st.audio(audio_file)

    if uploaded_audio_path:
        voice_agent = router.agents[AgentId.VOICE]
        t_text, t_engine = voice_agent.transcribe_audio_file(
            uploaded_audio_path,
            whisper_enabled=settings.whisper_enabled,
            whisper_model=settings.whisper_model,
        )
        st.caption(f"Transcription Engine Status: `{t_engine}`")
        if t_text:
            st.session_state.voice_transcript_draft = t_text

    st.markdown("##### Mandatory Transcript Review Before Routing")
    transcript_box = st.text_area(
        "Inspect / Edit Transcript before routing (checked by GUARDIAN against shell injection)",
        value=st.session_state.voice_transcript_draft,
        height=110,
        placeholder="Transcribed command or animation voiceover script appears here...",
    )
    st.session_state.voice_transcript_draft = transcript_box

    vc1, vc2 = st.columns(2)
    if vc1.button("Confirm Transcript & Route to JARVIS", type="primary", width="stretch"):
        safe_ok, reason = router.guardian.check_command_safety(transcript_box, source="voice")
        if not safe_ok:
            st.error(reason)
        else:
            run_jarvis_command(transcript_box, {"input_source": "voice"})
            if st.session_state.last_plan:
                st.markdown(st.session_state.last_plan.combined_markdown)

    if vc2.button("Read Aloud / Synthesize Generic Voice", width="stretch"):
        if not settings.tts_enabled:
            st.warning("TTS is disabled in Settings. Enable `TTS Read-Aloud` in **11 // Settings** first.")
        elif not transcript_box.strip():
            st.warning("Enter or generate text in the box above first.")
        else:
            dummy = AnimationVoiceScript(
                script_id=f"voice-{uuid.uuid4().hex[:6]}",
                title="Voice Read-Aloud",
                topic="Voice",
                animation_style="Voice",
                voice_persona=settings.tts_voice,
                language="English",
                aspect_ratio="N/A",
                target_duration_sec=30,
                actual_estimated_sec=10.0,
                full_voiceover_text=transcript_box.strip(),
            )
            wav_p, mode = anim_skill.synthesize_voice_preview(dummy, tts_enabled=True)
            st.caption(f"Audio Output Mode: `{mode}`")
            if wav_p and Path(wav_p).exists():
                st.audio(wav_p)
            # Browser generic Web Speech fallback button
            escaped_js = json.dumps(transcript_box.strip())
            components.html(
                f"""
                <button onclick="const u = new SpeechSynthesisUtterance({escaped_js}); u.rate=1.0; window.speechSynthesis.cancel(); window.speechSynthesis.speak(u);"
                  style="background:#FF6B00;color:#08080A;border:none;padding:8px 14px;border-radius:6px;font-weight:700;cursor:pointer;">
                  ▶ Play Browser Generic Voice
                </button>
                <button onclick="window.speechSynthesis.cancel();"
                  style="background:#1F1F28;color:#F4F4F6;border:1px solid #333340;padding:8px 12px;border-radius:6px;cursor:pointer;margin-left:6px;">
                  ⏹ Stop Voice
                </button>
                """,
                height=52,
            )


# ------------------------------------------------------------------------------
# PAGE 09: Memory
# ------------------------------------------------------------------------------
elif selected_page == "09 // Memory":
    st.markdown("#### 08 MEMORY // Confirmed Preferences & Provenance")
    st.caption("Only explicitly approved facts are stored. You can inspect, edit, or permanently delete any memory entry.")

    if pending_mem:
        st.markdown("##### Pending Memory Confirmations (Not Yet Stored)")
        for pm in pending_mem:
            with st.container(border=True):
                st.write(f"**{pm['key']}** (`{pm['category']}`) — {pm['content']}")
                st.caption(f"Proposed Source: `{pm['source']}` • {pm['created_at']}")
                b1, b2 = st.columns(2)
                if b1.button("Approve & Save", key=f"mem_ok_{pm['id']}", type="primary"):
                    storage.confirm_pending_memory(pm["id"])
                    st.rerun()
                if b2.button("Discard", key=f"mem_no_{pm['id']}"):
                    storage.reject_pending_memory(pm["id"])
                    st.rerun()

    with st.form("add_confirmed_memory"):
        st.markdown("##### Save Confirmed Preference / Project Fact")
        mk = st.text_input("Key", placeholder="e.g., preferred_briefing_time")
        mc = st.text_area("Fact / Preference", placeholder="e.g., Deliver daily briefing at 08:00 AM IST")
        mcat = st.selectbox("Category", ["preference", "project_fact", "decision", "creative_preference"])
        confirm_chk = st.checkbox("I explicitly confirm saving this entry to SQLite memory", value=False)
        if st.form_submit_button("Save Confirmed Memory"):
            if not confirm_chk:
                st.error("Check confirmation box first (unapproved facts are never saved).")
            elif mk.strip() and mc.strip():
                storage.save_approved_memory(mk, mc, mcat, source="user-manual-dashboard", approved=True)
                st.success("Memory saved with provenance.")
                st.rerun()

    st.markdown("##### Stored Approved Memories")
    for entry in storage.list_memory():
        with st.expander(f"{entry.key} [{entry.category}] — {entry.content[:70]}"):
            new_k = st.text_input("Key", value=entry.key, key=f"mk_{entry.id}")
            new_c = st.text_area("Content", value=entry.content, key=f"mc_{entry.id}")
            new_cat = st.text_input("Category", value=entry.category, key=f"mcat_{entry.id}")
            st.caption(f"Source: `{entry.source}` • Created: `{entry.created_at}` • Updated: `{entry.updated_at}`")
            ec1, ec2 = st.columns(2)
            if ec1.button("Update Entry", key=f"upd_{entry.id}"):
                storage.update_memory(entry.id, new_k, new_c, new_cat)
                st.success("Updated.")
                st.rerun()
            if ec2.button("Delete Permanently", key=f"del_{entry.id}"):
                storage.delete_memory(entry.id)
                st.warning("Deleted.")
                st.rerun()


# ------------------------------------------------------------------------------
# PAGE 10: Guardian, Approvals & Audit Log
# ------------------------------------------------------------------------------
elif selected_page == "10 // Guardian, Approvals & Audit":
    st.markdown("#### 10 GUARDIAN // Human Approval Queue & Immutable Audit Log")
    st.info(
        "Approvals are SHA-256 hash-bound to exact recipients, message content, event details, and account, and automatically expire after 15 minutes. External write actions also require separate explicit opt-in in Settings."
    )

    all_approvals = storage.list_approvals()
    if not all_approvals:
        st.caption("No approval requests queued yet. Try 'Summarize my unread emails and draft replies for review'.")
    else:
        for ap in all_approvals:
            with st.container(border=True):
                st.markdown(
                    f"**[{ap.status.upper()}] `{ap.action_type}` via `{ap.agent_id.value}`** • ID: `{ap.approval_id}`"
                )
                st.write(f"**Account:** `{ap.target_account}` | **Recipients:** `{', '.join(ap.recipients) or 'N/A'}`")
                st.write(f"**Subject / Title:** {ap.subject_or_title}")
                st.code(ap.content_preview, language="text")
                st.caption(f"Hash: `{ap.payload_hash[:20]}...` | Expires: `{ap.expires_at}`")
                if ap.status == "pending":
                    c1, c2 = st.columns(2)
                    if c1.button("Approve Exact Action", key=f"ap_ok_{ap.approval_id}", type="primary"):
                        storage.set_approval_status(ap.approval_id, "approved")
                        storage.log_audit(ap.run_id, "USER", "approval_granted", f"Approved {ap.approval_id} hash={ap.payload_hash[:12]}")
                        st.rerun()
                    if c2.button("Reject", key=f"ap_no_{ap.approval_id}"):
                        storage.set_approval_status(ap.approval_id, "rejected")
                        storage.log_audit(ap.run_id, "USER", "approval_rejected", f"Rejected {ap.approval_id}")
                        st.rerun()
                elif ap.status == "approved":
                    if st.button("Execute Approved Action (GUARDIAN Verified)", key=f"ap_exec_{ap.approval_id}"):
                        dec = router.execute_approved_action(ap.approval_id)
                        if dec.allowed:
                            st.success(dec.reason)
                        else:
                            st.error(f"Blocked by GUARDIAN: {dec.reason}")
                        st.rerun()

    st.markdown("##### Security & Execution Audit Log (Secrets Redacted)")
    events = storage.list_audit_events(limit=80)
    if events:
        st.dataframe(pd.DataFrame([e.model_dump() for e in events]), width="stretch", hide_index=True)


# ------------------------------------------------------------------------------
# PAGE 11: Settings, Credentials & Revocation
# ------------------------------------------------------------------------------
elif selected_page == "11 // Settings & Credentials":
    st.markdown("#### Settings, Budgets, Retention & Credential Revocation")
    common_tz = ["Asia/Kolkata", "UTC", "America/Los_Angeles", "America/New_York", "Europe/London"]
    all_tz = sorted(available_timezones())
    tz_choices = common_tz + [t for t in all_tz if t not in common_tz]

    with st.form("settings_form"):
        tz_sel = st.selectbox("Default IANA Time Zone", tz_choices, index=tz_choices.index(settings.timezone) if settings.timezone in tz_choices else 0)
        b1, b2, b3, b4 = st.columns(4)
        max_ret = b1.number_input("Max Retries", min_value=0, max_value=5, value=settings.budgets.max_retries)
        max_tasks = b2.number_input("Max Tasks / Run", min_value=1, max_value=25, value=settings.budgets.max_tasks_per_run)
        max_time = b3.number_input("Max Runtime (s)", min_value=1.0, max_value=300.0, value=float(settings.budgets.max_runtime_seconds))
        max_spend = b4.number_input("Max API Spend ($)", min_value=0.0, max_value=50.0, value=float(settings.budgets.max_api_spend_usd), step=0.10)

        ret_days = st.number_input("Audit & Run Retention (days)", min_value=1, max_value=3650, value=settings.retention_days)

        st.markdown("##### Integration Toggles (External Services Default Read-Only / Disabled)")
        ic1, ic2 = st.columns(2)
        g_read = ic1.checkbox("Gmail Read-Only Adapter (gmail.readonly)", value=settings.gmail_read_enabled)
        g_send = ic1.checkbox("Gmail Send Opt-In (requires human approval per send)", value=settings.gmail_send_enabled)
        c_read = ic2.checkbox("Google Calendar Read-Only Adapter (calendar.readonly)", value=settings.calendar_read_enabled)
        c_write = ic2.checkbox("Google Calendar Edit Opt-In (requires human approval)", value=settings.calendar_write_enabled)

        vc1, vc2, vc3 = st.columns(3)
        w_en = vc1.checkbox("Whisper Local Transcription (optional dep)", value=settings.whisper_enabled)
        t_en = vc2.checkbox("TTS Read-Aloud (generic local voice)", value=settings.tts_enabled)
        sched_en = vc3.checkbox("Enable Scheduled Briefing Config (manual cron)", value=settings.scheduled_briefing_enabled)
        sched_cron = st.text_input("Briefing Schedule Cron", value=settings.scheduled_briefing_cron)

        if st.form_submit_button("Save Settings", type="primary"):
            new_settings = IntegrationSettings(
                mode="hybrid" if (g_read or c_read) else "demo",
                timezone=tz_sel,
                retention_days=int(ret_days),
                gmail_read_enabled=g_read,
                gmail_send_enabled=g_send,
                calendar_read_enabled=c_read,
                calendar_write_enabled=c_write,
                research_web_enabled=settings.research_web_enabled,
                whisper_enabled=w_en,
                whisper_model=settings.whisper_model,
                tts_enabled=t_en,
                tts_voice="generic",
                scheduled_briefing_enabled=sched_en,
                scheduled_briefing_cron=sched_cron,
                scheduled_briefing_timezone=tz_sel,
                budgets=BudgetConfig(
                    max_retries=int(max_ret),
                    max_tasks_per_run=int(max_tasks),
                    max_runtime_seconds=float(max_time),
                    max_api_spend_usd=float(max_spend),
                ),
            )
            storage.save_settings(new_settings)
            storage.log_audit("settings", "USER", "settings_updated", f"tz={tz_sel}, gmail_send={g_send}, cal_write={c_write}")
            st.success("Settings saved to SQLite.")
            st.rerun()

    col_r1, col_r2 = st.columns(2)
    with col_r1:
        st.markdown("##### Data Retention & Cleanup")
        if st.button("Purge Logs Older Than Retention Window"):
            res = storage.purge_old_records(settings.retention_days)
            st.info(f"Deleted {res['audit_deleted']} audit records and {res['runs_deleted']} runs.")

    with col_r2:
        st.markdown("##### OAuth Token Status, Revocation & Deletion")
        for prov in ("gmail", "calendar"):
            meta = credentials.load_token_metadata(prov)
            if meta:
                st.write(f"- **{prov.upper()}**: Token stored locally (`scopes: {meta.get('scopes')}`)")
            else:
                st.write(f"- **{prov.upper()}**: No local OAuth token stored (Demo mode active)")
        rc1, rc2 = st.columns(2)
        if rc1.button("Revoke & Delete Gmail Token"):
            out = credentials.revoke_and_delete("gmail")
            st.warning(f"Gmail local token deleted: {out['local_deleted']}. Also verify at {out['manual_revocation_url']}")
        if rc2.button("Revoke & Delete Calendar Token"):
            out = credentials.revoke_and_delete("calendar")
            st.warning(f"Calendar local token deleted: {out['local_deleted']}. Also verify at {out['manual_revocation_url']}")
