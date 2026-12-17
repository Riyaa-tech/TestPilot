import pandas as pd

from testpilot_research.sources import rtptorrent


def _write(folder):
    folder.mkdir()
    slug = folder.name
    (folder / f"{slug}-full.csv").write_text(
        "travisBuildId,travisJobId,testName,duration,count,failures,errors,skipped\n"
        # build 1: job 11 has 2 tests, job 12 only 1 -> keep job 11
        "1,11,p.ATest,1.5,3,0,0,0\n"
        "1,11,p.BTest,0.5,2,1,0,0\n"
        "1,12,p.ATest,9.9,3,3,0,0\n"
        # build 2: one job; CTest entirely skipped; ATest has an error
        "2,21,p.ATest,1.0,3,0,1,0\n"
        "2,21,p.CTest,0.0,2,0,0,2\n")
    (folder / f"{slug}-builds.csv").write_text(
        "tr_build_id,git_all_built_commits,gh_build_started_at\n"
        "1,aaa,2019-01-01 10:00:00 UTC\n"
        "2,bbb#ccc,2019-01-02 10:00:00 UTC\n")


def test_load_project_keeps_one_job_and_maps_outcomes(tmp_path):
    _write(tmp_path / "own@proj")
    runs = rtptorrent.load_project(tmp_path / "own@proj").sort_values(["build_id", "test_class"])

    assert list(runs["project"].unique()) == ["own/proj"]
    assert list(zip(runs["build_id"], runs["test_class"], runs["outcome"], strict=True)) == [
        ("1", "p.ATest", "passed"),   # job 12's failing ATest row was dropped
        ("1", "p.BTest", "failed"),
        ("2", "p.ATest", "failed"),   # errors count as failures
        ("2", "p.CTest", "skipped"),
    ]
    assert runs[runs["build_id"] == "1"]["duration_s"].sum() == 2.0
    assert set(runs[runs["build_id"] == "1"]["commit_sha"]) == {"aaa"}
    assert runs[runs["build_id"] == "2"]["commit_sha"].isna().all()


def test_pick_jobs_breaks_ties_by_lowest_job_id():
    exe = pd.DataFrame({"travisBuildId": [5, 5], "travisJobId": [52, 51],
                        "testName": ["a", "b"]})
    assert rtptorrent.pick_jobs(exe).to_dict() == {5: 51}
