#!/usr/bin/env python3
"""TestPilot end-to-end test: the whole system, on one computer, the way GitHub would use it.

It starts the real stack (docker-compose.yml: Postgres, backend, ML service, dashboard) plus a
stand-in GitHub (e2e/fake_github.py), then plays a repository's life:

   1. system status: database migrated, ML service up with model p-tcpci-v1;
   2. webhooks: unsigned and wrongly signed ones rejected, the App installation accepted;
   3. OIDC: the selection API refuses no token, a wrong audience, another repository;
   4. "Sign in with GitHub" through the dashboard's address, then repository access;
   5. 24 pushes. For each one the real GitHub Action script asks TestPilot what to run
      (answer must be FULL: shadow mode), TestPilot downloads the code and analyses the change,
      the Action uploads JUnit results, the shadow selectors are scored, and a check run is
      posted back to "GitHub";
   6. policy P (ML service) scores every test class once it has 20 earlier full runs; a build
      file change forces the full suite;
   7. failure handling: ML service stopped -> everything else carries on, P is skipped;
      backend unreachable -> the Action falls back to the full suite;
   8. persistence: backend and database restarted -> all runs still there.

The test results (JUnit XML) are made up by this test, not produced by running Maven: the test
checks TestPilot's handling of results, not the demo project's tests.

Usage (from anywhere; needs Docker with Compose v2 and Python 3.10+, standard library only):
    python e2e/run_e2e.py            # build, start, test, stop and delete the test stack
    python e2e/run_e2e.py --keep     # leave it running afterwards (dashboard on :8081)
    python e2e/run_e2e.py --no-build # reuse images built earlier
Uses ports 8080, 8081, 5432 and 9900: stop your own `docker compose` stack first.
"""

from __future__ import annotations

import argparse
import hashlib
import hmac
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from http.cookiejar import CookieJar
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
COMPOSE = ["docker", "compose", "-p", "testpilot-e2e", "-f", str(ROOT / "docker-compose.yml"),
           "-f", str(ROOT / "e2e" / "docker-compose.e2e.yml")]
APP = "http://localhost:8081"          # the dashboard's nginx: /api and sign-in go to the backend
FAKE = "http://localhost:9900"         # the stand-in GitHub, as this test reaches it
FAKE_INSIDE = "http://fake-github:9900"  # ... and as the backend reaches it
WEBHOOK_SECRET = b"e2e-webhook-secret"   # throwaway, matches e2e/docker-compose.e2e.yml
REPO_ID, INSTALLATION_ID, FULL_NAME = 4242, 77, "demo-org/bank"
ACTION = ROOT / "action" / "scripts" / "testpilot_action.py"
PUSHES = 24

# ----------------------------------------------------------------------------- reporting

passed: list[str] = []
failed: list[str] = []


def check(name: str, ok: bool, detail: object = "") -> bool:
    (passed if ok else failed).append(name)
    print(f"  {'PASS' if ok else 'FAIL'}  {name}" + ("" if ok or detail == "" else f"\n        {detail}"),
          flush=True)
    return ok


def section(title: str) -> None:
    print(f"\n== {title}", flush=True)


# ----------------------------------------------------------------------------- HTTP


