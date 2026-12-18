"""Descriptive E6: how much of a job's suite must a ranking run to catch its failure?

For every failing test job (same two windows and model as E4), rank the job's tests by score
(highest first) and record the share of tests ranked at or above the best-scored failing test
("needed share"). Example: 200 tests, best failing test ranked 30th -> needed share 0.15.
A ranking that runs less than that share of this job's tests cannot catch it.

Output: ``e6_ceiling{tag}.csv`` (one row per failing job and score) and a printed summary.

Usage::

    python -m testpilot_research.experiments.e6_ceiling --data D --out R --tag _rtp
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

import numpy as np
import pandas as pd

from testpilot_research.experiments.e4_recalibration import predictions

JOB = ["project", "build_id"]


def needed_share(rows: pd.DataFrame, score: str) -> pd.DataFrame:
    """Per failing job: share of its tests with score >= its best failing test's score."""
    fail = (rows["label_fails"] == 1).to_numpy()
    df = rows[JOB].assign(s=rows[score].to_numpy(), f=fail)
    best = df[df["f"]].groupby(JOB)["s"].max().rename("best")
    df = df.merge(best, left_on=JOB, right_index=True, how="inner")
    out = df.assign(at_or_above=df["s"] >= df["best"]).groupby(JOB).agg(
        tests=("s", "size"), needed=("at_or_above", "sum"))
    out["needed_share"] = out["needed"] / out["tests"]
    return out.reset_index()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--data", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--tag", default="")
    parser.add_argument("--neg-rate", type=float, default=1.0)
    args = parser.parse_args(argv)
    pred = predictions(args.data, neg_rate=args.neg_rate)
    frames = []
    for window, parts in pred.items():
        for score in ("p", "cost"):
            frames.append(needed_share(parts["test"], score).assign(window=window, score=score))
    table = pd.concat(frames, ignore_index=True)
    args.out.mkdir(parents=True, exist_ok=True)
    table.to_csv(args.out / f"e6_ceiling{args.tag}.csv", index=False)
    for score, g in table.groupby("score"):
        q = np.quantile(g["needed_share"], [0.5, 0.8, 0.9, 0.95])
        print(f"{score}: failing jobs {len(g)}; needed share median {q[0]:.3f}, "
              f"p80 {q[1]:.3f}, p90 {q[2]:.3f}, p95 {q[3]:.3f}; "
              f"needs > 50% of suite: {(g['needed_share'] > 0.5).mean():.3f}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
