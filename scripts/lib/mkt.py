"""Small HTTP client for the platform scripts (load tests, demo). Python 3.9+ standard library only.

Through the gateway (default http://localhost:8080) requests carry JWTs from the mock token API (local profile);
in direct mode (calling a service port) they carry the identity headers the gateway would inject.
"""
import json
import os
import ssl
import time
import urllib.error
import urllib.request
import uuid
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone

TAIPEI = timezone(timedelta(hours=8))
UNAVAILABLE_RETRIES = 3
# one TLS context for every request (creating one per call exhausts file handles under concurrency)
_TLS = ssl.create_default_context()

# Windows consoles default to a legacy code page; the scripts print Chinese
for _stream in (__import__("sys").stdout, __import__("sys").stderr):
    if hasattr(_stream, "reconfigure"):
        _stream.reconfigure(encoding="utf-8", errors="replace")


class ApiError(RuntimeError):
    def __init__(self, method, path, status, body):
        super().__init__(f"{method} {path} -> HTTP {status}: {json.dumps(body, ensure_ascii=False)[:500]}")
        self.status = status
        self.body = body


@dataclass
class Response:
    status: int
    body: dict
    elapsed_ms: float

    @property
    def code(self):
        return self.body.get("code") if isinstance(self.body, dict) else None

    @property
    def data(self):
        return self.body.get("data") if isinstance(self.body, dict) else None


def iso(moment: datetime) -> str:
    return moment.astimezone(TAIPEI).isoformat(timespec="seconds")


def now() -> datetime:
    return datetime.now(timezone.utc)


def idempotency_key() -> str:
    return uuid.uuid4().hex[:32]


@dataclass
class Client:
    base_url: str = field(default_factory=lambda: os.environ.get("MKT_GATEWAY", "http://localhost:8080"))
    timeout: float = 30.0

    def call(self, method, path, body=None, token=None, headers=None, raw=None, content_type=None) -> Response:
        url = self.base_url.rstrip("/") + path
        data = raw if raw is not None else (json.dumps(body).encode("utf-8") if body is not None else None)
        request = urllib.request.Request(url, data=data, method=method)
        request.add_header("Accept", "application/json")
        if data is not None:
            request.add_header("Content-Type", content_type or "application/json")
        if token:
            request.add_header("Authorization", "Bearer " + token)
        for name, value in (headers or {}).items():
            request.add_header(name, value)
        started = time.perf_counter()
        context = _TLS if url.startswith("https:") else None
        try:
            with urllib.request.urlopen(request, timeout=self.timeout, context=context) as resp:
                status, payload = resp.status, resp.read()
        except urllib.error.HTTPError as e:
            status, payload = e.code, e.read()
        except (urllib.error.URLError, OSError) as e:
            # connection refused / reset / timeout: a failed request (599), not a crash of the whole run
            return Response(599, {"error": str(e)}, (time.perf_counter() - started) * 1000)
        elapsed = (time.perf_counter() - started) * 1000
        try:
            parsed = json.loads(payload.decode("utf-8")) if payload else {}
        except ValueError:
            parsed = {"raw": payload.decode("utf-8", "replace")[:500]}
        return Response(status, parsed, elapsed)

    def ok(self, method, path, body=None, token=None, headers=None, **kwargs):
        """Like call() but raises unless HTTP 200 and code 0; returns data.

        503 ("dependency unavailable, retry later", e.g. a cold service right after start) is retried a few times.
        """
        response = self.call(method, path, body, token, headers, **kwargs)
        for attempt in range(UNAVAILABLE_RETRIES):
            if response.status != 503:
                break
            time.sleep(2 * (attempt + 1))
            response = self.call(method, path, body, token, headers, **kwargs)
        if response.status != 200 or response.code != 0:
            raise ApiError(method, path, response.status, response.body)
        return response.data

    # ------------------------------------------------------------------ tokens (mock-service, local only)

    def admin_token(self, admin_id: str, role: str, ttl_minutes: int = 240) -> str:
        return self.ok("POST", "/mock/v1/tokens/admin",
                       {"adminId": admin_id, "role": role, "ttlMinutes": ttl_minutes})["token"]

    def app_token(self, user_id: int, device_id: str = None, ttl_minutes: int = 240) -> str:
        body = {"userId": str(user_id), "ttlMinutes": ttl_minutes}
        if device_id:
            body["deviceId"] = device_id
        return self.ok("POST", "/mock/v1/tokens/app", body)["token"]


def admin_headers(admin_id: str, role: str) -> dict:
    """Identity headers for calling a service directly (what the gateway injects)."""
    return {"X-Admin-Id": admin_id, "X-Admin-Role": role}


def user_headers(user_id: int, client_ip: str = "203.0.113.10", device_id: str = None) -> dict:
    headers = {"X-User-Id": str(user_id), "X-Client-Ip": client_ip}
    if device_id:
        headers["X-Device-Id"] = device_id
    return headers


def wait_until(description, condition, timeout_s=300, interval_s=1.0):
    """Polls condition() until it returns a truthy value; returns it."""
    deadline = time.monotonic() + timeout_s
    while True:
        value = condition()
        if value:
            return value
        if time.monotonic() > deadline:
            raise TimeoutError(f"timed out after {timeout_s}s waiting for {description}")
        time.sleep(interval_s)


def multipart(fields: dict, files: dict):
    """Encodes multipart/form-data; files maps name -> (filename, bytes, content type)."""
    boundary = "----mkt" + uuid.uuid4().hex
    lines = []
    for name, value in fields.items():
        lines += [f"--{boundary}", f'Content-Disposition: form-data; name="{name}"', "", str(value)]
    body = "\r\n".join(lines).encode("utf-8") + (b"\r\n" if lines else b"")
    for name, (filename, content, ctype) in files.items():
        head = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"{name}\"; filename=\"{filename}\"\r\n"
                f"Content-Type: {ctype}\r\n\r\n").encode("utf-8")
        body += head + content + b"\r\n"
    body += f"--{boundary}--\r\n".encode("utf-8")
    return body, f"multipart/form-data; boundary={boundary}"


def percentile(sorted_values, p):
    if not sorted_values:
        return 0.0
    k = (len(sorted_values) - 1) * p / 100
    low, high = int(k), min(int(k) + 1, len(sorted_values) - 1)
    return sorted_values[low] + (sorted_values[high] - sorted_values[low]) * (k - low)


def latency_summary(latencies_ms):
    values = sorted(latencies_ms)
    return {
        "p50_ms": round(percentile(values, 50), 1),
        "p90_ms": round(percentile(values, 90), 1),
        "p99_ms": round(percentile(values, 99), 1),
        "max_ms": round(values[-1], 1) if values else 0.0,
    }
