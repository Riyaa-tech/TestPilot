"""Baselines B1-B4 on PAIRS, evaluated on the leak-free time split.

Unit of evaluation: a CI job in the **test** split and the labelled tests it ran.
A method returns, for every (job, test) row, whether it would have run that test.

* B1 full suite: run everything.
* B2 static: run tests statically reachable from the change (``static_distance`` not null).
* B3 history: run tests that failed in their last 10 earlier builds (``hist_recent_failures > 0``).
* B4 ML: run tests whose calibrated failure probability is at least a threshold chosen on the
  **validation** split to reach a target recall of failing tests. No fallback (that is P, in M6).

Metrics (per method, over test-split jobs):

* ``failing_jobs_caught``: jobs with a failure where at least one failing test was run
  (the developer would get a red build).
* ``failing_tests_caught``: failing (job, test) rows that were run.
* ``tests_run_share`` / ``time_run_share``: how much of the suite was run (time uses the real
  duration from TEST_RUNS).

Calibration (B4 only): Brier score and expected calibration error (ECE, 10 equal-width bins).
"""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np
import pandas as pd
from sklearn.ensemble import HistGradientBoostingClassifier
from sklearn.isotonic import IsotonicRegression

from testpilot_research.splits import check_time_split, time_split

# Must match analyzer/.../analysis/ChangeCategory.java (checked by tests/test_evaluate.py).
CATEGORY_NAMES = ("METHOD_BODY", "METHOD_SIGNATURE", "METHOD_ADDED", "METHOD_REMOVED",
                  "FIELD_ADDED", "FIELD_CHANGED", "CLASS_ADDED", "CLASS_REMOVED",
                  "CLASS_HEADER", "TEST_CODE", "COSMETIC_ONLY", "BUILD_FILE", "CI_CONFIG",
                  "MAIN_RESOURCE", "TEST_RESOURCE", "DOCUMENTATION", "OTHER_FILE",
                  "API_ENDPOINT")


# ---------------------------------------------------------------- data


def labelled(pairs: pd.DataFrame) -> pd.DataFrame:
    return pairs.dropna(subset=["label_fails"]).reset_index(drop=True)


def assign_split(pairs: pd.DataFrame, fractions=(0.6, 0.2, 0.2)) -> pd.Series:
    split = time_split(pairs, fractions, time_col="build_seq")
    check_time_split(pairs, split, time_col="build_seq")
    return split


CHANGE_COLUMNS = ("files_changed", "java_main_files", "java_test_files", "lines_added",
                  "lines_deleted", "changed_types", "new_types", "new_methods",
                  "unreached_changed_types", "impacted_tests", "test_classes")


def change_features(changes: pd.DataFrame) -> pd.DataFrame:
    """Change-level features, one row per (project, change_id); joined to rows by features().

    Computed once per change instead of once per (job, test) row, which matters for memory
    on 12M-row tables (docs/07 Deviation 3). Same values as before.
    """
    c = changes.drop_duplicates(["project", "change_id"]).set_index(["project", "change_id"])
    out = pd.DataFrame(index=c.index)
    for column in CHANGE_COLUMNS:
        out[f"chg_{column}"] = c[column].astype(float)
    out["chg_impacted_share"] = out["chg_impacted_tests"] / out["chg_test_classes"].where(
        out["chg_test_classes"] > 0)
    split = c["categories"].fillna("").str.split(";")
    for name in CATEGORY_NAMES:
        out[f"cat_{name}"] = split.map(lambda cats, n=name: n in cats).astype(float)
    return out


ROW_FEATURES = ("static_reachable", "static_distance", "via_subtype", "hist_runs",
                "hist_failures", "hist_failure_rate", "hist_recent_failures",
                "hist_last_failure_age", "hist_mean_duration_s")


