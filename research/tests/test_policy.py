"""Hand-derived checks of the selection policies (one rule per test)."""

import numpy as np
import pandas as pd
import pytest

from testpilot_research import policy as pol


def job_rows(build_id, tests, project="p"):
    """tests: list of (test_class, static_distance, p, hist_mean_duration_s, label)."""
    return pd.DataFrame([{"project": project, "build_id": build_id, "test_class": t,
                          "static_distance": pd.NA if d is None else d, "hist_mean_duration_s": dur,
                          "hist_recent_failures": 0, "label_fails": y, "_p": p}
                         for t, d, p, dur, y in tests]).astype({"static_distance": "Int64"})


def facts(build_id, project="p", **kw):
    base = dict(project=project, build_id=build_id, change_id=f"c{build_id}", build_seq=100,
                project_builds_before=100, layer0_file=False, analysis_complete=True,
                untested_share=0.0, new_code=False, unseen_files=False)
    return pd.DataFrame([{**base, **kw}])


NO_EXTRAS = dict(novelty_full=None, expand_on_novelty=False, max_time_share=None,
                 use_mandatory=False)


def run(rows, f, **cfg):
    sel, jobs = pol.proposed(rows, f, rows["_p"].to_numpy(), pol.PolicyConfig(**cfg))
    return list(rows.loc[sel, "test_class"]), jobs.iloc[0]


def test_risk_budget_docstring_example():
    rows = job_rows(1, [("A", None, 0.30, 1, 0), ("B", None, 0.04, 1, 0),
                        ("C", None, 0.01, 1, 0), ("D", None, 0.005, 1, 0)])
    chosen, job = run(rows, facts(1), alpha=0.05, **NO_EXTRAS)
    # skipped sums: without A 0.055 > 0.05 -> take A; without A,B 0.015 <= 0.05 -> stop
    assert chosen == ["A", "B"] and job["decision"] == "SELECTIVE"


def test_alpha_zero_runs_every_test_even_with_p_zero():
    rows = job_rows(1, [("A", None, 0.2, 1, 0), ("B", None, 0.0, 1, 0)])
    assert run(rows, facts(1), alpha=0.0, **NO_EXTRAS)[0] == ["A", "B"]
    assert run(rows, facts(1), alpha=1e-6, **NO_EXTRAS)[0] == ["A"]


def test_cost_aware_prefers_cheap_tests():
    # p/duration: A 0.10/100 = 0.001, B 0.05/1 = 0.05 -> cost-aware order is B, A
    rows = job_rows(1, [("A", None, 0.10, 100, 0), ("B", None, 0.05, 1, 0)])
    # by p at 0.11: tail(A,B) = 0.15 > 0.11 -> A; tail(B) = 0.05 -> stop
    assert run(rows, facts(1), alpha=0.11, **NO_EXTRAS)[0] == ["A"]
    # cost-aware at 0.11: B first (tail 0.15 > 0.11), then A tail 0.10 <= 0.11 -> stop
    assert run(rows, facts(1), alpha=0.11, cost_aware=True,
               **NO_EXTRAS)[0] == ["B"]


def test_mandatory_tests_always_run_and_do_not_use_the_budget():
    rows = job_rows(1, [("Changed", 0, 0.0, 1, 0), ("Direct", 1, 0.0, 1, 0),
                        ("Far", 3, 0.0, 1, 0), ("Risky", None, 0.5, 1, 0)])
    cfg = {**NO_EXTRAS, "use_mandatory": True}
    assert run(rows, facts(1), alpha=0.1, **cfg)[0] == ["Changed", "Direct", "Risky"]


@pytest.mark.parametrize("kw,reason", [
    ({"layer0_file": True}, "build or CI file"),
    ({"analysis_complete": False}, "analysis incomplete"),
    ({"project_builds_before": 5}, "little history"),
])
def test_layer0_rules_run_full_suite(kw, reason):
    rows = job_rows(1, [("A", None, 0.0, 1, 0), ("B", None, 0.0, 1, 0)])
    chosen, job = run(rows, facts(1, **kw), alpha=1.0, **NO_EXTRAS)
    assert chosen == ["A", "B"] and job["decision"] == "FULL" and job["reason"] == reason


