"""Experiment E5 (RQ5): does a model work on a project it has never seen?

Data: PAIRS of both datasets (RTPTorrent and TCP-CI). Each project is split by time 60/20/20.

* **Seen model:** trained on the oldest 60% of *every* project, calibrated on every project's
  60-80% part. It has seen each test project's own early history.
* **Leave-one-project-out (LOPO) model for TCP-CI project q:** the same, but without any data
  of q. It has never seen q.

Both are tested on the same rows: q's newest 20%. Threshold: cost-aware score
(p / estimated duration), tuned on the calibration part for a 0.95 share of failing jobs caught
(same rule as E3/E4). Training keeps all failing rows and 10% of passing rows, re-weighted
(docs/07: fixed in advance for run time; identical for both models).

Outputs: ``e5_cross_project.csv`` (per project and pooled) and ``e5_summary.json``.

Usage::

    python -m testpilot_research.experiments.e5_cross_project --rtp D1 --tcpci D2 --out R
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd
from sklearn.metrics import average_precision_score, roc_auc_score

from testpilot_research import evaluate as ev
from testpilot_research import policy as pol
from testpilot_research.experiments.e2_baselines import load
from testpilot_research.splits import check_time_split, time_split

TARGET = 0.95
NEG_RATE = 0.1


def load_all(rtp: Path, tcpci: Path) -> tuple[pd.DataFrame, pd.DataFrame]:
    frames, changes = [], []
    for data in (rtp, tcpci):
        p, c = load(data)
        frames.append(p)
        changes.append(c)
    pairs = pd.concat(frames, ignore_index=True)
    return pairs, pd.concat(changes, ignore_index=True)


def fit(x, y, train, calib, seed=0) -> ev.Model:
    return ev.train_rows(x, y, np.flatnonzero(train), x[calib], y[calib], TARGET, seed,
                         NEG_RATE)


def scores(model, x, rows) -> tuple[np.ndarray, np.ndarray]:
    p = model.proba(x)
    return p, p / pol.estimated_duration(rows).to_numpy()


def metrics(rows: pd.DataFrame, p: np.ndarray, c: np.ndarray, threshold: float) -> dict:
    y = (rows["label_fails"] == 1).to_numpy()
    sel = c >= threshold
    d = rows["duration_s"].fillna(0).to_numpy()
    failing_jobs = rows.loc[y, ["project", "build_id"]].drop_duplicates().shape[0]
    both = y.any() and not y.all()
    return {
        "rows": len(rows), "failing_rows": int(y.sum()), "failing_jobs": failing_jobs,
        "roc_auc": float(roc_auc_score(y, p)) if both else np.nan,
        "pr_auc": float(average_precision_score(y, p)) if both else np.nan,
        "pr_auc_random": float(y.mean()),
        "brier_skill": ev.brier_skill(p, y.astype(float)) if both else np.nan,
        "catch": pol.catch_rate(rows, sel) if failing_jobs else np.nan,
        "time": float(d[sel].sum() / d.sum()) if d.sum() > 0 else np.nan,
    }


def run(rtp: Path, tcpci: Path, out: Path, seed: int = 0) -> pd.DataFrame:
    pairs, changes = load_all(rtp, tcpci)
    split = time_split(pairs, (0.6, 0.2, 0.2), time_col="build_seq")
    check_time_split(pairs, split, time_col="build_seq")
    x = ev.features(pairs, changes).astype("float32")
    y = pairs["label_fails"].astype(int).to_numpy()
    is_tcp = (pairs["source"] == "tcpci").to_numpy()
    train, calib, test = ((split == s).to_numpy() for s in ("train", "val", "test"))

    def tune(model, rows_mask) -> float:
        rows = pairs[rows_mask].reset_index(drop=True)
        _, c = scores(model, x[rows_mask], rows)
        return pol.tune_threshold(rows, c, TARGET)

    print("seen model ...", flush=True)
    seen = fit(x, y, train, calib, seed)
    seen_thr = tune(seen, calib)

    results, pooled = [], {"seen": [], "lopo": []}
    for project in sorted(pairs.loc[is_tcp, "project"].unique()):
        mine = (pairs["project"] == project).to_numpy()
        rows = pairs[test & mine].reset_index(drop=True)
        if rows.empty:
            continue
        xt = x[test & mine]
        p, c = scores(seen, xt, rows)
        results.append({"project": project, "model": "seen", **metrics(rows, p, c, seen_thr)})
        pooled["seen"].append((rows, p, c >= seen_thr))
        print(f"LOPO {project} ...", flush=True)
        lopo = fit(x, y, train & ~mine, calib & ~mine, seed)
        thr = tune(lopo, calib & ~mine)
        p, c = scores(lopo, xt, rows)
        results.append({"project": project, "model": "lopo", **metrics(rows, p, c, thr)})
        pooled["lopo"].append((rows, p, c >= thr))

    for name, parts in pooled.items():
        rows = pd.concat([r for r, _, _ in parts], ignore_index=True)
        p = np.concatenate([q for _, q, _ in parts])
        sel = np.concatenate([s for _, _, s in parts])
        y_all = (rows["label_fails"] == 1).to_numpy()
        d = rows["duration_s"].fillna(0).to_numpy()
        results.append({"project": "ALL", "model": name, "rows": len(rows),
                        "failing_rows": int(y_all.sum()),
                        "failing_jobs": rows.loc[y_all, ["project", "build_id"]]
                        .drop_duplicates().shape[0],
                        "roc_auc": float(roc_auc_score(y_all, p)),
                        "pr_auc": float(average_precision_score(y_all, p)),
                        "pr_auc_random": float(y_all.mean()),
                        "brier_skill": ev.brier_skill(p, y_all.astype(float)),
                        "catch": pol.catch_rate(rows, sel),
                        "time": float(d[sel].sum() / d.sum()),
                        **ev.bootstrap(rows, pd.Series(sel), seed=seed)})
    table = pd.DataFrame(results)
    out.mkdir(parents=True, exist_ok=True)
    table.to_csv(out / "e5_cross_project.csv", index=False)
    (out / "e5_summary.json").write_text(json.dumps(
        {"target": TARGET, "neg_rate": NEG_RATE, "seed": seed,
         "seen_threshold": seen_thr}, indent=2) + "\n")
    return table


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--rtp", required=True, type=Path)
    parser.add_argument("--tcpci", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args(argv)
    table = run(args.rtp, args.tcpci, args.out)
    with pd.option_context("display.width", 200, "display.max_rows", 100):
        print(table.round(4).to_string(index=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
