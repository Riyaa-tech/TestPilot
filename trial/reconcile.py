#!/usr/bin/env python3
"""Matches every GitHub Actions run of a trial repository to TestPilot's records. Read-only.

    python3 trial/reconcile.py --github-repo Riyaa-tech/commons-csv-trial \\
        --trial-clone ../commons-csv-trial --upstream-clone .replay-work \\
        --export results/trial/commons-csv/trial_runs.csv \\
        --out results/trial/commons-csv/corrected/github_runs.csv

For each run attempt it records:
  * what GitHub says (run id, attempt, event, conclusion, commit);
  * what the TestPilot Action logged (selection answered, unavailable, HTTP error; upload failed);
  * whether TestPilot has the run (selection id, uploaded results), from the export;
  * whether the commit is a *valid replayed change*: its upstream parent was replayed as its
    trial parent, and its files equal the upstream commit's files (TestPilot's own trial files
    aside). Invalid example: a trial commit whose parent is a *newer* upstream commit;
  * a plan: scored, rerun, covered by another attempt of the same commit, or why not.

It needs the GitHub CLI (`gh`, logged in) and full clones of both repositories. It changes
nothing on GitHub or in TestPilot.
"""

from __future__ import annotations

import argparse
import csv
import json
import re
import subprocess
import sys
from collections.abc import Callable
from pathlib import Path

TRIAL_WORKFLOW = "TestPilot trial"
TRIAL_PATHS = (".github/workflows/testpilot-trial.yml", ".github/testpilot-action/")
UPSTREAM_LINE = re.compile(r"^Upstream commit: ([0-9a-f]{40})$", re.MULTILINE)
COLUMNS = ["run_id", "run_attempt", "event", "workflow", "conclusion", "created_at", "trial_sha",
           "replay_label", "upstream_sha", "valid_change", "invalid_reason", "select_log",
           "report_log", "selection_id", "has_results", "plan"]

Gh = Callable[[str], str]


def gh_api(path: str) -> str:
    """GET a GitHub API path with the GitHub CLI; returns the body ('' on errors)."""
    result = subprocess.run(["gh", "api", path], check=False, capture_output=True, text=True)
    return result.stdout if result.returncode == 0 else ""


def git(repo: Path, *args: str) -> str:
    result = subprocess.run(["git", "-C", str(repo), *args], check=False, capture_output=True,
                            text=True)
    return result.stdout.strip() if result.returncode == 0 else ""


# ----------------------------------------------------------------------------- GitHub side


def list_attempts(gh: Gh, repo: str) -> list[dict]:
    """Every attempt of every run, oldest first, each with its 'test' job's log."""
    runs, page = [], 1
    while True:
        body = json.loads(gh(f"repos/{repo}/actions/runs?per_page=100&page={page}") or "{}")
        batch = body.get("workflow_runs", [])
        runs += batch
        if len(batch) < 100:
            break
        page += 1
    attempts = []
    for run in sorted(runs, key=lambda r: (r["created_at"], r["id"])):
        for n in range(1, int(run.get("run_attempt") or 1) + 1):
            attempt = run if n == run.get("run_attempt") else json.loads(
                gh(f"repos/{repo}/actions/runs/{run['id']}/attempts/{n}") or "{}") or run
            jobs = json.loads(gh(f"repos/{repo}/actions/runs/{run['id']}/attempts/{n}/jobs") or "{}")
            log = ""
            if run.get("name") == TRIAL_WORKFLOW:
                job = next((j for j in jobs.get("jobs", []) if j.get("name") == "test"), None)
                log = gh(f"repos/{repo}/actions/jobs/{job['id']}/logs") if job else ""
            attempts.append({"run_id": str(run["id"]), "run_attempt": str(n),
                             "event": run.get("event", ""), "workflow": run.get("name", ""),
                             "conclusion": attempt.get("conclusion") or "",
                             "created_at": attempt.get("run_started_at") or run.get("created_at", ""),
                             "trial_sha": run.get("head_sha", ""), "log": log})
    return attempts


def read_log(log: str) -> tuple[str, str]:
    """(select, report) outcome from the Action's log lines. Examples:
    ('answered FULL', ''), ('unavailable URLError', 'no selection'), ('answered FULL', 'HTTP 530')."""
    select = report = ""
    if m := re.search(r"TestPilot unavailable \((\w+)\)", log):
        select = f"unavailable {m.group(1)}"
    elif m := re.search(r"TestPilot answered (\d{3})\. Running all tests", log):
        select = f"HTTP {m.group(1)}"
    elif m := re.search(r"title=TestPilot::(FULL|EXPANDED|SELECTIVE)\b|\]\s*(FULL|EXPANDED|SELECTIVE): ",
                        log):
        select = f"answered {m.group(1) or m.group(2)}"
    if m := re.search(r"Could not upload results \((\d{3})", log):
        report = f"HTTP {m.group(1)}"
    elif "No TestPilot selection for this run" in log:
        report = "no selection"
    elif "No test reports found" in log:
        report = "no reports"
    return select, report


