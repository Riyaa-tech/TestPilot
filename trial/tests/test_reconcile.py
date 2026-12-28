"""reconcile.py: log reading, change checks (local git repositories) and plans."""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parent))
from test_replay import commit, run  # noqa: E402

import reconcile  # noqa: E402
import replay  # noqa: E402

# Lines as they appear in GitHub's raw job logs (timestamps removed).
LOG_OK = "##[notice]FULL: Shadow mode: TestPilot records what it would select, but runs all tests.\n"
LOG_DOWN = ("##[warning]TestPilot unavailable (URLError). Running all tests.\n"
            "##[notice]No TestPilot selection for this run: results not uploaded.\n")
LOG_530 = ("##[warning]TestPilot answered 530. Running all tests.\n"
           "##[notice]No TestPilot selection for this run: results not uploaded.\n")
LOG_UPLOAD_530 = LOG_OK + "##[warning]Could not upload results (530 ).\n"


def test_reads_what_the_action_logged():
    assert reconcile.read_log(LOG_OK) == ("answered FULL", "")
    assert reconcile.read_log(LOG_DOWN) == ("unavailable URLError", "no selection")
    assert reconcile.read_log(LOG_530) == ("HTTP 530", "no selection")
    assert reconcile.read_log(LOG_UPLOAD_530) == ("answered FULL", "HTTP 530")
    # The workflow's own script text (echoed by GitHub) is not an outcome.
    assert reconcile.read_log('echo "::warning title=TestPilot::python3 not found"') == ("", "")


def attempt(run_id, sha, n="1", workflow=reconcile.TRIAL_WORKFLOW, log=LOG_OK):
    return {"run_id": run_id, "run_attempt": n, "event": "push", "workflow": workflow,
            "conclusion": "success", "created_at": "", "trial_sha": sha, "log": log}


def test_plans_each_run():
    attempts = [attempt("1", "aaa", log=LOG_DOWN), attempt("1", "aaa", n="2"),  # re-run recorded
                attempt("2", "bbb"), attempt("3", "ccc", log=LOG_UPLOAD_530),
                attempt("4", "ddd", log=LOG_DOWN), attempt("5", "eee"), attempt("6", "aaa",
                                                                                  workflow="Dependabot")]
    export = {("1", "2"): {"selection_id": "10", "run_kind": "FULL"},
              ("2", "1"): {"selection_id": "11", "run_kind": "FULL"},
              ("3", "1"): {"selection_id": "12", "run_kind": ""},
              ("5", "1"): {"selection_id": "13", "run_kind": "FULL"}}
    invalid = {"eee": "replay artifact: ...", "ddd": ""}

    rows = reconcile.reconcile(attempts, export, lambda sha: ("label", "up", invalid.get(sha, "")))

    assert [r["plan"] for r in rows] == [
        "covered by run 1 attempt 2", "scored", "scored", "rerun", "rerun", "exclude",
        "not a trial run"]
    assert rows[3]["has_results"] == "false" and rows[3]["selection_id"] == "12"


def build_upstream(tmp_path: Path) -> tuple[Path, list[str]]:
    repo = tmp_path / "up"
    repo.mkdir()
    run(repo, "init", "-q", "-b", "master")
    shas = [commit(repo, {"A.java": f"class A {{ int v = {i}; }}\n"}, f"c{i}") for i in range(4)]
    return repo, shas


def test_finds_the_replay_artifact_of_the_first_trial(tmp_path):
    """Rebuilds the first trial's history with replay.build_commit: the 2 newest commits as a
    test replay, then all 4 on top. Only the stacked commit and the root are invalid."""
    up, shas = build_upstream(tmp_path)
    work = tmp_path / "up"
    extra = {replay.WORKFLOW_PATH: replay.DEFAULT_WORKFLOW}
    parent, trial = None, []
    for i, sha in enumerate(shas[2:] + shas[:2]):
        parent = replay.build_commit(work, sha, parent, extra, f"Replay {i}\n\nUpstream commit: {sha}\n")
        trial.append(parent)

    results = [reconcile.check_change(work, up, t)[2] for t in trial]

    assert results[0].startswith("first commit")
    assert results[1] == ""                      # newest-1 -> newest: a real upstream change
    assert results[2].startswith("replay artifact: trial parent copies " + shas[3][:7])
    assert results[3] == ""                      # c0 -> c1: real


def test_a_commit_whose_files_differ_from_upstream_is_invalid(tmp_path):
    up, shas = build_upstream(tmp_path)
    trial = replay.build_commit(up, shas[1], None, {"B.java": replay.DEFAULT_WORKFLOW},
                                f"x\n\nUpstream commit: {shas[1]}\n")
    assert reconcile.check_change(up, up, trial)[2] == "files differ from the upstream commit"


def test_refuses_a_shallow_trial_clone(tmp_path, capsys):
    up, _ = build_upstream(tmp_path)
    shallow = tmp_path / "shallow"
    subprocess.run(["git", "clone", "-q", "--depth", "1", f"file://{up}", str(shallow)], check=True)
    assert reconcile.main(["--github-repo", "x/y", "--trial-clone", str(shallow),
                           "--upstream-clone", str(up), "--export", "none", "--out", "none"]) == 2
    assert "shallow" in capsys.readouterr().out
