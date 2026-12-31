"""A stand-in for GitHub, used only by the local end-to-end test (e2e/run_e2e.py).

It plays every part of GitHub that TestPilot talks to, so the whole system can be tested on one
computer without a GitHub App, a public address or real tokens:

  * the REST API the backend calls: installation tokens, repository lists, commits, zipball
    downloads (with GitHub's redirect), check runs;
  * "Sign in with GitHub" (OAuth): authorize, access_token, /user, the person's installations;
  * GitHub Actions' OIDC issuer: signed ID tokens (RS256) and the JWKS the backend checks them with.

Python standard library only (RSA done by hand), so it runs in a plain python image. The keys are
made fresh at every start and are test-only. A small /_control API lets the test add commits and
read what TestPilot sent (check runs).

    python fake_github.py --port 9900 --public-url http://fake-github:9900 --key-out /keys/app.pem
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import io
import json
import os
import secrets
import threading
import time
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlencode, urlparse

# ----------------------------------------------------------------------------- RSA (test only)


def _is_probable_prime(n: int, rounds: int = 40) -> bool:
    if n < 2:
        return False
    for p in (2, 3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37):
        if n % p == 0:
            return n == p
    d, r = n - 1, 0
    while d % 2 == 0:
        d //= 2
        r += 1
    for _ in range(rounds):
        x = pow(secrets.randbelow(n - 3) + 2, d, n)
        if x in (1, n - 1):
            continue
        for _ in range(r - 1):
            x = pow(x, 2, n)
            if x == n - 1:
                break
        else:
            return False
    return True


def _prime(bits: int) -> int:
    while True:
        candidate = secrets.randbits(bits) | (1 << (bits - 1)) | (1 << (bits - 2)) | 1
        if _is_probable_prime(candidate):
            return candidate


class RsaKey:
    """A 2048-bit RSA key: signs RS256 JWTs and writes itself as a PKCS#1 PEM file."""

    def __init__(self) -> None:
        self.e = 65537
        while True:
            p, q = _prime(1024), _prime(1024)
            phi = (p - 1) * (q - 1)
            if p != q and phi % self.e:
                break
        self.p, self.q, self.n = p, q, p * q
        self.d = pow(self.e, -1, phi)

    # SHA-256 DigestInfo prefix (RFC 8017, EMSA-PKCS1-v1_5)
    _SHA256 = bytes.fromhex("3031300d060960864801650304020105000420")

    def sign(self, data: bytes) -> bytes:
        k = (self.n.bit_length() + 7) // 8
        t = self._SHA256 + hashlib.sha256(data).digest()
        em = b"\x00\x01" + b"\xff" * (k - len(t) - 3) + b"\x00" + t
        return pow(int.from_bytes(em, "big"), self.d, self.n).to_bytes(k, "big")

    def jwk(self, kid: str) -> dict:
        def b64(i: int) -> str:
            return _b64url(i.to_bytes((i.bit_length() + 7) // 8, "big"))
        return {"kty": "RSA", "alg": "RS256", "use": "sig", "kid": kid,
                "n": b64(self.n), "e": b64(self.e)}

    def pkcs1_pem(self) -> str:
        def der_int(i: int) -> bytes:
            body = i.to_bytes(max(1, (i.bit_length() + 8) // 8), "big")  # room for the sign bit
            return b"\x02" + _der_len(len(body)) + body
        fields = [0, self.n, self.e, self.d, self.p, self.q, self.d % (self.p - 1),
                  self.d % (self.q - 1), pow(self.q, -1, self.p)]
        body = b"".join(der_int(f) for f in fields)
        der = b"\x30" + _der_len(len(body)) + body
        lines = [base64.b64encode(der)[i:i + 64].decode() for i in range(0, len(base64.b64encode(der)), 64)]
        return "-----BEGIN RSA PRIVATE KEY-----\n" + "\n".join(lines) + "\n-----END RSA PRIVATE KEY-----\n"


def _der_len(n: int) -> bytes:
    if n < 0x80:
        return bytes([n])
    raw = n.to_bytes((n.bit_length() + 7) // 8, "big")
    return bytes([0x80 | len(raw)]) + raw


def _b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode()


def jwt(key: RsaKey, kid: str, claims: dict) -> str:
    header = _b64url(json.dumps({"alg": "RS256", "typ": "JWT", "kid": kid}).encode())
    payload = _b64url(json.dumps(claims).encode())
    signing_input = f"{header}.{payload}".encode()
    return f"{header}.{payload}.{_b64url(key.sign(signing_input))}"


# ----------------------------------------------------------------------------- state

INSTALLATION_ID = 77
OWNER, REPO_NAME, REPO_ID = "demo-org", "bank", 4242
FULL_NAME = f"{OWNER}/{REPO_NAME}"
USER = {"id": 9001, "login": "e2e-tester", "avatar_url": "https://avatars.example/e2e"}
INSTALLATION_TOKEN = "ghs_e2eInstallationToken"
USER_TOKEN = "ghu_e2eUserToken"


class State:
    def __init__(self, public_url: str) -> None:
        self.public_url = public_url.rstrip("/")
        self.issuer = self.public_url + "/oidc"
        self.key = RsaKey()
        self.kid = "e2e-" + secrets.token_hex(4)
        self.lock = threading.Lock()
        self.commits: dict[str, dict] = {}  # sha -> {"parent": sha|None, "zip": bytes}
        self.check_runs: list[dict] = []
        self.requests: list[str] = []


def github_zip(sha: str, files: dict[str, str]) -> bytes:
    """Like a GitHub zipball: every file under one top folder 'owner-repo-sha7/'."""
    top = f"{OWNER}-{REPO_NAME}-{sha[:7]}/"
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr(top, "")
        for path, content in sorted(files.items()):
            z.writestr(top + path, content)
    return buffer.getvalue()


# ----------------------------------------------------------------------------- HTTP


def make_handler(state: State):
    class Handler(BaseHTTPRequestHandler):
        server_version = "FakeGitHub/1"

        def log_message(self, fmt: str, *args) -> None:  # keep test output readable
            if os.environ.get("FAKE_GITHUB_VERBOSE"):
                super().log_message(fmt, *args)

        # --- helpers
        def _send(self, status: int, body: object = None, headers: dict | None = None) -> None:
            raw = b"" if body is None else (body if isinstance(body, bytes) else json.dumps(body).encode())
            self.send_response(status)
            for k, v in (headers or {}).items():
                self.send_header(k, v)
            if body is not None and not isinstance(body, bytes):
                self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def _body(self) -> bytes:
            if "chunked" in self.headers.get("Transfer-Encoding", "").lower():
                # Java's HTTP client may send the body in chunks, without a Content-Length.
                data = b""
                while True:
                    size = int(self.rfile.readline().split(b";")[0].strip() or b"0", 16)
                    if size == 0:
                        self.rfile.readline()  # the empty line after the last chunk
                        return data
                    data += self.rfile.read(size)
                    self.rfile.readline()      # CRLF after each chunk
            return self.rfile.read(int(self.headers.get("Content-Length") or 0))

        def _route(self, method: str) -> None:
            url = urlparse(self.path)
            path, query = url.path, parse_qs(url.query)
            with state.lock:
                state.requests.append(f"{method} {path}")
            parts = path.strip("/").split("/")

            if path == "/health":
                return self._send(200, {"status": "UP"})

            # --- test control
            if path == "/_control/commit" and method == "POST":
                c = json.loads(self._body())
                with state.lock:
                    state.commits[c["sha"]] = {"parent": c.get("parent"),
                                               "zip": github_zip(c["sha"], c["files"])}
                return self._send(201, {"ok": True})
            if path == "/_control/check-runs":
                with state.lock:
                    return self._send(200, list(state.check_runs))
            if path == "/_control/requests":
                with state.lock:
                    return self._send(200, list(state.requests))

            # --- GitHub Actions OIDC
            if path == "/oidc/jwks":
                return self._send(200, {"keys": [state.key.jwk(state.kid)]})
            if path == "/oidc/token":
                q = {k: v[0] for k, v in query.items()}
                now = int(time.time())
                claims = {
                    "iss": state.issuer, "aud": q.get("audience", ""),
                    "sub": f"repo:{FULL_NAME}:ref:refs/heads/main", "iat": now, "nbf": now - 5,
                    "exp": now + 300, "repository": FULL_NAME,
                    "repository_id": q.get("repo_id", str(REPO_ID)), "sha": q.get("sha", ""),
                    "run_id": q.get("run_id", "1"), "run_attempt": "1", "event_name": "push",
                    "ref": "refs/heads/main",
                }
                return self._send(200, {"value": jwt(state.key, state.kid, claims)})

            # --- OAuth ("Sign in with GitHub")
            if path == "/login/oauth/authorize":
                q = {k: v[0] for k, v in query.items()}
                target = q["redirect_uri"] + "?" + urlencode({"code": "e2e-code", "state": q.get("state", "")})
                return self._send(302, None, {"Location": target})
            if path == "/login/oauth/access_token" and method == "POST":
                self._body()
                return self._send(200, {"access_token": USER_TOKEN, "token_type": "bearer", "scope": ""})
            if path == "/user":
                return self._send(200, USER)
            if path == "/user/installations":
                return self._send(200, {"installations": [{"id": INSTALLATION_ID}]
                                        if query.get("page", ["1"])[0] == "1" else []})
            if path == f"/user/installations/{INSTALLATION_ID}/repositories":
                repos = [{"id": REPO_ID, "full_name": FULL_NAME, "permissions": {"admin": True}}]
                return self._send(200, {"repositories": repos if query.get("page", ["1"])[0] == "1" else []})

            # --- GitHub App REST API
            if len(parts) == 4 and parts[:2] == ["app", "installations"] and parts[3] == "access_tokens":
                self._body()
                return self._send(201, {"token": INSTALLATION_TOKEN, "expires_at": "2999-01-01T00:00:00Z"})
            if path == "/app/installations":
                page = query.get("page", ["1"])[0]
                return self._send(200, [{"id": INSTALLATION_ID, "account": {"login": OWNER}}] if page == "1" else [])
            if path == "/installation/repositories":
                page = query.get("page", ["1"])[0]
                repos = [{"id": REPO_ID, "full_name": FULL_NAME, "default_branch": "main"}]
                return self._send(200, {"repositories": repos if page == "1" else []})
            if len(parts) == 5 and parts[0] == "repos" and parts[3] == "commits":
                commit = state.commits.get(parts[4])
                if commit is None:
                    return self._send(404, {"message": "Not Found"})
                parents = [{"sha": commit["parent"]}] if commit["parent"] else []
                return self._send(200, {"sha": parts[4], "parents": parents})
            if len(parts) == 5 and parts[0] == "repos" and parts[3] == "zipball":
                if parts[4] not in state.commits:
                    return self._send(404, {"message": "Not Found"})
                # Like GitHub: a redirect to a short-lived download address (same host here).
                return self._send(302, None, {"Location": f"{state.public_url}/download/{parts[4]}.zip"})
            if len(parts) == 2 and parts[0] == "download" and parts[1].endswith(".zip"):
                commit = state.commits.get(parts[1][:-4])
                return self._send(200, commit["zip"], {"Content-Type": "application/zip"}) if commit \
                    else self._send(404, {"message": "Not Found"})
            if len(parts) == 4 and parts[0] == "repos" and parts[3] == "check-runs" and method == "POST":
                body = json.loads(self._body() or b"{}")
                with state.lock:
                    state.check_runs.append({"auth": self.headers.get("Authorization", ""), **body})
                    return self._send(201, {"id": len(state.check_runs)})
            return self._send(404, {"message": "Not Found"})

        def do_GET(self) -> None:
            self._route("GET")

        def do_POST(self) -> None:
            self._route("POST")

        def do_PATCH(self) -> None:
            self._route("PATCH")

    return Handler


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--port", type=int, default=9900)
    parser.add_argument("--public-url", default="http://127.0.0.1:9900",
                        help="this server's address as the backend sees it")
    parser.add_argument("--key-out", help="write the App's (test) private key here, PKCS#1 PEM")
    args = parser.parse_args()
    state = State(args.public_url)
    if args.key_out:
        tmp = args.key_out + ".tmp"
        with open(tmp, "w") as f:
            f.write(state.key.pkcs1_pem())
        os.chmod(tmp, 0o644)  # test-only key, read by the backend's non-root user
        os.replace(tmp, args.key_out)
    print(f"fake GitHub on :{args.port}, issuer {state.issuer}", flush=True)
    ThreadingHTTPServer(("0.0.0.0", args.port), make_handler(state)).serve_forever()  # noqa: S104


if __name__ == "__main__":
    main()
