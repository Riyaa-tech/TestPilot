"""Method B: online recalibration of the selection threshold (adaptive conformal inference).

Problem (docs/05, docs/06): a threshold tuned once on older builds misses its target later,
because projects change. Method B keeps adjusting the threshold while the project runs.

How it works, per project, build after build (time order):

1. **Window.** Keep the scores of the last ``window`` *observed* failing jobs, where a failing
   job's score is the highest score among its failing tests (if that test is selected, the job
   is caught). The window starts with the project's failing jobs from the validation period.
2. **Threshold.** With allowed miss rate ``a``, the threshold is the largest value that would
   have caught at least ``1 - a`` of the failing jobs in the window.
3. **Update (adaptive conformal inference, Gibbs & Candes, NeurIPS 2021).** After each observed
   failing job: ``a <- a + gamma * (alpha - miss)`` where ``alpha = 1 - target`` and ``miss`` is
   1 if the job's score was below the threshold used. Misses lower ``a`` (stricter threshold,
   more tests); a run of catches raises it slowly (cheaper). Over a long run the miss rate is
   pulled towards ``alpha``, even if the data drift.

**Feedback is only what a real system could see.** A skipped test never tells you it would have
failed. So outcomes are "observed" only for builds that run the full suite anyway: a random
sample (``full_run_share``) chosen by hash of the build id, whose full cost is charged to the
method. (``full_run_share = 1`` is an *oracle* upper bound, reported as such.)

Example: target 0.9 (alpha 0.1), gamma 0.05, a = 0.1. A failing job is missed -> a becomes
0.1 + 0.05 * (0.1 - 1) = 0.055 -> the next threshold must catch 94.5% of the window.
"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass

import numpy as np
import pandas as pd

JOB = ["project", "build_id"]


@dataclass(frozen=True)
class RecalConfig:
    target: float
    gamma: float = 0.02
    window: int = 100
    full_run_share: float = 0.1
    seed: int = 0
    oracle: bool = False  # every outcome observed, no full runs charged (upper bound only)


def job_scores(rows: pd.DataFrame, score: np.ndarray) -> pd.DataFrame:
    """One row per job: project, build_id, build_seq, failing, best_fail_score."""
    fail = (rows["label_fails"] == 1).to_numpy()
    df = rows[JOB + ["build_seq"]].assign(_f=fail, _s=np.where(fail, score, -np.inf))
    jobs = df.groupby(JOB, sort=False).agg(build_seq=("build_seq", "first"),
                                           failing=("_f", "any"), best_fail_score=("_s", "max"))
    jobs["best_fail_score"] = jobs["best_fail_score"].where(jobs["failing"])
    return jobs.reset_index()


def is_full_run(build_ids: pd.Series, share: float, seed: int) -> np.ndarray:
    """Deterministic random sample of builds that run the full suite (same id -> same answer)."""
    if share >= 1:
        return np.ones(len(build_ids), bool)
    if share <= 0:
        return np.zeros(len(build_ids), bool)

    def u(b) -> float:
        h = hashlib.sha256(f"{seed}:{b}".encode()).digest()
        return int.from_bytes(h[:8], "big") / 2**64

    return np.array([u(b) < share for b in build_ids])


def threshold_from_window(scores: list[float], allowed_miss: float) -> float:
    """Largest t such that at least (1 - allowed_miss) of ``scores`` are >= t.

    allowed_miss <= 0 -> -inf (select everything); empty window -> -inf (be safe).
    Example: scores 0.9, 0.5, 0.2, 0.1 and allowed_miss 0.25 -> must catch 3 -> 0.2.
    """
    if not scores or allowed_miss <= 0:
        return -np.inf
    s = np.sort(np.asarray(scores))[::-1]
    k = int(np.ceil((1 - min(allowed_miss, 1.0)) * len(s)))
    return np.inf if k <= 0 else float(s[k - 1])


def online_thresholds(jobs: pd.DataFrame, init: dict[str, list[float]],
                      cfg: RecalConfig) -> pd.DataFrame:
    """Threshold used for every job, processed per project in build order.

    ``jobs`` from :func:`job_scores`; ``init`` maps project -> failing-job scores from the
    validation period (the starting window). Jobs of one build (same build_seq) share one
    threshold; feedback from them is used only from the next build on.
    """
    alpha = 1 - cfg.target
    out = jobs.reset_index(drop=True).copy()
    out["full_run"] = (np.zeros(len(out), bool) if cfg.oracle
                       else is_full_run(out["build_id"], cfg.full_run_share, cfg.seed))
    observed = np.ones(len(out), bool) if cfg.oracle else out["full_run"].to_numpy()
    failing = out["failing"].to_numpy(bool)
    best = out["best_fail_score"].to_numpy(float)
    seq = out["build_seq"].to_numpy()
    thr = np.full(len(out), np.nan)
    allowed = np.full(len(out), np.nan)
    for project, idx in out.groupby("project", sort=False).indices.items():
        window = list(init.get(project, []))[-cfg.window:]
        a = alpha
        idx = idx[np.argsort(seq[idx], kind="stable")]
        starts = np.flatnonzero(np.r_[True, seq[idx][1:] != seq[idx][:-1]])
        for build in np.split(idx, starts[1:]):
            t = threshold_from_window(window, a)
            thr[build], allowed[build] = t, a
            for j in build[observed[build] & failing[build]]:
                a = a + cfg.gamma * (alpha - (1.0 if best[j] < t else 0.0))
                window.append(float(best[j]))
            window = window[-cfg.window:]
    out["threshold"], out["allowed_miss"] = thr, allowed
    return out


def full_run_rows(rows: pd.DataFrame, share: float, seed: int) -> np.ndarray:
    """Per row: does its build run the full suite (same sample as online_thresholds)?"""
    ids = rows["build_id"].drop_duplicates()
    flag = dict(zip(ids, is_full_run(ids, share, seed), strict=True))
    return rows["build_id"].map(flag).to_numpy(bool)


def select(rows: pd.DataFrame, score: np.ndarray, thresholds: pd.DataFrame) -> np.ndarray:
    """Rows selected: score >= the job's threshold, or the job is a full run."""
    t = rows[JOB].merge(thresholds[JOB + ["threshold", "full_run"]], on=JOB, how="left")
    return (score >= t["threshold"].to_numpy()) | t["full_run"].to_numpy(bool)
