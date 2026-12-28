"""E7 (docs/16): shared statistics, cold-start encoding and the E7a leave-one-out loop."""

import json

import joblib
import numpy as np
import pandas as pd
import pytest
from test_train_p_model import make_data

from testpilot_research import evaluate as ev
from testpilot_research.experiments import e7_common as e7
from testpilot_research.experiments import e7a_lopo
from testpilot_research.experiments.train_p_model import sha256


def test_cold_start_uses_the_never_run_encoding_and_keeps_other_columns():
    rows = pd.DataFrame({"hist_runs": [5], "hist_failures": [2], "hist_recent_failures": [1],
                         "hist_last_failure_age": [3.0], "hist_mean_duration_s": [1.5],
                         "static_distance": [1.0], "label_fails": [1.0]})
    cold = e7.cold_start(rows)
    assert cold.loc[0, ["hist_runs", "hist_failures", "hist_recent_failures"]].tolist() == [0, 0, 0]
    assert cold[["hist_last_failure_age", "hist_mean_duration_s"]].isna().all().all()
    assert cold.loc[0, "static_distance"] == 1.0 and cold.loc[0, "label_fails"] == 1.0
    assert rows.loc[0, "hist_runs"] == 5  # input unchanged
    # features(): failure rate is missing when there are no runs, as in training
    changes = pd.DataFrame({"project": ["p"], "change_id": ["c"], "categories": [""],
                            **{c: [1] for c in ev.CHANGE_COLUMNS}})
    x = ev.features(cold.assign(project="p", change_id="c", path_has_subtype_edge=0.0), changes)
    assert np.isnan(x.loc[0, "hist_failure_rate"]) and x.loc[0, "hist_runs"] == 0


def test_exact_intervals_and_tests():
    lo, hi = e7.clopper_pearson(10, 10)
    assert round(lo, 4) == 0.6915 and hi == 1.0
    assert e7.clopper_pearson(0, 0)[0] != e7.clopper_pearson(0, 0)[0]  # nan
    assert e7.mcnemar_exact(3, 0) == 0.25
    assert e7.mcnemar_exact(0, 0) == 1.0


def jobs_table():
    rows = []
    for q, n in (("a", 10), ("b", 10), ("c", 4)):
        for i in range(n):
            for m, caught in (("m1", i != 0), ("m2", i > 1)):
                rows.append({"method": m, "project": q, "build_id": str(i), "failing": True,
                             "caught": caught, "dur": 10.0, "dur_sel": 5.0 if m == "m1" else 4.0,
                             "tests": 10, "tests_sel": 5, "decision": "SELECTIVE"})
    return pd.DataFrame(rows)


def test_cluster_bootstrap_and_paired_differences():
    jobs = jobs_table()
    boot = e7.cluster_bootstrap(jobs, ["m1", "m2"], n=500, seed=0)
    pooled = e7.pooled(jobs[jobs["method"] == "m1"])
    assert pooled["failing_jobs"] == 24 and pooled["catch"] == pytest.approx(21 / 24)
    lo, hi = boot["m1"]["catch"]
    assert lo <= pooled["catch"] <= hi
    assert boot["m1"]["time"] == (0.5, 0.5)  # same share in every project
    lo, hi = boot["paired"][("m1", "m2")]["catch_diff"]
    assert 0 < lo <= hi  # m1 catches more in every project
    d = e7.discordant(jobs, "m1", "m2")
    assert (d["only_a"], d["only_b"]) == (3, 0)


def test_analyze_applies_the_preregistered_rules():
    jobs = jobs_table().replace({"m1": "P_lopo@0.95", "m2": "B4_cost_aware_lopo@0.95"})
    extra = []
    for m in ("P_seen@0.95", "B2_static", "B3_history", "B2_B3", "P_lopo_cold@0.95", "B1_full"):
        extra.append(jobs[jobs["method"] == "P_lopo@0.95"].assign(method=m))
    jobs = pd.concat([jobs, *extra], ignore_index=True)
    projects = pd.DataFrame({"project": ["a", "b", "c"], "failing_test_jobs": [10, 10, 4]})
    res = e7a_lopo.analyze(jobs, projects, pd.DataFrame(columns=["project", "method"]), n_boot=200)
    h = res["hypotheses"]
    assert h["H1"]["pooled_catch"] == pytest.approx(21 / 24)
    assert h["H1"]["supported"] is False  # 0.875 < 0.93
    assert h["H2"]["projects_judged"] == 2 and h["H2"]["supported"] is True  # 0.9 >= 0.8
    pp = res["per_project"]
    assert not pp.loc[pp["project"] == "c", "judged_alone"].any()  # < 10 failing jobs
    assert h["H4"]["catch_diff"] == pytest.approx(3 / 24) and h["H4"]["comparable"] is False


