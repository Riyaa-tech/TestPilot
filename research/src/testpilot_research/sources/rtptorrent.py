"""RTPTorrent (Mattis et al., MSR 2020): real Travis CI test results of open-source Java projects.

Format, as read by the TCP-CI authors' extractor (``rtp_torrent_extractor.py``) and checked
against the downloaded files (docs/04):

* ``<owner>@<repo>/<owner>@<repo>-full.csv``: one row per (Travis build, Travis job, test class):
  ``travisBuildId, travisJobId, testName, duration (seconds), count, failures, errors, skipped``.
* ``<owner>@<repo>/<owner>@<repo>-builds.csv``: ``tr_build_id``, ``git_all_built_commits``
  (``#``-joined) and ``gh_build_started_at``.

Conversions:

* One build can have several jobs (e.g. one per JDK). Like TCP-CI, we keep **one job per build**:
  the job with the most test rows (ties: lowest job id). This keeps ``TEST_RUNS`` at one row per
  (build, test class) and makes the two datasets comparable.
* outcome: ``failed`` if failures + errors > 0, ``skipped`` if every method was skipped, else
  ``passed``. Method counts are kept (``methods_run``, ``methods_failed``).
* commit_sha only for single-commit builds (same rule as TCP-CI).

Overlap warning: TCP-CI built part of its data *from* RTPTorrent. For a project in both datasets,
use only one of them (see ``overlap``), otherwise the same runs are counted twice.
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


def pick_jobs(exe: pd.DataFrame) -> pd.Series:
    """Job id kept for each build: most test rows, then lowest job id."""
    sizes = exe.groupby(["travisBuildId", "travisJobId"]).size().rename("rows").reset_index()
    sizes = sizes.sort_values(["travisBuildId", "rows", "travisJobId"],
                              ascending=[True, False, True])
    return sizes.drop_duplicates("travisBuildId").set_index("travisBuildId")["travisJobId"]


def outcome(failures: pd.Series, errors: pd.Series, skipped: pd.Series,
            count: pd.Series) -> pd.Series:
    result = pd.Series("passed", index=failures.index)
    result[(skipped >= count) & (count > 0)] = "skipped"
    result[(failures + errors) > 0] = "failed"
    return result


def load_project(folder: Path) -> pd.DataFrame:
    slug = folder.name
    project = slug.replace("@", "/", 1)
    exe = pd.read_csv(folder / f"{slug}-full.csv")
    builds = pd.read_csv(folder / f"{slug}-builds.csv")

    keep = pick_jobs(exe)
    exe = exe[exe["travisJobId"] == exe["travisBuildId"].map(keep)]
    # A test class can appear twice in one job (e.g. run by two plugins): add them up.
    exe = exe.groupby(["travisBuildId", "testName"], as_index=False).agg(
        duration=("duration", "sum"), count=("count", "sum"), failures=("failures", "sum"),
        errors=("errors", "sum"), skipped=("skipped", "sum"))

    builds = builds.drop_duplicates("tr_build_id").set_index("tr_build_id")
    commits = builds["git_all_built_commits"].astype(str)
    commit_sha = commits.where(~commits.str.contains("#"), None)
    started = pd.to_datetime(builds["gh_build_started_at"], utc=True)

    df = pd.DataFrame({
        "source": SOURCE,
        "project": project,
        "build_id": exe["travisBuildId"].astype(str),
        "build_time": exe["travisBuildId"].map(started),
        "commit_sha": exe["travisBuildId"].map(commit_sha),
        "test_class": exe["testName"],
        "outcome": outcome(exe["failures"], exe["errors"], exe["skipped"], exe["count"]),
        "methods_run": exe["count"],
        "methods_failed": exe["failures"] + exe["errors"],
        "duration_s": exe["duration"].astype(float),
        "label_source": LabelSource.REAL_CI.value,
    })
    df = df.astype({c.name: c.dtype for c in TEST_RUNS.columns})
    return validate(df, TEST_RUNS)


def project_folders(root: Path) -> list[Path]:
    return sorted(p for p in root.iterdir() if (p / f"{p.name}-full.csv").exists())


def overlap(rtp_projects: set[str], tcpci_projects: set[str]) -> set[str]:
    return rtp_projects & tcpci_projects


def manifest(archive: Path | None) -> Manifest:
    files = [verify(archive, ARCHIVE_MD5)] if archive is not None and archive.exists() else []
    return Manifest(source=SOURCE, title=TITLE, url=URL, license=LICENSE, citation=CITATION,
                    files=files, notes=[
                        "one job per build: most test rows, then lowest job id (as TCP-CI)",
                        "failed if failures+errors>0; skipped if all methods skipped",
                        "duration already in seconds",
                        "commit_sha only for single-commit builds",
                    ])
