#!/usr/bin/env python3
import http.server
import json
import mimetypes
import os
import subprocess
import sys
import tempfile
import threading
import time
from collections import defaultdict

PORT = int(os.environ.get("PORT", "8765"))
ROOT = os.path.dirname(os.path.abspath(__file__))
WHISPER_BIN = os.environ.get("WHISPER_BIN", "/opt/fluentflow-stt/whisper-cli")
WHISPER_MODEL = os.environ.get("WHISPER_MODEL", "/opt/fluentflow-stt/models/ggml-small.en-q5_1.bin")
WHISPER_THREADS = os.environ.get("WHISPER_THREADS", "3")  # Cap CPU usage so VPS stays responsive
MAX_AUDIO_BYTES = 10 * 1024 * 1024  # 10 MB max clip (~5 minutes 16kHz PCM16)
RATE_LIMIT_MAX = 40  # generous per-IP requests per minute
RATE_LIMIT_WINDOW = 60.0

mimetypes.add_type("application/vnd.android.package-archive", ".apk")

_concurrency_sem = threading.Semaphore(2)
_rate_lock = threading.Lock()
_rate_buckets = defaultdict(list)


def _check_rate_limit(client_ip: str) -> bool:
    now = time.monotonic()
    with _rate_lock:
        hits = [t for t in _rate_buckets[client_ip] if now - t < RATE_LIMIT_WINDOW]
        if len(hits) >= RATE_LIMIT_MAX:
            _rate_buckets[client_ip] = hits
            return False
        hits.append(now)
        _rate_buckets[client_ip] = hits
        return True


def _run_zero_retention_whisper(wav_bytes: bytes, language: str = "en") -> str:
    tmp_dir = "/dev/shm" if os.path.isdir("/dev/shm") and os.access("/dev/shm", os.W_OK) else None
    tmp_path = None
    try:
        with tempfile.NamedTemporaryFile(dir=tmp_dir, suffix=".wav", delete=False) as tf:
            tf.write(wav_bytes)
            tmp_path = tf.name

        lang_flag = "en" if not language or language.startswith("en") or language == "auto" else language[:2]
        cmd = [
            "nice", "-n", "10",
            WHISPER_BIN,
            "-m", WHISPER_MODEL,
            "-f", tmp_path,
            "-t", WHISPER_THREADS,
            "-l", lang_flag,
            "-nt",  # no timestamps
            "-np",  # no prints/logs
            "--no-fallback",
        ]
        # Set LD_LIBRARY_PATH to find ggml/whisper shared libs alongside build dir if needed
        env = os.environ.copy()
        extra_lib = "/tmp/whisper-host-build/bin"
        if os.path.isdir(extra_lib):
            env["LD_LIBRARY_PATH"] = f"{extra_lib}:{env.get('LD_LIBRARY_PATH', '')}".strip(":")

        proc = subprocess.run(
            cmd,
            stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,
            timeout=45,
            env=env,
        )
        return proc.stdout.decode("utf-8", errors="ignore").strip()
    finally:
        # Zero retention: always wipe temporary audio immediately.
        if tmp_path and os.path.exists(tmp_path):
            try:
                os.unlink(tmp_path)
            except OSError:
                pass


class FluentFlowHandler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=ROOT, **kwargs)

    def _send_json(self, code: int, payload: dict):
        data = json.dumps(payload).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path.split("?", 1)[0] == "/api/health":
            ready = os.path.isfile(WHISPER_BIN) and os.path.isfile(WHISPER_MODEL)
            self._send_json(200, {
                "ok": ready,
                "engine": "vps-whisper-small.en-q5_1",
                "retention": "zero",
                "threads": int(WHISPER_THREADS),
            })
            return
        super().do_GET()

    def do_POST(self):
        if self.path.split("?", 1)[0] != "/api/transcribe":
            self._send_json(404, {"error": "Not found"})
            return

        client_ip = self.headers.get("CF-Connecting-IP") or self.client_address[0]
        if not _check_rate_limit(client_ip):
            self._send_json(429, {"error": "Too many requests. Please wait a moment."})
            return

        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            self._send_json(400, {"error": "Invalid Content-Length"})
            return

        if length < 1600 or length > MAX_AUDIO_BYTES:
            self._send_json(400, {"error": "Audio size out of bounds"})
            return

        if not _concurrency_sem.acquire(timeout=12):
            self._send_json(503, {"error": "Server busy, try again shortly."})
            return

        try:
            wav_bytes = self.rfile.read(length)
            lang = self.headers.get("X-Language", "en").strip().lower()
            t0 = time.monotonic()
            text = _run_zero_retention_whisper(wav_bytes, lang)
            ms = int((time.monotonic() - t0) * 1000)
            self._send_json(200, {
                "text": text,
                "engine": "vps-whisper-small.en",
                "latency_ms": ms,
                "retention": "zero",
            })
        except subprocess.TimeoutExpired:
            self._send_json(504, {"error": "Transcription timed out"})
        except Exception:
            self._send_json(500, {"error": "Transcription failed"})
        finally:
            _concurrency_sem.release()

    def end_headers(self):
        if self.path.lower().endswith(".apk"):
            filename = os.path.basename(self.path.split("?", 1)[0])
            self.send_header("Content-Disposition", f'attachment; filename="{filename}"')
            self.send_header("Cache-Control", "public, max-age=300")
        elif not self.path.startswith("/api/"):
            self.send_header("Cache-Control", "no-cache")
        super().end_headers()

    def log_message(self, fmt, *args):
        # Never log audio contents or transcripts.
        if "/api/transcribe" in (args[0] if args else ""):
            return
        sys.stderr.write("%s - %s\n" % (self.address_string(), fmt % args))


if __name__ == "__main__":
    http.server.ThreadingHTTPServer(("127.0.0.1", PORT), FluentFlowHandler).serve_forever()