class _FollowToFake(urllib.request.HTTPRedirectHandler):
    """Sign-in redirects point at fake-github:9900 (the backend's view); reach it on localhost."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return super().redirect_request(req, fp, code, msg, headers, newurl.replace(FAKE_INSIDE, FAKE))


def http(method: str, url: str, body: bytes | None = None, headers: dict | None = None,
         opener: urllib.request.OpenerDirector | None = None, timeout: float = 30):
    """Returns (status, headers, body bytes); never raises for HTTP errors."""
    req = urllib.request.Request(url, data=body, method=method, headers=headers or {})
    try:
        with (opener or urllib.request.build_opener()).open(req, timeout=timeout) as r:
            return r.status, r.headers, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.headers, e.read()
    except (urllib.error.URLError, OSError) as e:  # nothing listening, reset, timeout
        return 0, {}, str(e).encode()


def get_json(url: str, opener=None):
    status, _, raw = http("GET", url, opener=opener)
    return status, (json.loads(raw) if raw and raw[:1] in (b"{", b"[") else None)


def wait_until(what: str, probe, timeout: float = 120, every: float = 1.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            value = probe()
            if value:
                return value
        except (OSError, ValueError):
            pass
        time.sleep(every)
    raise TimeoutError(f"timed out waiting for {what}")


def webhook(event: str, payload: dict, signature: str | None = "good") -> int:
    body = json.dumps(payload).encode()
    headers = {"Content-Type": "application/json", "X-GitHub-Event": event,
               "X-GitHub-Delivery": hashlib.sha1(body + event.encode() + os.urandom(8)).hexdigest()}
    if signature == "good":
        headers["X-Hub-Signature-256"] = "sha256=" + hmac.new(WEBHOOK_SECRET, body, hashlib.sha256).hexdigest()
    elif signature == "bad":
        headers["X-Hub-Signature-256"] = "sha256=" + "0" * 64
    return http("POST", f"{APP}/api/v1/github/webhook", body, headers)[0]


def oidc(sha: str, run_id: int, audience: str = "testpilot", repo_id: int = REPO_ID) -> str:
    _, body = get_json(f"{FAKE}/oidc/token?repo_id={repo_id}&sha={sha}&run_id={run_id}&audience={audience}")
    return body["value"]


# ----------------------------------------------------------------------------- the demo repository


def project(version: int, build_change: bool = False) -> dict[str, str]:
    """A tiny Maven project. Each push changes Interest.rate()'s body; a few change pom.xml."""
    pom = "<project><modelVersion>4.0.0</modelVersion>%s</project>\n" % (
        f"<!-- {version} -->" if build_change else "")
    return {
        "pom.xml": pom,
        "src/main/java/com/bank/Interest.java":
            f"package com.bank;\npublic class Interest {{\n    public int rate() {{ return {version}; }}\n}}\n",
        "src/main/java/com/bank/Account.java":
            "package com.bank;\npublic class Account {\n    public int balance() { return 0; }\n}\n",
        "src/test/java/com/bank/InterestTest.java":
            "package com.bank;\nimport org.junit.jupiter.api.Test;\nclass InterestTest {\n"
            "    @Test void rate() { new Interest().rate(); }\n}\n",
        "src/test/java/com/bank/AccountTest.java":
            "package com.bank;\nimport org.junit.jupiter.api.Test;\nclass AccountTest {\n"
            "    @Test void balance() { new Account().balance(); }\n}\n",
    }


def sha_of(files: dict[str, str], parent: str | None) -> str:
    return hashlib.sha1((json.dumps(files, sort_keys=True) + (parent or "")).encode()).hexdigest()


def junit(directory: Path, interest_fails: bool) -> None:
    """JUnit XML as Maven Surefire writes it (made up by this test, see the module docstring)."""
    for f in directory.glob("*.xml"):
        f.unlink()
    (directory / "TEST-com.bank.InterestTest.xml").write_text(
        f'<testsuite name="com.bank.InterestTest" tests="3" failures="{1 if interest_fails else 0}" '
        'errors="0" skipped="0" time="0.84"/>')
    (directory / "TEST-com.bank.AccountTest.xml").write_text(
        '<testsuite name="com.bank.AccountTest" tests="2" failures="0" errors="0" skipped="0" time="0.16"/>')


def run_action(command: str, sha: str, run_id: int, work: Path, server: str = APP,
               selection_id: str = "", reports: Path | None = None) -> dict[str, str]:
    """Runs the real GitHub Action script the way its action.yml does, returns its outputs."""
    out, summary = work / "github_output", work / "step_summary"
    out.write_text("")
    env = {**os.environ, "TP_SERVER_URL": server, "TP_ALLOW_HTTP": "1", "TP_TIMEOUT": "20",
           "ACTIONS_ID_TOKEN_REQUEST_URL": f"{FAKE}/oidc/token?repo_id={REPO_ID}&sha={sha}&run_id={run_id}",
           "ACTIONS_ID_TOKEN_REQUEST_TOKEN": "e2e-request-token",
           "GITHUB_OUTPUT": str(out), "GITHUB_STEP_SUMMARY": str(summary),
           "TP_SELECTION_ID": selection_id, "TP_DECISION": "FULL",
           "TP_REPORTS": str((reports or work) / "*.xml")}
    proc = subprocess.run([sys.executable, str(ACTION), command], env=env, capture_output=True,
                          text=True, timeout=120, check=False)
    outputs = dict(line.split("=", 1) for line in out.read_text().splitlines() if "=" in line)
    outputs["_log"] = (proc.stdout + proc.stderr).strip()
    return outputs


# ----------------------------------------------------------------------------- stack control


def compose(*args: str, check_ok: bool = True) -> subprocess.CompletedProcess:
    return subprocess.run([*COMPOSE, *args], cwd=ROOT, check=check_ok, text=True,
                          capture_output=not args or args[0] not in ("up", "build"))


