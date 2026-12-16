#!/usr/bin/env python3
"""
clipSYNC PC Background Auto-Sync Daemon (v2.0)
True Ctrl+C <-> Android Gboard sync with AES-256-GCM E2E encryption.

Install once:
    pip install websockets cryptography pyperclip

Run:
    python clipsync_pc.py
"""

import asyncio
import base64
import hashlib
import json
import os
import platform
import time
import urllib.parse
import urllib.request
from pathlib import Path

import pyperclip
import websockets
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC

CONFIG_FILE = Path.home() / ".clipsync_pc.json"
DEVICE_ID = f"PC_{platform.node() or 'HOST'}_{os.urandom(3).hex()}"
DEVICE_NAME = f"PC ({platform.node() or platform.system()})"

last_hash = ""
last_ts = 0.0
cached_key = None


def load_config():
    if CONFIG_FILE.exists():
        return json.loads(CONFIG_FILE.read_text(encoding="utf-8"))
    raw = input("Paste clipsync:// pairing code from Android app: ").strip()
    clean = raw.removeprefix("clipsync://")
    cfg = json.loads(base64.b64decode(clean).decode("utf-8"))
    role = input("Role for this PC [SECONDARY/PRIMARY] (default SECONDARY): ").strip().upper() or "SECONDARY"
    cfg["role"] = role if role in ("PRIMARY", "SECONDARY") else "SECONDARY"
    CONFIG_FILE.write_text(json.dumps(cfg, indent=2), encoding="utf-8")
    print(f"Saved config to {CONFIG_FILE}")
    return cfg


def get_key(secret: str, room_id: str) -> bytes:
    global cached_key
    if cached_key is not None:
        return cached_key
    kdf = PBKDF2HMAC(
        algorithm=hashes.SHA256(),
        length=32,
        salt=f"clipSYNC:{room_id}".encode("utf-8"),
        iterations=10_000,
    )
    cached_key = kdf.derive(secret.encode("utf-8"))
    return cached_key


def encrypt_text(plain: str, secret: str, room_id: str) -> str:
    key = get_key(secret, room_id)
    iv = os.urandom(12)
    ct = AESGCM(key).encrypt(iv, plain.encode("utf-8"), None)
    return base64.b64encode(iv + ct).decode("ascii")


def decrypt_text(b64: str, secret: str, room_id: str):
    try:
        raw = base64.b64decode(b64)
        iv, ct = raw[:12], raw[12:]
        key = get_key(secret, room_id)
        return AESGCM(key).decrypt(iv, ct, None).decode("utf-8")
    except Exception:
        return None


