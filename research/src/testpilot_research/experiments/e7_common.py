"""Shared parts of E7 (docs/16): cold-start encoding and the pre-registered statistics.

* :func:`cold_start` gives rows the encoding ``pairs.history_features`` already produces for a
  test class with no earlier runs (docs/16 §3.3): counts 0, age and mean duration missing.
  It is not an imputation and does not touch any other column.
* :func:`cluster_bootstrap` resamples **projects** with replacement (all their jobs together),
  for pooled estimates and paired differences (docs/16 §4).
* :func:`clopper_pearson`, :func:`mcnemar_exact`: exact intervals and tests.
"""

from __future__ import annotations

import numpy as np
import pandas as pd
from scipy import stats

COLD_HISTORY = {"hist_runs": 0, "hist_failures": 0, "hist_recent_failures": 0,
                "hist_last_failure_age": np.nan, "hist_mean_duration_s": np.nan}


def cold_start(rows: pd.DataFrame) -> pd.DataFrame:
    """Copy of ``rows`` with every history feature set to the never-run encoding."""
    out = rows.copy()
    for column, value in COLD_HISTORY.items():
        out[column] = value
    return out


def clopper_pearson(k: int, n: int, level: float = 0.95) -> tuple[float, float]:
    """Exact binomial interval for k successes out of n. Example: 10 of 10 -> (0.6915, 1.0)."""
    if n == 0:
        return (float("nan"), float("nan"))
    a = (1 - level) / 2
    low = 0.0 if k == 0 else float(stats.beta.ppf(a, k, n - k + 1))
    high = 1.0 if k == n else float(stats.beta.ppf(1 - a, k + 1, n - k))
    return (low, high)


def mcnemar_exact(only_a: int, only_b: int) -> float:
    """Two-sided exact McNemar p-value from the two discordant counts."""
    n = only_a + only_b
    if n == 0:
        return 1.0
    return float(min(1.0, 2 * stats.binom.cdf(min(only_a, only_b), n, 0.5)))


def pooled(jobs: pd.DataFrame) -> dict:
    """Pooled catch rate (over failing jobs) and time share from per-job columns
    ``failing``, ``caught``, ``dur``, ``dur_sel``."""
    failing = jobs["failing"].to_numpy(bool)
    dur = jobs["dur"].sum()
    return {"failing_jobs": int(failing.sum()),
            "catch": float(jobs["caught"].to_numpy(bool)[failing].mean()) if failing.any()
            else float("nan"),
            "time": float(jobs["dur_sel"].sum() / dur) if dur > 0 else float("nan")}


def cluster_bootstrap(jobs: pd.DataFrame, methods: list[str], n: int = 2000, seed: int = 0,
                      level: float = 0.95) -> dict:
    """Percentile intervals for pooled catch and time of each method, and for paired
    differences, resampling projects with replacement (the same draws for every method).

    ``jobs``: one row per (method, project, build_id) with failing, caught, dur, dur_sel.
    Returns {method: {"catch": (lo, hi), "time": (lo, hi)}} and
    {(a, b): {"catch_diff": (lo, hi), "time_diff": (lo, hi)}} under key "paired"."""
    projects = sorted(jobs["project"].unique())
    # per (method, project) sums, so one resample is a weighted sum
    g = jobs.assign(f=jobs["failing"].astype(int),
                    c=(jobs["failing"] & jobs["caught"]).astype(int))
    sums = g.groupby(["method", "project"])[["f", "c", "dur", "dur_sel"]].sum()
    arr = {m: sums.loc[m].reindex(projects).fillna(0).to_numpy(float) for m in methods}
    rng = np.random.default_rng(seed)
    draws = rng.integers(0, len(projects), size=(n, len(projects)))
    counts = np.stack([np.bincount(d, minlength=len(projects)) for d in draws])  # n x P
    est = {}
    for m in methods:
        tot = counts @ arr[m]  # n x 4: f, c, dur, dur_sel
        with np.errstate(divide="ignore", invalid="ignore"):
            est[m] = (tot[:, 1] / tot[:, 0], tot[:, 3] / tot[:, 2])
    q = [100 * (1 - level) / 2, 100 * (1 + level) / 2]

    def interval(v: np.ndarray) -> tuple[float, float]:
        v = v[np.isfinite(v)]
        lo, hi = np.percentile(v, q)
        return (float(lo), float(hi))

    out = {m: {"catch": interval(est[m][0]), "time": interval(est[m][1])} for m in methods}
    out["paired"] = {}
    for i, a in enumerate(methods):
        for b in methods[i + 1:]:
            out["paired"][(a, b)] = {"catch_diff": interval(est[a][0] - est[b][0]),
                                     "time_diff": interval(est[a][1] - est[b][1])}
    return out


def discordant(jobs: pd.DataFrame, a: str, b: str) -> dict:
    """Failing jobs caught by a but not b, and by b but not a (paired by job), with exact
    McNemar p (descriptive: ignores clustering)."""
    key = ["project", "build_id"]
    fa = jobs[(jobs["method"] == a) & jobs["failing"]].set_index(key)["caught"]
    fb = jobs[(jobs["method"] == b) & jobs["failing"]].set_index(key)["caught"]
    fb = fb.reindex(fa.index)
    only_a, only_b = int((fa & ~fb).sum()), int((~fa & fb).sum())
    return {"only_a": only_a, "only_b": only_b, "mcnemar_p": mcnemar_exact(only_a, only_b)}
