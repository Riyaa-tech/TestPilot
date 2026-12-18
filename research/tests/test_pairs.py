import subprocess

import pandas as pd

from testpilot_research.pairs import build_pairs, commit_pairs, history_features, top_level
from testpilot_research.schema import LabelSource


def _runs(rows):
    df = pd.DataFrame(rows, columns=["project", "build_id", "build_seq", "commit_sha",
                                     "test_class", "outcome", "duration_s"])
    return df.assign(source="rtptorrent").astype({"build_seq": "Int64"})


def test_history_uses_only_strictly_earlier_builds():
    # One test across builds 1..4; builds 3a/3b share build_seq 3 (same commit, two jobs).
    runs = _runs([
        ("p", "1", 1, "c1", "T", "passed", 1.0),
        ("p", "2", 2, "c2", "T", "failed", 3.0),
        ("p", "3a", 3, "c3", "T", "failed", 2.0),
        ("p", "3b", 3, "c3", "T", "passed", 2.0),
        ("p", "4", 4, "c4", "T", "passed", 4.0),
    ])
    h = history_features(runs).set_index("build_seq")
    assert list(h["hist_runs"]) == [0, 1, 2, 4]       # build 3 sees builds 1-2 only
    assert list(h["hist_failures"]) == [0, 0, 1, 2]
    assert list(h["hist_recent_failures"]) == [0, 0, 1, 2]
    assert list(h["hist_last_failure_age"].astype("object").fillna(-1)) == [-1, -1, 1, 1]
    assert h.loc[3, "hist_mean_duration_s"] == 2.0     # (1 + 3) / 2
    assert pd.isna(h.loc[1, "hist_mean_duration_s"])


def test_age_counts_project_builds_not_test_runs():
    # T fails at build 1, does not run in builds 2-3, runs again at build 4 -> age 3.
    runs = _runs([
        ("p", "1", 1, "c1", "T", "failed", 1.0),
        ("p", "2", 2, "c2", "U", "passed", 1.0),
        ("p", "3", 3, "c3", "U", "passed", 1.0),
        ("p", "4", 4, "c4", "T", "passed", 1.0),
    ])
    h = history_features(runs)
    assert h[(h["test_class"] == "T") & (h["build_seq"] == 4)]["hist_last_failure_age"].iloc[0] == 3


def test_build_pairs_labels_noise_and_static_features():
    runs = _runs([
        ("p", "1", 1, "c1", "A", "passed", 1.0),
        ("p", "1", 1, "c1", "B$Inner", "failed", 1.0),   # nested class -> matches file class B
        ("p", "2", 2, "c2", "A", "failed", 1.0),         # A flips on c2 -> flaky, no label
        ("p", "2b", 2, "c2", "A", "passed", 1.0),
        ("p", "3", 3, None, "A", "failed", 1.0),         # multi-commit job: not a pair row
        ("p", "4", 4, "c4", "A", "skipped", 1.0),
    ])
    changes = pd.DataFrame({"change_id": ["c1", "c2", "c4"]})
    impacted = pd.DataFrame({"change_id": ["c1", "c2"], "test_key": ["B", "A"],
                             "static_distance": [2, 1], "path_has_subtype_edge": [True, False]})
    pairs = build_pairs(runs, changes, impacted, LabelSource.REAL_CI).set_index(
        ["build_id", "test_class"])

    assert ("3", "A") not in pairs.index
    assert pairs.loc[("1", "B$Inner"), "static_distance"] == 2
    assert pairs.loc[("1", "B$Inner"), "path_has_subtype_edge"]
    assert pairs.loc[("1", "B$Inner"), "label_fails"] == 1
    assert pd.isna(pairs.loc[("1", "A"), "static_distance"])     # not reachable
    assert pairs.loc[("1", "A"), "label_fails"] == 0
    assert pd.isna(pairs.loc[("2", "A"), "label_fails"])        # flaky flip
    assert pd.isna(pairs.loc[("4", "A"), "label_fails"])        # skipped
    # history still counts build 3's failure (observed), seen by build 4
    assert pairs.loc[("4", "A"), "hist_failures"] == 2


def test_top_level():
    assert top_level("a.B$C$D") == "a.B"


def test_commit_pairs_skips_missing_and_root_commits(tmp_path):
    repo = tmp_path / "r"

    def git(*args):
        return subprocess.run(["git", "-C", str(repo), "-c", "commit.gpgsign=false",
                               "-c", "user.name=t", "-c", "user.email=t@example.com", *args],
                              capture_output=True, text=True, check=True).stdout.strip()

    repo.mkdir()
    git("init", "-q")
    (repo / "f").write_text("1")
    git("add", "f")
    git("commit", "-qm", "root")
    root = git("rev-parse", "HEAD")
    (repo / "f").write_text("2")
    git("commit", "-qam", "second")
    second = git("rev-parse", "HEAD")
    missing = "0" * 40

    pairs = commit_pairs(repo / ".git", [second, root, missing, second])
    assert list(pairs["change_id"]) == [second]
    assert list(pairs["base"]) == [root]


def test_align_test_names_maps_unique_path_like_names_only():
    from testpilot_research.pairs import align_test_names
    analyzer = {"test.beast.FooTest", "a.BarTest", "x.Same", "q.Ok"}
    runs = {"src.test.beast.FooTest", "one.a.BarTest", "two.a.BarTest", "x.Same", "q.Ok"}
    # FooTest: one suffix hit -> mapped; BarTest: two hits -> ambiguous; exact names untouched
    assert align_test_names(analyzer, runs) == {"test.beast.FooTest": "src.test.beast.FooTest"}