def features(pairs: pd.DataFrame, changes: pd.DataFrame) -> pd.DataFrame:
    """Numeric feature table aligned with ``pairs`` (NaN allowed; the model handles it).

    Filled column by column into one float64 array, so that 12M-row tables need no
    temporary copies (docs/07 Deviation 3).
    """
    cf = change_features(changes)
    names = list(ROW_FEATURES) + list(cf.columns)
    out = np.empty((len(pairs), len(names)))

    def col(name: str) -> np.ndarray:
        return pairs[name].to_numpy(dtype=float, na_value=np.nan)

    out[:, 0] = pairs["static_distance"].notna().to_numpy(dtype=float)
    out[:, 1] = col("static_distance")
    out[:, 2] = col("path_has_subtype_edge")
    out[:, 3] = col("hist_runs")
    out[:, 4] = col("hist_failures")
    runs = out[:, 3]
    with np.errstate(divide="ignore", invalid="ignore"):
        out[:, 5] = np.where(runs > 0, out[:, 4] / runs, np.nan)
    out[:, 6] = col("hist_recent_failures")
    out[:, 7] = col("hist_last_failure_age")
    out[:, 8] = col("hist_mean_duration_s")

    keys = pd.MultiIndex.from_arrays([pairs["project"], pairs["change_id"]])
    position = cf.index.get_indexer(keys)
    del keys
    found = position >= 0
    values = cf.to_numpy(dtype=float)
    for i in range(values.shape[1]):
        column = out[:, len(ROW_FEATURES) + i]
        column[:] = np.nan
        column[found] = values[position[found], i]
    return pd.DataFrame(out, columns=names, index=pairs.index, copy=False)


# ---------------------------------------------------------------- model


@dataclass
class Model:
    classifier: HistGradientBoostingClassifier
    calibrator: IsotonicRegression
    threshold: float

    def proba(self, x: pd.DataFrame) -> np.ndarray:
        return self.calibrator.predict(self.classifier.predict_proba(x)[:, 1])


def threshold_for_recall(p: np.ndarray, y: np.ndarray, target: float) -> float:
    """Largest threshold whose recall of positives on (p, y) is at least ``target``.

    Example: failing rows scored 0.9, 0.5, 0.1 and target 2/3 -> threshold 0.5.
    """
    positives = np.sort(p[y == 1])[::-1]
    if len(positives) == 0:
        return 0.0
    k = int(np.ceil(target * len(positives)))
    return float(positives[max(k, 1) - 1])


def negative_sample(y: np.ndarray, rate: float, seed: int = 0) -> tuple[np.ndarray, np.ndarray]:
    """Keep every positive and a random ``rate`` share of negatives, weighted by 1/rate, so the
    weighted class balance is unchanged (memory rule in docs/07). rate 1 keeps everything.

    Returns (row positions to keep, their sample weights)."""
    y = np.asarray(y)
    if rate >= 1:
        return np.arange(len(y)), np.ones(len(y))
    rng = np.random.default_rng(seed)
    keep = (y == 1) | (rng.random(len(y)) < rate)
    idx = np.flatnonzero(keep)
    return idx, np.where(y[idx] == 1, 1.0, 1.0 / rate)


def fit_rows(classifier, x: pd.DataFrame, y: np.ndarray, rows: np.ndarray, seed: int = 0,
             neg_rate: float = 1.0, weighted: bool = True):
    """Fit ``classifier`` on rows ``rows`` of ``x`` after the memory rule (docs/07).

    The passing rows to drop are chosen first, so only the kept rows are copied (Deviation 3).
    Gives the same fit as slicing ``x[rows]`` first and sampling afterwards."""
    y_rows = np.asarray(y)[rows]
    if neg_rate >= 1:
        return classifier.fit(x.iloc[rows], y_rows)
    idx, weight = negative_sample(y_rows, neg_rate, seed)
    if weighted:
        return classifier.fit(x.iloc[rows[idx]], y_rows[idx], sample_weight=weight)
    return classifier.fit(x.iloc[rows[idx]], y_rows[idx])


def train_rows(x, y, rows, x_val, y_val, target_recall: float, seed: int = 0,
               neg_rate: float = 1.0) -> Model:
    """Train on rows ``rows`` of ``x``; calibrate on (x_val, y_val)."""
    classifier = HistGradientBoostingClassifier(max_iter=300, learning_rate=0.05,
                                                max_leaf_nodes=31, l2_regularization=1.0,
                                                early_stopping=False, random_state=seed)
    fit_rows(classifier, x, y, np.asarray(rows), seed, neg_rate)
    calibrator = IsotonicRegression(out_of_bounds="clip", y_min=0.0, y_max=1.0)
    raw_val = classifier.predict_proba(x_val)[:, 1]
    calibrator.fit(raw_val, y_val)
    p_val = calibrator.predict(raw_val)
    return Model(classifier, calibrator, threshold_for_recall(p_val, y_val, target_recall))


def train(x_train, y_train, x_val, y_val, target_recall: float, seed: int = 0,
          neg_rate: float = 1.0) -> Model:
    return train_rows(x_train, np.asarray(y_train), np.arange(len(x_train)), x_val, y_val,
                      target_recall, seed, neg_rate)


