"""Hand-derived checks of method B (online recalibration)."""

import numpy as np
import pandas as pd
import pytest

from testpilot_research import recalibrate as rc


def test_threshold_from_window_docstring_example():
    assert rc.threshold_from_window([0.9, 0.5, 0.2, 0.1], 0.25) == 0.2
    assert rc.threshold_from_window([0.9, 0.5, 0.2, 0.1], 0.0) == -np.inf
    assert rc.threshold_from_window([], 0.1) == -np.inf
    assert rc.threshold_from_window([0.9, 0.5], 1.0) == np.inf


def test_full_run_sample_is_deterministic_and_about_the_right_size():
    ids = pd.Series([str(i) for i in range(5000)])
    a = rc.is_full_run(ids, 0.1, seed=1)
    assert (a == rc.is_full_run(ids, 0.1, seed=1)).all()
    assert 0.08 < a.mean() < 0.12
    assert rc.is_full_run(ids, 1.0, 0).all() and not rc.is_full_run(ids, 0.0, 0).any()


def _jobs(scores, project="p"):
    """One failing job per build, all observed (full_run_share = 1 in the config)."""
    return pd.DataFrame({"project": project, "build_id": [str(i) for i in range(len(scores))],
                         "build_seq": range(len(scores)), "failing": True,
                         "best_fail_score": scores})


def test_aci_update_after_a_miss_and_a_catch():
    # target 0.9 -> alpha 0.1; gamma 0.05; start window [0.5, 0.4, 0.3, 0.2, 0.1]
    cfg = rc.RecalConfig(target=0.9, gamma=0.05, window=10, full_run_share=1.0)
    jobs = _jobs([0.05, 0.6, 0.6])
    out = rc.online_thresholds(jobs, {"p": [0.5, 0.4, 0.3, 0.2, 0.1]}, cfg)
    # build 0: a = 0.1 -> catch ceil(0.9*5) = 5 of 5 -> threshold 0.1; score 0.05 -> miss
    assert out.loc[0, "threshold"] == 0.1
    # a = 0.1 + 0.05*(0.1-1) = 0.055; window now 6 scores -> catch ceil(0.945*6) = 6 -> 0.05
    assert out.loc[1, "allowed_miss"] == pytest.approx(0.055)
    assert out.loc[1, "threshold"] == 0.05
    # build 1 score 0.6 caught -> a = 0.055 + 0.05*0.1 = 0.06
    assert out.loc[2, "allowed_miss"] == pytest.approx(0.06)


def test_unobserved_jobs_give_no_feedback():
    cfg = rc.RecalConfig(target=0.9, gamma=0.05, window=10, full_run_share=0.0)
    out = rc.online_thresholds(_jobs([0.01, 0.01, 0.01]), {"p": [0.5, 0.4]}, cfg)
    assert np.allclose(out["allowed_miss"], 0.1)
    assert (out["threshold"] == 0.4).all()


def test_jobs_of_one_build_share_a_threshold_and_projects_are_separate():
    cfg = rc.RecalConfig(target=0.9, gamma=0.5, window=10, full_run_share=1.0)
    jobs = pd.DataFrame({"project": ["p", "p", "q"], "build_id": ["a", "b", "c"],
                         "build_seq": [1, 1, 1], "failing": True,
                         "best_fail_score": [0.0, 0.0, 0.9]})
    out = rc.online_thresholds(jobs, {"p": [0.5], "q": [0.7]}, cfg)
    assert list(out["threshold"]) == [0.5, 0.5, 0.7]


def test_job_scores_and_select():
    rows = pd.DataFrame({"project": "p", "build_id": ["1", "1", "2", "2"],
                         "build_seq": [1, 1, 2, 2], "label_fails": [1, 0, 0, 0]})
    score = np.array([0.3, 0.9, 0.2, 0.8])
    jobs = rc.job_scores(rows, score)
    assert list(jobs["failing"]) == [True, False]
    assert jobs.loc[0, "best_fail_score"] == 0.3 and pd.isna(jobs.loc[1, "best_fail_score"])
    thr = jobs.assign(threshold=[0.5, 0.5], full_run=[False, True])
    assert list(rc.select(rows, score, thr)) == [False, True, True, True]


def test_oracle_observes_everything_but_charges_no_full_runs():
    cfg = rc.RecalConfig(target=0.9, gamma=0.05, window=10, oracle=True)
    out = rc.online_thresholds(_jobs([0.05, 0.6]), {"p": [0.5, 0.4, 0.3, 0.2, 0.1]}, cfg)
    assert not out["full_run"].any()
    assert out.loc[1, "allowed_miss"] == pytest.approx(0.055)
