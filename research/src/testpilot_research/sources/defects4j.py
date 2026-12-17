"""Defects4J metadata: real Java bugs with known fault-revealing tests.

How a Defects4J bug becomes a TestPilot change
----------------------------------------------
Defects4J stores, per bug, ``patches/<id>.src.patch``. This patch goes from the **fixed** version to
the **buggy** version (it puts the bug back). So, for our purposes:

* base  = the fixed revision (``revision.id.fixed``), which includes the bug-revealing tests;
* change = apply ``<id>.src.patch``: a realistic "bug-introducing change" to production code only;
* label = the ``trigger_tests`` fail after this change (Defects4J verified this).

Known bias (threat to validity): trigger tests were usually written *together with the fix* and
target the buggy method directly, which makes them easier to select than tests in everyday CI.

Other metadata used here:

* ``modified_classes/<id>.src``  classes changed by the fix
* ``relevant_tests/<id>``        test classes that load at least one modified class at runtime
                                 (computed by Defects4J): a dynamic "ground truth" to compare the
                                 static analyzer against, without running anything ourselves
* ``deprecated-bugs.csv``        bugs no longer reproducible; excluded, with the reason kept
"""

from __future__ import annotations

import csv
import subprocess
from pathlib import Path

import pandas as pd

from testpilot_research.provenance import Manifest

TITLE = "Defects4J: A Database of Real Faults and an Experimental Infrastructure for Java"
URL = "https://github.com/rjust/defects4j"
LICENSE = "MIT (framework); each subject project keeps its own license"
CITATION = "Just, Jalali, Ernst. ISSTA 2014. doi:10.1145/2610384.2628055"


def _read_lines(path: Path) -> list[str]:
    if not path.exists():
        return []
    return [line.strip() for line in path.read_text(encoding="utf-8", errors="replace").splitlines()
            if line.strip()]


def trigger_tests(path: Path) -> list[str]:
    """Trigger test names ("pkg.Class::method") from a trigger_tests file (stack traces skipped)."""
    return [line[4:].strip() for line in _read_lines(path) if line.startswith("--- ")]


def patch_stats(path: Path) -> tuple[int, int, int]:
    """(files, lines added, lines deleted) of a unified diff."""
    files = added = deleted = 0
    for line in _read_lines(path) if path.exists() else []:
        if line.startswith("+++ "):
            files += 1
        elif line.startswith("+") and not line.startswith("+++"):
            added += 1
        elif line.startswith("-") and not line.startswith("---"):
            deleted += 1
    return files, added, deleted


def _bugs_csv(path: Path) -> list[dict[str, str]]:
    if not path.exists():
        return []
    with path.open(encoding="utf-8", newline="") as handle:
        return list(csv.DictReader(handle))


def load_bugs(root: Path) -> pd.DataFrame:
    """One row per Defects4J bug (active and deprecated) with its metadata."""
    rows = []
    for project_dir in sorted(p for p in (root / "framework" / "projects").iterdir() if p.is_dir()):
        project = project_dir.name
        bugs = [(b, True) for b in _bugs_csv(project_dir / "active-bugs.csv")]
        bugs += [(b, False) for b in _bugs_csv(project_dir / "deprecated-bugs.csv")]
        for bug, active in bugs:
            bug_id = bug["bug.id"]
            triggers = trigger_tests(project_dir / "trigger_tests" / bug_id)
            modified = _read_lines(project_dir / "modified_classes" / f"{bug_id}.src")
            relevant = _read_lines(project_dir / "relevant_tests" / bug_id)
            files, added, deleted = patch_stats(project_dir / "patches" / f"{bug_id}.src.patch")
            rows.append({
                "project": project,
                "bug_id": int(bug_id),
                "active": active,
                "deprecated_reason": bug.get("deprecated.reason") or None,
                "buggy_rev": bug["revision.id.buggy"],
                "fixed_rev": bug["revision.id.fixed"],
                "report_id": bug.get("report.id") or None,
                "modified_classes": modified,
                "trigger_tests": triggers,
                "trigger_test_classes": sorted({t.split("::")[0] for t in triggers}),
                "relevant_tests": relevant,
                "patch_files": files,
                "patch_lines_added": added,
                "patch_lines_deleted": deleted,
            })
    df = pd.DataFrame(rows)
    if df.empty:
        return df
    df["n_modified_classes"] = df["modified_classes"].map(len)
    df["n_trigger_tests"] = df["trigger_tests"].map(len)
    df["n_trigger_test_classes"] = df["trigger_test_classes"].map(len)
    df["n_relevant_tests"] = df["relevant_tests"].map(len)
    df["trigger_classes_all_relevant"] = [
        set(t) <= set(r)
        for t, r in zip(df["trigger_test_classes"], df["relevant_tests"], strict=True)
    ]
    return df.sort_values(["project", "bug_id"]).reset_index(drop=True)


def summarize(bugs: pd.DataFrame) -> pd.DataFrame:
    """Per-project summary of active bugs."""
    active = bugs[bugs["active"]]
    summary = active.groupby("project").agg(
        active_bugs=("bug_id", "size"),
        median_modified_classes=("n_modified_classes", "median"),
        median_patch_lines=("patch_lines_added", lambda s: (
            s + active.loc[s.index, "patch_lines_deleted"]).median()),
        median_trigger_classes=("n_trigger_test_classes", "median"),
        median_relevant_tests=("n_relevant_tests", "median"),
        max_relevant_tests=("n_relevant_tests", "max"),
    )
    deprecated = bugs[~bugs["active"]].groupby("project").size().rename("deprecated_bugs")
    return summary.join(deprecated).fillna({"deprecated_bugs": 0}).astype({"deprecated_bugs": int})


def git_commit(root: Path) -> str | None:
    try:
        return subprocess.run(["git", "-C", str(root), "rev-parse", "HEAD"], check=True,
                              capture_output=True, text=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        return None


def manifest(root: Path) -> Manifest:
    commit = git_commit(root)
    return Manifest(source="defects4j", title=TITLE, url=URL, license=LICENSE, citation=CITATION,
                    notes=[f"framework git commit: {commit}",
                           "src patches go fixed -> buggy; used as bug-introducing changes"])
