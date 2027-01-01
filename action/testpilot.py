#!/usr/bin/env python3
"""TestPilot GitHub Action helper (Python standard library only).

    testpilot.py select   build the code update record from git, send it to TestPilot,
                          write the tests to run to $GITHUB_OUTPUT
    testpilot.py report   send the JUnit XML results of the tests that ran
    testpilot.py record   print the code update record (for checking it by hand)

The code update record is what TestPilot analyses. It holds the raw output of the git commands,
exactly as git prints it, plus the GitHub push event and the Java sources of the new version:

    {
      "schema": "testpilot.update/v1",
      "repository": "owner/name", "branch": "main", "before": "<sha>", "after": "<sha>",
      "event": { ...GitHub push event payload, as GitHub delivers it... },
      "git": {
        "log":        `git log --format=... before..after`,
        "nameStatus": `git diff --name-status -M before after`,
        "diff":       `git diff -U0 -M before after`,
        "blame":      {"path": `git blame --porcelain -L a,b before -- path`, ...}
      },
      "buildTool": "maven" | "gradle" | "unknown",
      "buildFiles": ["pom.xml", ...],
      "files": {"src/main/java/.../Order.java": "<source at 'after'>", ...}
    }

Authorization: a GitHub Actions OIDC token (the job needs `permissions: id-token: write`; GitHub
signs a token naming the repository, with TestPilot's address as audience, so no secret is needed),
or a project token in TESTPILOT_TOKEN (manual setups).

If TestPilot can't be reached or answers with an error, the Action runs the full test suite.
"""

from __future__ import annotations

import glob
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

SCHEMA = "testpilot.update/v1"
ZERO_SHA = "0" * 40
LOG_FORMAT = "%H%x1f%P%x1f%an%x1f%ae%x1f%aI%x1f%s%x1e"
BUILD_FILES = ("pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle",
               "settings.gradle.kts", "gradle.properties")
