"""Resident OmniVoice sidecar + tiny HTTP bridge for the WeChat AI app.

Why this exists: VoiceStudio's own /generate path reloads the model for every
request (~35-100 s per sentence). Chat needs 2-5 s, so this keeps the engine's
own sidecar process alive and speaks its length-prefixed JSON protocol directly.

    python wx-voice-warm.py [--port 3910]

Endpoints: GET /health, GET|POST /say (text -> audio/wav), GET /app.apk
"""

from __future__ import annotations

import argparse
import base64
import io
import json
import os
import queue
import struct
import subprocess
import sys
import threading
import time
import uuid
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib import parse

ROOT = Path(__file__).resolve().parent
REF_WAV = Path(os.environ.get("WX_REF_WAV") or (ROOT / "refs" / "xiamo_A.wav"))
REF_TXT = Path(os.environ.get("WX_REF_TXT") or (ROOT / "refs" / "xiamo_A.txt"))
CACHE = ROOT / "wx-voice-cache"
LOG = ROOT / "wx-voice-warm.log"
BACKEND = ROOT / "data" / "runtime" / "project" / "backend"
PYTHON = ROOT / "data" / "runtime" / "project" / ".venv" / "Scripts" / "python.exe"
SIDECAR = BACKEND / "engines" / "omnivoice_subprocess" / "main.py"


def log(msg: str) -> None:
    line = f"[{time.strftime('%H:%M:%S')}] {msg}"
    print(line, flush=True)
    try:
        with LOG.open("a", encoding="utf-8") as fh:
            fh.write(line + "\n")
    except OSError:
        pass


class Sidecar:
    """One long-lived OmniVoice process; synthesize() is serialised by a lock."""

    def __init__(self) -> None:
        self.proc: subprocess.Popen | None = None
        self.lock = threading.Lock()
        self.frames: queue.Queue = queue.Queue()
        self.ready = threading.Event()

    def start(self) -> None:
        env = dict(os.environ)
        env["PYTHONPATH"] = str(BACKEND)
        env["PYTHONUTF8"] = "1"
        base = str(ROOT / "data" / "models")
        env.setdefault("HF_HOME", base)
        env.setdefault("HF_HUB_CACHE", base)
        env.setdefault("OMNIVOICE_CACHE_DIR", base)
        env.setdefault("OMNIVOICE_TOKENIZER_FALLBACK_ACCEPTED", "1")
        log(f"spawning sidecar: {PYTHON} {SIDECAR}")
        self.proc = subprocess.Popen(
            [str(PYTHON), str(SIDECAR)],
            cwd=str(BACKEND),
            env=env,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
        )
        threading.Thread(target=self._read_stdout, daemon=True).start()
        threading.Thread(target=self._read_stderr, daemon=True).start()

    def _read_stdout(self) -> None:
        out = self.proc.stdout if self.proc else None
        while out:
            head = out.read(4)
            if not head or len(head) < 4:
                break
            (n,) = struct.unpack(">I", head)
            body = out.read(n)
            if not body:
                break
            try:
                self.frames.put(json.loads(body.decode("utf-8")))
            except Exception:  # noqa: BLE001
                pass

    def _read_stderr(self) -> None:
        err = self.proc.stderr if self.proc else None
        while err:
            line = err.readline()
            if not line:
                break
            text = line.decode("utf-8", "replace").rstrip()
            if text:
                log(f"sidecar: {text}")

    def _send(self, payload: dict) -> None:
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        assert self.proc and self.proc.stdin
        self.proc.stdin.write(struct.pack(">I", len(data)) + data)
        self.proc.stdin.flush()

    def wait_ready(self, timeout: float = 90) -> bool:
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                msg = self.frames.get(timeout=1)
            except queue.Empty:
                continue
            if msg.get("op") == "ready":
                log(f"sidecar ready: {msg}")
                self.ready.set()
                return True
        return False

    def synthesize(self, text: str, timeout: float = 90) -> bytes:
        with self.lock:
            if self.proc is None or self.proc.poll() is not None:
                self.start()
                self.wait_ready()
            ref_text = ""
            if REF_TXT.exists():
                ref_text = REF_TXT.read_text(encoding="utf-8").lstrip("\ufeff").strip()
            self._send(
                {
                    "op": "synthesize",
                    "text": text,
                    "language": "zh",
                    "ref_audio": str(REF_WAV) if REF_WAV.exists() else "",
                    "ref_text": ref_text,
                    "num_step": 16,
                    "guidance_scale": 2.0,
                    "speed": float(os.environ.get("WX_SPEED", "1.1")),
                }
            )
            deadline = time.time() + timeout
            while time.time() < deadline:
                try:
                    msg = self.frames.get(timeout=2)
                except queue.Empty:
                    continue
                op = msg.get("op")
                if op == "audio":
                    pcm = base64.b64decode(msg["audio_pcm_b64"])
                    rate = int(msg.get("sample_rate") or 24000)
                    buf = io.BytesIO()
                    with wave.open(buf, "wb") as wf:
                        wf.setnchannels(1)
                        wf.setsampwidth(2)
                        wf.setframerate(rate)
                        wf.writeframes(pcm)
                    return buf.getvalue()
                if op in ("error", "failed"):
                    raise RuntimeError(str(msg.get("message") or msg))
            raise TimeoutError("sidecar timed out")


