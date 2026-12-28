#!/usr/bin/env python3
"""Re-runs, one at a time, the trial runs that reconcile.py planned as "rerun".

    python3 trial/rerun.py --github-repo Riyaa-tech/commons-csv-trial \\
        --runs results/trial/commons-csv/corrected/github_runs.csv --dry-run

A re-run is a new, real execution of the same commit with the same workflow (GitHub calls it
attempt 2). TestPilot records it as a new selection; correct.py marks it as re-executed.

One at a time, because the trial workflow allows one run at a time and GitHub cancels a run that
waits behind another. Each re-run is written to rerun_log.csv next to --runs, as it happens.
Needs the GitHub CLI logged in with write access to the trial repository, and TestPilot
reachable (run trial/preflight.py first).
"""

from __future__ import annotations

import argparse
import csv
import json
import subprocess
import sys
import time
from collections.abc import Callable
from datetime import datetime, timezone
from pathlib import Path

Gh = Callable[[list[str]], tuple[int, str]]


def gh(args: list[str]) -> tuple[int, str]:
    result = subprocess.run(["gh", "api", *args], check=False, capture_output=True, text=True)
    return result.returncode, result.stdout or result.stderr


def planned(path: Path) -> list[dict]:
    with path.open(newline="") as f:
        return [r for r in csv.DictReader(f) if r["plan"] == "rerun"]


def rerun_one(api: Gh, repo: str, run_id: str, timeout_s: int, poll_s: float,
              sleep: Callable[[float], None] = time.sleep) -> dict:
    """Starts a re-run and waits for it; returns {attempt, conclusion}."""
    code, body = api([f"repos/{repo}/actions/runs/{run_id}"])
    before = int(json.loads(body)["run_attempt"]) if code == 0 else 0
    code, body = api(["-X", "POST", f"repos/{repo}/actions/runs/{run_id}/rerun"])
    if code != 0:
        return {"attempt": "", "conclusion": f"not started: {body.strip()[:120]}"}
    waited = 0.0
    while waited < timeout_s:
        sleep(poll_s)
        waited += poll_s
        code, body = api([f"repos/{repo}/actions/runs/{run_id}"])
        if code != 0:
            continue
        info = json.loads(body)
        if int(info["run_attempt"]) > before and info["status"] == "completed":
            return {"attempt": str(info["run_attempt"]), "conclusion": info["conclusion"] or ""}
    return {"attempt": "", "conclusion": "timeout"}


def main(argv: list[str] | None = None, api: Gh = gh) -> int:
    p = argparse.ArgumentParser(description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--github-repo", required=True)
    p.add_argument("--runs", required=True, help="github_runs.csv from reconcile.py")
    p.add_argument("--dry-run", action="store_true", help="list what would be re-run")
    p.add_argument("--run-timeout", type=int, default=30 * 60)
    p.add_argument("--poll", type=float, default=20)
    args = p.parse_args(argv)

    runs = planned(Path(args.runs))
    log_path = Path(args.runs).with_name("rerun_log.csv")
    done = set()
    if log_path.exists():
        with log_path.open(newline="") as f:
            done = {r["run_id"] for r in csv.DictReader(f) if r["conclusion"] not in ("timeout", "")
                    and not r["conclusion"].startswith("not started")}
    todo = [r for r in runs if r["run_id"] not in done]
    print(f"{len(runs)} runs planned for a re-run, {len(runs) - len(todo)} already re-run.")
    for r in todo:
        print(f"  run {r['run_id']}  {r['trial_sha'][:7]}  {r['replay_label']}")
    if args.dry_run or not todo:
        return 0

    new_file = not log_path.exists()
    with log_path.open("a", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=["run_id", "trial_sha", "attempt", "conclusion",
                                               "started_at"], lineterminator="\n")
        if new_file:
            writer.writeheader()
        for r in todo:
            started = datetime.now(timezone.utc).isoformat(timespec="seconds")
            print(f"re-running {r['run_id']} ({r['replay_label']}) ...", end="", flush=True)
            result = rerun_one(api, args.github_repo, r["run_id"], args.run_timeout, args.poll)
            print(f" attempt {result['attempt'] or '?'}: {result['conclusion']}")
            writer.writerow({"run_id": r["run_id"], "trial_sha": r["trial_sha"],
                             "started_at": started, **result})
            f.flush()
            if result["conclusion"] == "timeout" or result["conclusion"].startswith("not started"):
                print("Stopped: check GitHub Actions, then run this again to continue.")
                return 1
    print(f"Done. Log: {log_path}. Next: trial/export.sh, then reconcile.py and correct.py again.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
