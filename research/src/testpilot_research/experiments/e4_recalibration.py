"""Experiment E4: method B (online recalibration) vs. a threshold fixed on validation.

Same two rolling-origin windows and the same model as E3 (one model per window, trained on
its train part, calibrated on its validation part). Scores: ``p`` (calibrated probability) and
``cost`` = p / estimated duration (the best trade-off in E3).

Methods, per target share of failing jobs caught (0.90, 0.95, 0.99):

* ``fixed``: threshold tuned once on validation (E3's B4 / B4 cost-aware).
* ``fixed+full``: the same, plus the random full-suite builds method B uses (isolates the
  effect of the extra full runs from the effect of recalibration).
* ``B``: online recalibration (``recalibrate.py``), feedback only from those full-suite builds.
* ``B_oracle``: every outcome observed, no full runs charged. An unreachable upper bound.

Modes:

* ``--mode dev`` (RTPTorrent only): sweep gamma, window and full-run share over a small grid
  and 5 sampling seeds; write all results, and the configuration chosen by the rule fixed in
  docs/07 (per target and score: the cheapest config whose mean catch rate >= target - 0.01; if
  none, the highest catch rate) to ``e4_frozen.json``.
* ``--mode confirm``: read ``--frozen`` and evaluate only those configurations (held-out data).

Usage::

    python -m testpilot_research.experiments.e4_recalibration --data D --out R --mode dev
    python -m testpilot_research.experiments.e4_recalibration --data D --out R --mode confirm \\
        --frozen R/e4_frozen.json --tag tcpci
"""

from __future__ import annotations

import argparse
import itertools
import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd

from testpilot_research import evaluate as ev
from testpilot_research import policy as pol
from testpilot_research import recalibrate as rc
from testpilot_research.experiments.e2_baselines import load
from testpilot_research.experiments.e3_policies import folds

TARGETS = (0.90, 0.95, 0.99)
GAMMAS = (0.005, 0.01, 0.02, 0.05)
WINDOWS = (50, 200, 1000)
FULL_SHARES = (0.05, 0.1, 0.2)
SEEDS = (0, 1, 2, 3, 4)
COLS = ["project", "build_id", "build_seq", "label_fails", "duration_s"]


def predictions(data: Path, seed: int = 0,
                neg_rate: float = 1.0) -> dict[str, dict[str, pd.DataFrame]]:
    """Per window: validation and test rows with scores ``p`` and ``cost``."""
    pairs, changes = load(data)
    x = ev.features(pairs, changes)
    y = pairs["label_fails"].astype(int).to_numpy()
    out = {}
    for name, split in folds(pairs).items():
        part = {s: (split == s).to_numpy() for s in ("train", "val", "test")}
        model = ev.train_rows(x, y, np.flatnonzero(part["train"]), x[part["val"]],
                              y[part["val"]], 0.95, seed, neg_rate)
        out[name] = {}
        for s in ("val", "test"):
            rows = pairs.loc[part[s], COLS + ["hist_mean_duration_s"]].reset_index(drop=True)
            rows["p"] = model.proba(x[part[s]])
            rows["cost"] = rows["p"] / pol.estimated_duration(rows).to_numpy()
            out[name][s] = rows.drop(columns="hist_mean_duration_s")
    return out


def init_windows(val: pd.DataFrame, score: str) -> dict[str, list[float]]:
    jobs = rc.job_scores(val, val[score].to_numpy())
    jobs = jobs[jobs["failing"]].sort_values("build_seq", kind="stable")
    return {p: list(g["best_fail_score"]) for p, g in jobs.groupby("project")}


def evaluate(pred, score: str, target: float, method: str, cfg: rc.RecalConfig | None):
    """Pooled catch rate and time share over both windows."""
    tests, chosen = [], []
    for windows in pred.values():
        val, test = windows["val"], windows["test"]
        s = test[score].to_numpy()
        if method in ("fixed", "fixed+full"):
            t = pol.tune_threshold(val, val[score].to_numpy(), target)
            sel = s >= t
            if method == "fixed+full":
                sel = sel | rc.full_run_rows(test, cfg.full_run_share, cfg.seed)
        else:
            jobs = rc.job_scores(test, s)
            thr = rc.online_thresholds(jobs, init_windows(val, score), cfg)
            sel = rc.select(test, s, thr)
        tests.append(test)
        chosen.append(sel)
    rows = pd.concat(tests, ignore_index=True)
    sel = np.concatenate(chosen)
    d = rows["duration_s"].fillna(0).to_numpy()
    per_window = [pol.catch_rate(t, c) for t, c in zip(tests, chosen, strict=True)]
    return {"catch": pol.catch_rate(rows, sel), "time": float(d[sel].sum() / d.sum()),
            "catch_A": per_window[0], "catch_B": per_window[-1]}


