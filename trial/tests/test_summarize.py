"""summarize.py on a tiny hand-made export (test fixture, not trial data)."""

from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import summarize  # noqa: E402

RUN_KEYS = ["repository", "selection_id", "run_kind", "duration_ms", "failing_classes", "analysis_status",
            "layer0_reasons", "analysis_ms", "analysis_job_seconds", "analysis_attempts"]


def run(sid, kind, failing, status="DONE", layer0="", attempts="1"):
    return dict(zip(RUN_KEYS, ["me/trial", sid, kind, "60000", failing, status, layer0, "300", "12.5",
                               attempts], strict=True))


def shadow(sid, selector, failing, caught, sel_ms, full="f"):
    return {"selection_id": sid, "selector": selector, "evaluated": "t", "full_suite": full,
            "failing_classes": failing, "caught": caught, "selected_ms": sel_ms, "total_ms": "1000"}


def test_counts_misses_and_time_share_from_the_rows():
    runs = [run("1", "FULL", "0"), run("2", "FULL", "1"),
            run("3", "FULL", "2", layer0="build file changed: pom.xml"),
            run("4", "", "", status="", attempts="2")]
    rows = [shadow("1", "B2_static", "0", "0", "100"), shadow("2", "B2_static", "1", "0", "200"),
            shadow("3", "B2_static", "2", "2", "1000", full="t")]

    report = summarize.summarize(runs, rows)

    assert "**Data:** REAL" in report
    assert "full runs with results (the ones that can be scored): 3" in report
    assert "Layer 0): 1 of 3 (build file changed 1)" in report
    assert "Analyses that needed a retry: 1" in report
    # B2: 3 scored, 1 full-suite, 2 runs with failures, 1 with a miss, caught 2 of 3, 1300/3000 ms.
    assert "| B2 static | 3 | 1 | 2 | 1 of 2 (" in report
    assert "| 2 of 3 | 43.3% |" in report
    assert "**Caution:** only 2 full runs had failures" in report


def test_wilson_interval_is_wide_for_few_runs():
    lo, hi = summarize.wilson(0, 3)
    assert lo == 0.0 and 0.5 < hi < 0.6
    assert summarize.wilson(0, 0) == (0.0, 1.0)
