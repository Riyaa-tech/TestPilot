"""Compare the original E1 with its re-run on the current analyzer (docs/16 §3.2).

Writes ``e1_rerun_diff.csv`` (every bug whose status, counts, fully covered or detected value
changed) and ``e1_rerun_totals.csv`` (old vs new totals). The original file is only read.

    python -m testpilot_research.experiments.e1_rerun_diff \\
        --old research/results/e1_d4j_static.csv \\
        --new research/results/e7/e1_rerun/e1_d4j_static.csv --out research/results/e7/e1_rerun
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

import pandas as pd

COMPARED = ("status", "complete", "test_classes", "selected", "trigger_classes", "trigger_found",
            "max_trigger_distance", "fully_covered", "detected")


def prepare(df: pd.DataFrame) -> pd.DataFrame:
    df = df.copy()
    ok = df["status"] == "ok"
    df["fully_covered"] = ok & (df["trigger_found"] == df["trigger_classes"])
    df["detected"] = ok & (df["trigger_found"] >= 1)
    df["selected_share"] = df["selected"] / df["test_classes"]
    return df.set_index(["project", "bug_id"])


def diff(old: pd.DataFrame, new: pd.DataFrame) -> tuple[pd.DataFrame, pd.DataFrame]:
    a, b = prepare(old), prepare(new)
    keys = a.index.union(b.index)
    a, b = a.reindex(keys), b.reindex(keys)
    rows = []
    for key in keys:
        changed = [c for c in COMPARED
                   if not (pd.isna(a.at[key, c]) and pd.isna(b.at[key, c]))
                   and a.at[key, c] != b.at[key, c]]
        if changed:
            rows.append({"project": key[0], "bug_id": key[1], "changed": ";".join(changed),
                         **{f"old_{c}": a.at[key, c] for c in COMPARED},
                         **{f"new_{c}": b.at[key, c] for c in COMPARED}})
    totals = []
    for name, df in (("original", a), ("rerun", b)):
        ok = df[df["status"] == "ok"]
        totals.append({"run": name, "bugs": int(df["status"].notna().sum()), "ok": len(ok),
                       "fully_covered": int(ok["fully_covered"].sum()),
                       "detected": int(ok["detected"].sum()),
                       "incomplete": int((ok["complete"].astype(str) == "False").sum()),
                       "median_selected_share": float(ok["selected_share"].median()),
                       "mean_selected_share": float(ok["selected_share"].mean())})
    return pd.DataFrame(rows), pd.DataFrame(totals)


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--old", required=True, type=Path)
    p.add_argument("--new", required=True, type=Path)
    p.add_argument("--out", required=True, type=Path)
    args = p.parse_args(argv)
    changes, totals = diff(pd.read_csv(args.old), pd.read_csv(args.new))
    changes.to_csv(args.out / "e1_rerun_diff.csv", index=False)
    totals.to_csv(args.out / "e1_rerun_totals.csv", index=False)
    print(totals.to_string(index=False))
    print(f"{len(changes)} bugs changed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
