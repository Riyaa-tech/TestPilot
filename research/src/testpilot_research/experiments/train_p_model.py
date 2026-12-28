"""Retrain the model behind policy P from train/validation windows only (docs/15).

Reproduces the training and tuning steps of ``e3_policies.run_fold`` without ever loading a
held-out test row's label, features or duration:

1. Per project, the fold windows are computed from build order alone (``project``,
   ``build_id``, ``build_seq``), exactly as ``e3_policies.folds`` does on the full table.
   That is how the original defined where each window starts and ends.
2. Rows in fold B's test window (newest 20% of each project) are dropped right away, before
   features, labels or durations are used. Fold A's test window is fold B's validation
   window; fold A never uses it.
3. Per fold: the same model (``ev.train_rows``, same seed and ``neg_rate``) on train,
   calibrated on validation; then the same tuning as ``run_fold`` on validation only.

The original functions are reused unchanged. ``compare_tuned`` checks the result against the
values the confirmatory run recorded (``e3_summary_tcpci.json``).

Usage::

    python -m testpilot_research.experiments.train_p_model --data <processed/tcpci> \\
        --neg-rate 0.2 --expected research/results/e3_summary_tcpci.json \\
        --out research/models/p-tcpci-v1
"""

from __future__ import annotations

import argparse
import hashlib
import json
import platform
import subprocess
import sys
from datetime import UTC, datetime
from pathlib import Path

import numpy as np
import pandas as pd

from testpilot_research import evaluate as ev
from testpilot_research import policy as pol
from testpilot_research.experiments.e2_baselines import STRING_COLUMNS
from testpilot_research.experiments.e3_policies import TARGETS, folds, p_variants, tune_p

FOLDS = ("A", "B")
USED = ("train", "val")


def load_without_test(data: Path) -> tuple[pd.DataFrame, pd.DataFrame, dict[str, pd.Series]]:
    """Like ``e2_baselines.load``, but rows in fold B's test window are dropped per project
    before anything but build order is used. Returns (pairs, changes, fold windows)."""
    import pyarrow.parquet as pq

    changes = pd.read_parquet(data / "changes.parquet")
    order = pq.read_table(data / "pairs.parquet", columns=["project"]).column("project")
    frames, splits = [], {name: [] for name in FOLDS}
    for project in order.unique().to_pylist():
        pairs = ev.labelled(pd.read_parquet(data / "pairs.parquet",
                                            filters=[("project", "==", project)]))
        windows = folds(pairs[["project", "build_id", "build_seq"]])
        keep = windows["B"].isin(USED).to_numpy()
        pairs = pairs[keep].reset_index(drop=True)
        runs = pd.read_parquet(data / "test_runs.parquet",
                               columns=["project", "build_id", "test_class", "duration_s"],
                               filters=[("project", "==", project)])
        pairs = pairs.merge(runs, on=["project", "build_id", "test_class"], how="left")
        for column in STRING_COLUMNS:
            pairs[column] = pairs[column].astype("string[pyarrow]")
        frames.append(pairs)
        for name in FOLDS:
            splits[name].append(windows[name][keep].reset_index(drop=True))
    pairs = pd.concat(frames, ignore_index=True)
    return pairs, changes, {k: pd.concat(v, ignore_index=True) for k, v in splits.items()}


def train_fold(pairs, x, y, split, facts, seed=0, neg_rate=1.0) -> dict:
    """Training and validation part of ``e3_policies.run_fold`` (no test window)."""
    part = {s: (split == s).to_numpy() for s in USED}
    train_rows = np.flatnonzero(part["train"])
    x_val = x[part["val"]]
    model = ev.train_rows(x, y, train_rows, x_val, y[part["val"]], 0.95, seed, neg_rate)
    val = pairs[part["val"]].reset_index(drop=True)
    p_val = model.proba(x_val)
    f_val = facts.merge(val[pol.JOB].drop_duplicates(), on=pol.JOB)
    tuned_cfg = {label: tune_p(val, f_val, p_val, base) for label, base in p_variants().items()}
    c_val = p_val / pol.estimated_duration(val).to_numpy()
    tuned = {}
    for target in TARGETS:
        tuned[f"B4_ml@{target}"] = {"threshold": pol.tune_threshold(val, p_val, target)}
        tuned[f"B4_cost_aware@{target}"] = {"threshold": pol.tune_threshold(val, c_val, target)}
        for label in p_variants():
            cfg = tuned_cfg[label][target]
            tuned[f"{label}@{target}"] = {"alpha": cfg.alpha, "novelty_full": cfg.novelty_full}
    return {"model": model, "tuned": tuned,
            "train_rows": int(part["train"].sum()), "val_rows": int(part["val"].sum()),
            "val_failing_jobs": int(val.loc[val["label_fails"] == 1, pol.JOB].drop_duplicates()
                                    .shape[0])}


