import pandas as pd
import pytest

from testpilot_research.splits import check_time_split, leave_one_project_out, time_split


def _runs(times, project="a/b"):
    # Two test rows per build, so the split must be consistent across rows of one build.
    rows = []
    for i, t in enumerate(times):
        for test in ("T1", "T2"):
            rows.append({"project": project, "build_id": str(i),
                         "build_time": pd.Timestamp(t, tz="UTC"), "test_class": test})
    return pd.DataFrame(rows)


def test_oldest_builds_train_newest_test():
    df = _runs([f"2020-01-{d:02d}" for d in range(1, 11)])
    split = time_split(df)
    per_build = split.groupby(df["build_id"].astype(int)).first()
    assert list(per_build) == ["train"] * 6 + ["val"] * 2 + ["test"] * 2
    check_time_split(df, split)


def test_equal_timestamps_stay_together():
    # Builds 5 and 6 share a time; they must not be split between train and val.
    times = ["2020-01-01", "2020-01-02", "2020-01-03", "2020-01-04", "2020-01-05",
             "2020-01-05", "2020-01-07", "2020-01-08", "2020-01-09"]
    df = _runs(times)
    split = time_split(df)
    assert split[df["build_id"] == "4"].iloc[0] == split[df["build_id"] == "5"].iloc[0]
    check_time_split(df, split)


def test_projects_are_split_independently():
    df = pd.concat([_runs(["2020-01-01", "2020-01-02", "2020-01-03"], "x/one"),
                    _runs(["2019-01-01", "2019-01-02", "2019-01-03"], "y/two")],
                   ignore_index=True)
    split = time_split(df, fractions=(1 / 3, 1 / 3, 1 / 3))
    for project in ("x/one", "y/two"):
        assert set(split[df["project"] == project]) == {"train", "val", "test"}


def test_check_catches_leakage():
    df = _runs(["2020-01-01", "2020-01-02", "2020-01-03"])
    bad = pd.Series(["test", "test", "train", "train", "val", "val"], index=df.index)
    with pytest.raises(AssertionError, match="not strictly before"):
        check_time_split(df, bad)
    mixed = pd.Series(["train", "test", "train", "train", "test", "test"], index=df.index)
    with pytest.raises(AssertionError, match="more than one split"):
        check_time_split(df, mixed)


def test_bad_fractions_and_missing_times_are_rejected():
    df = _runs(["2020-01-01"])
    with pytest.raises(ValueError):
        time_split(df, fractions=(0.5, 0.5, 0.5))
    df.loc[0, "build_time"] = pd.NaT
    with pytest.raises(ValueError):
        time_split(df)


def test_leave_one_project_out():
    folds = list(leave_one_project_out(["b", "a", "c", "a"]))
    assert folds == [(["b", "c"], "a"), (["a", "c"], "b"), (["a", "b"], "c")]