def test_layer0_can_be_switched_off_for_ablation():
    rows = job_rows(1, [("A", None, 0.0, 1, 0)])
    chosen, job = run(rows, facts(1, layer0_file=True), alpha=1.0, use_layer0=False, **NO_EXTRAS)
    assert chosen == [] and job["decision"] == "SELECTIVE"


def test_novelty_expands_with_static_tests_then_full_at_threshold():
    rows = job_rows(1, [("Near", 2, 0.0, 1, 0), ("Unrelated", None, 0.0, 1, 0)])
    cfg = {**NO_EXTRAS, "expand_on_novelty": True, "novelty_full": 0.5}
    chosen, job = run(rows, facts(1, untested_share=0.25), alpha=1.0, **cfg)
    assert chosen == ["Near"] and job["decision"] == "EXPANDED"
    chosen, job = run(rows, facts(1, new_code=True), alpha=1.0, **cfg)
    assert chosen == ["Near"] and job["decision"] == "EXPANDED"
    chosen, job = run(rows, facts(1, untested_share=0.5), alpha=1.0, **cfg)
    assert chosen == ["Near", "Unrelated"] and job["reason"] == "novelty"


def test_too_expensive_selection_becomes_full():
    # estimated time: A 8 s selected, B 2 s skipped -> share 0.8 > 0.7 -> FULL
    rows = job_rows(1, [("A", None, 0.9, 8, 0), ("B", None, 0.0, 2, 0)])
    chosen, job = run(rows, facts(1), alpha=0.1, **{**NO_EXTRAS, "max_time_share": 0.7})
    assert chosen == ["A", "B"] and job["reason"] == "selection too expensive"
    chosen, job = run(rows, facts(1), alpha=0.1, **{**NO_EXTRAS, "max_time_share": 0.9})
    assert chosen == ["A"] and job["decision"] == "SELECTIVE"


def test_unknown_duration_uses_job_median_estimate_not_real_time():
    rows = job_rows(1, [("A", None, 0, 2.0, 0), ("B", None, 0, 4.0, 0), ("C", None, 0, None, 0)])
    assert list(pol.estimated_duration(rows)) == [2.0, 4.0, 3.0]


def test_jobs_are_independent():
    rows = pd.concat([job_rows(1, [("A", None, 0.3, 1, 0), ("B", None, 0.01, 1, 0)]),
                      job_rows(2, [("A", None, 0.01, 1, 0), ("B", None, 0.3, 1, 0)])],
                     ignore_index=True)
    f = pd.concat([facts(1), facts(2)], ignore_index=True)
    cfg = pol.PolicyConfig(alpha=0.05, **NO_EXTRAS)
    sel, _ = pol.proposed(rows, f, rows["_p"].to_numpy(), cfg)
    picked = rows.loc[sel, ["build_id", "test_class"]].itertuples(index=False, name=None)
    assert list(picked) == [(1, "A"), (2, "B")]


def test_fixed_80_50_three_bands():
    # job 1: top 0.9, nothing in [0.5,0.8) -> SELECTIVE {A}
    # job 2: top 0.6 -> EXPANDED: B2 (0.6) + static dependent C2, not unrelated D2
    # job 3: top 0.3 -> FULL
    rows = pd.concat([
        job_rows(1, [("A", None, 0.9, 1, 0), ("B", 1, 0.1, 1, 0)]),
        job_rows(2, [("B2", None, 0.6, 1, 0), ("C2", 3, 0.1, 1, 0), ("D2", None, 0.1, 1, 0)]),
        job_rows(3, [("E", None, 0.3, 1, 0), ("F", None, 0.1, 1, 0)]),
    ], ignore_index=True)
    f = pd.concat([facts(1), facts(2), facts(3)], ignore_index=True)
    sel, jobs = pol.fixed_80_50(rows, f, rows["_p"].to_numpy())
    assert list(rows.loc[sel, "test_class"]) == ["A", "B2", "C2", "E", "F"]
    assert list(jobs["decision"]) == ["SELECTIVE", "EXPANDED", "FULL"]


