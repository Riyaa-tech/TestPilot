import pandas as pd

from testpilot_research.sources import rtptorrent

COMMITS = pd.DataFrame({
    "tr_job_id": [11, 12, 21, 21, 31],
    "git_commit_id": ["aaa", "aaa", "bbb", "ccc", "ddd"],
})


def _write(folder):
    folder.mkdir()
    (folder / f"{folder.name}.csv").write_text(
        "travisJobId,testName,index,duration,count,failures,errors,skipped\n"
        "11,p.ATest,0,1.5,3,0,0,0\n"      # jobs 11 and 12 tested the same commit (JDK matrix)
        "11,p.BTest,1,0.5,2,1,0,0\n"
        "12,p.ATest,0,1.0,3,0,0,0\n"
        "21,p.ATest,0,1.0,3,0,1,0\n"      # job 21 built two commits; ATest had an error
        "21,p.CTest,1,0.0,2,0,0,2\n"      # every CTest method skipped
        "40,p.ATest,0,1.0,3,0,0,0\n")     # job 40: commit unknown


def test_load_project(tmp_path):
    _write(tmp_path / "own@proj")
    runs = rtptorrent.load_project(tmp_path / "own@proj", COMMITS)
    runs = runs.sort_values(["build_id", "test_class"]).reset_index(drop=True)

    assert list(runs["project"].unique()) == ["own/proj"]
    assert list(runs["outcome"]) == ["passed", "failed", "passed", "failed", "skipped", "passed"]
    # same commit -> same build_seq (the smallest job id), so a split keeps them together
    assert list(runs["build_seq"]) == [11, 11, 11, 21, 21, 40]
    assert list(runs["commit_sha"].fillna("-")) == ["aaa", "aaa", "aaa", "-", "-", "-"]
    assert list(runs["methods_failed"]) == [0, 1, 0, 1, 0, 0]
    assert runs["build_time"].isna().all()


def test_time_split_never_separates_jobs_of_one_commit(tmp_path):
    from testpilot_research.splits import check_time_split, time_split

    _write(tmp_path / "own@proj")
    runs = rtptorrent.load_project(tmp_path / "own@proj", COMMITS)
    split = time_split(runs, fractions=(1 / 3, 1 / 3, 1 / 3), time_col="build_seq")
    check_time_split(runs, split, time_col="build_seq")
    assert split[runs["build_id"] == "11"].iloc[0] == split[runs["build_id"] == "12"].iloc[0]


def test_ci_builds_groups_consecutive_jobs_of_a_commit():
    runs = pd.DataFrame({
        "project": "p",
        "build_id": ["100", "101", "103", "5000", "7"],
        "commit_sha": ["a", "a", "a", "a", None],
    })
    builds = rtptorrent.ci_builds(runs)
    assert builds[0] == builds[1] == builds[2]   # gaps 1 and 2: one build (matrix)
    assert builds[3] != builds[0]                # gap 4897: a later rebuild
    assert builds[4] not in set(builds[:4])      # unknown commit: own build
