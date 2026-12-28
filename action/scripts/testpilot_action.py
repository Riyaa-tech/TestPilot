"""TestPilot GitHub Action helper: ask which tests to run, then report what happened.

Runs on the GitHub Actions runner with only Python's standard library (no pip install).

Safety rules:
- **select never breaks CI.** Any problem (no token permission, TestPilot down or slow, an
  odd answer) means "run the full suite".
- **Nothing from the network reaches the shell unchecked.** Test names must look like Java
  class names (letters, digits, `_` and `.`), or the whole answer is ignored and everything runs.
  So even a compromised server can't inject a shell command into `mvn test ...`.
- **report never fails the build.** Upload problems become warnings.
- The OIDC token is masked in logs and never printed.

Usage (from action.yml):
    python3 testpilot_action.py select
    python3 testpilot_action.py report
Inputs come from environment variables (TP_SERVER_URL, TP_TIMEOUT, ...).
"""

from __future__ import annotations

import glob
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET  # noqa: N817  (reports are the user's own files)

AUDIENCE = "testpilot"
DECISIONS = {"FULL", "EXPANDED", "SELECTIVE"}
# A Java class name without "$": nested classes aren't selected on their own, and "$" means
# something to the shell.
CLASS_NAME = re.compile(r"^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)*$")
SELECTION_ID = re.compile(r"^[0-9]{1,19}$")
MAX_TESTS = 20_000


# ----------------------------------------------------------------------------- GitHub runner IO


def log(kind: str, message: str) -> None:
    """kind: 'notice' | 'warning' | 'error'. One line, so it can't forge other commands."""
    print(f"::{kind} title=TestPilot::{message.replace(chr(10), ' ').replace(chr(13), ' ')}")


def set_outputs(values: dict[str, str]) -> None:
    path = os.environ.get("GITHUB_OUTPUT")
    lines = [f"{k}={v}" for k, v in values.items() if "\n" not in v and "\r" not in v]
    if path:
        with open(path, "a", encoding="utf-8") as out:
            out.write("\n".join(lines) + "\n")
    else:
        print("\n".join(lines))


def add_summary(markdown: str) -> None:
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a", encoding="utf-8") as out:
            out.write(markdown + "\n")


def http_json(url: str, method: str, token: str, timeout: float,
              body: dict | None = None) -> tuple[int, dict]:
    if urllib.parse.urlsplit(url).scheme not in ("https", "http"):
        raise ValueError("only http(s) URLs are allowed")  # never file: or other schemes
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, method=method, headers={  # noqa: S310
        "Authorization": f"Bearer {token}", "Accept": "application/json",
        "Content-Type": "application/json", "User-Agent": "testpilot-action"})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:  # noqa: S310
            return response.status, json.loads(response.read() or b"{}")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except ValueError:
            return e.code, {}


def oidc_token(env: dict[str, str], timeout: float) -> str | None:
    """GitHub's OIDC token for this run, with audience 'testpilot' (needs id-token: write)."""
    url = env.get("ACTIONS_ID_TOKEN_REQUEST_URL")
    bearer = env.get("ACTIONS_ID_TOKEN_REQUEST_TOKEN")
    if not url or not bearer:
        return None
    sep = "&" if "?" in url else "?"
    status, answer = http_json(f"{url}{sep}audience={AUDIENCE}", "GET", bearer, timeout)
    token = answer.get("value") if status == 200 else None
    if token:
        print(f"::add-mask::{token}")
    return token


# ----------------------------------------------------------------------------- select


def full(reason: str, selection_id: str = "") -> dict[str, str]:
    return {"decision": "FULL", "selection-id": selection_id, "tests": "", "maven-args": "",
            "reason": reason}


def interpret(answer: dict) -> dict[str, str]:
    """Turns TestPilot's answer into step outputs; anything unexpected means FULL."""
    selection_id = str(answer.get("selectionId", ""))
    if not SELECTION_ID.match(selection_id):
        return full("invalid answer")
    decision = answer.get("decision")
    reason = re.sub(r"[^A-Za-z0-9_-]", "", str(answer.get("reason", "")))[:32]
    tests = answer.get("tests")
    if decision not in DECISIONS or not isinstance(tests, list) or len(tests) > MAX_TESTS:
        return full("invalid answer", selection_id)
    if decision == "FULL" or not tests:
        return full(reason or "full", selection_id)
    if not all(isinstance(t, str) and len(t) <= 512 and CLASS_NAME.match(t) for t in tests):
        return full("invalid test name", selection_id)
    names = ",".join(tests)
    return {"decision": decision, "selection-id": selection_id, "tests": names,
            "maven-args": f"-Dtest={names} -Dsurefire.failIfNoSpecifiedTests=false",
            "reason": reason}


