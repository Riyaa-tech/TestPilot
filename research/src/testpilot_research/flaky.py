"""Flaky-failure detection that needs no re-running.

Rule (same-commit flip): if one test class, on one exact commit, **failed in one build and passed
in another**, the code did not change, so that failure says nothing about the change. Example::

    commit abc, build 1: FooTest failed
    commit abc, build 2: FooTest passed   -> build 1's failure is flagged flaky

This is a lower bound: it only sees commits that were built more than once, and rows without a
known commit are never flagged. On TCP-CI it flags 4.4% of failures on known commits (docs/04).
"""

from __future__ import annotations

import pandas as pd

KEY = ["project", "commit_sha", "test_class"]


def same_commit_flips(runs: pd.DataFrame) -> pd.Series:
    """Boolean per row: a failed row whose test also passed on the same commit."""
    known = runs.dropna(subset=["commit_sha"])
    outcomes = known.groupby(KEY)["outcome"].agg(lambda s: {"passed", "failed"} <= set(s))
    mixed = outcomes[outcomes].index
    in_mixed = pd.MultiIndex.from_frame(runs[KEY]).isin(mixed)
    return pd.Series(in_mixed & (runs["outcome"] == "failed").to_numpy(), index=runs.index,
                     name="flaky_flip")


MASS_FAILURE_SHARE = 0.5


def mass_failure_builds(runs: pd.DataFrame, share: float = MASS_FAILURE_SHARE) -> pd.Series:
    """Boolean per row: the row's build had more than ``share`` of its test classes failing.

    Example: 180 of 200 test classes fail in one build -> the build or its environment broke
    (compile error, dependency outage), not one feature. Any selection catches such a build, so
    these rows must not be used as per-test fault labels; they are reported separately.
    """
    failed_share = (runs["outcome"] == "failed").groupby(
        [runs["project"], runs["build_id"]]).transform("mean")
    return (failed_share > share).rename("mass_failure")