# ----------------------------------------------------------------------------- git side


def project_files(repo: Path, sha: str, skip: tuple[str, ...]) -> set[str]:
    """'mode blob path' lines of a commit, without the skipped paths (blob ids are content
    hashes, so two repositories can be compared)."""
    lines = git(repo, "ls-tree", "-r", sha).splitlines()
    return {line for line in lines if not line.split("\t", 1)[1].startswith(skip)}


def check_change(trial: Path, upstream: Path, sha: str) -> tuple[str, str, str]:
    """(replay label, upstream sha, problem or '') for one trial commit."""
    message = git(trial, "log", "-1", "--format=%B", sha)
    if not message:
        return "", "", "commit not in the trial clone"
    label = message.splitlines()[0]
    m = UPSTREAM_LINE.search(message)
    if not m:
        return label, "", "not a replayed commit"
    up = m.group(1)
    if project_files(trial, sha, TRIAL_PATHS) != project_files(upstream, up, (".github/workflows/",)):
        return label, up, "files differ from the upstream commit"
    parent = git(trial, "rev-parse", "--verify", "-q", f"{sha}^")
    if not parent:
        return label, up, "first commit of the trial repository: no change to analyse"
    m = UPSTREAM_LINE.search(git(trial, "log", "-1", "--format=%B", parent))
    up_parent = git(upstream, "rev-parse", "--verify", "-q", f"{up}^")
    if not m or m.group(1) != up_parent:
        got = m.group(1)[:7] if m else "a non-replayed commit"
        return label, up, (f"replay artifact: trial parent copies {got}, upstream parent is "
                           f"{up_parent[:7] or 'none'}")
    return label, up, ""


# ----------------------------------------------------------------------------- joining


def read_export(path: Path) -> dict[tuple[str, str], dict]:
    with path.open(newline="") as f:
        return {(r["run_id"], r["run_attempt"]): r for r in csv.DictReader(f)}


def reconcile(attempts: list[dict], export: dict[tuple[str, str], dict],
              change: Callable[[str], tuple[str, str, str]]) -> list[dict]:
    rows = []
    for a in attempts:
        row = {k: a.get(k, "") for k in COLUMNS}
        row["select_log"], row["report_log"] = read_log(a.get("log", ""))
        record = export.get((a["run_id"], a["run_attempt"]))
        row["selection_id"] = record["selection_id"] if record else ""
        row["has_results"] = "true" if record and record.get("run_kind") else "false"
        if a["workflow"] == TRIAL_WORKFLOW:
            row["replay_label"], row["upstream_sha"], row["invalid_reason"] = change(a["trial_sha"])
            row["valid_change"] = "false" if row["invalid_reason"] else "true"
        rows.append(row)
    for row in rows:
        row["plan"] = plan(row, rows)
    return rows


def plan(row: dict, rows: list[dict]) -> str:
    if row["workflow"] != TRIAL_WORKFLOW:
        return "not a trial run"
    if row["valid_change"] != "true":
        return "exclude" if row["selection_id"] else "no rerun (invalid change)"
    if row["has_results"] == "true":
        return "scored"
    other = next((r for r in rows if r is not row and r["trial_sha"] == row["trial_sha"]
                  and r["has_results"] == "true"), None)
    if other:
        return f"covered by run {other['run_id']} attempt {other['run_attempt']}"
    return "rerun"


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--github-repo", required=True, help="OWNER/NAME of the trial repository")
    p.add_argument("--trial-clone", required=True, help="full clone of the trial repository")
    p.add_argument("--upstream-clone", required=True, help="full clone of the upstream project")
    p.add_argument("--export", required=True, help="trial_runs.csv exported from TestPilot")
    p.add_argument("--out", required=True, help="where to write github_runs.csv")
    args = p.parse_args(argv)

    trial, upstream = Path(args.trial_clone), Path(args.upstream_clone)
    if git(trial, "rev-parse", "--is-shallow-repository") != "false":
        print("The trial clone is shallow: fetch its full history first (git fetch --unshallow).")
        return 2
    attempts = list_attempts(gh_api, args.github_repo)
    rows = reconcile(attempts, read_export(Path(args.export)),
                     lambda sha: check_change(trial, upstream, sha))
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=COLUMNS, lineterminator="\n")
        writer.writeheader()
        writer.writerows(rows)
    counts: dict[str, int] = {}
    for row in rows:
        key = row["plan"].split(" run ")[0]
        counts[key] = counts.get(key, 0) + 1
    print(f"wrote {out}: {len(rows)} run attempts")
    for key, n in sorted(counts.items()):
        print(f"  {key}: {n}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