SIDECAR_CLIENT = Sidecar()


def _audio_seconds(audio: bytes) -> float:
    try:
        with wave.open(io.BytesIO(audio), "rb") as wf:
            return wf.getnframes() / float(wf.getframerate() or 24000)
    except Exception:  # noqa: BLE001
        return 0.0


def synth(text: str) -> bytes:
    CACHE.mkdir(exist_ok=True)
    key = uuid.uuid5(uuid.NAMESPACE_URL, text).hex[:24]
    cached = CACHE / f"{key}.wav"
    if cached.exists() and cached.stat().st_size > 2000:
        log(f"cache hit {key}")
        return cached.read_bytes()
    # One immediate retry: the sidecar occasionally fails a take (GPU hiccup,
    # empty waveform); a second attempt usually renders fine.
    last: Exception | None = None
    for attempt in (1, 2):
        t0 = time.time()
        try:
            audio = SIDECAR_CLIENT.synthesize(text)
            seconds = _audio_seconds(audio)
            if seconds < 0.4:
                raise RuntimeError(f"audio too short ({seconds:.2f}s)")
            cached.write_bytes(audio)
            log(f"synth {len(text)} chars -> {len(audio) // 1024}KB, {seconds:.2f}s audio in {time.time() - t0:.1f}s (attempt {attempt})")
            return audio
        except Exception as exc:  # noqa: BLE001
            last = exc
            log(f"synth attempt {attempt} failed after {time.time() - t0:.1f}s: {exc}")
            if attempt == 1:
                time.sleep(0.3)
    assert last is not None
    raise last


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        log("%s %s" % (self.address_string(), fmt % args))

    def _send(self, code: int, body: bytes, ctype: str) -> None:
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self) -> None:
        parsed = parse.urlparse(self.path)
        if parsed.path == "/health":
            self._send(200, json.dumps({"ok": True, "warm": SIDECAR_CLIENT.ready.is_set()}).encode(), "application/json")
            return
        if parsed.path == "/say":
            self._say(parse.parse_qs(parsed.query).get("text", [""])[0])
            return
        if parsed.path in ("/app.apk", "/apk"):
            apks = sorted(ROOT.glob("微信AI-*.apk"), key=lambda p: p.stat().st_mtime)
            if not apks:
                self._send(404, b"no apk", "text/plain")
                return
            self._send(200, apks[-1].read_bytes(), "application/vnd.android.package-archive")
            return
        self._send(404, b"not found", "text/plain")

    def do_POST(self) -> None:
        n = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(n) if n else b""
        text = ""
        if "json" in (self.headers.get("Content-Type") or "").lower():
            try:
                text = str(json.loads(raw.decode("utf-8")).get("text", ""))
            except Exception:
                text = ""
        else:
            text = raw.decode("utf-8", "replace")
        self._say(text)

    def _say(self, text: str) -> None:
        text = (text or "").strip()
        if not text:
            self._send(400, b"empty text", "text/plain")
            return
        try:
            audio = synth(text)
        except Exception as exc:  # noqa: BLE001
            log(f"synth failed: {exc}")
            self._send(500, str(exc).encode(), "text/plain")
            return
        self._send(200, audio, "audio/wav")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=3910)
    ap.add_argument("--host", default="0.0.0.0")
    args = ap.parse_args()
    SIDECAR_CLIENT.start()
    ok = SIDECAR_CLIENT.wait_ready(timeout=180)
    log(f"sidecar ready={ok}, http on {args.host}:{args.port}")
    ThreadingHTTPServer((args.host, args.port), Handler).serve_forever()


if __name__ == "__main__":
    sys.exit(main())