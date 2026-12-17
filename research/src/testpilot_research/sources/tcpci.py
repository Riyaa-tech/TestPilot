"""TCP-CI (Yaraghi et al., IEEE TSE 2023): real CI test histories of 25 Java projects.

Facts about the published files, checked against the authors' code
(github.com/Ahmadreza-SY/TCP-CI, ``entities/execution_record.py``):

* ``exe.csv``: one row per (build, test class). ``verdict``: 0 = success, 1 = exception,
  2 = assertion failure, 3 = unknown failure. ``duration`` is in **milliseconds**.
* ``id_map.csv``: numeric id -> name. Test names are test **file paths**, e.g.
  ``spf4j-core/src/test/java/org/spf4j/base/CallablesTest.java``.
* ``builds.csv``: build id, ``#``-separated list of commits built (TravisTorrent's
  ``git_all_built_commits``), start time.

Conversions made here (all documented in the data card):

* outcome: verdict 0 -> passed, anything else -> failed (the failure kind is dropped).
* test_class: file path -> fully qualified class name (``org.spf4j.base.CallablesTest``).
  If two files in different modules give the same name, the module path is kept as a prefix.
* commit_sha: only filled when a build contains exactly one commit (otherwise which commit is the
  head is ambiguous, because the order of TravisTorrent's commit list is not documented).
* Flaky failures are **not** removed here; that is a separate, documented step.
"""

from __future__ import annotations

import re
from pathlib import Path

import pandas as pd

from testpilot_research.provenance import Manifest
from testpilot_research.schema import TEST_RUNS, LabelSource, validate

SOURCE = "tcpci"
TITLE = "Scalable and Accurate Test Case Prioritization in Continuous Integration Contexts"
URL = "https://zenodo.org/records/6415365"
LICENSE = "cc-by-4.0"
CITATION = ("Yaraghi, Bagherzadeh, Kahani, Briand. IEEE TSE 49(4), 2023. "
            "doi:10.1109/TSE.2022.3184842")
ARCHIVE = "TCP-CI-main-dataset.tar.gz"
ARCHIVE_MD5 = "728804085c757ff5357aa165b4b6384f"

_TEST_SOURCE = re.compile(r"^(?:(?P<module>.*?)/)?src/[^/]*[Tt]est[^/]*/java/(?P<cls>.+)\.java$")


def class_name(path: str) -> tuple[str, str]:
    """(module, fully qualified class name) from a test file path; module may be ''."""
    match = _TEST_SOURCE.match(path)
    if match:
        return match.group("module") or "", match.group("cls").replace("/", ".")
    stripped = path[:-5] if path.endswith(".java") else path
    if "/java/" in stripped:
        module, cls = stripped.rsplit("/java/", 1)
        return module, cls.replace("/", ".")
    return "", stripped.replace("/", ".")


def test_names(id_map: pd.DataFrame, test_ids: pd.Series) -> dict[int, str]:
    """Unique test class names for the given ids (module-prefixed only where names collide)."""
    paths = dict(zip(id_map["value"], id_map["key"], strict=True))
    parts = {tid: class_name(paths[tid]) for tid in test_ids.unique()}
    counts = pd.Series([cls for _, cls in parts.values()]).value_counts()
    return {
        tid: (f"{module}:{cls}" if counts[cls] > 1 else cls)
        for tid, (module, cls) in parts.items()
    }


def load_project(folder: Path) -> pd.DataFrame:
    project = folder.name.replace("@", "/", 1)
    exe = pd.read_csv(folder / "exe.csv", usecols=["test", "build", "verdict", "duration"])
    builds = pd.read_csv(folder / "builds.csv")
    id_map = pd.read_csv(folder / "id_map.csv")

    names = test_names(id_map, exe["test"])
    commits = builds["commits"].astype(str)
    builds = builds.assign(
        commit_sha=commits.where(~commits.str.contains("#"), None),
        build_time=pd.to_datetime(builds["started_at"], utc=True),
    ).set_index("id")

    df = pd.DataFrame({
        "source": SOURCE,
        "project": project,
        "build_id": exe["build"].astype(str),
        "build_time": exe["build"].map(builds["build_time"]),
        "build_seq": exe["build"].map(builds["build_time"].rank(method="dense")).astype("Int64"),
        "commit_sha": exe["build"].map(builds["commit_sha"]),
        "test_class": exe["test"].map(names),
        "outcome": exe["verdict"].map(lambda v: "passed" if v == 0 else "failed"),
        "methods_run": pd.NA,
        "methods_failed": pd.NA,
        "duration_s": exe["duration"] / 1000.0,
        "label_source": LabelSource.REAL_CI.value,
    })
    df = df.astype({c.name: c.dtype for c in TEST_RUNS.columns})
    return validate(df, TEST_RUNS)


def load_all(root: Path) -> pd.DataFrame:
    frames = [load_project(p) for p in sorted(root.iterdir()) if (p / "exe.csv").exists()]
    return pd.concat(frames, ignore_index=True)


def summarize(runs: pd.DataFrame) -> pd.DataFrame:
    grouped = runs.groupby("project")
    failed = runs[runs["outcome"] == "failed"]
    counts = pd.DataFrame({
        "builds": grouped["build_id"].nunique(),
        "test_classes": grouped["test_class"].nunique(),
        "executions": grouped.size(),
        "failed_executions": failed.groupby("project").size(),
        "builds_with_failure": failed.groupby("project")["build_id"].nunique(),
        "builds_with_known_commit": runs.dropna(subset=["commit_sha"])
        .groupby("project")["build_id"].nunique(),
    }).fillna(0).astype("int64")
    summary = counts.assign(first_build=grouped["build_time"].min().dt.date,
                            last_build=grouped["build_time"].max().dt.date)
    summary["failure_rate"] = (summary["failed_executions"] / summary["executions"]).round(5)
    return summary


def manifest(archive: Path | None) -> Manifest:
    from testpilot_research.provenance import verify

    files = [verify(archive, ARCHIVE_MD5)] if archive is not None and archive.exists() else []
    return Manifest(source=SOURCE, title=TITLE, url=URL, license=LICENSE, citation=CITATION,
                    files=files, notes=[
                        "verdict 0 -> passed; 1 (exception), 2 (assertion), 3 (unknown) -> failed",
                        "duration milliseconds -> seconds",
                        "commit_sha only for single-commit builds",
                        "flaky failures not removed at this stage",
                    ])
