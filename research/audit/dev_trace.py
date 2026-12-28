"""Trace the development-set (RTPTorrent) numbers used for RQ1/RQ2 in the paper draft.

    research/.venv/bin/python research/audit/dev_trace.py <processed/rtptorrent> research/results

1. Recomputes docs/05 section 3 (where static analysis misses real CI failures) from the
   processed PAIRS and CHANGES. This breakdown was first computed by a one-off command
   while writing docs/05 (commit 926fc93) and had no committed script; the logic below is
   that command, unchanged except for printing and comparison.
2. Checks that docs/05 section 4 (E2 baselines and calibration) matches its result files.

Exit 1 on any disagreement.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

import pandas as pd

PROBLEMS: list[str] = []


def check(name: str, found, expected) -> None:
    """Exact match, except that rounded decimals may differ by one in the last digit
    (e.g. 0.4565 printed as 45.6 or 45.7)."""
    pairs = (list(zip(found, expected, strict=True)) if isinstance(expected, tuple)
             else [(found, expected)])
    ok = all(f == e or (isinstance(e, float) and abs(float(f) - e) <= 0.1 + 1e-9)
             for f, e in pairs)
    print(f"{'OK  ' if ok else 'FAIL'} {name}: {found} (docs: {expected})")
    if not ok:
        PROBLEMS.append(name)


def static_reach(data: Path) -> None:
    p = pd.read_parquet(data / "pairs.parquet")
    c = pd.read_parquet(data / "changes.parquet")
    f = p[p.label_fails == 1].merge(c, on=["project", "change_id"])
    f["reached"] = f.static_distance.notna()
    cats = f.categories.str.split(";")
    f["build_or_ci"] = cats.map(lambda x: "BUILD_FILE" in x or "CI_CONFIG" in x)
    f["no_java"] = (f.java_main_files == 0) & (f.java_test_files == 0)
    f["test_only"] = (f.java_main_files == 0) & (f.java_test_files > 0)
    f["incomplete"] = ~f.analysis_complete
    u = f[~f.reached]
    layer0 = u.build_or_ci | u.incomplete
    rest = u[~layer0]
    prod = rest[rest.java_main_files > 0]
    rate = (prod.hist_failures / prod.hist_runs.where(prod.hist_runs > 0)).astype(float)
    check("failing rows", len(f), 2659)
    check("statically reached", int(f.reached.sum()), 1502)
    check("missed, Layer 0 runs everything", int(layer0.sum()), 286)
    check("missed, no Java change", int(rest.no_java.sum()), 304)
    check("missed, only test code changed", int(rest.test_only.sum()), 115)
    check("missed, production Java changed", len(prod), 452)
    check("  of those, failed before (%)", round(100 * (prod.hist_failures > 0).mean(), 1), 96.5)
    check("  median past failure rate (%)", round(100 * rate.median()), 12)


def e2(results: Path) -> None:
    want = {  # docs/05 section 4.2: (catch %, time %) pooled over the test split
        ("90", "B2_static"): (69.2, 45.7), ("90", "B3_history"): (46.7, 5.3),
        ("90", "B4_ml"): (71.0, 28.9), ("95", "B4_ml"): (74.8, 36.8),
        ("99", "B4_ml"): (97.2, 77.2)}
    for (t, m), (catch, time) in want.items():
        r = pd.read_csv(results / f"e2_baselines_r{t}.csv")
        r = r[(r.project == "ALL") & (r.method == m)].iloc[0]
        check(f"E2 {m}@{t} catch/time",
              (float(round(100 * r.failing_jobs_caught, 1)),
               float(round(100 * r.time_run_share, 1))),
              (catch, time))
    s = json.loads((results / "e2_summary_r95.json").read_text())
    check("E2 failing jobs in test split", int(r.failing_jobs), 107)
    check("val recall at 0.95 threshold (%)",
          round(100 * s["calibration_val"]["recall_at_threshold"], 1), 95.3)
    check("test recall at 0.95 threshold (%)", round(100 * s["recall_at_threshold_test"], 1), 72.5)
    check("Brier skill, val (calibrated)",
          round(s["calibration_val"]["brier_skill_calibrated"], 3), 0.079)
    check("Brier skill, test (calibrated)",
          round(s["calibration_test"]["brier_skill_calibrated"], 3), -0.030)
    check("ROC-AUC test", round(s["ranking_test"]["roc_auc"], 3), 0.908)
    check("PR-AUC test", round(s["ranking_test"]["pr_auc"], 4), 0.0107)


def main(argv: list[str]) -> int:
    static_reach(Path(argv[0]))
    e2(Path(argv[1]))
    print(f"{len(PROBLEMS)} problems")
    return 1 if PROBLEMS else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
