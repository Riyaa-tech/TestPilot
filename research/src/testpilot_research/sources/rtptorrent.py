"""RTPTorrent (Mattis et al., MSR 2020): real Travis CI test results of 20 Java projects.

Format, from the dataset's own ``readme.md`` and checked on the files (docs/04):

* ``<owner>@<repo>/<owner>@<repo>.csv``: one row per (Travis **job**, test class):
  ``travisJobId, testName, index, duration (seconds), count, failures, errors, skipped``.
  There is **no build id and no timestamp** in it.
* ``tr_all_built_commits.csv`` (top level): ``tr_job_id, git_commit_id`` (n:m).
* ``repo/<owner>@<repo>``: bare Git repositories (useful later for running the analyzer).

Conversions:

* ``build_id`` = Travis job id: the job is the unit the data really records.
* ``build_seq`` (time order) = the smallest job id among jobs that tested the same commits.
  Travis hands out job ids in increasing order, so this orders builds in time, and all jobs of one
  commit (JDK matrix, reruns) share one value, so a time split can never separate them.
* outcome: ``failed`` if failures + errors > 0, ``skipped`` if every method was skipped, else
  ``passed``. Method counts are kept.
* ``commit_sha`` only when the job tested exactly one commit (same rule as TCP-CI).

Overlap warning: TCP-CI built part of its data *from* RTPTorrent (keeping one job per build). For
a project in both datasets use only one of them, or the same runs are counted twice.
"""

from __future__ import annotations

from pathlib import Path

import pandas as pd

from testpilot_research.provenance import Manifest, verify
from testpilot_research.schema import TEST_RUNS, LabelSource, validate

SOURCE = "rtptorrent"
TITLE = "RTPTorrent: An Open-source Dataset for Evaluating Regression Test Prioritization"
URL = "https://zenodo.org/records/3610999"
LICENSE = "cc-by-4.0"
CITATION = "Mattis, Rein, Dürsch, Hirschfeld. MSR 2020. doi:10.1145/3379597.3387458"
ARCHIVE_MD5 = "977d338cf061f0a79801f0c9bf942555"
COMMITS_FILE = "tr_all_built_commits.csv"


def outcome(failures: pd.Series, errors: pd.Series, skipped: pd.Series,
            count: pd.Series) -> pd.Series:
    result = pd.Series("passed", index=failures.index)
    result[(skipped >= count) & (count > 0)] = "skipped"
    result[(failures + errors) > 0] = "failed"
    return result


def job_commits(commits: pd.DataFrame, jobs: pd.Index) -> pd.DataFrame:
    """Per job: ``commit_set`` (sorted, '#'-joined) and ``commit_sha`` (only if exactly one)."""
    rows = commits[commits["tr_job_id"].isin(jobs)]
    grouped = rows.groupby("tr_job_id")["git_commit_id"].agg(lambda s: sorted(set(s)))
    return pd.DataFrame({
        "commit_set": grouped.map("#".join),
        "commit_sha": grouped.map(lambda shas: shas[0] if len(shas) == 1 else None),
    })


def build_seq(job_ids: pd.Series, commit_set: pd.Series) -> pd.Series:
    """Smallest job id among jobs with the same commit set; a job with no known commit stands
    alone."""
    group = commit_set.fillna("job:" + job_ids.astype(str))
    return job_ids.groupby(group).transform("min")


def load_project(folder: Path, commits: pd.DataFrame) -> pd.DataFrame:
    slug = folder.name
    project = slug.replace("@", "/", 1)
    exe = pd.read_csv(folder / f"{slug}.csv",
                      usecols=["travisJobId", "testName", "duration", "count", "failures",
                               "errors", "skipped"])
    # A test class can appear twice in one job (e.g. run by two plugins): add them up.
    exe = exe.groupby(["travisJobId", "testName"], as_index=False).sum()

    per_job = job_commits(commits, pd.Index(exe["travisJobId"].unique()))
    jobs = pd.DataFrame({"job": exe["travisJobId"].unique()})
    jobs["commit_set"] = jobs["job"].map(per_job["commit_set"])
    jobs["seq"] = build_seq(jobs["job"], jobs["commit_set"])
    seq = jobs.set_index("job")["seq"]

    df = pd.DataFrame({
        "source": SOURCE,
        "project": project,
        "build_id": exe["travisJobId"].astype(str),
        "build_time": pd.Series(pd.NaT, index=exe.index, dtype="datetime64[ns, UTC]"),
        "build_seq": exe["travisJobId"].map(seq),
        "commit_sha": exe["travisJobId"].map(per_job["commit_sha"]),
        "test_class": exe["testName"],
        "outcome": outcome(exe["failures"], exe["errors"], exe["skipped"], exe["count"]),
        "methods_run": exe["count"],
        "methods_failed": exe["failures"] + exe["errors"],
        "duration_s": exe["duration"].astype(float),
        "label_source": LabelSource.REAL_CI.value,
    })
    df = df.astype({c.name: c.dtype for c in TEST_RUNS.columns})
    return validate(df, TEST_RUNS)


MAX_JOB_GAP = 20


def ci_builds(runs: pd.DataFrame, max_gap: int = MAX_JOB_GAP) -> pd.Series:
    """CI build of every row, rebuilt from job ids (the data has no build ids).

    Travis numbers the jobs of one build consecutively (build B -> jobs B+1, B+2, ...). So jobs
    of the same commit whose ids are at most ``max_gap`` apart are one build; a bigger gap is a
    later rebuild. Measured on RTPTorrent: 90% of same-commit gaps are <= 5, 5.6% are > 1000.
    Jobs without a known commit are their own build.
    """
    jobs = runs[["project", "build_id", "commit_sha"]].drop_duplicates()
    jobs = jobs.assign(_id=jobs["build_id"].astype("int64"))
    jobs = jobs.sort_values(["project", "commit_sha", "_id"])
    gap = jobs.groupby(["project", "commit_sha"], dropna=False)["_id"].diff()
    new_build = gap.isna() | (gap > max_gap) | jobs["commit_sha"].isna()
    jobs["ci_build"] = (jobs["project"] + ":" + new_build.cumsum().astype(str))
    lookup = jobs.set_index(["project", "build_id"])["ci_build"]
    return pd.Series(lookup.reindex(pd.MultiIndex.from_frame(runs[["project", "build_id"]]))
                     .to_numpy(), index=runs.index, name="ci_build")


def read_commits(root: Path) -> pd.DataFrame:
    return pd.read_csv(root / COMMITS_FILE, dtype={"tr_job_id": "int64", "git_commit_id": str})


def project_folders(root: Path) -> list[Path]:
    return sorted(p for p in root.iterdir() if (p / f"{p.name}.csv").exists())


def manifest(archive: Path | None) -> Manifest:
    files = [verify(archive, ARCHIVE_MD5)] if archive is not None and archive.exists() else []
    return Manifest(source=SOURCE, title=TITLE, url=URL, license=LICENSE, citation=CITATION,
                    files=files, notes=[
                        "build_id = Travis job id (the data has no build ids or timestamps)",
                        "build_seq = smallest job id among jobs testing the same commits",
                        "failed if failures+errors>0; skipped if all methods skipped",
                        "commit_sha only for single-commit jobs",
                    ])
