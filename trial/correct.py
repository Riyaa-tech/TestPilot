#!/usr/bin/env python3
"""Builds the corrected trial dataset from a raw export and reconcile.py's github_runs.csv.

    python3 trial/correct.py --export results/trial/commons-csv/reexport-2026-12-29 \\
        --runs results/trial/commons-csv/corrected/github_runs.csv \\
        --out results/trial/commons-csv/corrected

Nothing is typed in by hand and no value is changed: rows are only kept or excluded, by these
rules, and every excluded row is listed in exclusions.csv with its rule.

  R1 valid change: the run's commit must be a valid replayed change (reconcile.py checked its
     files and its parent against upstream). Otherwise: excluded.
  R2 results: a selection without uploaded results can't be scored. Excluded (kept in the raw
     export).
  R3 one scored run per commit: if a commit has several runs with results, the earliest selection
     is kept.
  R4 re-executed runs (attempt > 1, or a manual run) are kept and marked re_executed=true.
  R5 leakage guard: a re-executed run happened after later commits' results existed, so its
     history selector (B2_B3_history) could have seen "future" failures. Its B2_B3_history row is
     kept only if it equals its B2_static row (then history added nothing); otherwise excluded.
  R6 runs TestPilot can't match to the trial workflow on GitHub are excluded.

The input files are only read. The output is DERIVED data (from REAL data).
"""

from __future__ import annotations

import argparse
import csv
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import summarize  # noqa: E402

EXTRA = ["re_executed", "replay_label", "upstream_sha"]
SAME_PICK = ["full_suite", "picked", "caught", "missed_tests", "classes_selected", "selected_ms"]
DATA_NOTE = ("**Data:** DERIVED from REAL data: live GitHub Actions runs of {repos}, exported from "
             "TestPilot's database, then filtered by trial/correct.py (rules R1–R6; every excluded "
             "row is in exclusions.csv). Code changes are real upstream history, replayed with "
             "compressed timing.")


def read(path: Path) -> list[dict[str, str]]:
    with path.open(newline="") as f:
        return list(csv.DictReader(f))


def write(path: Path, rows: list[dict], columns: list[str]) -> None:
    with path.open("w", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=columns, lineterminator="\n", extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)


def correct(runs: list[dict], shadow: list[dict], github: list[dict]):
    """Returns (kept runs, kept shadow rows, exclusions)."""
    by_attempt = {(g["run_id"], g["run_attempt"]): g for g in github
                  if g["workflow"] == "TestPilot trial"}
    excluded: list[dict] = []

    def drop(row: dict, rule: str, reason: str, selector: str = "") -> None:
        excluded.append({"selection_id": row["selection_id"], "selector": selector,
                         "run_id": row.get("run_id", ""), "run_attempt": row.get("run_attempt", ""),
                         "sha": row.get("sha", ""), "rule": rule, "reason": reason})

    candidates = []
    for r in sorted(runs, key=lambda r: (r["selected_at"], int(r["selection_id"]))):
        g = by_attempt.get((r["run_id"], r["run_attempt"]))
        if g is None:
            drop(r, "R6", "not matched to a trial workflow run on GitHub")
        elif g["valid_change"] != "true":
            drop(r, "R1", g["invalid_reason"])
        elif not r["run_kind"]:
            drop(r, "R2", "no uploaded results")
        else:
            manual = g["event"] == "workflow_dispatch"
            candidates.append({**r, "re_executed": "true" if int(r["run_attempt"]) > 1 or manual
                               else "false", "replay_label": g["replay_label"],
                               "upstream_sha": g["upstream_sha"]})
    kept, seen = [], {}
    for r in candidates:
        if r["sha"] in seen:
            drop(r, "R3", f"another run of this commit is kept (selection {seen[r['sha']]})")
        else:
            seen[r["sha"]] = r["selection_id"]
            kept.append(r)

    kept_ids = {r["selection_id"]: r for r in kept}
    by_selector = {(s["selection_id"], s["selector"]): s for s in shadow}
    kept_shadow = []
    for s in shadow:
        run = kept_ids.get(s["selection_id"])
        if run is None:
            continue
        if s["selector"] == "B2_B3_history" and run["re_executed"] == "true":
            static = by_selector.get((s["selection_id"], "B2_static"))
            if static is None or any(static[k] != s[k] for k in SAME_PICK):
                drop(run, "R5", "re-executed run: history selector differs from static, so it "
                     "may have used later results", selector=s["selector"])
                continue
        kept_shadow.append(s)
    return kept, kept_shadow, excluded


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--export", required=True, help="folder with the raw trial_runs/trial_shadow.csv")
    p.add_argument("--runs", required=True, help="github_runs.csv from reconcile.py")
    p.add_argument("--out", required=True, help="folder for the corrected files")
    args = p.parse_args(argv)

    export, out = Path(args.export), Path(args.out)
    if out.resolve() == export.resolve():
        print("--out must differ from --export: the raw export is never overwritten.")
        return 2
    runs = read(export / "trial_runs.csv")
    shadow = read(export / "trial_shadow.csv")
    github = read(Path(args.runs))
    kept, kept_shadow, excluded = correct(runs, shadow, github)

    out.mkdir(parents=True, exist_ok=True)
    write(out / "trial_runs.csv", kept, list(runs[0].keys()) + EXTRA if runs else EXTRA)
    write(out / "trial_shadow.csv", kept_shadow, list(shadow[0].keys()) if shadow else [])
    write(out / "exclusions.csv", excluded,
          ["selection_id", "selector", "run_id", "run_attempt", "sha", "rule", "reason"])
    valid = {g["trial_sha"] for g in github if g.get("valid_change") == "true"}
    text = summarize.summarize(kept, kept_shadow, title="Trial summary (corrected)",
                               data_note=DATA_NOTE)
    text += (f"\n## Correction\n\n- Raw selections: {len(runs)}; kept: {len(kept)}; excluded: "
             f"{len({e['selection_id'] for e in excluded if not e['selector']})} (see exclusions.csv)\n"
             f"- Valid replayed changes on GitHub: {len(valid)}; with a scored run: "
             f"{len({r['sha'] for r in kept} & valid)}\n")
    for rule in ("R1", "R2", "R3", "R5", "R6"):
        n = sum(1 for e in excluded if e["rule"] == rule)
        if n:
            text += f"- {rule}: {n} excluded\n"
    (out / "summary.md").write_text(text)
    print(text, end="")
    return 0


if __name__ == "__main__":
    sys.exit(main())
