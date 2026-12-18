"""Selection policies on PAIRS: the proposed layered policy P and the fixed 80/50 rule B5.

Every policy decides, for each CI job (one change), which test classes to run, and says **why**
(``decision`` + ``reason``). Everything a policy reads is known before the tests run: change
analysis, history from earlier builds, the model's probability and the *estimated* test duration
(mean of earlier runs). Real durations and labels are used only to score the result.

Proposed policy P (docs/01 section 2.4, docs/06):

* **Layer 0, hard rules -> FULL.** A build file or CI config changed; a changed Java file could not
  be parsed;
  the project has fewer than ``min_history_builds`` earlier builds.
* **Layer 1, mandatory tests.** Changed test classes (distance 0) and tests that directly use a
  changed class (distance 1). Always run.
* **Layer 2, risk budget.** Remaining tests are added in order of calibrated failure probability
  ``p`` (or ``p / estimated duration`` when ``cost_aware``) until the summed ``p`` of the tests
  still skipped is at most ``alpha``. ``alpha`` is tuned on validation jobs to reach a target
  share of failing jobs caught (an empirical, conformal-style calibration; the independence
  assumption of a "1 - prod(1 - p)" formula is not needed).
* **Layer 3, novelty.** ``untested_share`` = changed production classes that no test reaches /
  changed production classes. If it is at least ``novelty_full`` -> FULL. Otherwise, if the
  change has new code (new class/method, changed signature), resource files the class graph
  cannot see, or any untested class -> EXPANDED: also run every statically reachable test.
  Finally, if the selection would take more than ``max_time_share`` of the estimated suite time
  -> FULL (the saving would be small and the risk not worth it).

Baseline B5, the original fixed table (score >= 0.8 select; 0.5-0.8 expand; < 0.5 full suite).
The table applies one number at two levels, so it needs an interpretation (docs/06 section 2):

* change confidence = the highest test score in the job; below 0.5 -> FULL (the model is not
  confident about any test);
* else tests with score >= 0.8 are selected; if some test is in [0.5, 0.8) the job is EXPANDED:
  those tests plus dependency-related (statically reachable) and risk-related (failed in the
  last 10 builds) tests.

Example (one job, alpha = 0.05, no novelty): tests with p = 0.30, 0.04, 0.01, 0.005 -> the first
is added (skipped sum 0.055 > 0.05), then the second (skipped sum 0.015 <= 0.05): run 2 tests.
"""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np
import pandas as pd

JOB = ["project", "build_id"]
FULL, EXPANDED, SELECTIVE = "FULL", "EXPANDED", "SELECTIVE"
LAYER0_CATEGORIES = ("BUILD_FILE", "CI_CONFIG")
NEW_CODE_CATEGORIES = ("CLASS_ADDED", "METHOD_ADDED", "METHOD_SIGNATURE")
UNSEEN_FILE_CATEGORIES = ("MAIN_RESOURCE", "TEST_RESOURCE")


@dataclass(frozen=True)
class PolicyConfig:
    alpha: float
    novelty_full: float | None = 1.0   # None disables the novelty -> FULL rule
    expand_on_novelty: bool = True
    max_time_share: float | None = 0.7  # None disables the "too expensive anyway" rule
    min_history_builds: int = 20
    use_layer0: bool = True
    use_mandatory: bool = True
    cost_aware: bool = False


# ---------------------------------------------------------------- change-level facts


def change_facts(pairs: pd.DataFrame, changes: pd.DataFrame) -> pd.DataFrame:
    """One row per job with what the policies need about its change (known before testing).

    ``project_builds_before`` is the number of earlier distinct builds of the project.
    """
    jobs = pairs.drop_duplicates(JOB)[JOB + ["change_id", "build_seq"]].copy()
    jobs["project_builds_before"] = jobs.groupby("project")["build_seq"].rank(method="dense") - 1
    c = changes.drop_duplicates(["project", "change_id"]).set_index(["project", "change_id"])
    joined = c.reindex(pd.MultiIndex.from_frame(jobs[["project", "change_id"]]))
    joined.index = jobs.index
    cats = joined["categories"].fillna("").str.split(";")
    has = lambda names: cats.map(lambda cs: any(n in cs for n in names))  # noqa: E731
    changed = joined["changed_types"].fillna(0).astype(float)
    unreached = joined["unreached_changed_types"].fillna(0).astype(float)
    jobs["layer0_file"] = has(LAYER0_CATEGORIES).to_numpy()
    # Layer 0 "analysis failed" (docs/07 Deviation 2): a file this change added or modified could
    # not be parsed. Files that never parse in any commit are a fixed blind spot, not a risk of
    # this change. Older CHANGES tables without the column fall back to "any parse problem".
    if "changed_parse_problems" in joined:
        bad = joined["changed_parse_problems"].fillna(1).astype(float) > 0
    else:
        bad = ~joined["analysis_complete"].fillna(False).astype(bool)
    jobs["analysis_complete"] = (~bad).to_numpy()
    jobs["untested_share"] = np.where(changed > 0, unreached / changed.where(changed > 0), 0.0)
    jobs["new_code"] = (has(NEW_CODE_CATEGORIES)
                        | (joined["new_types"].fillna(0) > 0)
                        | (joined["new_methods"].fillna(0) > 0)).to_numpy()
    jobs["unseen_files"] = has(UNSEEN_FILE_CATEGORIES).to_numpy()
    return jobs.reset_index(drop=True)


