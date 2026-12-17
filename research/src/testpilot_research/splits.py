"""Leak-free train/validation/test splits.

Two kinds, both used in the paper:

* **Time split** (RQ1-RQ4): inside each project, builds are ordered by time; the oldest go to
  ``train``, then ``val``, the newest to ``test``. Example with 10 builds and fractions
  (0.6, 0.2, 0.2): builds 1-6 train, 7-8 val, 9-10 test. Builds that share the same timestamp are
  never split apart, so the model never trains on a build that happened at or after a test build.
* **Leave-one-project-out** (RQ5): train on all projects but one, test on the one left out.

:func:`check_time_split` re-checks the rules on the final data, so a bug in later code that breaks
them makes the pipeline fail instead of quietly giving too-good results.
"""

from __future__ import annotations

from collections.abc import Iterator

import numpy as np
import pandas as pd

SPLITS = ("train", "val", "test")


def time_split(df: pd.DataFrame, fractions: tuple[float, float, float] = (0.6, 0.2, 0.2),
               project_col: str = "project", build_col: str = "build_id",
               time_col: str = "build_time") -> pd.Series:
    """Split name for every row, by build time inside each project (index aligned with df)."""
    if not np.isclose(sum(fractions), 1.0) or min(fractions) < 0:
        raise ValueError(f"fractions must be >= 0 and sum to 1, got {fractions}")
    builds = df[[project_col, build_col, time_col]].drop_duplicates([project_col, build_col])
    if builds[time_col].isna().any():
        raise ValueError("every build needs a time for a time split")

    labels = []
    for _, group in builds.groupby(project_col, sort=False):
        times = np.sort(group[time_col].unique())
        # Cut on distinct times, so equal timestamps always land in the same split.
        cut1 = int(round(len(times) * fractions[0]))
        cut2 = int(round(len(times) * (fractions[0] + fractions[1])))
        split_of_time = pd.Series(
            ["train"] * cut1 + ["val"] * (cut2 - cut1) + ["test"] * (len(times) - cut2),
            index=times)
        labels.append(pd.Series(group[time_col].map(split_of_time).to_numpy(),
                                index=pd.MultiIndex.from_frame(group[[project_col, build_col]])))
    by_build = pd.concat(labels)
    keys = pd.MultiIndex.from_frame(df[[project_col, build_col]])
    return pd.Series(by_build.reindex(keys).to_numpy(), index=df.index, name="split")


def check_time_split(df: pd.DataFrame, split: pd.Series, project_col: str = "project",
                     build_col: str = "build_id", time_col: str = "build_time") -> None:
    """Raise ``AssertionError`` if a build is in two splits or a split is not strictly later."""
    data = df.assign(_split=split)
    per_build = data.groupby([project_col, build_col])["_split"].nunique()
    if (per_build > 1).any():
        leaked = list(per_build[per_build > 1].index[:5])
        raise AssertionError(f"builds in more than one split: {leaked}")
    for project, group in data.groupby(project_col):
        bounds = group.groupby("_split")[time_col].agg(["min", "max"])
        present = [s for s in SPLITS if s in bounds.index]
        for earlier, later in zip(present, present[1:], strict=False):
            if not bounds.loc[earlier, "max"] < bounds.loc[later, "min"]:
                raise AssertionError(f"{project}: {earlier} is not strictly before {later}")


def leave_one_project_out(projects: list[str]) -> Iterator[tuple[list[str], str]]:
    """(training projects, held-out project) for each project, in sorted order."""
    ordered = sorted(set(projects))
    for held_out in ordered:
        yield [p for p in ordered if p != held_out], held_out
