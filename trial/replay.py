#!/usr/bin/env python3
"""Replay a real project's commit history into a trial repository, one push per commit.

Why: real CI runs on real code changes, but in two days instead of two years. Each pushed
commit triggers the trial workflow; TestPilot sees it like any other push.

Example:
    python3 trial/replay.py \\
        --upstream https://github.com/apache/commons-csv.git --count 40 \\
        --target git@github.com:YOU/commons-csv-trial.git --github-repo YOU/commons-csv-trial

How each replayed commit is built (upstream commit C → replayed commit C'):
  * C' has exactly C's files, minus C's own .github/workflows (so the project's CI doesn't run),
    plus the TestPilot trial workflow and a copy of the TestPilot Action. Those additions are the
    same in every C', so the change from one C' to the next equals the change upstream.
  * C' gets a neutral message ("Replay 3/40 of commons-csv@ab12cd3") and a neutral author.
    Original messages are not copied: a "Fixes #12" in them would close issue 12 in YOUR
    repository, and @mentions would point at people who never asked to be in the trial.
  * History is linear: the upstream first-parent chain.

The script waits for each workflow run to finish before the next push (needs the GitHub CLI
`gh`, logged in). Progress is saved in a state file, so an interrupted replay can resume.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
import time
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_WORKFLOW = REPO_ROOT / "trial" / "workflow" / "testpilot-trial.yml"
DEFAULT_ACTION = REPO_ROOT / "action"
WORKFLOW_PATH = ".github/workflows/testpilot-trial.yml"
ACTION_PATH = ".github/testpilot-action"
AUTHOR = {"GIT_AUTHOR_NAME": "TestPilot replay", "GIT_AUTHOR_EMAIL": "replay@testpilot.invalid",
          "GIT_COMMITTER_NAME": "TestPilot replay",
          "GIT_COMMITTER_EMAIL": "replay@testpilot.invalid"}
SHA = re.compile(r"^[0-9a-f]{40}$")


def git(repo: Path, *args: str, env: dict[str, str] | None = None, input: str | None = None) -> str:
    result = subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True,
                            text=True, input=input, env={**os.environ, **(env or {})})
    return result.stdout.strip()


def action_files(action_dir: Path) -> dict[str, Path]:
    """The Action's files to copy: action.yml files and the script, no tests or caches."""
    files = {}
    for path in sorted(action_dir.rglob("*")):
        rel = path.relative_to(action_dir).as_posix()
        if path.is_file() and (rel.endswith("action.yml") or rel.startswith("scripts/")) \
                and "__pycache__" not in rel:
            files[f"{ACTION_PATH}/{rel}"] = path
    return files


def commits_to_replay(work: Path, branch: str, count: int, start: str | None) -> list[str]:
    """Upstream first-parent commits, oldest first: the last `count`, or those after `start`."""
    spec = f"{start}..{branch}" if start else branch
    shas = git(work, "rev-list", "--first-parent", "--reverse", spec).split()
    return shas[-count:] if count else shas


def build_commit(work: Path, upstream_sha: str, parent: str | None, extra: dict[str, Path],
                 message: str) -> str:
    """Creates C' (see the module docstring) and returns its sha."""
    with tempfile.TemporaryDirectory() as tmp:
        now = f"{int(time.time())} +0000"
        env = {"GIT_INDEX_FILE": str(Path(tmp) / "index"), **AUTHOR,
               "GIT_AUTHOR_DATE": now, "GIT_COMMITTER_DATE": now}
        git(work, "read-tree", upstream_sha, env=env)
        git(work, "rm", "--cached", "-r", "-q", "--ignore-unmatch", ".github/workflows", env=env)
        git(work, "rm", "--cached", "-r", "-q", "--ignore-unmatch", ACTION_PATH, env=env)
        for path, source in extra.items():
            blob = git(work, "hash-object", "-w", str(source))
            git(work, "update-index", "--add", "--cacheinfo", f"100644,{blob},{path}", env=env)
        tree = git(work, "write-tree", env=env)
        args = ["commit-tree", tree, "-m", message] + (["-p", parent] if parent else [])
        return git(work, *args, env=env)


def resume_problem(done: list[dict], shas: list[str]) -> str | None:
    """Why the saved progress can't continue this list of commits, or None if it can.

    Resuming is only safe when the commits already replayed are exactly the *first* commits of
    the list, in the same order. Example of what this prevents: a 3-commit test replay (the 3
    newest commits) followed by a 40-commit replay with the same state file. Without this check
    the 3 were skipped as "done" and commit 1 of 40 was built on top of the newest commit, so its
    change ran backwards through history.
    """
    replayed = [d["upstream"] for d in done]
    if replayed == shas[:len(replayed)]:
        return None
    return ("the state file holds a different replay (other --count, --start or upstream). "
            "Use a new --state file and a new, empty trial repository or branch.")


