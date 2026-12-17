#!/usr/bin/env python3
"""
clipSYNC PC Background Auto-Sync Daemon (v3.3.7)
True Ctrl+C <-> Android Gboard sync with Wi-Fi Direct LAN TCP (0 SQL, ~5ms)
+ Supabase Realtime Cloud fallback + AES-256-GCM E2E encryption.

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
import socket
import struct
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

UDP_PORT = 48912
TCP_PORT = 48913
MAX_TCP_BYTES = 16_000_000
PEER_TTL_SEC = 300.0
DEDUP_TTL_SEC = 150.0

last_hash = ""
last_ts = 0.0
cached_key = None
lan_peers: dict[str, dict] = {}
online_peers: dict[str, dict] = {}
processed_hashes: dict[str, float] = {}


def load_config():
    if CONFIG_FILE.exists():
        return json.loads(CONFIG_FILE.read_text(encoding="utf-8"))
    raw = input("Paste Pairing code (CLIPSYNC_PAIR:... or clipsync://...) from Android app: ").strip()
    clean = raw.removeprefix("CLIPSYNC_PAIR:").removeprefix("clipsync://").strip()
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


def get_local_ip() -> str:
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("8.8.8.8", 80))
            return s.getsockname()[0]
    except Exception:
        return ""


def mark_hash_processed(clip_hash: str) -> bool:
    if not clip_hash:
        return True
    now = time.time()
    prev = processed_hashes.get(clip_hash)
    if prev is not None and (now - prev) < DEDUP_TTL_SEC:
        return False
    processed_hashes[clip_hash] = now
    if len(processed_hashes) > 120:
        cutoff = now - DEDUP_TTL_SEC
        for k in [k for k, v in processed_hashes.items() if v < cutoff]:
            processed_hashes.pop(k, None)
    return True


def prune_stale_peers():
    now = time.time()
    for pid in [k for k, v in lan_peers.items() if (now - v["last_seen"]) > PEER_TTL_SEC]:
        lan_peers.pop(pid, None)


def send_direct_lan_sync(cfg: dict, enc_payload: str, clip_hash: str) -> set[str]:
    prune_stale_peers()
    if not lan_peers:
        return set()
    frame = json.dumps(
        {
            "room_id": cfg["r"],
            "sender_id": DEVICE_ID,
            "sender_name": DEVICE_NAME,
            "sender_role": cfg["role"],
            "payload": enc_payload,
            "clip_hash": clip_hash,
        },
        separators=(",", ":"),
    ).encode("utf-8")
    if len(frame) > MAX_TCP_BYTES:
        return set()
    packet = struct.pack(">I", len(frame)) + frame
    delivered_ids: set[str] = set()
    for pid, peer in list(lan_peers.items()):
        try:
            with socket.create_connection((peer["ip"], peer["tcp_port"]), timeout=1.2) as sock:
                sock.settimeout(8.0)
                sock.sendall(packet)
                ack = sock.recv(1)
                if ack == b"\x01":
                    delivered_ids.add(pid)
        except Exception:
            lan_peers.pop(pid, None)
    return delivered_ids


def push_clip_sync(cfg: dict, text: str) -> str:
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
    clip_hash = sha256_hex(text)

    # 1. Try LAN Direct TCP first (0 SQL, ~5ms on same Wi-Fi)
    delivered_ids = send_direct_lan_sync(cfg, enc_payload, clip_hash)
    remote_online = [pid for pid in list(online_peers.keys()) if pid != DEVICE_ID]
    needs_cloud = (len(delivered_ids) == 0) or any(pid not in delivered_ids for pid in remote_online)
    if not needs_cloud:
        return f"LAN ({len(delivered_ids)} peer)"

    # 2. Cloud fallback (or hybrid delivery for Cloud-only peers)
    body = json.dumps({
        "room_id": cfg["r"],
        "sender_id": DEVICE_ID,
        "sender_role": cfg["role"],
        "payload": enc_payload,
        "clip_hash": clip_hash,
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
        return f"LAN ({len(delivered_ids)}) + Cloud HTTP {resp.status}" if delivered_ids else f"Cloud HTTP {resp.status}"


async def wipe_later(expected: str, sec: int):
    await asyncio.sleep(sec)
    try:
        if (pyperclip.paste() or "") == expected:
            pyperclip.copy("")
            print("[GHOST] Wiped clipboard after timer.")
    except Exception:
        pass


def handle_incoming_encrypted(cfg: dict, sender_id: str, sender_role: str, enc_payload: str, clip_hash: str, via: str):
    global last_hash, last_ts
    if not sender_id or sender_id == DEVICE_ID or not enc_payload:
        return
    if not mark_hash_processed(clip_hash):
        return
    plain = decrypt_text(enc_payload, cfg["s"], cfg["r"])
    if not plain:
        return
    env = decode_envelope(plain)
    if env.get("target") and env["target"] != DEVICE_ID:
        return
    if env.get("type") in ("cmd_ring", "cmd_snap", "cmd_pull_clip", "cmd_type_text", "note"):
        return
    if env.get("type") == "image":
        print(f"[RECEIVED via {via}] Image clip (open clipSYNC-web.html to view/download)")
        return
    body = str(env.get("body", ""))
    if not body.strip():
        return
    last_hash = sha256_hex(body.strip())
    last_ts = time.time()
    pyperclip.copy(body)
    sender = env.get("senderName") or sender_role
    print(f"[COPIED <- {sender} via {via}] {body.replace(chr(10), ' ')[:60]}")
    if int(env.get("ghostSec", 0) or 0) > 0:
        asyncio.create_task(wipe_later(body, int(env["ghostSec"])))


async def run_lan_udp(cfg: dict):
    loop = asyncio.get_running_loop()

    class UdpProtocol(asyncio.DatagramProtocol):
        def __init__(self):
            self.transport = None

        def connection_made(self, transport):
            self.transport = transport

        def datagram_received(self, data, addr):
            try:
                obj = json.loads(data.decode("utf-8"))
                if obj.get("room_id") != cfg["r"]:
                    return
                sender_id = obj.get("sender_id", "")
                if not sender_id or sender_id == DEVICE_ID:
                    return
                kind = obj.get("k", "clip")
                if kind in ("hello", "hello_ack"):
                    ip = addr[0]
                    tcp_port = int(obj.get("tcp_port", TCP_PORT))
                    name = obj.get("name", sender_id)
                    role = obj.get("role", "SECONDARY")
                    is_new = sender_id not in lan_peers
                    lan_peers[sender_id] = {
                        "name": name,
                        "role": role,
                        "ip": ip,
                        "tcp_port": tcp_port,
                        "last_seen": time.time(),
                    }
                    if is_new:
                        print(f"[LAN PEER] Discovered {name} ({ip}:{tcp_port})")
                    if kind == "hello" and self.transport:
                        reply = json.dumps({
                            "k": "hello_ack",
                            "room_id": cfg["r"],
                            "sender_id": DEVICE_ID,
                            "name": DEVICE_NAME,
                            "role": cfg["role"],
                            "tcp_port": TCP_PORT,
                        }).encode("utf-8")
                        self.transport.sendto(reply, (ip, UDP_PORT))
                else:
                    handle_incoming_encrypted(
                        cfg,
                        sender_id,
                        obj.get("sender_role", "SECONDARY"),
                        obj.get("payload", ""),
                        obj.get("clip_hash", ""),
                        "LAN-UDP",
                    )
            except Exception:
                pass

    try:
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        sock.bind(("", UDP_PORT))
        transport, _ = await loop.create_datagram_endpoint(UdpProtocol, sock=sock)
        beacon = json.dumps({
            "k": "hello",
            "room_id": cfg["r"],
            "sender_id": DEVICE_ID,
            "name": DEVICE_NAME,
            "role": cfg["role"],
            "tcp_port": TCP_PORT,
        }).encode("utf-8")
        print(f"[LAN] Listening UDP {UDP_PORT} + TCP {TCP_PORT} ({get_local_ip() or 'local'})")
        try:
            while True:
                prune_stale_peers()
                try:
                    transport.sendto(beacon, ("255.255.255.255", UDP_PORT))
                except Exception:
                    pass
                await asyncio.sleep(20)
        finally:
            transport.close()
    except Exception as e:
        print(f"[LAN UDP disabled] {e}")


async def run_lan_tcp_server(cfg: dict):
    async def on_client(reader: asyncio.StreamReader, writer: asyncio.StreamWriter):
        try:
            hdr = await asyncio.wait_for(reader.readexactly(4), timeout=8.0)
            length = struct.unpack(">I", hdr)[0]
            if length <= 0 or length > MAX_TCP_BYTES:
                return
            raw = await asyncio.wait_for(reader.readexactly(length), timeout=10.0)
            obj = json.loads(raw.decode("utf-8"))
            if obj.get("room_id") != cfg["r"]:
                return
            sender_id = obj.get("sender_id", "")
            peer_ip = (writer.get_extra_info("peername") or ("", 0))[0]
            if sender_id and sender_id != DEVICE_ID and peer_ip:
                lan_peers[sender_id] = {
                    "name": obj.get("sender_name", lan_peers.get(sender_id, {}).get("name", sender_id)),
                    "role": obj.get("sender_role", "SECONDARY"),
                    "ip": peer_ip,
                    "tcp_port": TCP_PORT,
                    "last_seen": time.time(),
                }
            writer.write(b"\x01")
            await writer.drain()
            handle_incoming_encrypted(
                cfg,
                sender_id,
                obj.get("sender_role", "SECONDARY"),
                obj.get("payload", ""),
                obj.get("clip_hash", ""),
                "LAN-TCP",
            )
        except Exception:
            pass
        finally:
            try:
                writer.close()
                await writer.wait_closed()
            except Exception:
                pass

    try:
        server = await asyncio.start_server(on_client, "0.0.0.0", TCP_PORT, reuse_address=True)
        async with server:
            await server.serve_forever()
    except Exception as e:
        print(f"[LAN TCP disabled] {e}")


async def watch_clipboard(cfg: dict):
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
            via = await asyncio.to_thread(push_clip_sync, cfg, text)
            preview = text.replace("\n", " ")[:60]
            print(f"[SENT via {via}] {preview}")
        except Exception as e:
            print(f"[Send error] {e}")


async def listen_realtime(cfg: dict):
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
                                my_ip = get_local_ip()
                                pres = {"device_id": DEVICE_ID, "name": DEVICE_NAME, "role": cfg["role"]}
                                if my_ip:
                                    pres["lan_ip"] = my_ip
                                await ws.send(json.dumps({
                                    "topic": topic,
                                    "event": "presence",
                                    "ref": str(ref),
                                    "payload": {"type": "presence", "event": "track", "payload": pres},
                                }))
                                ref += 1
                        elif ev == "presence_state":
                            online_peers.clear()
                            for k, v in (msg.get("payload") or {}).items():
                                metas = (v or {}).get("metas") or []
                                if metas and isinstance(metas[0], dict):
                                    m = metas[0]
                                    pid = m.get("device_id") or k
                                    if pid and pid != DEVICE_ID:
                                        online_peers[pid] = m
                                        lip = (m.get("lan_ip") or "").strip()
                                        if lip:
                                            lan_peers[pid] = {
                                                "name": m.get("name", pid),
                                                "role": m.get("role", "SECONDARY"),
                                                "ip": lip,
                                                "tcp_port": TCP_PORT,
                                                "last_seen": time.time(),
                                            }
                        elif ev == "presence_diff":
                            p_diff = msg.get("payload") or {}
                            for k in (p_diff.get("leaves") or {}).keys():
                                online_peers.pop(k, None)
                            for k, v in (p_diff.get("joins") or {}).items():
                                metas = (v or {}).get("metas") or []
                                if metas and isinstance(metas[0], dict):
                                    m = metas[0]
                                    pid = m.get("device_id") or k
                                    if pid and pid != DEVICE_ID:
                                        online_peers[pid] = m
                                        lip = (m.get("lan_ip") or "").strip()
                                        if lip:
                                            lan_peers[pid] = {
                                                "name": m.get("name", pid),
                                                "role": m.get("role", "SECONDARY"),
                                                "ip": lip,
                                                "tcp_port": TCP_PORT,
                                                "last_seen": time.time(),
                                            }
                        elif ev in ("postgres_changes", "INSERT"):
                            payload = msg.get("payload") or {}
                            rec = (payload.get("data") or {}).get("record") or payload.get("record")
                            if not rec:
                                continue
                            handle_incoming_encrypted(
                                cfg,
                                rec.get("sender_id", ""),
                                rec.get("sender_role", "SECONDARY"),
                                rec.get("payload", ""),
                                rec.get("clip_hash", ""),
                                "Cloud",
                            )
                finally:
                    hb_task.cancel()
        except Exception as e:
            print(f"[Reconnecting in 3s] {e}")
            await asyncio.sleep(3)


async def main():
    cfg = load_config()
    await asyncio.gather(
        watch_clipboard(cfg),
        listen_realtime(cfg),
        run_lan_udp(cfg),
        run_lan_tcp_server(cfg),
    )


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        print("\nStopped.")
