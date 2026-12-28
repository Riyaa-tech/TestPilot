"""E7b (docs/16 §3): change row mirrors the analyzer's batch summary; outcomes and rules."""

import numpy as np
import pandas as pd
import pytest

from testpilot_research import evaluate as ev
from testpilot_research import policy as pol
from testpilot_research.experiments import e7b_defects4j as e7b


def analysis(parse_path=None):
    return {
        "complete": True, "categories": ["METHOD_BODY", "CLASS_ADDED"],
        "fileChanges": [
            {"path": "src/A.java", "kind": "MODIFIED", "category": "JAVA_MAIN",
             "linesAdded": 3, "linesDeleted": 1},
            {"path": "src/Old.java", "kind": "DELETED", "category": "JAVA_MAIN",
             "linesAdded": 0, "linesDeleted": 9},
            {"path": "test/ATest.java", "kind": "ADDED", "category": "JAVA_TEST",
             "linesAdded": 5, "linesDeleted": -1}],
        "changedTypes": [{"fqn": "A"}, {"fqn": "Old"}], "unreachedChangedTypes": ["Old"],
        "parseProblems": [{"path": parse_path or "src/Other.java"}, {"path": "src/Old.java"}],
        "stats": {"newTypes": 1, "newMethods": 2, "newFields": 0},
        "testClasses": [{"fqn": "ATest"}, {"fqn": "BTest"}, {"fqn": "CTest$Inner"}],
        "impactedTests": [
            {"testFqn": "ATest", "distance": 2, "edgeKinds": ["USES", "SUBTYPE"]},
            {"testFqn": "ATest", "distance": 1, "edgeKinds": ["USES"]},
            {"testFqn": "CTest$Inner", "distance": 3, "edgeKinds": ["SUBTYPE"]}],
    }


def test_change_row_uses_the_batch_summary_formulas():
    row = e7b.change_row(analysis(), "c", "p")
    assert row["categories"] == "CLASS_ADDED;METHOD_BODY"
    assert (row["files_changed"], row["java_main_files"], row["java_test_files"]) == (3, 2, 1)
    assert (row["lines_added"], row["lines_deleted"]) == (8, 10)  # negative counts as 0
    assert (row["changed_types"], row["unreached_changed_types"]) == (2, 1)
    assert (row["new_types"], row["new_methods"]) == (1, 2)
    # parse problems count only in added/modified files (deleted Old.java doesn't count)
    assert row["changed_parse_problems"] == 0
    assert e7b.change_row(analysis("src/A.java"), "c", "p")["changed_parse_problems"] == 1
    assert (row["test_classes"], row["impacted_tests"]) == (3, 3)


def test_rows_use_shortest_path_nested_classes_and_never_run_history():
    rows = e7b.test_rows(analysis(), "c", "p").set_index("test_class")
    assert list(rows.index) == ["ATest", "BTest", "CTest"]
    assert rows.loc["ATest", "static_distance"] == 1
    assert rows.loc["ATest", "path_has_subtype_edge"] == 0
    assert rows.loc["CTest", "path_has_subtype_edge"] == 1
    assert np.isnan(rows.loc["BTest", "static_distance"])
    assert (rows["hist_runs"] == 0).all() and rows["hist_mean_duration_s"].isna().all()


def test_outcome_definitions():
    out = e7b.outcome({"A"}, 4, False, {"A", "B"})
    assert (out["fully_covered"], out["detected"], out["class_share"]) == (False, True, 0.25)
    assert e7b.outcome({"A", "B"}, 4, False, {"A", "B"})["fully_covered"] is True
    full = e7b.outcome(set(), 4, True, {"X"})  # FULL runs every test, discovered or not
    assert (full["fully_covered"], full["class_share"]) == (True, 1.0)


class ConstantModel:
    def __init__(self, p):
        self.p = p

    def proba(self, x):
        return np.full(len(x), self.p)


def test_only_the_history_rule_differs_between_p_cold_and_p_frozen():
    names = list(ev.features(e7b.test_rows(analysis(), "c", "c"),
                             pd.DataFrame([e7b.change_row(analysis(), "c", "c")])).columns)
    frozen = pol.PolicyConfig(alpha=0.05, novelty_full=None)
    cold = pol.PolicyConfig(alpha=0.05, novelty_full=None, min_history_builds=0)
    out = {r["approach"]: r for r in e7b.evaluate_bug(analysis(), "Csv", 1, {"ATest"},
                                                       ConstantModel(0.001), cold, frozen, names)}
    assert out["P_frozen"]["reason"] == "little history" and out["P_frozen"]["class_share"] == 1
    assert out["P_cold"]["reason"] != "little history"
    assert out["B2_static"]["class_share"] == pytest.approx(2 / 3)
    bad = analysis("src/A.java")  # a changed file that didn't parse: still FULL in P-cold
    out = {r["approach"]: r for r in e7b.evaluate_bug(bad, "Csv", 1, {"ATest"},
                                                       ConstantModel(0.001), cold, frozen, names)}
    assert out["P_cold"]["reason"] == "analysis incomplete"
    with pytest.raises(RuntimeError, match="feature columns"):
        e7b.evaluate_bug(analysis(), "Csv", 1, set(), ConstantModel(0.1), cold, frozen, names[::-1])


def per_bug(cold_share, cold_cover):
    rows = []
    for i in range(100):
        project = "A" if i < 60 else "B"
        for a, share, fc in (("B1_full", 1.0, True), ("B2_static", 0.9, True),
                             ("P_cold", cold_share, cold_cover(i)), ("P_frozen", 1.0, True)):
            rows.append({"project": project, "bug_id": i, "approach": a, "class_share": share,
                         "fully_covered": fc, "detected": fc, "decision": ""})
    return pd.DataFrame(rows)


@pytest.mark.parametrize("share, cover, cost, safety", [
    (0.5, lambda i: True, True, True),
    (0.5, lambda i: i >= 5, True, False),
    (0.85, lambda i: True, False, True),
])
def test_h6_decision_rule(share, cover, cost, safety):
    res = e7b.analyze(per_bug(share, cover))
    h6 = res["hypotheses"]["H6"]
    assert (h6["cost_condition"], h6["safety_condition"]) == (cost, safety)
    assert h6["supported"] == (cost and safety)
    h5 = res["hypotheses"]["H5"]
    assert h5["supported"] == (sum(map(cover, range(100))) >= 95
                               and h5["ci_low"] >= 0.90)
    assert res["paired"]["fully_covered"]["only_static"] == 100 - sum(map(cover, range(100)))


def test_e1_rerun_diff_lists_changed_bugs_and_totals():
    from testpilot_research.experiments.e1_rerun_diff import diff
    base = {"project": "Csv", "status": "ok", "complete": True, "test_classes": 10,
            "max_trigger_distance": 1, "trigger_classes": 2}
    old = pd.DataFrame([{**base, "bug_id": 1, "selected": 5, "trigger_found": 2},
                        {**base, "bug_id": 2, "selected": 5, "trigger_found": 1}])
    new = pd.DataFrame([{**base, "bug_id": 1, "selected": 5, "trigger_found": 2},
                        {**base, "bug_id": 2, "selected": 6, "trigger_found": 2}])
    changes, totals = diff(old, new)
    assert changes["bug_id"].tolist() == [2]
    assert changes.loc[0, "changed"] == "selected;trigger_found;fully_covered"
    assert totals.set_index("run")["fully_covered"].to_dict() == {"original": 1, "rerun": 2}