def target_problem(work: Path, target: str, branch: str, done: list[dict]) -> str | None:
    """Why the target branch isn't where the saved progress expects it, or None if it is."""
    out = git(work, "ls-remote", target, f"refs/heads/{branch}")
    head = out.split()[0] if out else None
    expected = done[-1]["replayed"] if done else None
    if head == expected:
        return None
    if expected is None:
        return (f"branch {branch} of the target already has commits ({head[:7]}) but there is no "
                "state file. Use a new, empty trial repository or branch.")
    found = head[:7] if head else "no branch"
    return (f"branch {branch} of the target is at {found}, but the state file's last replayed "
            f"commit is {expected[:7]}. Someone else pushed, or this is another target.")


def wait_for_run(github_repo: str, sha: str, timeout_s: int, poll_s: int) -> str:
    """Waits until the workflow run for `sha` has finished; returns its conclusion."""
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        out = subprocess.run(
            ["gh", "api", f"repos/{github_repo}/actions/runs?head_sha={sha}&per_page=5",
             "--jq", "[.workflow_runs[] | {status, conclusion}]"],
            check=False, capture_output=True, text=True)
        runs = json.loads(out.stdout) if out.returncode == 0 and out.stdout.strip() else []
        if runs and all(r["status"] == "completed" for r in runs):
            return runs[0]["conclusion"] or "unknown"
        time.sleep(poll_s)
    return "timeout"


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--upstream", required=True, help="git URL or path of the real project")
    p.add_argument("--branch", default="HEAD", help="upstream branch to follow (default: its default)")
    p.add_argument("--count", type=int, default=40, help="how many latest commits (0 = all after --start)")
    p.add_argument("--start", help="replay only commits after this upstream sha")
    p.add_argument("--target", required=True, help="push URL of the trial repository")
    p.add_argument("--target-branch", default="main")
    p.add_argument("--github-repo", help="OWNER/NAME of the trial repository, to wait for each run")
    p.add_argument("--no-wait", action="store_true", help="don't wait for runs (for testing only)")
    p.add_argument("--run-timeout", type=int, default=45 * 60, help="seconds to wait per run")
    p.add_argument("--poll", type=int, default=20, help="seconds between checks of a run")
    p.add_argument("--work-dir", default=".replay-work", help="where to keep the upstream clone")
    p.add_argument("--state", default="replay-state.json", help="progress file (to resume)")
    p.add_argument("--workflow", default=str(DEFAULT_WORKFLOW))
    p.add_argument("--action-dir", default=str(DEFAULT_ACTION))
    p.add_argument("--dry-run", action="store_true", help="build the commits, push nothing")
    args = p.parse_args(argv)

    if not args.no_wait and not args.dry_run and not args.github_repo:
        p.error("--github-repo is needed to wait for each run (or pass --no-wait)")

    work = Path(args.work_dir).resolve()
    if not work.exists():
        print(f"Cloning {args.upstream} ...")
        subprocess.run(["git", "clone", "--bare", "--quiet", args.upstream, str(work)], check=True)
    name = Path(args.upstream.rstrip("/")).name.removesuffix(".git")

    state_file = Path(args.state)
    state = json.loads(state_file.read_text()) if state_file.exists() else {"done": []}
    done: list[dict] = state["done"]
    if done and done[0].get("target") != args.target:
        print(f"{state_file} belongs to another target ({done[0].get('target')}). Use another --state.")
        return 2

    shas = commits_to_replay(work, args.branch, args.count, args.start)
    problem = resume_problem(done, shas) or target_problem(work, args.target, args.target_branch, done)
    if problem:
        print(f"Stopped before pushing anything: {problem}")
        return 2
    extra = {WORKFLOW_PATH: Path(args.workflow), **action_files(Path(args.action_dir))}
    parent = done[-1]["replayed"] if done else None
    print(f"{len(shas)} upstream commits, {len(done)} already replayed.")

    for i, upstream_sha in enumerate(shas[len(done):], start=len(done) + 1):
        message = f"Replay {i}/{len(shas)} of {name}@{upstream_sha[:7]}\n\nUpstream commit: {upstream_sha}\n"
        replayed = build_commit(work, upstream_sha, parent, extra, message)
        print(f"[{i}/{len(shas)}] {upstream_sha[:7]} -> {replayed[:7]}", end="", flush=True)
        entry = {"index": i, "upstream": upstream_sha, "replayed": replayed, "target": args.target,
                 "conclusion": "not pushed"}
        if not args.dry_run:
            git(work, "push", "--quiet", args.target, f"{replayed}:refs/heads/{args.target_branch}")
            # Saved straight after the push: if this script stops while waiting, the next start
            # knows the branch already holds this commit.
            entry["conclusion"] = "pushed"
            done.append(entry)
            state_file.write_text(json.dumps(state, indent=2))
            if not args.no_wait:
                entry["conclusion"] = wait_for_run(args.github_repo, replayed, args.run_timeout, args.poll)
                state_file.write_text(json.dumps(state, indent=2))
        print(f"  {entry['conclusion']}")
        parent = replayed
        if entry["conclusion"] == "timeout":
            print("A run didn't finish in time. Check GitHub Actions, then run this again to resume.")
            return 1
    print("Replay finished.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