# ---------------------------------------------------------------- metrics


def selection_metrics(rows: pd.DataFrame, selected: pd.Series) -> dict:
    """``rows`` needs build_id, project, label_fails, duration_s; ``selected`` is boolean."""
    df = rows.assign(_sel=selected.to_numpy(), _fail=rows["label_fails"].to_numpy() == 1)
    jobs = df.groupby(["project", "build_id"]).agg(
        fails=("_fail", "sum"), caught=("_sel", lambda s: 0), n=("_sel", "size"))
    caught = df[df["_fail"] & df["_sel"]].groupby(["project", "build_id"]).size()
    jobs["caught"] = caught.reindex(jobs.index).fillna(0)
    failing = jobs[jobs["fails"] > 0]
    duration = df["duration_s"].fillna(0)
    return {
        "jobs": len(jobs),
        "failing_jobs": len(failing),
        "failing_jobs_caught": round(float((failing["caught"] > 0).mean()), 4)
        if len(failing) else float("nan"),
        "failing_tests_caught": round(float(df.loc[df["_fail"], "_sel"].mean()), 4)
        if df["_fail"].any() else float("nan"),
        "tests_run_share": round(float(df["_sel"].mean()), 4),
        "time_run_share": round(float(duration[df["_sel"]].sum() / duration.sum()), 4)
        if duration.sum() > 0 else float("nan"),
    }


def bootstrap(rows: pd.DataFrame, selected: pd.Series, n: int = 1000, seed: int = 0,
              keys: tuple[str, ...] = ("failing_jobs_caught", "time_run_share")) -> dict:
    """95% intervals by resampling **jobs** with replacement (rows of a job stay together).

    Jobs, not rows, are resampled because tests of one job share the same change.
    """
    df = rows.assign(_sel=selected.to_numpy(), _fail=(rows["label_fails"] == 1).to_numpy(),
                     _dur=rows["duration_s"].fillna(0).to_numpy())
    per_job = df.groupby(["project", "build_id"]).agg(
        fail=("_fail", "any"), dur=("_dur", "sum"),
        caught=("_sel", lambda s: 0), dur_sel=("_dur", lambda s: 0.0))
    hit = df[df["_fail"] & df["_sel"]].groupby(["project", "build_id"]).size()
    per_job["caught"] = hit.reindex(per_job.index).fillna(0) > 0
    per_job["dur_sel"] = df[df["_sel"]].groupby(["project", "build_id"])["_dur"].sum().reindex(
        per_job.index).fillna(0)
    rng = np.random.default_rng(seed)
    fail = per_job["fail"].to_numpy()
    caught = per_job["caught"].to_numpy()
    dur, dur_sel = per_job["dur"].to_numpy(), per_job["dur_sel"].to_numpy()
    stats = {k: [] for k in keys}
    for _ in range(n):
        i = rng.integers(0, len(per_job), len(per_job))
        if "failing_jobs_caught" in stats and fail[i].any():
            stats["failing_jobs_caught"].append(caught[i][fail[i]].mean())
        if "time_run_share" in stats and dur[i].sum() > 0:
            stats["time_run_share"].append(dur_sel[i].sum() / dur[i].sum())
    return {f"{k}_ci": (round(float(np.percentile(v, 2.5)), 4),
                        round(float(np.percentile(v, 97.5)), 4)) for k, v in stats.items() if v}


def brier_skill(p: np.ndarray, y: np.ndarray) -> float:
    """1 - Brier / Brier of always predicting the base rate. Above 0 = better than that
    constant; below 0 = the probabilities are worse than knowing only the failure rate."""
    base = y.mean()
    reference = np.mean((base - y) ** 2)
    return float(1 - brier(p, y) / reference) if reference > 0 else float("nan")


def brier(p: np.ndarray, y: np.ndarray) -> float:
    return float(np.mean((p - y) ** 2))


def ece(p: np.ndarray, y: np.ndarray, bins: int = 10) -> float:
    """Expected calibration error: weighted gap between predicted and observed failure rate.

    Example: 100 rows all predicted 0.2 of which 10 fail -> ECE 0.1.
    """
    edges = np.linspace(0, 1, bins + 1)
    index = np.clip(np.digitize(p, edges[1:-1]), 0, bins - 1)
    total = 0.0
    for b in range(bins):
        mask = index == b
        if mask.any():
            total += mask.mean() * abs(p[mask].mean() - y[mask].mean())
    return float(total)