def estimated_duration(rows: pd.DataFrame) -> pd.Series:
    """Mean duration of earlier runs; tests never seen before get the job's median estimate
    (and 1 s if the whole job has none). Never the real duration of this run."""
    est = rows["hist_mean_duration_s"].astype(float)
    job_median = est.groupby([rows[k] for k in JOB]).transform("median")
    return est.fillna(job_median).fillna(1.0).clip(lower=1e-3)


# ---------------------------------------------------------------- policies


def _with_facts(rows: pd.DataFrame, facts: pd.DataFrame) -> pd.DataFrame:
    cols = [c for c in facts.columns if c not in ("change_id", "build_seq")]
    return rows.merge(facts[cols], on=JOB, how="left", validate="many_to_one")


def risk_budget(rows: pd.DataFrame, p: np.ndarray, alpha: float, cost_aware: bool,
                est: np.ndarray, already: np.ndarray) -> np.ndarray:
    """Layer 2. Tests not ``already`` selected are added in priority order until the summed
    ``p`` of the still-skipped tests is <= alpha. A test is selected iff the summed p of itself
    and all lower-priority tests is > alpha."""
    # A tiny floor keeps tests with calibrated p = 0 (isotonic steps) orderable, so alpha = 0
    # really means "run everything"; 1e-12 per test is far below the smallest alpha tried.
    p = np.maximum(p, 1e-12)
    priority = p / est if cost_aware else p
    df = pd.DataFrame({"g": pd.factorize(pd.MultiIndex.from_frame(rows[JOB]))[0],
                       "key": np.where(already, np.inf, priority),
                       "p": np.where(already, 0.0, p)})
    order = np.lexsort((-df["key"].to_numpy(), df["g"].to_numpy()))
    s = df.iloc[order]
    # sum of p from this test to the end of its job (in priority order)
    tail = s.iloc[::-1].groupby("g")["p"].cumsum().iloc[::-1]
    chosen = np.empty(len(df), dtype=bool)
    chosen[order] = (tail.to_numpy() > alpha)
    return chosen | already


def proposed(rows: pd.DataFrame, facts: pd.DataFrame, p: np.ndarray,
             cfg: PolicyConfig) -> tuple[pd.Series, pd.DataFrame]:
    """Policy P. Returns (selected per row, per-job decisions with reasons)."""
    r = _with_facts(rows.reset_index(drop=True), facts)
    est = estimated_duration(r).to_numpy()
    dist = r["static_distance"]
    mandatory = (dist.notna() & (dist.fillna(99) <= 1)).to_numpy() if cfg.use_mandatory \
        else np.zeros(len(r), bool)
    selected = risk_budget(r, p, cfg.alpha, cfg.cost_aware, est, mandatory)

    jobs = facts.copy()
    jobs["decision"], jobs["reason"] = SELECTIVE, "risk budget"
    if cfg.expand_on_novelty:
        expand = jobs["new_code"] | jobs["unseen_files"] | (jobs["untested_share"] > 0)
        jobs.loc[expand, ["decision", "reason"]] = [EXPANDED, "new or untested code"]
    if cfg.novelty_full is not None:
        nov = jobs["untested_share"] >= cfg.novelty_full
        jobs.loc[nov, ["decision", "reason"]] = [FULL, "novelty"]
    if cfg.use_layer0:
        few = jobs["project_builds_before"] < cfg.min_history_builds
        jobs.loc[few, ["decision", "reason"]] = [FULL, "little history"]
        jobs.loc[~jobs["analysis_complete"], ["decision", "reason"]] = [FULL, "analysis incomplete"]
        jobs.loc[jobs["layer0_file"], ["decision", "reason"]] = [FULL, "build or CI file"]

    decision = _per_row(r, jobs, "decision")
    selected = selected | ((decision == EXPANDED) & dist.notna()).to_numpy()
    if cfg.max_time_share is not None:
        share = _job_share(r, selected, est)
        costly = (share > cfg.max_time_share) & (decision != FULL).to_numpy()
        costly_jobs = r.loc[costly, JOB].drop_duplicates()
        key = pd.MultiIndex.from_frame(jobs[JOB]).isin(pd.MultiIndex.from_frame(costly_jobs))
        jobs.loc[key, ["decision", "reason"]] = [FULL, "selection too expensive"]
        decision = _per_row(r, jobs, "decision")
    selected = selected | (decision == FULL).to_numpy()
    return pd.Series(selected, index=rows.index), jobs


