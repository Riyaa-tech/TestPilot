"""preflight.py against a local stand-in server."""

from __future__ import annotations

import json
import sys
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import preflight  # noqa: E402


class Fake(BaseHTTPRequestHandler):
    info = {"schemaVersion": "5", "github": {"appConfigured": True, "webhookSecretConfigured": True,
                                              "loginConfigured": False}}

    def do_GET(self):  # noqa: N802
        self._answer(200, self.info) if self.path == "/api/v1/system/info" else self._answer(404, {})

    def do_POST(self):  # noqa: N802
        self.rfile.read(int(self.headers.get("Content-Length") or 0))
        self._answer(401, {"status": "invalid signature"})

    def _answer(self, status, body):
        raw = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def log_message(self, *args):
        pass


@pytest.fixture
def server():
    httpd = HTTPServer(("127.0.0.1", 0), Fake)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    yield f"http://127.0.0.1:{httpd.server_address[1]}"
    httpd.shutdown()


def test_reports_what_is_ready_and_what_to_fix(server):
    checks = dict((text.split(" (")[0], ok) for ok, text in preflight.check_server(server))

    assert checks["the address uses https://"] is False  # a local test server is plain http
    assert checks["GitHub App configured"] is True
    assert checks["dashboard sign-in configured"] is False
    assert checks["webhooks reach TestPilot and bad signatures are refused"] is True
    assert checks["the Action endpoint is reachable and needs a token"] is True


def test_an_unreachable_server_fails_every_server_check():
    checks = preflight.check_server("https://127.0.0.1:1")
    assert not any(ok for ok, _ in checks[1:])


def test_env_check_never_prints_values(tmp_path, capsys):
    key = tmp_path / "outside" / "app.pem"
    key.parent.mkdir()
    key.write_text("-----BEGIN PRIVATE KEY-----")
    env = tmp_path / ".env"
    env.write_text(f"GITHUB_WEBHOOK_SECRET=super-secret-value\nGITHUB_APP_CLIENT_ID=Iv1.abc\n"
                   f"GITHUB_APP_PRIVATE_KEY_FILE={key}\n")

    checks = preflight.check_env(env)
    for ok, text in checks:
        print(ok, text)

    assert all(ok for ok, text in checks if "CLIENT_SECRET" not in text)
    assert "super-secret-value" not in capsys.readouterr().out