def select(env: dict[str, str]) -> dict[str, str]:
    server = env.get("TP_SERVER_URL", "").rstrip("/")
    timeout = float(env.get("TP_TIMEOUT", "30") or 30)
    if not server.startswith("https://") and not env.get("TP_ALLOW_HTTP"):
        log("warning", "server-url must start with https://. Running all tests.")
        return full("no server")
    started = time.monotonic()
    try:
        token = oidc_token(env, timeout)
        if not token:
            log("warning", "No OIDC token: add 'permissions: id-token: write' to the job. "
                           "Running all tests.")
            return full("no token")
        remaining = max(1.0, timeout - (time.monotonic() - started))
        status, answer = http_json(f"{server}/api/v1/selections", "POST", token, remaining, {})
    except (OSError, ValueError) as e:  # network errors, timeouts, bad JSON
        log("warning", f"TestPilot unavailable ({type(e).__name__}). Running all tests.")
        return full("unavailable")
    if status != 200:
        log("warning", f"TestPilot answered {status}. Running all tests.")
        return full(f"http-{status}")
    outputs = interpret(answer)
    message = str(answer.get("message", ""))[:300]
    log("notice", f"{outputs['decision']}: {message}" if message else outputs["decision"])
    return outputs


# ----------------------------------------------------------------------------- report


def parse_reports(paths: list[str]) -> list[dict]:
    """Per test class: tests, failures, errors, skipped, timeMs (Surefire/Gradle JUnit XML)."""
    classes: dict[str, dict] = {}
    for path in paths:
        try:
            root = ET.parse(path).getroot()  # noqa: S314
        except (ET.ParseError, OSError):
            log("warning", f"Skipped unreadable report {os.path.basename(path)}")
            continue
        suites = [root] if root.tag == "testsuite" else root.findall("testsuite")
        for suite in suites:
            # A nested test class ("LoanTest$WhenLate", JUnit 5 @Nested) counts towards its
            # outer class: that is the file TestPilot selects, and running it runs both.
            name = suite.get("name", "").split("$", 1)[0]
            if not CLASS_NAME.match(name) or len(name) > 512:
                continue
            c = classes.setdefault(name, {"name": name, "tests": 0, "failures": 0, "errors": 0,
                                          "skipped": 0, "timeMs": 0})
            for key in ("tests", "failures", "errors", "skipped"):
                c[key] += _int(suite.get(key))
            c["timeMs"] += int(round(_float(suite.get("time")) * 1000))
    for c in classes.values():  # keep counts consistent even for odd reports
        c["failures"] = min(c["failures"], c["tests"])
        c["errors"] = min(c["errors"], c["tests"] - c["failures"])
        c["skipped"] = min(c["skipped"], c["tests"] - c["failures"] - c["errors"])
    return sorted(classes.values(), key=lambda c: c["name"])[:MAX_TESTS]


def _int(value: str | None) -> int:
    try:
        return max(0, int(float(value or 0)))
    except ValueError:
        return 0


def _float(value: str | None) -> float:
    try:
        return max(0.0, float((value or "0").replace(",", "")))
    except ValueError:
        return 0.0


def report(env: dict[str, str]) -> int:
    server = env.get("TP_SERVER_URL", "").rstrip("/")
    selection_id = env.get("TP_SELECTION_ID", "")
    if not SELECTION_ID.match(selection_id):
        log("notice", "No TestPilot selection for this run: results not uploaded.")
        return 0
    pattern = env.get("TP_REPORTS", "**/target/surefire-reports/TEST-*.xml")
    paths = sorted(glob.glob(pattern, recursive=True))
    classes = parse_reports(paths)
    if not classes:
        log("warning", f"No test reports found for '{pattern}': results not uploaded.")
        return 0
    run_kind = "FULL" if env.get("TP_DECISION", "FULL") == "FULL" else "SELECTED"
    body = {"runKind": run_kind, "classes": classes}
    url = f"{server}/api/v1/runs/{selection_id}/results"
    for attempt in range(3):
        try:
            token = oidc_token(env, 30)
            if not token:
                log("warning", "No OIDC token: results not uploaded.")
                return 0
            status, answer = http_json(url, "POST", token, 30, body)
        except (OSError, ValueError) as e:
            status, answer = 0, {"status": type(e).__name__}
        if status in (200, 201):
            add_summary(f"TestPilot: uploaded results of {len(classes)} test classes ({run_kind}).")
            return 0
        if status and status < 500 and status != 429:
            break  # our request is wrong: retrying won't help
        time.sleep(2 ** attempt * 2)
    log("warning", f"Could not upload results ({status} {answer.get('status', '')}).")
    return 0


def main(argv: list[str]) -> int:
    if len(argv) != 2 or argv[1] not in ("select", "report"):
        print("usage: testpilot_action.py select|report", file=sys.stderr)
        return 0
    env = dict(os.environ)
    if argv[1] == "select":
        outputs = select(env)
        set_outputs(outputs)
        add_summary(f"TestPilot: **{outputs['decision']}** ({outputs['reason']})")
        return 0
    return report(env)


if __name__ == "__main__":
    sys.exit(main(sys.argv))
