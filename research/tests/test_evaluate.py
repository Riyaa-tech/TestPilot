import re
from pathlib import Path

import numpy as np
import pandas as pd

from testpilot_research import evaluate as ev
from testpilot_research.evaluate import (
    CATEGORY_NAMES,
    ece,
    selection_metrics,
    threshold_for_recall,
)

JAVA_ENUM = (Path(__file__).resolve().parents[2] / "analyzer/src/main/java/com/testpilot/"
             "analyzer/analysis/ChangeCategory.java")


def test_category_names_match_the_analyzer_enum():
    names = re.findall(r"^\s+([A-Z_]+)\s*[,;(]", JAVA_ENUM.read_text(), re.MULTILINE)
    assert set(CATEGORY_NAMES) == set(names)


def test_threshold_for_recall():
    p = np.array([0.9, 0.5, 0.1, 0.8, 0.05])
    y = np.array([1, 1, 1, 0, 0])
    assert threshold_for_recall(p, y, 2 / 3) == 0.5
    assert threshold_for_recall(p, y, 1.0) == 0.1


def test_ece_example_from_docstring():
    p = np.full(100, 0.2)
    y = np.array([1] * 10 + [0] * 90)
    assert abs(ece(p, y) - 0.1) < 1e-9


def test_selection_metrics_by_hand():
    rows = pd.DataFrame({
        "project": "p",
        "build_id": ["1", "1", "1", "2", "2", "3"],
        "label_fails": [1, 0, 0, 1, 1, 0],
        "duration_s": [10.0, 30.0, 60.0, 5.0, 5.0, 90.0],
    })
    selected = pd.Series([True, False, False, False, True, False])
    m = selection_metrics(rows, selected)
    assert m["jobs"] == 3 and m["failing_jobs"] == 2
    assert m["failing_jobs_caught"] == 1.0     # job 1 via row 0, job 2 via row 4
    assert m["failing_tests_caught"] == round(2 / 3, 4)
    assert m["tests_run_share"] == round(2 / 6, 4)
    assert m["time_run_share"] == round(15 / 200, 4)


def test_brier_skill_is_zero_for_the_base_rate_and_one_for_perfect():
    from testpilot_research.evaluate import brier_skill

    y = np.array([1, 0, 0, 0])
    assert abs(brier_skill(np.full(4, 0.25), y)) < 1e-12
    assert brier_skill(y.astype(float), y) == 1.0


def test_bootstrap_interval_contains_the_point_estimate():
    from testpilot_research.evaluate import bootstrap

    rows = pd.DataFrame({"project": "p", "build_id": [str(i // 2) for i in range(40)],
                         "label_fails": [1, 0] * 20, "duration_s": 1.0})
    selected = pd.Series([i % 4 == 0 for i in range(40)])   # catches every other failing job
    lo, hi = bootstrap(rows, selected, n=300)["failing_jobs_caught_ci"]
    assert lo <= 0.5 <= hi


def test_negative_sample_keeps_positives_and_reweights():
    y = np.array([1] * 10 + [0] * 10000)
    idx, w = ev.negative_sample(y, 0.1, seed=0)
    assert (y[idx] == 1).sum() == 10
    assert 800 < (y[idx] == 0).sum() < 1200
    assert set(w[y[idx] == 0]) == {10.0} and set(w[y[idx] == 1]) == {1.0}
    idx, w = ev.negative_sample(y, 1.0)
    assert len(idx) == len(y) and (w == 1).all()
