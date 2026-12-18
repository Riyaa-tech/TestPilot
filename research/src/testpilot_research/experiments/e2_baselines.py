"""Experiment E2: baselines B1-B4 on real CI data (RTPTorrent projects not in TCP-CI).

Steps (no step looks at the test split before the final evaluation):

1. Keep labelled PAIRS rows (noise and skipped rows have no label).
2. Time split per project on ``build_seq``: oldest 60% train, 20% validation, newest 20% test.
3. B4: gradient-boosted trees fitted on train; isotonic calibration and the decision threshold
   (smallest threshold reaching the target recall of failing tests) fitted on validation.
4. Evaluate B1-B4 once on test, overall and per project; calibration (Brier, ECE) of B4 raw vs.
   calibrated on test.

Usage::

    python -m testpilot_research.experiments.e2_baselines --data <processed/rtptorrent> --out <dir>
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

STRING_COLUMNS = ("source", "project", "build_id", "change_id", "test_class", "label_source")


def load(data: Path) -> tuple[pd.DataFrame, pd.DataFrame]:
    """Labelled PAIRS rows with the real duration of each run, plus CHANGES.

    Read one project at a time, with text stored as Arrow strings, so 12M-row tables fit in
    memory (docs/07 Deviation 3). Rows keep the order of the PAIRS file.
    """
    import pyarrow.parquet as pq

    changes = pd.read_parquet(data / "changes.parquet")
    order = pq.read_table(data / "pairs.parquet", columns=["project"]).column("project")
    frames = []
    for project in order.unique().to_pylist():
        pairs = ev.labelled(pd.read_parquet(data / "pairs.parquet",
                                            filters=[("project", "==", project)]))
        runs = pd.read_parquet(data / "test_runs.parquet",
                               columns=["project", "build_id", "test_class", "duration_s"],
                               filters=[("project", "==", project)])
        pairs = pairs.merge(runs, on=["project", "build_id", "test_class"], how="left")
        for column in STRING_COLUMNS:
            pairs[column] = pairs[column].astype("string[pyarrow]")
        frames.append(pairs)
    return pd.concat(frames, ignore_index=True), changes


def methods(test: pd.DataFrame, p_test: np.ndarray, threshold: float) -> dict[str, pd.Series]:
    return {
        "B1_full": pd.Series(True, index=test.index),
        "B2_static": test["static_distance"].notna(),
        "B3_history": test["hist_recent_failures"].fillna(0) > 0,
        "B4_ml": pd.Series(p_test >= threshold, index=test.index),
    }


def run(data: Path, out: Path, target_recall: float, seed: int = 0) -> dict:
    pairs, changes = load(data)
    pairs["split"] = ev.assign_split(pairs)
    x = ev.features(pairs, changes)
    y = pairs["label_fails"].astype(int).to_numpy()
    part = {s: (pairs["split"] == s).to_numpy() for s in ("train", "val", "test")}

    model = ev.train(x[part["train"]], y[part["train"]], x[part["val"]], y[part["val"]],
                     target_recall, seed)
    test = pairs[part["test"]].reset_index(drop=True)
    x_test, y_test = x[part["test"]], y[part["test"]]
    p_raw = model.classifier.predict_proba(x_test)[:, 1]
    # Same check on validation: how good are the probabilities where they were calibrated?
    p_val = model.proba(x[part["val"]])
    p_cal = model.calibrator.predict(p_raw)

    rows = []
    chosen = methods(test, p_cal, model.threshold)
    for name, selected in chosen.items():
        rows.append({"project": "ALL", "method": name, **ev.selection_metrics(test, selected),
                     **ev.bootstrap(test, selected, seed=seed)})
        for project, idx in test.groupby("project").groups.items():
            rows.append({"project": project, "method": name,
                         **ev.selection_metrics(test.loc[idx], selected.loc[idx])})
    table = pd.DataFrame(rows)

    summary = {
        "target_recall_on_val": target_recall,
        "threshold": model.threshold,
        "rows": {s: int(part[s].sum()) for s in part},
        "failing_rows": {s: int(y[part[s]].sum()) for s in part},
        "ranking_test": {
            "roc_auc": float(roc_auc_score(y_test, p_cal)),
            "pr_auc": float(average_precision_score(y_test, p_cal)),
            "pr_auc_of_random": float(y_test.mean()),
        },
        "calibration_test": {
            "brier_skill_raw": ev.brier_skill(p_raw, y_test),
            "brier_skill_calibrated": ev.brier_skill(p_cal, y_test),
            "brier_raw": ev.brier(p_raw, y_test), "brier_calibrated": ev.brier(p_cal, y_test),
            "ece_raw": ev.ece(p_raw, y_test), "ece_calibrated": ev.ece(p_cal, y_test),
            "base_rate": float(y_test.mean()),
        },
        "calibration_val": {
            "brier_skill_calibrated": ev.brier_skill(p_val, y[part["val"]]),
            "recall_at_threshold": float((p_val[y[part["val"]] == 1] >= model.threshold).mean()),
        },
        "recall_at_threshold_test": float((p_cal[y_test == 1] >= model.threshold).mean()),
    }
    out.mkdir(parents=True, exist_ok=True)
    suffix = f"r{int(round(target_recall * 100))}"
    table.to_csv(out / f"e2_baselines_{suffix}.csv", index=False)
    (out / f"e2_summary_{suffix}.json").write_text(json.dumps(summary, indent=2) + "\n")
    return {"table": table, "summary": summary}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--data", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--target-recall", type=float, nargs="+", default=[0.95])
    args = parser.parse_args(argv)
    for target in args.target_recall:
        result = run(args.data, args.out, target)
        print(f"\n=== target recall on validation: {target}")
        print(json.dumps(result["summary"], indent=2))
        print(result["table"][result["table"]["project"] == "ALL"].to_string(index=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
