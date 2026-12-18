"""E3 fold construction: test windows never overlap and always come after train/validation."""

import pandas as pd

from testpilot_research.experiments.e3_policies import at_time, folds


def test_rolling_origin_folds():
    # one project, 10 builds (one row each), build_seq 1..10
    pairs = pd.DataFrame({"project": "p", "build_id": [str(i) for i in range(1, 11)],
                          "build_seq": range(1, 11)})
    f = folds(pairs)
    seq = pairs["build_seq"]
    # B: 60/20/20 -> train 1-6, val 7-8, test 9-10
    assert list(seq[f["B"] == "train"]) == [1, 2, 3, 4, 5, 6]
    assert list(seq[f["B"] == "test"]) == [9, 10]
    # A: the first 8 builds split 50/25/25 -> train 1-4, val 5-6, test 7-8; 9-10 unused
    assert list(seq[f["A"] == "train"]) == [1, 2, 3, 4]
    assert list(seq[f["A"] == "val"]) == [5, 6]
    assert list(seq[f["A"] == "test"]) == [7, 8]
    assert f["A"][seq > 8].isna().all()
    assert not set(seq[f["A"] == "test"]) & set(seq[f["B"] == "test"])


def test_at_time_takes_best_point_within_budget():
    curve = pd.DataFrame({"method": "m", "time_run_share": [0.1, 0.3, 0.5],
                          "failing_jobs_caught": [0.5, 0.8, 0.9]})
    assert at_time(curve, "m", 0.35) == 0.8
    assert pd.isna(at_time(curve, "m", 0.05))


def test_needed_share_example():
    from testpilot_research.experiments.e6_ceiling import needed_share
    rows = pd.DataFrame({"project": "p", "build_id": ["1"] * 4 + ["2"] * 2,
                         "label_fails": [0, 1, 0, 1, 0, 0], "s": [0.9, 0.5, 0.4, 0.1, 0.3, 0.2]})
    out = needed_share(rows, "s")
    # job 1: best failing score 0.5 -> tests with s >= 0.5: 0.9, 0.5 -> 2 of 4; job 2 not failing
    assert out["needed_share"].tolist() == [0.5]