def fixed_80_50(rows: pd.DataFrame, facts: pd.DataFrame,
                score: np.ndarray) -> tuple[pd.Series, pd.DataFrame]:
    """Baseline B5: the original table applied literally (interpretation in module docstring)."""
    r = rows.reset_index(drop=True)
    g = [r[k] for k in JOB]
    top = pd.Series(score).groupby(g).transform("max").to_numpy()
    has_mid = pd.Series((score >= 0.5) & (score < 0.8)).groupby(g).transform("any").to_numpy()
    dependent_or_risky = (r["static_distance"].notna()
                          | (r["hist_recent_failures"].fillna(0) > 0)).to_numpy()
    selected = (score >= 0.8) | (has_mid & ((score >= 0.5) | dependent_or_risky)) | (top < 0.5)

    per_job = pd.DataFrame({"project": r["project"], "build_id": r["build_id"],
                            "top": top, "mid": has_mid}).drop_duplicates(JOB)
    jobs = facts.merge(per_job, on=JOB, how="left")
    jobs["decision"] = np.select([jobs["top"] < 0.5, jobs["mid"]], [FULL, EXPANDED], SELECTIVE)
    jobs["reason"] = np.select([jobs["top"] < 0.5, jobs["mid"]],
                               ["top score < 0.5", "a score in [0.5, 0.8)"], "scores >= 0.8")
    return pd.Series(selected, index=rows.index), jobs.drop(columns=["top", "mid"])


def _per_row(r: pd.DataFrame, jobs: pd.DataFrame, column: str) -> pd.Series:
    return r[JOB].merge(jobs[JOB + [column]], on=JOB, how="left")[column]


def _job_share(r: pd.DataFrame, selected: np.ndarray, est: np.ndarray) -> np.ndarray:
    g = [r[k] for k in JOB]
    total = pd.Series(est).groupby(g).transform("sum").to_numpy()
    chosen = pd.Series(np.where(selected, est, 0.0)).groupby(g).transform("sum").to_numpy()
    return chosen / total


# ---------------------------------------------------------------- tuning


def catch_rate(rows: pd.DataFrame, selected: np.ndarray) -> float:
    """Share of jobs with a failing test in which at least one failing test was selected."""
    fail = (rows["label_fails"] == 1).to_numpy()
    df = pd.DataFrame({"g": pd.factorize(pd.MultiIndex.from_frame(rows[JOB]))[0],
                       "f": fail, "c": fail & np.asarray(selected)})
    per = df.groupby("g")[["f", "c"]].any()
    per = per[per["f"]]
    return float(per["c"].mean()) if len(per) else float("nan")


ALPHA_GRID = tuple([0.0] + list(np.round(np.logspace(-4, 0.5, 46), 6)))


def alpha_curve(rows: pd.DataFrame, facts: pd.DataFrame, p: np.ndarray, base: PolicyConfig,
                grid=ALPHA_GRID) -> pd.DataFrame:
    """Catch rate and time share for every alpha in ``grid`` (computed once, reused per target).

    Time uses real durations, so call it on validation jobs only."""
    dur = rows["duration_s"].fillna(0).to_numpy() if "duration_s" in rows else None
    out = []
    for alpha in grid:
        cfg = PolicyConfig(**{**base.__dict__, "alpha": float(alpha)})
        sel = proposed(rows, facts, p, cfg)[0].to_numpy()
        out.append({"alpha": float(alpha), "catch": catch_rate(rows, sel),
                    "time": float(dur[sel].sum() / dur.sum()) if dur is not None and dur.sum()
                    else float(sel.mean())})
    return pd.DataFrame(out)


def pick_alpha(curve: pd.DataFrame, target: float) -> float:
    """Largest alpha (cheapest) whose catch rate >= target; no monotonicity assumed.
    Falls back to alpha = 0 (run everything) if no alpha reaches the target."""
    ok = curve[curve["catch"] >= target]
    return float(ok["alpha"].max()) if len(ok) else 0.0


def tune_alpha(rows: pd.DataFrame, facts: pd.DataFrame, p: np.ndarray, target: float,
               base: PolicyConfig, grid=ALPHA_GRID) -> float:
    return pick_alpha(alpha_curve(rows, facts, p, base, grid), target)


def tune_threshold(rows: pd.DataFrame, p: np.ndarray, target: float) -> float:
    """B4 with the same job-level target: largest threshold with catch rate >= target.

    Per failing job only its best-scored failing test matters, so the threshold is the
    (1 - target) quantile of those per-job maxima (from below)."""
    fail = (rows["label_fails"] == 1).to_numpy()
    g = pd.factorize(pd.MultiIndex.from_frame(rows[JOB]))[0]
    best = pd.Series(np.where(fail, p, -1.0)).groupby(g).max()
    best = np.sort(best[best >= 0].to_numpy())[::-1]
    if len(best) == 0:
        return 0.0
    k = int(np.ceil(target * len(best)))
    return float(best[max(k, 1) - 1])
