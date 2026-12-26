"""Optional lightweight RFC 6455 WebSocket bridge for Project JARVIS Android AI OS.

Run on the same Wi-Fi LAN as your Android phone:
    python -m jarvis.mobile_bridge --host 0.0.0.0 --port 8765
"""

from __future__ import annotations

import argparse
import asyncio
import base64
import hashlib
import json
import struct
import time
from pathlib import Path
from typing import Any, Callable, Dict, Optional

WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"


def compute_ws_accept(sec_websocket_key: str) -> str:
    digest = hashlib.sha1((sec_websocket_key.strip() + WS_GUID).encode("utf-8")).digest()
    return base64.b64encode(digest).decode("ascii")


def encode_ws_text_frame(message: str) -> bytes:
    payload = message.encode("utf-8")
    length = len(payload)
    if length < 126:
        header = struct.pack("!BB", 0x81, length)
    elif length < 65536:
        header = struct.pack("!BBH", 0x81, 126, length)
    else:
        header = struct.pack("!BBQ", 0x81, 127, length)
    return header + payload


async def read_ws_frame(reader: asyncio.StreamReader) -> Optional[str]:
    try:
        b1, b2 = await reader.readexactly(2)
    except asyncio.IncompleteReadError:
        return None
    opcode = b1 & 0x0F
    if opcode == 0x8:  # Close frame
        return None
    masked = (b2 & 0x80) != 0
    length = b2 & 0x7F
    if length == 126:
        (length,) = struct.unpack("!H", await reader.readexactly(2))
    elif length == 127:
        (length,) = struct.unpack("!Q", await reader.readexactly(8))

    mask_key = await reader.readexactly(4) if masked else b""
    data = bytearray(await reader.readexactly(length))
    if masked:
        for i in range(length):
            data[i] ^= mask_key[i % 4]
    if opcode == 0x9:  # Ping
        return "__PING__"
    return data.decode("utf-8", errors="replace")


def process_bridge_packet(raw_json: str, workspace_dir: Path) -> Dict[str, Any]:
    workspace_dir.mkdir(parents=True, exist_ok=True)
    try:
        pkt = json.loads(raw_json)
    except json.JSONDecodeError:
        return {"type": "error", "payload": "Invalid JSON packet"}

    kind = str(pkt.get("type", "message")).strip()
    payload = str(pkt.get("payload", ""))

    if kind == "clipboard_sync":
        clip_file = workspace_dir / "mobile_clipboard_latest.txt"
        clip_file.write_text(payload, encoding="utf-8")
        return {
            "type": "clipboard_ack",
            "payload": f"Synced {len(payload)} chars to {clip_file.name}",
            "timestampMs": int(time.time() * 1000),
        }

    if kind == "command":
        cmd_log = workspace_dir / "mobile_commands.jsonl"
        with cmd_log.open("a", encoding="utf-8") as fh:
            fh.write(json.dumps({"command": payload, "ts": int(time.time())}) + "\n")
        return {
            "type": "command_ack",
            "payload": f"Received command on PC: {payload}",
            "timestampMs": int(time.time() * 1000),
        }

    return {
        "type": "ack",
        "payload": f"PC Bridge online ({kind})",
        "timestampMs": int(time.time() * 1000),
    }


async def handle_client(
    reader: asyncio.StreamReader,
    writer: asyncio.StreamWriter,
    workspace_dir: Path,
    on_packet: Optional[Callable[[Dict[str, Any]], None]] = None,
) -> None:
    try:
        raw_req = await reader.readuntil(b"\r\n\r\n")
        headers: Dict[str, str] = {}
        for line in raw_req.decode("utf-8", errors="ignore").split("\r\n")[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                headers[k.strip().lower()] = v.strip()

        ws_key = headers.get("sec-websocket-key")
        if not ws_key:
            writer.write(b"HTTP/1.1 400 Bad Request\r\n\r\nMissing Sec-WebSocket-Key")
            await writer.drain()
            return

        accept = compute_ws_accept(ws_key)
        handshake = (
            "HTTP/1.1 101 Switching Protocols\r\n"
            "Upgrade: websocket\r\n"
            "Connection: Upgrade\r\n"
            f"Sec-WebSocket-Accept: {accept}\r\n\r\n"
        )
        writer.write(handshake.encode("ascii"))
        await writer.drain()

        while True:
            msg = await read_ws_frame(reader)
            if msg is None:
                break
            if msg == "__PING__":
                continue
            reply = process_bridge_packet(msg, workspace_dir)
            if on_packet is not None:
                on_packet(reply)
            writer.write(encode_ws_text_frame(json.dumps(reply)))
            await writer.drain()
    except Exception:
        pass
    finally:
        writer.close()
        try:
            await writer.wait_closed()
        except Exception:
            pass


async def serve_bridge(host: str = "127.0.0.1", port: int = 8765, workspace: str = "workspace/mobile_sync") -> None:
    ws_dir = Path(workspace)
    server = await asyncio.start_server(
        lambda r, w: handle_client(r, w, ws_dir),
        host,
        port,
    )
    print(f"JARVIS Mobile WebSocket Bridge listening on ws://{host}:{port}")
    async with server:
        await server.serve_forever()


def main() -> None:
    parser = argparse.ArgumentParser(description="JARVIS Android Wi-Fi Sync Bridge")
    parser.add_argument("--host", default="127.0.0.1", help="Bind address (use 0.0.0.0 for phone on same Wi-Fi)")
    parser.add_argument("--port", type=int, default=8765, help="WebSocket port")
    parser.add_argument("--workspace", default="workspace/mobile_sync", help="Folder for synced clipboard & logs")
    args = parser.parse_args()
    asyncio.run(serve_bridge(host=args.host, port=args.port, workspace=args.workspace))


if __name__ == "__main__":
    main()
