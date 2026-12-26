"""Auto-Clip Stitcher & Subtitle Overlay Engine using ffmpeg or optional moviepy."""

from __future__ import annotations

import importlib.util
import json
import shutil
import subprocess
from pathlib import Path
from typing import Any

from jarvis.config import resolve_safe_path


class VideoStitcherEngine:
    """Concatenates 9:16 scene clips, mixes voiceover + BGM, and overlays timed SRT captions."""

    def check_capabilities(self) -> dict[str, Any]:
        ffmpeg_path = shutil.which("ffmpeg")
        moviepy_installed = importlib.util.find_spec("moviepy") is not None
        return {
            "ffmpeg_available": bool(ffmpeg_path),
            "ffmpeg_path": ffmpeg_path or "",
            "moviepy_available": moviepy_installed,
            "can_render": bool(ffmpeg_path or moviepy_installed),
        }

    def render_final_9x16(
        self,
        clip_paths: list[str | Path],
        voiceover_paths: list[str | Path] | None = None,
        bgm_path: str | Path | None = None,
        srt_text: str = "",
        output_filename: str = "final_9x16_episode.mp4",
        bgm_volume: float = 0.18,
    ) -> dict[str, Any]:
        """Render final vertical 1080x1920 MP4 using safe subprocess argument lists (shell=False)."""
        if not clip_paths:
            return {"ok": False, "output_path": None, "message": "Select or upload at least one .mp4 scene clip."}

        safe_clips = [resolve_safe_path(p) for p in clip_paths]
        missing = [str(p) for p in safe_clips if not p.exists()]
        if missing:
            return {"ok": False, "output_path": None, "message": f"Missing clip files: {missing}"}

        safe_vo = [resolve_safe_path(p) for p in (voiceover_paths or []) if p]
        safe_bgm = resolve_safe_path(bgm_path) if bgm_path else None

        exports_dir = resolve_safe_path("workspace/exports")
        exports_dir.mkdir(parents=True, exist_ok=True)
        safe_out_name = "".join(c for c in output_filename if c.isalnum() or c in (".", "-", "_")) or "final_9x16.mp4"
        if not safe_out_name.endswith(".mp4"):
            safe_out_name += ".mp4"
        out_mp4 = exports_dir / safe_out_name

        srt_file = exports_dir / f"{out_mp4.stem}_captions.srt"
        if srt_text.strip():
            srt_file.write_text(srt_text, encoding="utf-8")

        caps = self.check_capabilities()

        # Save portable render manifest regardless of local ffmpeg presence
        manifest = {
            "output_mp4": str(out_mp4),
            "target_resolution": "1080x1920",
            "clips": [str(p) for p in safe_clips],
            "voiceover_tracks": [str(p) for p in safe_vo],
            "bgm_track": str(safe_bgm) if safe_bgm else None,
            "bgm_volume": bgm_volume,
            "srt_file": str(srt_file) if srt_text.strip() else None,
        }
        manifest_path = exports_dir / f"{out_mp4.stem}_render_manifest.json"
        manifest_path.write_text(json.dumps(manifest, indent=2), encoding="utf-8")

        if not caps["can_render"]:
            return {
                "ok": False,
                "output_path": None,
                "manifest_path": str(manifest_path),
                "srt_path": str(srt_file) if srt_text.strip() else None,
                "message": (
                    "Neither `ffmpeg` nor `moviepy` is installed in this environment. "
                    "Install `ffmpeg` (`sudo apt-get install ffmpeg` or `brew install ffmpeg`) or `pip install moviepy` to render the final .mp4 locally. "
                    f"Render manifest & SRT saved safely to `{manifest_path.name}`."
                ),
            }

        if caps["ffmpeg_available"]:
            return self._render_with_ffmpeg(
                ffmpeg_bin=caps["ffmpeg_path"],
                clips=safe_clips,
                vo_tracks=safe_vo,
                bgm=safe_bgm,
                bgm_volume=bgm_volume,
                srt_file=srt_file if srt_text.strip() else None,
                out_mp4=out_mp4,
                manifest_path=manifest_path,
            )

        return self._render_with_moviepy(
            clips=safe_clips,
            vo_tracks=safe_vo,
            bgm=safe_bgm,
            bgm_volume=bgm_volume,
            out_mp4=out_mp4,
            manifest_path=manifest_path,
        )

    def _render_with_ffmpeg(
        self,
        ffmpeg_bin: str,
        clips: list[Path],
        vo_tracks: list[Path],
        bgm: Path | None,
        bgm_volume: float,
        srt_file: Path | None,
        out_mp4: Path,
        manifest_path: Path,
    ) -> dict[str, Any]:
        concat_list = out_mp4.with_suffix(".concat.txt")
        concat_list.write_text(
            "\n".join(f"file '{str(c)}'" for c in clips),
            encoding="utf-8",
        )
        cmd = [ffmpeg_bin, "-y", "-f", "concat", "-safe", "0", "-i", str(concat_list)]

        vo_concat_audio: Path | None = None
        if len(vo_tracks) == 1:
            vo_concat_audio = vo_tracks[0]
        elif len(vo_tracks) > 1:
            vo_list = out_mp4.with_suffix(".vo.txt")
            vo_list.write_text("\n".join(f"file '{str(v)}'" for v in vo_tracks), encoding="utf-8")
            vo_concat_audio = out_mp4.with_suffix(".vo.mp3")
            subprocess.run(
                [ffmpeg_bin, "-y", "-f", "concat", "-safe", "0", "-i", str(vo_list), "-c:a", "libmp3lame", str(vo_concat_audio)],
                check=False,
                capture_output=True,
                timeout=60,
            )
            if not vo_concat_audio.exists():
                vo_concat_audio = vo_tracks[0]

        audio_inputs = []
        if vo_concat_audio and vo_concat_audio.exists():
            cmd.extend(["-i", str(vo_concat_audio)])
            audio_inputs.append("vo")
        if bgm and bgm.exists():
            cmd.extend(["-i", str(bgm)])
            audio_inputs.append("bgm")

        vf = "scale=1080:1920:force_original_aspect_ratio=increase,crop=1080:1920,setsar=1"
        if srt_file and srt_file.exists():
            escaped_srt = str(srt_file).replace(":", "\\:")
            vf += f",subtitles='{escaped_srt}':force_style='FontName=Inter,FontSize=18,PrimaryColour=&H00FFFFFF,OutlineColour=&H00000000,BackColour=&H80000000,Outline=2,Alignment=2'"

        cmd.extend(["-vf", vf])

        if audio_inputs == ["vo", "bgm"]:
            cmd.extend(
                [
                    "-filter_complex",
                    f"[1:a]volume=1.0[a1];[2:a]volume={bgm_volume:.2f}[a2];[a1][a2]amix=inputs=2:duration=shortest[aout]",
                    "-map",
                    "0:v",
                    "-map",
                    "[aout]",
                ]
            )
        elif audio_inputs == ["vo"]:
            cmd.extend(["-map", "0:v", "-map", "1:a", "-shortest"])
        elif audio_inputs == ["bgm"]:
            cmd.extend(["-filter_complex", f"[1:a]volume={bgm_volume:.2f}[aout]", "-map", "0:v", "-map", "[aout]", "-shortest"])

        cmd.extend(["-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", str(out_mp4)])
        try:
            proc = subprocess.run(cmd, check=False, capture_output=True, text=True, timeout=180)
            if proc.returncode == 0 and out_mp4.exists():
                return {
                    "ok": True,
                    "output_path": str(out_mp4),
                    "manifest_path": str(manifest_path),
                    "message": f"Rendered final 9:16 vertical MP4 via ffmpeg: {out_mp4.name}",
                }
            return {
                "ok": False,
                "output_path": None,
                "manifest_path": str(manifest_path),
                "message": f"ffmpeg exited with code {proc.returncode}: {(proc.stderr or '')[-250:]}",
            }
        except Exception as exc:
            return {
                "ok": False,
                "output_path": None,
                "manifest_path": str(manifest_path),
                "message": f"ffmpeg render error ({type(exc).__name__}).",
            }

    def _render_with_moviepy(
        self,
        clips: list[Path],
        vo_tracks: list[Path],
        bgm: Path | None,
        bgm_volume: float,
        out_mp4: Path,
        manifest_path: Path,
    ) -> dict[str, Any]:
        try:
            from moviepy import AudioFileClip, CompositeAudioClip, VideoFileClip, concatenate_videoclips  # type: ignore

            v_clips = [VideoFileClip(str(c)).resized((1080, 1920)) for c in clips]
            final_v = concatenate_videoclips(v_clips, method="compose")

            audio_layers = []
            if vo_tracks:
                audio_layers.append(AudioFileClip(str(vo_tracks[0])))
            if bgm and bgm.exists():
                audio_layers.append(AudioFileClip(str(bgm)).with_volume_scaled(bgm_volume))
            if audio_layers:
                final_v = final_v.with_audio(CompositeAudioClip(audio_layers))

            final_v.write_videofile(str(out_mp4), fps=24, codec="libx264", audio_codec="aac")
            return {
                "ok": True,
                "output_path": str(out_mp4),
                "manifest_path": str(manifest_path),
                "message": f"Rendered final 9:16 MP4 via moviepy: {out_mp4.name}",
            }
        except Exception as exc:
            return {
                "ok": False,
                "output_path": None,
                "manifest_path": str(manifest_path),
                "message": f"MoviePy render failed ({type(exc).__name__}); render manifest saved at {manifest_path.name}.",
            }