def fake_model_dir(tmp_path, data):
    """A frozen-model folder in the p-tcpci-v1 layout, trained on all synthetic rows."""
    from testpilot_research.experiments.e2_baselines import load
    pairs, changes = load(data)
    x = ev.features(pairs, changes)
    y = pairs["label_fails"].astype(int).to_numpy()
    m = ev.train(x, y, x, y, 0.95)
    d = tmp_path / "model"
    d.mkdir()
    joblib.dump({"classifier": m.classifier, "calibrator": m.calibrator}, d / "model_foldB.joblib")
    tuned = {f"P@{t}": {"alpha": 0.05, "novelty_full": None} for t in (0.9, 0.95, 0.99)}
    (d / "manifest.json").write_text(json.dumps({
        "files_sha256": {"model_foldB.joblib": sha256(d / "model_foldB.joblib")},
        "folds": {"B": {"tuned": tuned}}}))
    return d


def test_lopo_never_trains_or_tunes_on_the_held_out_project(tmp_path, monkeypatch):
    (tmp_path / "d").mkdir()
    data = make_data(tmp_path / "d", builds=40, tests=8, projects=("p1", "p2", "p3"))
    model_dir = fake_model_dir(tmp_path, data)
    seen_rows = []
    real = ev.train_rows

    def spy(x, y, rows, x_val, y_val, *args):
        seen_rows.append((np.asarray(rows), len(x_val)))
        return real(x, y, rows, x_val, y_val, *args)

    monkeypatch.setattr(e7a_lopo.ev, "train_rows", spy)
    out = tmp_path / "out"
    e7a_lopo.run(data, model_dir, out, projects=["p2"])
    from testpilot_research.experiments.e2_baselines import load
    pairs, _ = load(data)
    rows, _ = seen_rows[0]
    assert len(seen_rows) == 1 and not (pairs["project"].to_numpy()[rows] == "p2").any()
    jobs = pd.read_parquet(out / "parts" / "p2.parquet")
    assert set(jobs["project"]) == {"p2"}
    full = jobs[jobs["method"] == "B1_full"]
    assert (full["caught"] == full["failing"]).all() and (full["dur_sel"] == full["dur"]).all()
    assert {"P_lopo@0.95", "P_seen@0.95", "P_lopo_cold@0.95",
            "B4_cost_aware_lopo@0.95"} <= set(jobs["method"])
    assert pd.read_csv(out / "e7a_projects.csv")["project"].tolist() == ["p1", "p2", "p3"]


def test_end_to_end_run_and_analysis(tmp_path):
    (tmp_path / "d").mkdir()
    data = make_data(tmp_path / "d", builds=40, tests=8, projects=("p1", "p2", "p3"))
    model_dir = fake_model_dir(tmp_path, data)
    out = tmp_path / "out"
    with pytest.raises(RuntimeError, match="does not match"):
        bad = tmp_path / "bad"
        bad.mkdir()
        (bad / "model_foldB.joblib").write_bytes((model_dir / "model_foldB.joblib").read_bytes())
        (bad / "manifest.json").write_text(json.dumps({"files_sha256": {"model_foldB.joblib": "0"},
                                                       "folds": {"B": {"tuned": {}}}}))
        e7a_lopo.load_seen(bad)
    e7a_lopo.run(data, model_dir, out)
    res = e7a_lopo.write_analysis(out)
    assert set(res["hypotheses"]) == {"H1", "H2", "H3", "H4"}
    assert (out / "e7a_jobs.parquet").exists() and (out / "e7a_paired.csv").exists()
    b1 = res["pooled"].set_index("method").loc["B1_full"]
    assert b1["catch"] == 1.0 and b1["time"] == 1.0