def dev(pred, out: Path) -> dict:
    rows = []
    for score, target in itertools.product(("p", "cost"), TARGETS):
        rows.append({"score": score, "target": target, "method": "fixed",
                     **evaluate(pred, score, target, "fixed", None)})
        for gamma, window in itertools.product(GAMMAS, WINDOWS):
            cfg = rc.RecalConfig(target, gamma, window, oracle=True)
            rows.append({"score": score, "target": target, "method": "B_oracle", "gamma": gamma,
                         "window": window, **evaluate(pred, score, target, "B", cfg)})
        for share, seed in itertools.product(FULL_SHARES, SEEDS):
            cfg = rc.RecalConfig(target, full_run_share=share, seed=seed)
            rows.append({"score": score, "target": target, "method": "fixed+full",
                         "full_run_share": share, "seed": seed,
                         **evaluate(pred, score, target, "fixed+full", cfg)})
            for gamma, window in itertools.product(GAMMAS, WINDOWS):
                cfg = rc.RecalConfig(target, gamma, window, share, seed)
                rows.append({"score": score, "target": target, "method": "B", "gamma": gamma,
                             "window": window, "full_run_share": share, "seed": seed,
                             **evaluate(pred, score, target, "B", cfg)})
        print(f"done {score} {target}", flush=True)
    table = pd.DataFrame(rows)
    out.mkdir(parents=True, exist_ok=True)
    table.to_csv(out / "e4_dev_all.csv", index=False)
    frozen = freeze(table)
    (out / "e4_frozen.json").write_text(json.dumps(frozen, indent=2) + "\n")
    return {"table": table, "frozen": frozen}


def freeze(table: pd.DataFrame) -> dict:
    """The selection rule written in docs/07 (applied to dev results only)."""
    b = table[table["method"] == "B"]
    mean = (b.groupby(["score", "target", "gamma", "window", "full_run_share"])[["catch", "time"]]
            .mean().reset_index())
    frozen = {}
    for (score, target), g in mean.groupby(["score", "target"]):
        ok = g[g["catch"] >= target - 0.01]
        row = ok.loc[ok["time"].idxmin()] if len(ok) else g.loc[g["catch"].idxmax()]
        frozen[f"{score}@{target}"] = {"score": score, "target": float(target),
                                       "gamma": float(row["gamma"]), "window": int(row["window"]),
                                       "full_run_share": float(row["full_run_share"]),
                                       "dev_catch": round(float(row["catch"]), 4),
                                       "dev_time": round(float(row["time"]), 4)}
    return frozen


def confirm(pred, frozen: dict, out: Path, tag: str) -> pd.DataFrame:
    rows = []
    for key, f in frozen.items():
        score, target = f["score"], f["target"]
        rows.append({"config": key, "method": "fixed", **evaluate(pred, score, target, "fixed",
                                                                    None)})
        oracle = rc.RecalConfig(target, f["gamma"], f["window"], oracle=True)
        rows.append({"config": key, "method": "B_oracle",
                     **evaluate(pred, score, target, "B", oracle)})
        for seed in SEEDS:
            cfg = rc.RecalConfig(target, f["gamma"], f["window"], f["full_run_share"], seed)
            rows.append({"config": key, "method": "fixed+full", "seed": seed,
                         **evaluate(pred, score, target, "fixed+full", cfg)})
            rows.append({"config": key, "method": "B", "seed": seed,
                         **evaluate(pred, score, target, "B", cfg)})
    table = pd.DataFrame(rows)
    out.mkdir(parents=True, exist_ok=True)
    table.to_csv(out / f"e4_confirm_{tag}.csv", index=False)
    return table


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--data", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--mode", choices=("dev", "confirm"), required=True)
    parser.add_argument("--frozen", type=Path)
    parser.add_argument("--tag", default="heldout")
    parser.add_argument("--neg-rate", type=float, default=1.0,
                        help="share of label-0 training rows kept (memory rule, docs/07)")
    args = parser.parse_args(argv)
    pred = predictions(args.data, neg_rate=args.neg_rate)
    if args.mode == "dev":
        result = dev(pred, args.out)
        print(json.dumps(result["frozen"], indent=2))
    else:
        table = confirm(pred, json.loads(args.frozen.read_text()), args.out, args.tag)
        print(table.groupby(["config", "method"])[["catch", "time"]].mean().round(4).to_string())
    return 0


if __name__ == "__main__":
    sys.exit(main())