MAX_SOURCE_BYTES = 8 * 1024 * 1024   # Java sources sent with one record
MAX_BLAME_FILES = 60
CLASS_NAME = re.compile(r"^[A-Za-z_$][\w$]*(\.[A-Za-z_$][\w$]*)*$")
HUNK = re.compile(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")


# ----------------------------------------------------------------------------- git


def git(repo: Path, *args: str, check: bool = True) -> str:
    proc = subprocess.run(["git", "-C", str(repo), *args], capture_output=True, text=True,
                          encoding="utf-8", errors="replace", check=False)
    if check and proc.returncode != 0:
        raise RuntimeError(f"git {' '.join(args)} failed: {proc.stderr.strip()}")
    return proc.stdout


def has_commit(repo: Path, sha: str) -> bool:
    return subprocess.run(["git", "-C", str(repo), "cat-file", "-e", f"{sha}^{{commit}}"],
                          capture_output=True, check=False).returncode == 0


def empty_tree(repo: Path) -> str:
    return git(repo, "hash-object", "-t", "tree", "/dev/null").strip()


def old_ranges(diff: str) -> dict[str, list[tuple[int, int]]]:
    """For each file the diff modifies: the line ranges of the OLD version that were changed."""
    ranges: dict[str, list[tuple[int, int]]] = {}
    current = None
    for line in diff.splitlines():
        if line.startswith("--- "):
            current = line[6:] if line.startswith("--- a/") else None
        elif line.startswith("@@") and current:
            m = HUNK.match(line)
            if m:
                start, count = int(m.group(1)), int(m.group(2) or 1)
                if count > 0:
                    ranges.setdefault(current, []).append((start, start + count - 1))
    return ranges


def build_record(repo: Path, before: str | None, after: str = "HEAD", repository: str = "",
                 branch: str = "", event: dict | None = None) -> dict:
    """The code update record for the change before..after (see the module docstring)."""
    after = git(repo, "rev-parse", after).strip()
    if not before or before == ZERO_SHA or not has_commit(repo, before):
        before = None  # first push, or history not fetched: compare with the parent commit
    if before is None:
        parent = git(repo, "rev-parse", "--verify", "-q", f"{after}^", check=False).strip()
        before = parent or None
    base = before or empty_tree(repo)
    log_range = [f"{before}..{after}"] if before else ["-1", after]
    diff = git(repo, "diff", "--no-color", "--no-ext-diff", "-U0", "-M", base, after)
    name_status = git(repo, "diff", "--name-status", "-M", base, after)

    blame: dict[str, str] = {}
    if before:
        for path, spans in list(old_ranges(diff).items())[:MAX_BLAME_FILES]:
            if not path.endswith(".java"):
                continue
            args = ["blame", "--porcelain"]
            for start, end in spans:
                args += ["-L", f"{start},{end}"]
            blame[path] = git(repo, *args, before, "--", path, check=False)

    files: dict[str, str] = {}
    total = 0
    tree = git(repo, "ls-tree", "-r", "--name-only", "-z", after).split("\0")
    for path in sorted(p for p in tree if p.endswith(".java")):
        content = git(repo, "show", f"{after}:{path}", check=False)
        total += len(content.encode())
        if total > MAX_SOURCE_BYTES:
            break
        files[path] = content
    build_files = [p for p in tree if p.split("/")[-1] in BUILD_FILES]
    names = {p.split("/")[-1] for p in build_files}
    tool = "maven" if "pom.xml" in names else "gradle" if names & {"build.gradle", "build.gradle.kts"} else "unknown"

    return {
        "schema": SCHEMA, "repository": repository, "branch": branch,
        "before": before or "", "after": after, "event": event or {},
        "git": {"log": git(repo, "log", f"--format={LOG_FORMAT}", *log_range),
                "nameStatus": name_status, "diff": diff, "blame": blame},
        "buildTool": tool, "buildFiles": sorted(build_files), "files": files,
    }


# ----------------------------------------------------------------------------- GitHub Actions


def log(kind: str, message: str) -> None:
    print(f"::{kind}::{message}", flush=True)


def set_outputs(values: dict[str, str]) -> None:
    path = os.environ.get("GITHUB_OUTPUT")
    lines = "".join(f"{k}={v}\n" for k, v in values.items())
    if path:
        with open(path, "a", encoding="utf-8") as f:
            f.write(lines)
    else:
        print(lines, end="")


def summary(markdown: str) -> None:
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a", encoding="utf-8") as f:
            f.write(markdown + "\n")


def post(url: str, token: str, body: dict, timeout: float) -> tuple[int, dict]:
    data = json.dumps(body).encode()
    req = urllib.request.Request(url, data=data, method="POST", headers={
        "Content-Type": "application/json", "Authorization": f"Bearer {token}",
        "User-Agent": "testpilot-action"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except ValueError:
            return e.code, {}


def oidc_token(env: dict[str, str], audience: str, timeout: float = 30) -> str:
    """Asks GitHub for an OIDC token for this job (available with `permissions: id-token: write`)."""
    url, bearer = env.get("ACTIONS_ID_TOKEN_REQUEST_URL"), env.get("ACTIONS_ID_TOKEN_REQUEST_TOKEN")
    if not url or not bearer:
        raise RuntimeError("no OIDC token available: add 'permissions: id-token: write' to the workflow")
    sep = "&" if "?" in url else "?"
    req = urllib.request.Request(f"{url}{sep}audience={urllib.parse.quote(audience, safe='')}",
                                 headers={"Authorization": f"bearer {bearer}", "User-Agent": "testpilot-action"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        value = json.loads(r.read() or b"{}").get("value", "")
    if not value:
        raise RuntimeError("GitHub returned no OIDC token")
    return value


def credential(env: dict[str, str], server: str) -> str:
    """The project token if one is set, otherwise a fresh GitHub OIDC token for this server."""
    token = env.get("TESTPILOT_TOKEN", "").strip()
    return token if token else oidc_token(env, server)


def full(reason: str) -> dict[str, str]:
    return {"mode": "FULL", "reason": reason, "tests": "", "maven-args": "", "gradle-args": "",
            "update-id": ""}


def outputs_for(answer: dict) -> dict[str, str]:
    """Turns TestPilot's answer into the step outputs; anything odd means the full suite."""
    mode = answer.get("mode")
    if mode == "NONE":   # nothing observable changed: no tests to run
        return {**full(str(answer.get("reason", ""))[:200]), "mode": "NONE",
                "update-id": str(answer.get("updateId", ""))}
    tests = [t.get("testClass", "") for t in answer.get("tests", []) if isinstance(t, dict)]
    if mode not in ("SELECTIVE", "EXPANDED") or not tests or not all(CLASS_NAME.match(t) for t in tests):
        return {**full(str(answer.get("reason", "full suite"))[:200]),
                "update-id": str(answer.get("updateId", ""))}
    return {
        "mode": mode, "reason": str(answer.get("reason", ""))[:200], "tests": ",".join(tests),
        "maven-args": f"-Dtest={','.join(tests)} -Dsurefire.failIfNoSpecifiedTests=false",
        "gradle-args": " ".join(f"--tests {t}" for t in tests),
        "update-id": str(answer.get("updateId", "")),
    }


def select(env: dict[str, str]) -> dict[str, str]:
    server = env.get("TESTPILOT_URL", "").rstrip("/")
    if not server:
        log("warning", "TESTPILOT_URL missing: running all tests.")
        return full("not configured")
    if not server.startswith("https://") and not env.get("TESTPILOT_ALLOW_HTTP"):
        log("warning", "TESTPILOT_URL must start with https://: running all tests.")
        return full("insecure url")
    try:
        token = credential(env, server)
    except (OSError, RuntimeError, ValueError) as e:
        log("warning", f"No TestPilot authorization ({e}): running all tests.")
        return full("no authorization")
    event: dict = {}
    if env.get("GITHUB_EVENT_PATH") and Path(env["GITHUB_EVENT_PATH"]).is_file():
        event = json.loads(Path(env["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))
    try:
        record = build_record(Path(env.get("GITHUB_WORKSPACE", ".")), event.get("before"),
                              env.get("GITHUB_SHA", "HEAD"), env.get("GITHUB_REPOSITORY", ""),
                              env.get("GITHUB_REF_NAME", ""), event)
        status, answer = post(f"{server}/api/actions/updates", token, record,
                              float(env.get("TESTPILOT_TIMEOUT", "60")))
    except (OSError, RuntimeError, ValueError) as e:
        log("warning", f"TestPilot unavailable ({type(e).__name__}): running all tests.")
        return full("testpilot unavailable")
    if status != 200:
        log("warning", f"TestPilot answered HTTP {status}: running all tests.")
        return full(f"http {status}")
    out = outputs_for(answer)
    log("notice", f"TestPilot: {out['mode']} - {out['reason']}")
    lines = [f"| `{t['testClass']}` | {t.get('confidence', 0):.2f} | {t.get('reason', '')} |"
             for t in answer.get("tests", []) if isinstance(t, dict)]
    summary(f"### TestPilot: {out['mode']}\n{out['reason']}\n\n"
            + ("| Test class | Confidence | Reason |\n|---|---:|---|\n" + "\n".join(lines) if lines else ""))
    return out


def parse_junit(paths: list[str]) -> list[dict]:
    """Per test class: tests, failures, errors, skipped, timeMs (Surefire / Gradle JUnit XML)."""
    classes: dict[str, dict] = {}
    for path in paths:
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError):
            continue
        for suite in [root] if root.tag == "testsuite" else root.findall("testsuite"):
            name = suite.get("name", "").split("$", 1)[0]
            if not CLASS_NAME.match(name):
                continue
            c = classes.setdefault(name, {"testClass": name, "tests": 0, "failures": 0,
                                          "errors": 0, "skipped": 0, "timeMs": 0})
            for key in ("tests", "failures", "errors", "skipped"):
                c[key] += int(float(suite.get(key) or 0))
            c["timeMs"] += int(float((suite.get("time") or "0").replace(",", "")) * 1000)
    return sorted(classes.values(), key=lambda c: c["testClass"])


def report(env: dict[str, str]) -> int:
    server = env.get("TESTPILOT_URL", "").rstrip("/")
    update_id = env.get("TESTPILOT_UPDATE_ID", "")
    if not (server and update_id.isdigit()):
        log("notice", "No TestPilot update for this run: results not sent.")
        return 0
    try:
        token = credential(env, server)   # a fresh OIDC token: the one from "select" may have expired
    except (OSError, RuntimeError, ValueError) as e:
        log("warning", f"Could not send test results to TestPilot: {e}")
        return 0
    pattern = env.get("TESTPILOT_REPORTS",
                      "**/target/surefire-reports/TEST-*.xml,**/build/test-results/test/TEST-*.xml")
    paths = sorted({p for pat in pattern.split(",") for p in glob.glob(pat.strip(), recursive=True)})
    results = parse_junit(paths)
    try:
        status, _ = post(f"{server}/api/actions/updates/{update_id}/results", token,
                         {"mode": env.get("TESTPILOT_MODE", "FULL"), "classes": results}, 60)
    except OSError as e:
        status = f"unreachable ({type(e).__name__})"
    if status not in (200, 201):
        log("warning", f"Could not send test results to TestPilot: {status}")
    return 0  # never fail the build because of TestPilot


def main(argv: list[str]) -> int:
    command = argv[1] if len(argv) > 1 else ""
    env = dict(os.environ)
    if command == "select":
        set_outputs(select(env))
        return 0
    if command == "report":
        return report(env)
    if command == "record":
        before = argv[2] if len(argv) > 2 else None
        print(json.dumps(build_record(Path("."), before), indent=1))
        return 0
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