def sha256_hex(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def decode_envelope(plain: str) -> dict:
    trimmed = plain.strip()
    if trimmed.startswith("{") and trimmed.endswith("}"):
        try:
            obj = json.loads(trimmed)
            if isinstance(obj, dict) and obj.get("v") == 2 and "body" in obj:
                return obj
        except Exception:
            pass
    return {"v": 2, "type": "text", "body": plain, "ghostSec": 0}


def push_clip_sync(cfg, text: str):
    env = json.dumps(
        {
            "v": 2,
            "type": "text",
            "body": text,
            "senderName": DEVICE_NAME,
        },
        separators=(",", ":"),
    )
    enc_payload = encrypt_text(env, cfg["s"], cfg["r"])
    body = json.dumps({
        "room_id": cfg["r"],
        "sender_id": DEVICE_ID,
        "sender_role": cfg["role"],
        "payload": enc_payload,
        "clip_hash": sha256_hex(text),
    }).encode("utf-8")
    url = cfg["u"].rstrip("/") + "/rest/v1/clips"
    headers = {
        "apikey": cfg["k"],
        "Content-Type": "application/json",
        "Prefer": "return=minimal",
    }
    if cfg["k"].startswith("eyJ"):
        headers["Authorization"] = f"Bearer {cfg['k']}"
    req = urllib.request.Request(url, data=body, headers=headers, method="POST")
    with urllib.request.urlopen(req, timeout=10) as resp:
        return resp.status


async def watch_clipboard(cfg):
    global last_hash, last_ts
    try:
        initial = (pyperclip.paste() or "").strip()
        if initial:
            last_hash = sha256_hex(initial)
    except Exception:
        pass

    while True:
        await asyncio.sleep(0.45)
        try:
            text = (pyperclip.paste() or "").strip()
            if not text:
                continue
            h = sha256_hex(text)
            if h == last_hash:
                continue
            last_hash = h
            last_ts = time.time()
            await asyncio.to_thread(push_clip_sync, cfg, text)
            preview = text.replace("\n", " ")[:60]
            print(f"[SENT -> Phone] {preview}")
        except Exception as e:
            print(f"[Send error] {e}")


async def wipe_later(expected: str, sec: int):
    await asyncio.sleep(sec)
    try:
        if (pyperclip.paste() or "") == expected:
            pyperclip.copy("")
            print("[GHOST] Wiped clipboard after timer.")
    except Exception:
        pass


async def listen_realtime(cfg):
    global last_hash, last_ts
    host = cfg["u"].rstrip("/").removeprefix("https://").removeprefix("http://")
    ws_url = f"wss://{host}/realtime/v1/websocket?apikey={urllib.parse.quote(cfg['k'])}&vsn=1.0.0"
    topic = f"realtime:room_{cfg['r']}"
    ref = 1

    while True:
        try:
            async with websockets.connect(ws_url, ping_interval=25) as ws:
                join_payload = {
                    "config": {
                        "broadcast": {"self": False},
                        "presence": {"key": DEVICE_ID},
                        "postgres_changes": [{
                            "event": "INSERT",
                            "schema": "public",
                            "table": "clips",
                            "filter": f"room_id=eq.{cfg['r']}",
                        }],
                    }
                }
                if cfg["k"].startswith("eyJ"):
                    join_payload["access_token"] = cfg["k"]
                join_ref = str(ref)
                ref += 1
                await ws.send(json.dumps({"topic": topic, "event": "phx_join", "ref": join_ref, "payload": join_payload}))
                print(f"[CONNECTED] {DEVICE_NAME} ({cfg['role']}) -> Room {cfg['r']}")

                async def heartbeat():
                    nonlocal ref
                    while True:
                        await asyncio.sleep(25)
                        await ws.send(json.dumps({"topic": "phoenix", "event": "heartbeat", "payload": {}, "ref": str(ref)}))
                        ref += 1

                hb_task = asyncio.create_task(heartbeat())
                try:
                    async for raw_msg in ws:
                        msg = json.loads(raw_msg)
                        ev = msg.get("event")
                        if ev == "phx_reply" and str(msg.get("ref")) == join_ref:
                            if (msg.get("payload") or {}).get("status") == "ok":
                                await ws.send(json.dumps({
                                    "topic": topic,
                                    "event": "presence",
                                    "ref": str(ref),
                                    "payload": {
                                        "type": "presence",
                                        "event": "track",
                                        "payload": {"device_id": DEVICE_ID, "name": DEVICE_NAME, "role": cfg["role"]},
                                    },
                                }))
                                ref += 1
                        elif ev in ("postgres_changes", "INSERT"):
                            payload = msg.get("payload") or {}
                            rec = (payload.get("data") or {}).get("record") or payload.get("record")
                            if not rec or rec.get("sender_id") == DEVICE_ID:
                                continue
                            plain = decrypt_text(rec.get("payload", ""), cfg["s"], cfg["r"])
                            if not plain:
                                continue
                            env = decode_envelope(plain)
                            if env.get("target") and env["target"] != DEVICE_ID:
                                continue
                            if env.get("type") in ("cmd_ring", "cmd_snap", "note"):
                                continue
                            if env.get("type") == "image":
                                print("[RECEIVED] Image clip (open clipSYNC-web.html to view/download)")
                                continue
                            body = str(env.get("body", ""))
                            if not body.strip():
                                continue
                            last_hash = sha256_hex(body.strip())
                            last_ts = time.time()
                            pyperclip.copy(body)
                            sender = env.get("senderName") or rec.get("sender_role")
                            print(f"[COPIED <- {sender}] {body.replace(chr(10), ' ')[:60]}")
                            if int(env.get("ghostSec", 0) or 0) > 0:
                                asyncio.create_task(wipe_later(body, int(env["ghostSec"])))
                finally:
                    hb_task.cancel()
        except Exception as e:
            print(f"[Reconnecting in 3s] {e}")
            await asyncio.sleep(3)


async def main():
    cfg = load_config()
    await asyncio.gather(watch_clipboard(cfg), listen_realtime(cfg))


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        print("\nStopped.")
