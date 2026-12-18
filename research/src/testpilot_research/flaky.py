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
    """Boolean per row: a failed row whose test **passed in a different CI build** of the same
    commit.

    A pass in another job of the *same* build does not count: in a build matrix (e.g. JDK 7 and
    JDK 8 jobs of one build), a JDK-7-only failure is often a real regression of the change, not
    flakiness. If ``runs`` has a ``ci_build`` column (see ``rtptorrent.ci_builds``) it defines the
    builds; otherwise every ``build_id`` is its own build (TCP-CI: one job per build).
    """
    builds = runs["ci_build"] if "ci_build" in runs.columns else runs["build_id"]
    df = runs.assign(_build=builds.to_numpy()).dropna(subset=["commit_sha"])
    failed = df[df["outcome"] == "failed"]
    passed = df[df["outcome"] == "passed"][KEY + ["_build"]].drop_duplicates()
    # For each failed row: is there a passed run of the same test+commit in another build?
    pass_builds = passed.groupby(KEY)["_build"].agg(set)
    keys = pd.MultiIndex.from_frame(failed[KEY])
    other = [bool(builds_ - {own}) if isinstance(builds_, set) else False
             for builds_, own in zip(pass_builds.reindex(keys), failed["_build"], strict=True)]
    flags = pd.Series(False, index=runs.index, name="flaky_flip")
    flags.loc[failed.index[pd.Series(other, dtype=bool).to_numpy()]] = True
    return flags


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
