"""train_p_model: same tuned settings as the original E3 fold code, without test rows."""

import json

import numpy as np
import pandas as pd
import pytest

from testpilot_research import evaluate as ev
from testpilot_research import policy as pol
from testpilot_research.experiments import train_p_model as tp
from testpilot_research.experiments.e2_baselines import load
from testpilot_research.experiments.e3_policies import folds, run_fold


def make_data(tmp_path, builds=60, tests=12, seed=1, projects=("p1", "p2")):
    """Two small synthetic projects; a test fails more often when the change reaches it."""
    rng = np.random.default_rng(seed)
    pairs, changes, runs = [], [], []
    for project in projects:
        for b in range(builds):
            change = f"{project}-c{b}"
            changes.append({"project": project, "change_id": change, "files_changed": 2,
                            "java_main_files": 1, "java_test_files": 0, "lines_added": 5,
                            "lines_deleted": 1, "changed_types": 1, "new_types": 0,
                            "new_methods": int(b % 7 == 0), "unreached_changed_types": 0,
                            "impacted_tests": 3, "test_classes": tests,
                            "categories": "METHOD_BODY", "changed_parse_problems": 0})
            for t in range(tests):
                reached = rng.random() < 0.3
                fails = rng.random() < (0.25 if reached else 0.02)
                build = f"{b}"
                pairs.append({"source": "tcpci", "project": project, "build_id": build,
                              "build_seq": b, "change_id": change, "test_class": f"T{t}",
                              "label_source": "x", "label_fails": float(fails),
                              "static_distance": 1.0 if reached else np.nan,
                              "path_has_subtype_edge": 0.0, "hist_runs": float(b),
                              "hist_failures": float(rng.integers(0, 3)),
                              "hist_recent_failures": float(rng.integers(0, 2)),
                              "hist_last_failure_age": float(rng.integers(1, 9)),
                              "hist_mean_duration_s": 1.0 + t})
                runs.append({"project": project, "build_id": build, "test_class": f"T{t}",
                             "duration_s": 1.0 + t + rng.random()})
    (tmp_path / "pairs.parquet").mkdir()
    df = pd.DataFrame(pairs)
    for project, part in df.groupby("project"):
        part.to_parquet(tmp_path / "pairs.parquet" / f"{project}.parquet", index=False)
    pd.DataFrame(changes).to_parquet(tmp_path / "changes.parquet", index=False)
    pd.DataFrame(runs).to_parquet(tmp_path / "test_runs.parquet", index=False)
    return tmp_path


def original_tuned(data, neg_rate):
    pairs, changes = load(data)
    x = ev.features(pairs, changes)
    y = pairs["label_fails"].astype(int).to_numpy()
    facts = pol.change_facts(pairs, changes)
    return {name: run_fold(name, pairs, changes, x, y, split, facts, 0, neg_rate)
            for name, split in folds(pairs).items()}


@pytest.mark.parametrize("neg_rate", [1.0, 0.5])
def test_same_tuned_settings_as_the_original_fold_code(tmp_path, neg_rate):
    data = make_data(tmp_path)
    want = original_tuned(data, neg_rate)
    pairs, changes, splits = tp.load_without_test(data)
    got = tp.train_all(pairs, changes, splits, 0, neg_rate)
    found = {k: got[k]["tuned"] for k in tp.FOLDS}
    expected = {k: want[k]["tuned"] for k in tp.FOLDS}
    assert len(expected["A"]) == 18
    assert tp.compare_tuned(found, expected, tol=0.0) == []
    for k in tp.FOLDS:
        assert got[k]["val_failing_jobs"] == want[k]["val_failing_jobs"]


def test_fold_b_test_window_is_never_loaded(tmp_path):
    data = make_data(tmp_path)
    pairs, _, splits = tp.load_without_test(data)
    # 60 builds per project: fold B test = builds 48-59
    assert pairs["build_seq"].max() == 47
    assert set(splits["B"]) == {"train", "val"}
    assert set(splits["A"].dropna()) == {"train", "val", "test"}  # A's test = B's validation


def test_train_all_refuses_test_rows(tmp_path):
    data = make_data(tmp_path)
    pairs, changes = load(data)
    with pytest.raises(AssertionError, match="outside fold B"):
        tp.train_all(pairs, changes, folds(pairs))


def test_compare_tuned_reports_differences():
    expected = {"B": {"P@0.95": {"alpha": 0.05, "novelty_full": None},
                      "B4_ml@0.95": {"threshold": 0.001}}}
    assert tp.compare_tuned(expected, expected) == []
    found = {"B": {"P@0.95": {"alpha": 0.04, "novelty_full": None},
                   "B4_ml@0.95": {"threshold": 0.001 + 1e-9}}}
    problems = tp.compare_tuned(found, expected)
    assert len(problems) == 2 and "alpha" in problems[0]
    assert tp.compare_tuned({}, expected)[0].endswith("missing")


def test_main_saves_versioned_artifact_and_refuses_overwrite(tmp_path):
    (tmp_path / "d").mkdir()
    data = make_data(tmp_path / "d")
    want = original_tuned(data, 1.0)
    summary = tmp_path / "summary.json"
    summary.write_text(json.dumps({"folds": {k: {"tuned": want[k]["tuned"],
                                                 "val_failing_jobs": want[k]["val_failing_jobs"]}
                                             for k in tp.FOLDS}}))
    out = tmp_path / "model"
    args = ["--data", str(data), "--out", str(out), "--expected", str(summary)]
    assert tp.main(args) == 0
    manifest = json.loads((out / "manifest.json").read_text())
    assert manifest["settings"]["test_rows_loaded"] is False
    assert manifest["reproduces"]["settings_checked"] == 36
    for name, digest in manifest["files_sha256"].items():
        assert tp.sha256(out / name) == digest
    assert tp.main(args) == 2
    # a mismatch saves nothing
    bad = json.loads(summary.read_text())
    bad["folds"]["B"]["tuned"]["P@0.95"]["alpha"] = 123.0
    summary.write_text(json.dumps(bad))
    assert tp.main(["--data", str(data), "--out", str(tmp_path / "m2"),
                    "--expected", str(summary)]) == 1
    assert not (tmp_path / "m2").exists()
