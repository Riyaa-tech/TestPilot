"""rerun.py with a stand-in for the GitHub API (no network)."""

from __future__ import annotations

import csv
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import rerun  # noqa: E402


class FakeGitHub:
    """Each re-run finishes after two polls with the given conclusion."""

    def __init__(self, conclusion="success", refuse=()):
        self.attempts: dict[str, int] = {}
        self.polls: dict[str, int] = {}
        self.calls: list[list[str]] = []
        self.conclusion, self.refuse = conclusion, set(refuse)

    def __call__(self, args):
        self.calls.append(args)
        run_id = args[-1].split("/")[-2] if args[0] == "-X" else args[-1].split("/")[-1]
        if args[0] == "-X":
            if run_id in self.refuse:
                return 1, "HTTP 403: Must have admin rights"
            self.attempts[run_id] = self.attempts.get(run_id, 1) + 1
            self.polls[run_id] = 0
            return 0, ""
        self.polls[run_id] = self.polls.get(run_id, 0) + 1
        attempt = self.attempts.get(run_id, 1)
        status = "completed" if attempt == 1 or self.polls[run_id] > 2 else "in_progress"
        return 0, json.dumps({"run_attempt": attempt, "status": status,
                              "conclusion": self.conclusion if status == "completed" else None})


def write_runs(tmp_path: Path) -> Path:
    path = tmp_path / "github_runs.csv"
    with path.open("w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=["run_id", "trial_sha", "replay_label", "plan"])
        w.writeheader()
        w.writerow({"run_id": "11", "trial_sha": "a" * 40, "replay_label": "Replay 8/40", "plan": "rerun"})
        w.writerow({"run_id": "12", "trial_sha": "b" * 40, "replay_label": "Replay 9/40", "plan": "scored"})
        w.writerow({"run_id": "13", "trial_sha": "c" * 40, "replay_label": "Replay 30/40", "plan": "rerun"})
    return path


def args(path, *extra):
    return ["--github-repo", "me/trial", "--runs", str(path), "--poll", "0", *extra]


def log_rows(path: Path) -> list[dict]:
    with path.with_name("rerun_log.csv").open(newline="") as f:
        return list(csv.DictReader(f))


def test_dry_run_lists_only_planned_runs_and_starts_nothing(tmp_path, capsys):
    fake = FakeGitHub()
    assert rerun.main(args(write_runs(tmp_path), "--dry-run"), api=fake) == 0
    out = capsys.readouterr().out
    assert "2 runs planned" in out and "Replay 8/40" in out and "Replay 9/40" not in out
    assert fake.calls == []


def test_reruns_one_at_a_time_and_logs_each(tmp_path):
    fake = FakeGitHub()
    path = write_runs(tmp_path)
    assert rerun.main(args(path), api=fake) == 0

    posts = [c for c in fake.calls if c[0] == "-X"]
    assert [c[2] for c in posts] == ["repos/me/trial/actions/runs/11/rerun",
                                     "repos/me/trial/actions/runs/13/rerun"]
    # Run 13 was started only after run 11 had finished.
    first_13 = next(i for i, c in enumerate(fake.calls) if c[-1].endswith("/13/rerun"))
    assert fake.polls["11"] > 2 and all("/13" not in c[-1] for c in fake.calls[:first_13 - 1])
    assert [(r["run_id"], r["attempt"], r["conclusion"]) for r in log_rows(path)] == [
        ("11", "2", "success"), ("13", "2", "success")]


def test_a_failing_test_run_is_recorded_not_retried(tmp_path):
    path = write_runs(tmp_path)
    assert rerun.main(args(path), api=FakeGitHub(conclusion="failure")) == 0
    assert [r["conclusion"] for r in log_rows(path)] == ["failure", "failure"]


def test_stops_when_github_refuses_and_resumes_later(tmp_path):
    path = write_runs(tmp_path)
    assert rerun.main(args(path), api=FakeGitHub(refuse={"13"})) == 1
    assert [r["run_id"] for r in log_rows(path)] == ["11", "13"]

    fake = FakeGitHub()
    assert rerun.main(args(path), api=fake) == 0  # only 13 again; 11 is done
    assert [c[2] for c in fake.calls if c[0] == "-X"] == ["repos/me/trial/actions/runs/13/rerun"]
