from pathlib import Path

from jarvis.mobile_bridge import (
    compute_ws_accept,
    encode_ws_text_frame,
    process_bridge_packet,
)


def test_ws_accept_rfc6455_vector():
    # Official RFC 6455 Section 4.2.2 test vector
    expected = "s3pPLMBiTxaQ9kYGzzhZRbK+xOo="
    assert compute_ws_accept("dGhlIHNhbXBsZSBub25jZQ==") == expected


def test_ws_frame_encoding_short():
    frame = encode_ws_text_frame("hi")
    assert frame[0] == 0x81
    assert frame[1] == 2
    assert frame[2:] == b"hi"


def test_process_clipboard_and_command(tmp_path: Path):
    resp_clip = process_bridge_packet(
        '{"type":"clipboard_sync","payload":"hello jarvis"}',
        tmp_path,
    )
    assert resp_clip["type"] == "clipboard_ack"
    assert (tmp_path / "mobile_clipboard_latest.txt").read_text(encoding="utf-8") == "hello jarvis"

    resp_cmd = process_bridge_packet(
        '{"type":"command","payload":"brief me"}',
        tmp_path,
    )
    assert resp_cmd["type"] == "command_ack"
    assert "brief me" in (tmp_path / "mobile_commands.jsonl").read_text(encoding="utf-8")
