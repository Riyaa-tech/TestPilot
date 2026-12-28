"""replay.py against local repositories (no network, no GitHub)."""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import replay  # noqa: E402


def run(repo: Path, *args: str) -> str:
    return subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True,
                          text=True).stdout.strip()


def commit(repo: Path, files: dict[str, str | None], message: str) -> str:
    for path, text in files.items():
        target = repo / path
        if text is None:
            target.unlink()
        else:
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(text)
    run(repo, "add", "-A")
    run(repo, "-c", "user.name=Upstream Dev", "-c", "user.email=dev@example.com",
        "commit", "-q", "-m", message)
    return run(repo, "rev-parse", "HEAD")


@pytest.fixture
def upstream(tmp_path: Path) -> Path:
    repo = tmp_path / "commons-demo"
    repo.mkdir()
    run(repo, "init", "-q", "-b", "master")
    commit(repo, {"pom.xml": "<project/>\n", "src/main/java/A.java": "class A {}\n",
                  ".github/workflows/ci.yml": "on: push\n"}, "Initial import")
    commit(repo, {"src/main/java/A.java": "class A { int x; }\n"}, "Fixes #12, thanks @someone")
    commit(repo, {"src/test/java/ATest.java": "class ATest {}\n",
                  ".github/workflows/ci.yml": "on: [push, pull_request]\n"}, "Add a test")
    return repo


@pytest.fixture
def target(tmp_path: Path) -> Path:
    bare = tmp_path / "trial.git"
    subprocess.run(["git", "init", "-q", "--bare", str(bare)], check=True)
    return bare


def replay_into(tmp_path: Path, upstream: Path, target: Path, *extra: str) -> int:
    return replay.main(["--upstream", str(upstream), "--target", str(target), "--no-wait",
                        "--count", "0", "--work-dir", str(tmp_path / "work"),
                        "--state", str(tmp_path / "state.json"), *extra])


def files_at(repo: Path, rev: str) -> set[str]:
    return set(run(repo, "ls-tree", "-r", "--name-only", rev).split())


def test_each_commit_is_replayed_with_the_trial_workflow_instead_of_the_projects_ci(
        tmp_path, upstream, target):
    assert replay_into(tmp_path, upstream, target) == 0

    history = run(target, "rev-list", "--reverse", "main").split()
    assert len(history) == 3
    head = files_at(target, "main")
    assert "src/test/java/ATest.java" in head
    assert ".github/workflows/ci.yml" not in head
    assert replay.WORKFLOW_PATH in head
    assert ".github/testpilot-action/select/action.yml" in head
    assert ".github/testpilot-action/scripts/testpilot_action.py" in head
    assert not any("tests/" in f or "__pycache__" in f for f in head if f.startswith(".github/testpilot"))


def test_the_change_between_replayed_commits_equals_the_upstream_change(tmp_path, upstream, target):
    replay_into(tmp_path, upstream, target)
    up = run(upstream, "rev-list", "--reverse", "master").split()
    mine = run(target, "rev-list", "--reverse", "main").split()

    for i in (1, 2):
        upstream_change = set(run(upstream, "diff", "--name-only", up[i - 1], up[i]).split())
        replayed_change = set(run(target, "diff", "--name-only", mine[i - 1], mine[i]).split())
        # Only the project's own CI files differ: they are removed from every replayed commit.
        assert replayed_change == {f for f in upstream_change if not f.startswith(".github/workflows/")}


def test_messages_and_authors_are_neutral(tmp_path, upstream, target):
    replay_into(tmp_path, upstream, target)

    messages = run(target, "log", "--format=%s|%an|%ae", "main").splitlines()
    assert messages[0].startswith("Replay 3/3 of commons-demo@")
    assert all("#12" not in m and "@someone" not in m and "Upstream Dev" not in m for m in messages)
    assert all(m.endswith("|TestPilot replay|replay@testpilot.invalid") for m in messages)


def test_an_interrupted_replay_resumes_where_it_stopped(tmp_path, upstream, target):
    up = run(upstream, "rev-list", "--reverse", "master").split()
    replay_into(tmp_path, upstream, target, "--start", up[0])  # the 2 commits after the first
    state = json.loads((tmp_path / "state.json").read_text())
    assert [d["upstream"] for d in state["done"]] == up[1:]

    # Running again replays nothing new and keeps the same history.
    before = run(target, "rev-parse", "main")
    replay_into(tmp_path, upstream, target, "--start", up[0])
    assert run(target, "rev-parse", "main") == before


def test_a_dry_run_pushes_nothing(tmp_path, upstream, target):
    assert replay_into(tmp_path, upstream, target, "--dry-run") == 0
    assert subprocess.run(["git", "-C", str(target), "rev-parse", "--verify", "-q", "main"],
                          capture_output=True).returncode != 0
    assert not (tmp_path / "state.json").exists()


def test_waiting_needs_the_github_repository(tmp_path, upstream, target):
    with pytest.raises(SystemExit):
        replay.main(["--upstream", str(upstream), "--target", str(target),
                     "--work-dir", str(tmp_path / "work")])


def test_a_different_replay_with_the_same_state_file_is_refused(tmp_path, upstream, target, capsys):
    """What happened in the first commons-csv trial: a short test replay of the newest commits,
    then a longer replay with the same state file. It must stop, not stack the longer replay on
    top of the newest commit."""
    up = run(upstream, "rev-list", "--reverse", "master").split()
    assert replay_into(tmp_path, upstream, target, "--start", up[1]) == 0  # newest commit only
    before = run(target, "rev-parse", "main")

    assert replay_into(tmp_path, upstream, target) == 2  # now all 3, same state file

    assert "state file holds a different replay" in capsys.readouterr().out
    assert run(target, "rev-parse", "main") == before  # nothing pushed


def test_a_target_with_commits_but_no_state_file_is_refused(tmp_path, upstream, target, capsys):
    replay_into(tmp_path, upstream, target)
    (tmp_path / "state.json").unlink()

    assert replay_into(tmp_path, upstream, target) == 2
    assert "already has commits" in capsys.readouterr().out


def test_a_target_that_moved_since_the_last_push_is_refused(tmp_path, upstream, target, capsys):
    up = run(upstream, "rev-list", "--reverse", "master").split()
    replay_into(tmp_path, upstream, target, "--start", up[0])
    state = json.loads((tmp_path / "state.json").read_text())
    state["done"] = state["done"][:1]  # as if the second push happened but wasn't saved
    (tmp_path / "state.json").write_text(json.dumps(state))

    assert replay_into(tmp_path, upstream, target, "--start", up[0]) == 2
    assert "state file's last replayed commit" in capsys.readouterr().out


def test_each_replayed_commit_has_the_previous_upstream_commit_as_parent(tmp_path, upstream, target):
    replay_into(tmp_path, upstream, target)
    up = run(upstream, "rev-list", "--reverse", "master").split()
    mine = run(target, "rev-list", "--reverse", "main").split()

    for i in range(1, len(mine)):
        parent = run(target, "rev-parse", f"{mine[i]}^")
        assert f"Upstream commit: {up[i - 1]}" in run(target, "log", "-1", "--format=%B", parent)