def train_all(pairs, changes, splits, seed=0, neg_rate=1.0) -> dict[str, dict]:
    # Fold B's test window must not be loaded at all; fold A's "test" rows are fold B's
    # validation rows and fold A never reads them.
    if splits["B"].eq("test").any() or splits["B"].isna().any():
        raise AssertionError("rows outside fold B's train/validation windows were loaded")
    x = ev.features(pairs, changes)
    y = pairs["label_fails"].astype(int).to_numpy()
    facts = pol.change_facts(pairs, changes)
    out = {}
    for name in FOLDS:
        print(f"fold {name} ...", flush=True)
        split = splits[name].rename(name)
        out[name] = train_fold(pairs, x, y, split, facts, seed, neg_rate)
    out["feature_names"] = list(x.columns)
    return out


def compare_tuned(found: dict, expected: dict, tol: float = 1e-12) -> list[str]:
    """Differences between tuned settings (``{fold: {key: {...}}}``); empty list = identical.
    alpha and novelty must be equal; thresholds equal within ``tol``."""
    problems = []
    for fold, settings in expected.items():
        for key, want in settings.items():
            got = found.get(fold, {}).get(key)
            if got is None:
                problems.append(f"{fold} {key}: missing")
                continue
            for field, value in want.items():
                have = got.get(field)
                same = (abs(have - value) <= tol if field == "threshold"
                        and have is not None and value is not None else have == value)
                if not same:
                    problems.append(f"{fold} {key} {field}: expected {value}, got {have}")
    return problems


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def input_fingerprints(data: Path) -> dict[str, str]:
    """SHA-256 of each input table; the parts of pairs.parquet concatenated in name order."""
    out = {name: sha256(data / name) for name in ("changes.parquet", "test_runs.parquet")}
    h = hashlib.sha256()
    for part in sorted((data / "pairs.parquet").glob("*.parquet")):
        h.update(part.read_bytes())
    out["pairs.parquet/*"] = h.hexdigest()
    return out


def save(result: dict, out: Path, meta: dict) -> dict:
    import joblib
    import sklearn

    out.mkdir(parents=True, exist_ok=False)
    files = {}
    for name in FOLDS:
        model = result[name]["model"]
        path = out / f"model_fold{name}.joblib"
        joblib.dump({"classifier": model.classifier, "calibrator": model.calibrator}, path)
        files[path.name] = sha256(path)
    manifest = {
        **meta,
        "created_at": datetime.now(UTC).isoformat(timespec="seconds"),
        "versions": {"python": platform.python_version(), "numpy": np.__version__,
                     "pandas": pd.__version__, "scikit-learn": sklearn.__version__,
                     "joblib": joblib.__version__},
        "feature_names": result["feature_names"],
        "folds": {name: {k: v for k, v in result[name].items() if k != "model"}
                  for name in FOLDS},
        "files_sha256": files,
    }
    (out / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    return manifest


def git_commit() -> str:
    try:
        return subprocess.run(["git", "rev-parse", "HEAD"], capture_output=True, text=True,
                              check=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        return "unknown"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--data", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--expected", required=True, type=Path,
                        help="summary JSON whose tuned settings must be reproduced")
    parser.add_argument("--neg-rate", type=float, default=1.0)
    parser.add_argument("--seed", type=int, default=0)
    args = parser.parse_args(argv)
    if args.out.exists():
        print(f"{args.out} exists; refusing to overwrite", file=sys.stderr)
        return 2
    pairs, changes, splits = load_without_test(args.data)
    result = train_all(pairs, changes, splits, args.seed, args.neg_rate)
    expected = json.loads(args.expected.read_text())["folds"]
    problems = compare_tuned({k: result[k]["tuned"] for k in FOLDS},
                             {k: v["tuned"] for k, v in expected.items()})
    counts = [f"{k} val_failing_jobs: expected {expected[k]['val_failing_jobs']}, "
              f"got {result[k]['val_failing_jobs']}" for k in FOLDS
              if expected[k]["val_failing_jobs"] != result[k]["val_failing_jobs"]]
    problems += counts
    if problems:
        print("NOT REPRODUCED; nothing saved:", *problems, sep="\n  ")
        return 1
    n = sum(len(v["tuned"]) for v in expected.values())
    print(f"all {n} tuned settings and the validation counts reproduce exactly")
    manifest = save(result, args.out, {
        "name": "p-tcpci-v1",
        "purpose": "model behind policy P, retrained from the M7 confirmatory TCP-CI run",
        "live_candidate": {"fold": "B", "target": 0.95,
                           **result["B"]["tuned"]["P@0.95"]},
        "data": {"path": str(args.data), "sha256": input_fingerprints(args.data)},
        "settings": {"seed": args.seed, "neg_rate": args.neg_rate,
                     "windows": {"A": "train 0-40%, val 40-60% of each project's builds",
                                 "B": "train 0-60%, val 60-80% of each project's builds"},
                     "test_rows_loaded": False},
        "git_commit": git_commit(),
        "reproduces": {"file": str(args.expected), "settings_checked": n,
                       "differences": 0},
    })
    print(json.dumps(manifest["files_sha256"], indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
