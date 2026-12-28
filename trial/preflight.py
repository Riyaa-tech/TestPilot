#!/usr/bin/env python3
"""Checks a TestPilot server is ready for the trial, from the outside (like GitHub sees it).

Example:
    python3 trial/preflight.py --url https://abc-def.trycloudflare.com --env .env

It prints a checklist and, at the end, the exact values to paste into GitHub. It never prints a
secret: from .env it only reports whether each setting is present.
"""

from __future__ import annotations

import argparse
import json
import sys
import urllib.error
import urllib.request
from pathlib import Path

REQUIRED = ["GITHUB_WEBHOOK_SECRET", "GITHUB_APP_CLIENT_ID", "GITHUB_APP_PRIVATE_KEY_FILE"]
OPTIONAL = ["GITHUB_APP_CLIENT_SECRET"]


def fetch(url: str, *, method: str = "GET", body: bytes | None = None,
          headers: dict[str, str] | None = None, timeout: float = 15) -> tuple[int, dict]:
    """Returns (status, JSON body or {}). Status 0 = no answer at all."""
    if not url.startswith(("https://", "http://")):
        return 0, {}
    request = urllib.request.Request(url, data=body, method=method, headers=headers or {})  # noqa: S310
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:  # noqa: S310 (scheme checked)
            return response.status, _json(response.read())
    except urllib.error.HTTPError as e:
        return e.code, _json(e.read())
    except (urllib.error.URLError, TimeoutError, OSError):
        return 0, {}


def _json(raw: bytes) -> dict:
    try:
        value = json.loads(raw or b"{}")
        return value if isinstance(value, dict) else {}
    except ValueError:
        return {}


def read_env(path: Path) -> dict[str, str]:
    values = {}
    for line in path.read_text().splitlines():
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip().strip('"').strip("'")
    return values


def check_env(path: Path) -> list[tuple[bool, str]]:
    if not path.exists():
        return [(False, f"{path} not found (create it next to docker-compose.yml)")]
    env = read_env(path)
    checks = [(bool(env.get(k)), f".env has {k}") for k in REQUIRED]
    key_file = env.get("GITHUB_APP_PRIVATE_KEY_FILE", "")
    if key_file:
        checks.append((Path(key_file).is_file(), "the private key file exists"))
        checks.append((not Path(key_file).resolve().is_relative_to(Path.cwd().resolve()),
                       "the private key file is outside this repository"))
    checks += [(bool(env.get(k)), f".env has {k} (needed for dashboard sign-in)") for k in OPTIONAL]
    return checks


def said(status: int) -> str:
    return f"HTTP {status}" if status else "no answer"


def check_server(url: str) -> list[tuple[bool, str]]:
    checks = [(url.startswith("https://"), "the address uses https:// (GitHub and the Action need it)")]
    status, info = fetch(url + "/api/v1/system/info")
    checks.append((status == 200, f"the server answers from outside (system info: {said(status)})"))
    github = info.get("github", {})
    checks += [
        (bool(github.get("appConfigured")), "GitHub App configured (client ID + private key)"),
        (bool(github.get("webhookSecretConfigured")), "webhook secret set"),
        (bool(github.get("loginConfigured")), "dashboard sign-in configured (client secret)"),
        (str(info.get("schemaVersion", "")).isdigit(), "database migrated"),
    ]
    # A webhook with a wrong signature must be refused: proves the path is reachable through the
    # tunnel AND that signatures are checked.
    status, _ = fetch(url + "/api/v1/github/webhook", method="POST", body=b"{}", headers={
        "Content-Type": "application/json", "X-GitHub-Event": "ping",
        "X-GitHub-Delivery": "preflight-check", "X-Hub-Signature-256": "sha256=" + "0" * 64})
    checks.append((status == 401,
                   f"webhooks reach TestPilot and bad signatures are refused ({said(status)})"))
    # The Action endpoints need a GitHub Actions token: without one, 401.
    status, _ = fetch(url + "/api/v1/selections", method="POST", body=b"")
    checks.append((status == 401, f"the Action endpoint is reachable and needs a token ({said(status)})"))
    return checks


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--url", required=True, help="the server's public address")
    p.add_argument("--env", default=".env", help="the .env file used by docker compose")
    args = p.parse_args(argv)
    url = args.url.rstrip("/")

    checks = check_env(Path(args.env)) + check_server(url)
    for ok, text in checks:
        print(f"  {'OK  ' if ok else 'FIX '} {text}")
    failed = sum(not ok for ok, _ in checks)

    print("\nPaste into GitHub:")
    print(f"  App settings → Webhook URL:   {url}/api/v1/github/webhook")
    print(f"  App settings → Callback URL:  {url}/login/oauth2/code/github")
    print(f"  Trial repository → Settings → Secrets and variables → Actions → Variables:\n"
          f"    TESTPILOT_URL = {url}")
    print(f"\n{'All checks passed.' if not failed else f'{failed} check(s) to fix.'}")
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
