#!/usr/bin/env python3
"""Summarises an exported trial (trial_runs.csv, trial_shadow.csv) as a Markdown report.

    python3 trial/summarize.py results/trial/commons-csv

Every number comes from the exported rows; nothing is estimated or filled in. Where the trial has
too few failing runs to say much, the report says so, with a 95% Wilson interval.
"""

from __future__ import annotations

import csv
import math
import statistics
import sys
from collections import Counter
from pathlib import Path

SELECTOR_NAMES = {"B2_static": "B2 static", "B2_B3_history": "B2 + B3 history"}


def read(path: Path) -> list[dict[str, str]]:
    with path.open(newline="") as f:
        return list(csv.DictReader(f))


def num(value: str | None) -> float | None:
    try:
        return float(value) if value not in (None, "") else None
    except ValueError:
        return None


def wilson(k: int, n: int, z: float = 1.96) -> tuple[float, float]:
    """95% Wilson score interval for a proportion k/n (sensible for small n)."""
    if n == 0:
        return (0.0, 1.0)
    p = k / n
    centre = (p + z * z / (2 * n)) / (1 + z * z / n)
    half = z * math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / (1 + z * z / n)
    return (max(0.0, centre - half), min(1.0, centre + half))


def pct(x: float | None) -> str:
    return "–" if x is None else f"{100 * x:.1f}%"


def quantiles(values: list[float]) -> str:
    if not values:
        return "–"
    values = sorted(values)
    p90 = values[min(len(values) - 1, math.ceil(0.9 * len(values)) - 1)]
    return f"median {statistics.median(values):.1f}, p90 {p90:.1f}, max {values[-1]:.1f}"


DATA_NOTE = ("**Data:** REAL. Live GitHub Actions runs of {repos}, exported from TestPilot's "
             "database. If the commits were replayed (trial/replay.py), the code changes are real "
             "upstream history but their timing is compressed.")


def summarize(runs: list[dict[str, str]], shadow: list[dict[str, str]], title: str = "Trial summary",
              data_note: str = DATA_NOTE) -> str:
    repos = sorted({r["repository"] for r in runs})
    with_results = [r for r in runs if r["run_kind"]]
    full = [r for r in with_results if r["run_kind"] == "FULL"]
    failing = [r for r in full if (num(r["failing_classes"]) or 0) > 0]
    statuses = Counter(r["analysis_status"] or "not finished" for r in runs)
    done = [r for r in runs if r["analysis_status"] == "DONE"]
    layer0 = [r for r in done if r["layer0_reasons"]]
    seconds = [v / 1000 for r in full if (v := num(r["duration_ms"])) is not None]
    reasons = Counter(reason.split(":")[0] for r in layer0 for reason in r["layer0_reasons"].split("; "))

    lines = [
        f"# {title}",
        "",
        data_note.format(repos=", ".join(repos) or "(none)"),
        "",
        "## Runs",
        "",
        f"- Workflow runs seen: {len(runs)}; with uploaded results: {len(with_results)}; "
        f"full runs with results (the ones that can be scored): {len(full)}",
        f"- Full runs with at least one failing test class: {len(failing)} "
        f"({sum(int(num(r['failing_classes']) or 0) for r in failing)} failing classes in total)",
        f"- Test time of full runs (s): {quantiles(seconds)}",
        *([f"- Re-executed runs (a later GitHub re-run or manual run of the commit): "
           f"{sum(1 for r in with_results if r['re_executed'] == 'true')}"]
          if runs and "re_executed" in runs[0] else []),
        "",
        "## Change analysis",
        "",
        f"- Status: {', '.join(f'{k} {v}' for k, v in sorted(statuses.items()))}",
        f"- Analysed changes where only the full suite is safe (Layer 0): {len(layer0)} of {len(done)}"
        + (f" ({', '.join(f'{k} {v}' for k, v in reasons.most_common())})" if reasons else ""),
        f"- Analysis time (ms): {quantiles([v for r in done if (v := num(r['analysis_ms'])) is not None])}",
        f"- From selection to analysis ready (s): "
        f"{quantiles([v for r in runs if (v := num(r['analysis_job_seconds'])) is not None])}",
        f"- Analyses that needed a retry: {sum(1 for r in runs if (num(r['analysis_attempts']) or 0) > 1)}",
        "",
        "## Shadow selectors (scored on full runs only)",
        "",
        "| Selector | Scored runs | Needed all tests | Runs with failures | Runs with a miss (95% CI) "
        "| Failing classes caught | Test time share |",
        "|---|---:|---:|---:|---|---:|---:|",
    ]
    for selector in sorted({s["selector"] for s in shadow}):
        rows = [s for s in shadow if s["selector"] == selector and s["evaluated"] in ("t", "true", "True")]
        with_fail = [s for s in rows if (num(s["failing_classes"]) or 0) > 0]
        missed = [s for s in with_fail if (num(s["caught"]) or 0) < (num(s["failing_classes"]) or 0)]
        caught = sum(int(num(s["caught"]) or 0) for s in with_fail)
        total_fail = sum(int(num(s["failing_classes"]) or 0) for s in with_fail)
        sel_ms = sum(num(s["selected_ms"]) or 0 for s in rows)
        all_ms = sum(num(s["total_ms"]) or 0 for s in rows)
        lo, hi = wilson(len(missed), len(with_fail))
        miss = (f"{len(missed)} of {len(with_fail)} ({pct(lo)}–{pct(hi)})" if with_fail
                else "no failing runs yet")
        whole = sum(1 for s in rows if s["full_suite"] in ("t", "true", "True"))
        caught_text = f"{caught} of {total_fail}" if total_fail else "–"
        share = pct(sel_ms / all_ms if all_ms else None)
        lines.append(f"| {SELECTOR_NAMES.get(selector, selector)} | {len(rows)} | {whole} | "
                     f"{len(with_fail)} | {miss} | {caught_text} | {share} |")
    lines += [
        "",
        "Test time share = time of the classes a selector would have run ÷ time of the full run, "
        "summed over scored runs. A run with a miss = at least one failing class not picked.",
    ]
    if not failing:
        lines += ["", "**Caution:** no full run had a failing test class, so misses can't be "
                  "measured here. Report this trial as a feasibility and cost result only."]
    elif len(failing) < 10:
        lines += ["", f"**Caution:** only {len(failing)} full runs had failures. Miss rates from so few "
                  "runs are very uncertain (see the intervals); report them as a feasibility result, "
                  "not as a safety estimate."]
    return "\n".join(lines) + "\n"


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        print(__doc__)
        return 2
    folder = Path(argv[1])
    print(summarize(read(folder / "trial_runs.csv"), read(folder / "trial_shadow.csv")), end="")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