def system_info() -> dict:
    return get_json(f"{APP}/api/v1/system/info")[1] or {}


def ml_status() -> str:
    return (system_info().get("mlService") or {}).get("status", "")


def wait_backend() -> None:
    wait_until("the backend", lambda: system_info().get("schemaVersion"), timeout=240, every=2)


def sign_in() -> urllib.request.OpenerDirector:
    jar = CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar), _FollowToFake())
    http("GET", f"{APP}/oauth2/authorization/github", opener=opener)
    return opener


# ----------------------------------------------------------------------------- the test


def test(work: Path) -> None:
    section("1. System status")
    wait_backend()
    info = system_info()
    check("backend up, database migrated (schema 7+)", int(info.get("schemaVersion", 0)) >= 7, info)
    wait_until("the ML service", lambda: ml_status() == "UP", timeout=120)
    ml = system_info()["mlService"]
    check("ML service up with model p-tcpci-v1 in shadow mode",
          ml.get("model_version") == "p-tcpci-v1" and ml.get("mode") == "shadow", ml)
    status, _, page = http("GET", f"{APP}/")
    check("dashboard page served", status == 200 and b'id="root"' in page, status)

    section("2. Webhooks (signature checks, App installation)")
    install = {"action": "created",
               "installation": {"id": INSTALLATION_ID, "account": {"login": "demo-org"}},
               "repositories": [{"id": REPO_ID, "full_name": FULL_NAME}]}
    check("unsigned webhook rejected (401)", webhook("installation", install, None) == 401)
    check("wrongly signed webhook rejected (401)", webhook("installation", install, "bad") == 401)
    check("signed installation webhook accepted (200)", webhook("installation", install) == 200)

    section("3. OIDC on the selection API")
    any_sha = "a" * 40
    check("no token -> 401", http("POST", f"{APP}/api/v1/selections", b"{}",
                                  {"Content-Type": "application/json"})[0] == 401)
    wrong_aud = oidc(any_sha, 1, audience="some-other-service")
    check("token for another audience -> 401", http(
        "POST", f"{APP}/api/v1/selections", b"{}",
        {"Content-Type": "application/json", "Authorization": f"Bearer {wrong_aud}"})[0] == 401)
    other_repo = oidc(any_sha, 1, repo_id=999999)
    status = http("POST", f"{APP}/api/v1/selections", b"{}",
                  {"Content-Type": "application/json", "Authorization": f"Bearer {other_repo}"})[0]
    check("token for a repository TestPilot doesn't serve -> refused", status in (403, 404), status)

    section("4. Sign in with GitHub, repository access")
    opener = sign_in()
    status, me = get_json(f"{APP}/api/v1/me", opener)
    check("signed in through the dashboard address", status == 200 and me and me.get("login") == "e2e-tester",
          (status, me))
    _, repos = get_json(f"{APP}/api/v1/dashboard/repositories", opener)
    repo = next((r for r in repos or [] if r.get("fullName") == FULL_NAME), None)
    check("the installed repository is listed for this person", repo is not None, repos)
    status, _ = get_json(f"{APP}/api/v1/dashboard/repositories", None)
    check("dashboard data without sign-in -> 401", status == 401)

    section(f"5. {PUSHES} pushes through the GitHub Action, analysis and shadow scoring")
    # The repository's first commit (not tested): every push below then has a parent to compare.
    root = project(0)
    parent = sha_of(root, None)
    http("POST", f"{FAKE}/_control/commit", json.dumps({"sha": parent, "parent": None, "files": root}).encode(),
         {"Content-Type": "application/json"})
    reports = work / "reports"
    reports.mkdir()
    decisions, runs, failing_runs = [], [], 0
    for k in range(1, PUSHES + 1):
        build_change = k == PUSHES  # the last push changes pom.xml
        files = project(k, build_change)
        sha = sha_of(files, parent)
        http("POST", f"{FAKE}/_control/commit", json.dumps({"sha": sha, "parent": parent, "files": files}).encode(),
             {"Content-Type": "application/json"})
        webhook("push", {"ref": "refs/heads/main", "before": parent or "0" * 40, "after": sha,
                         "repository": {"id": REPO_ID, "full_name": FULL_NAME},
                         "installation": {"id": INSTALLATION_ID},
                         "head_commit": {"id": sha, "message": f"change {k}", "timestamp": "2026-12-31T10:00:00Z",
                                         "author": {"username": "e2e-tester"}}})
        out = run_action("select", sha, k, work)
        decisions.append(out.get("decision"))
        selection = out.get("selection-id", "")
        if not selection:
            check(f"push {k}: TestPilot answered", False, out.get("_log"))
            break
        detail = wait_until(f"analysis of push {k}", lambda s=selection: (
            lambda d: d if d and (d.get("analysis") or {}).get("status") in ("DONE", "FAILED", "NO_BASE") else None
        )(get_json(f"{APP}/api/v1/dashboard/runs/{s}", opener)[1]), timeout=120)
        interest_fails = k % 4 == 0
        failing_runs += interest_fails
        junit(reports, interest_fails)
        run_action("report", sha, k, work, selection_id=selection, reports=reports)
        # P's answer is stored just after the analysis (the ML service is called then): wait for
        # all three selectors, each scored against this run's results.
        expected = {"B2_static", "B2_B3_history", "P_shadow"}
        try:
            detail = wait_until(f"shadow scoring of push {k}", lambda s=selection: (
                lambda d: d if d and d["run"].get("result")
                and expected <= {x["score"]["selector"] for x in d["shadow"]}
                and all(x["score"]["evaluated"] for x in d["shadow"]) else None
            )(get_json(f"{APP}/api/v1/dashboard/runs/{s}", opener)[1]), timeout=60)
        except TimeoutError:
            detail = get_json(f"{APP}/api/v1/dashboard/runs/{selection}", opener)[1]
        runs.append(detail)
        parent = sha
        print(f"    push {k:2}: decision {out.get('decision')}, analysis {detail['analysis']['status']}, "
              f"impacted {detail['analysis']['impactedTests']}, selectors "
              f"{[x['score']['selector'] for x in detail['shadow']]}", flush=True)

    check(f"live decision FULL for all {len(decisions)} pushes (shadow mode, safety default)",
          len(decisions) == PUSHES and set(decisions) == {"FULL"}, decisions)
    check("every change analysed", all(r["analysis"]["status"] == "DONE" for r in runs),
          [r["analysis"]["status"] for r in runs])
    first = runs[0]["analysis"] if runs else {}
    check("dependency analysis: a change to Interest impacts InterestTest only",
          all(r["analysis"]["impactedTests"] == ["com.bank.InterestTest"] for r in runs[1:-1]),
          [r["analysis"]["impactedTests"] for r in runs])
    check("two test classes discovered", first.get("testClassesFound") == 2, first)
    check("results stored for every push", all(r["run"]["result"]["tests"] == 5 for r in runs))
    selectors = {x["score"]["selector"] for r in runs for x in r["shadow"]}
    check("shadow selectors B2_static, B2_B3_history and P_shadow recorded",
          {"B2_static", "B2_B3_history", "P_shadow"} <= selectors, selectors)

    section("6. Policy P (ML service) and the build-file rule")
    def p_of(r):
        return next((x for x in r["shadow"] if x["score"]["selector"] == "P_shadow"), None)
    early = p_of(runs[0]) if runs else None
    check("P says FULL with too little history (first push)",
          early and early["model"]["decision"] == "FULL" and early["model"]["reason"] == "little history",
          early and early["model"])
    late = p_of(runs[-2]) if len(runs) > 1 else None  # push 23: 22 earlier full runs
    model = (late or {}).get("model") or {}
    probs = [t["probability"] for t in model.get("tests", [])]
    check("P scores every test class once 20+ full runs exist",
          model.get("reason") != "little history" and model.get("testsScored") == 2, model)
    check("P's risks are probabilities, riskiest first",
          probs and all(0 <= p <= 1 for p in probs) and probs == sorted(probs, reverse=True), probs)
    risk = {t["test"]: t for t in model.get("tests", [])}
    check("P explains itself: InterestTest reaches the change and has failed before",
          any("reaches changed code" in r for r in risk.get("com.bank.InterestTest", {}).get("reasons", []))
          and any("failed" in r for r in risk.get("com.bank.InterestTest", {}).get("reasons", [])),
          risk.get("com.bank.InterestTest"))
    check("P ranks the often-failing InterestTest above AccountTest",
          risk.get("com.bank.InterestTest", {}).get("probability", 0)
          > risk.get("com.bank.AccountTest", {}).get("probability", 1), risk)
    last = runs[-1] if runs else {}
    check("pom.xml change: analysis asks for the full suite",
          bool(last.get("analysis", {}).get("fullSuiteReasons")), last.get("analysis"))
    check("pom.xml change: every shadow selector falls back to the full suite",
          last and all(x["score"]["fullSuite"] for x in last["shadow"]), last and last["shadow"])
    _, page = get_json(f"{APP}/api/v1/dashboard/repositories/{repo['id']}", opener) if repo else (0, None)
    summary = {s["selector"]: s for s in (page or {}).get("shadowSummary", [])}
    check(f"shadow summary counts {PUSHES} evaluated runs, {failing_runs} with failures",
          summary.get("B2_static", {}).get("evaluatedRuns") == PUSHES
          and summary.get("B2_static", {}).get("runsWithFailures") == failing_runs, summary.get("B2_static"))
    check_runs = wait_until("check runs", lambda: (lambda c: c if len(c) >= PUSHES else None)(
        get_json(f"{FAKE}/_control/check-runs")[1]), timeout=60)
    check(f"a TestPilot check run posted for each push ({len(check_runs)})", len(check_runs) == PUSHES)
    check("check runs use a scoped installation token and report shadow mode",
          all(c["auth"] == "Bearer ghs_e2eInstallationToken" and c["name"] == "TestPilot"
              and "Shadow mode" in c["output"]["summary"] for c in check_runs))
    check("check run says the full suite ran (title 'All tests ran')",
          all(c["output"]["title"].startswith("All tests ran") for c in check_runs))

    section("7. Failure handling")
    compose("stop", "ml-service")
    wait_until("ML service reported down", lambda: ml_status() == "DOWN", timeout=30)
    check("ML service stopped: backend reports it DOWN and keeps serving", system_info().get("schemaVersion"))
    files = project(PUSHES + 1)
    sha = sha_of(files, parent)
    http("POST", f"{FAKE}/_control/commit", json.dumps({"sha": sha, "parent": parent, "files": files}).encode(),
         {"Content-Type": "application/json"})
    out = run_action("select", sha, PUSHES + 1, work)
    check("ML service down: the Action still gets FULL", out.get("decision") == "FULL", out.get("_log"))
    detail = wait_until("analysis without the ML service", lambda s=out.get("selection-id", ""): (
        lambda d: d if d and (d.get("analysis") or {}).get("status") == "DONE" else None
    )(get_json(f"{APP}/api/v1/dashboard/runs/{s}", opener)[1]), timeout=120)
    sel = {x["score"]["selector"] for x in detail["shadow"]}
    check("ML service down: analysis and B2/B3 still recorded, P skipped",
          {"B2_static", "B2_B3_history"} <= sel and "P_shadow" not in sel, sel)
    compose("start", "ml-service")
    wait_until("ML service back", lambda: ml_status() == "UP", timeout=120)
    check("ML service back up", True)
    out = run_action("select", sha, PUSHES + 2, work, server="http://localhost:1")
    check("backend unreachable: the Action falls back to the full suite",
          out.get("decision") == "FULL" and out.get("reason") == "unavailable", out)

    section("8. Persistence across restarts")
    compose("restart", "postgres", "backend")
    wait_backend()
    opener = sign_in()  # sessions live in memory: sign in again
    _, page = get_json(f"{APP}/api/v1/dashboard/repositories/{repo['id']}", opener) if repo else (0, None)
    total = len((page or {}).get("runs", []))
    check(f"all {PUSHES + 1} runs still there after restarting database and backend",
          total >= PUSHES + 1 or (page or {}).get("nextBefore") is not None, total)


def main() -> int:
    parser = argparse.ArgumentParser(description="TestPilot end-to-end test")
    parser.add_argument("--keep", action="store_true", help="leave the test stack running")
    parser.add_argument("--no-build", action="store_true", help="reuse earlier images")
    args = parser.parse_args()
    print("Starting the test stack (first build takes several minutes)...", flush=True)
    compose("up", "-d", *([] if args.no_build else ["--build"]))
    try:
        with tempfile.TemporaryDirectory() as tmp:
            test(Path(tmp))
    except (TimeoutError, KeyError, TypeError, subprocess.CalledProcessError) as e:
        check("test ran to the end", False, f"{type(e).__name__}: {e}")
        print("\nLast backend log lines:")
        print(compose("logs", "--tail", "40", "backend", check_ok=False).stdout)
    finally:
        if not args.keep:
            compose("down", "-v", check_ok=False)
        else:
            print(f"\nStack left running. Dashboard: {APP}  Stop: {' '.join(COMPOSE)} down -v")
    print(f"\n{len(passed)} passed, {len(failed)} failed")
    for name in failed:
        print(f"  FAILED: {name}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