def test_catch_rate_and_job_level_threshold():
    rows = pd.concat([job_rows(1, [("A", None, 0.9, 1, 1), ("B", None, 0.1, 1, 1)]),
                      job_rows(2, [("A", None, 0.2, 1, 1)]),
                      job_rows(3, [("A", None, 0.05, 1, 1)]),
                      job_rows(4, [("A", None, 0.5, 1, 0)])], ignore_index=True)
    p = rows["_p"].to_numpy()
    # best failing score per failing job: 0.9, 0.2, 0.05; catch 2 of 3 -> threshold 0.2
    t = pol.tune_threshold(rows, p, 2 / 3)
    assert t == 0.2
    assert pol.catch_rate(rows, p >= t) == pytest.approx(2 / 3)


def test_tune_alpha_picks_cheapest_alpha_meeting_target():
    rows = pd.concat([job_rows(1, [("A", None, 0.3, 1, 1), ("B", None, 0.01, 1, 0)]),
                      job_rows(2, [("A", None, 0.02, 1, 1), ("B", None, 0.01, 1, 0)])],
                     ignore_index=True)
    f = pd.concat([facts(1), facts(2)], ignore_index=True)
    base = pol.PolicyConfig(alpha=0, **NO_EXTRAS)
    p = rows["_p"].to_numpy()
    # catching job 2 needs alpha < 0.03 (tail of its failing test is 0.03)
    a_all = pol.tune_alpha(rows, f, p, 1.0, base, grid=(0.0, 0.01, 0.02, 0.05, 0.2))
    a_half = pol.tune_alpha(rows, f, p, 0.5, base, grid=(0.0, 0.01, 0.02, 0.05, 0.2))
    assert a_all == 0.02 and a_half == 0.2


def test_change_facts_from_changes_table():
    pairs = pd.DataFrame({"project": ["p", "p", "p"], "build_id": [1, 2, 2],
                          "change_id": ["x", "y", "y"], "build_seq": [1, 2, 2]})
    changes = pd.DataFrame({
        "project": ["p", "p"], "change_id": ["x", "y"],
        "categories": ["BUILD_FILE;METHOD_BODY", "METHOD_ADDED;MAIN_RESOURCE"],
        "changed_types": [4, 0], "unreached_changed_types": [1, 0], "new_types": [0, 0],
        "new_methods": [0, 1], "analysis_complete": [True, False]})
    f = pol.change_facts(pairs, changes)
    assert list(f["project_builds_before"]) == [0, 1]
    assert list(f["layer0_file"]) == [True, False]
    assert list(f["untested_share"]) == [0.25, 0.0]
    assert list(f["new_code"]) == [False, True]
    assert list(f["unseen_files"]) == [False, True]
    assert list(f["analysis_complete"]) == [True, False]
    assert np.isfinite(f["untested_share"]).all()


def test_layer0_counts_only_parse_problems_in_changed_files():
    # Deviation 2 (docs/07): x has a never-parsing unchanged file (incomplete, 0 changed problems)
    # -> not Layer 0; y could not parse a file it changed -> Layer 0.
    pairs = pd.DataFrame({"project": ["p", "p"], "build_id": [1, 2], "change_id": ["x", "y"],
                          "build_seq": [1, 2]})
    changes = pd.DataFrame({
        "project": ["p", "p"], "change_id": ["x", "y"], "categories": ["METHOD_BODY"] * 2,
        "changed_types": [1, 1], "unreached_changed_types": [0, 0], "new_types": [0, 0],
        "new_methods": [0, 0], "analysis_complete": [False, False],
        "changed_parse_problems": [0, 1]})
    f = pol.change_facts(pairs, changes)
    assert list(f["analysis_complete"]) == [True, False]
