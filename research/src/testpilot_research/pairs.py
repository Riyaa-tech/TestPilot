"""Build CHANGES and PAIRS from real CI runs plus the analyzer's batch mode.

Pipeline for one project:

1. ``commit_pairs``: every distinct commit that a CI job tested *alone* (``commit_sha`` known) and
   that exists in the project's Git repository, paired with its first parent.
   Example: job 123 tested ``a71b`` -> analyse ``a71b^1`` -> ``a71b``.
2. ``run_batch``: one analyzer process over all pairs (JSON lines).
3. ``read_batch``: JSON lines -> CHANGES rows + a table of statically impacted tests.
4. ``history_features``: per (test, build) counts from **strictly earlier** builds only.
5. ``build_pairs``: one row per (job, test class) that ran on an analysed commit.

Leakage rules:

* History uses only builds with a smaller ``build_seq``; jobs on the same commit share a
  ``build_seq``, so they never see each other.
* History counts failures **as observed**. The noise flags are not used there, because the flaky
  flag looks at later rebuilds of the same commit, which a real system would not know yet.
* Labels: 1 failed, 0 passed, null if skipped or flagged as noise (flaky flip, mass failure).
"""

from __future__ import annotations

import json
import subprocess
from pathlib import Path

import numpy as np
import pandas as pd

from testpilot_research.flaky import mass_failure_builds, same_commit_flips
from testpilot_research.schema import CHANGES, PAIRS, LabelSource, validate

RECENT_WINDOW = 10


def top_level(name: str) -> str:
    """``p.Outer$Inner`` -> ``p.Outer``: the analyzer works per source file."""
    return name.split("$")[0]


# ---------------------------------------------------------------- 1. commits


def _git(repo: Path, args: list[str], stdin: str) -> str:
    result = subprocess.run(["git", f"--git-dir={repo}", *args], input=stdin,
                            capture_output=True, text=True, check=True)
    return result.stdout


def commit_pairs(repo: Path, shas: list[str]) -> pd.DataFrame:
    """(change_id, base, head, parents) for commits present in ``repo`` that have a parent."""
    unique = list(dict.fromkeys(shas))
    checked = _git(repo, ["cat-file", "--batch-check"], "\n".join(unique) + "\n").splitlines()
    present = [line.split()[0] for line in checked if line.split()[1:2] == ["commit"]]
    if not present:
        return pd.DataFrame(columns=["change_id", "base", "head", "parents"])
    rows = []
    for line in _git(repo, ["rev-list", "--no-walk", "--parents", "--stdin"],
                     "\n".join(present) + "\n").splitlines():
        parts = line.split()
        if len(parts) >= 2:  # root commits have no parent: nothing to diff against
            rows.append((parts[0], parts[1], parts[0], len(parts) - 1))
    return pd.DataFrame(rows, columns=["change_id", "base", "head", "parents"])


# ---------------------------------------------------------------- 2-3. analyzer


def run_batch(jar: Path, repo: Path, pairs: pd.DataFrame, work: Path,
              extra_args: tuple[str, ...] = ()) -> Path:
    """Runs the analyzer unless ``work`` already holds the result for exactly these pairs and
    arguments (so label or feature changes don't force a re-analysis)."""
    work.mkdir(parents=True, exist_ok=True)
    pairs_file, out, done = work / "pairs.txt", work / "batch.jsonl", work / "done.txt"
    text = "".join(f"{r.change_id} {r.base} {r.head}\n" for r in pairs.itertuples())
    stamp = f"{jar.stat().st_size}:{jar.stat().st_mtime_ns}:{' '.join(extra_args)}"
    if (out.exists() and pairs_file.exists() and pairs_file.read_text() == text
            and done.exists() and done.read_text() == stamp):
        return out
    pairs_file.write_text(text)
    done.unlink(missing_ok=True)
    subprocess.run(["java", "-Xmx6g", "-jar", str(jar), "--repo", str(repo),
                    "--pairs", str(pairs_file), "--out", str(out), *extra_args],
                   capture_output=True, text=True, check=True)
    done.write_text(stamp)
    return out


def read_batch(path: Path, source: str, project: str,
               label_source: LabelSource) -> tuple[pd.DataFrame, pd.DataFrame, int]:
    """(CHANGES rows, impacted tests, number of failed analyses)."""
    changes, impacted, failed = [], [], 0
    with path.open() as handle:
        for raw in handle:
            line = json.loads(raw)
            if not line["ok"]:
                failed += 1
                continue
            r = line["result"]
            changes.append({
                "source": source, "project": project, "change_id": line["id"],
                "base_sha": line["base"], "head_sha": line["head"],
                "categories": ";".join(r["categories"]),
                "files_changed": r["filesChanged"], "java_main_files": r["javaMainFilesChanged"],
                "java_test_files": r["javaTestFilesChanged"], "lines_added": r["linesAdded"],
                "lines_deleted": r["linesDeleted"], "changed_types": r["changedTypes"],
                "new_types": r["stats"]["newTypes"], "new_methods": r["stats"]["newMethods"],
                "new_fields": r["stats"]["newFields"],
                "unreached_changed_types": r["unreachedChangedTypes"],
                "unmapped_files": r["unmappedFiles"], "parse_problems": r["parseProblems"],
                "changed_parse_problems": r.get("changedParseProblems"),
                "test_classes": r["testClasses"], "impacted_tests": len(r["impacted"]),
                "analysis_complete": r["complete"], "analyzer_version": line["analyzerVersion"],
                "label_source": label_source.value,
            })
            impacted.extend((line["id"], top_level(i["test"]), i["distance"], i["viaSubtype"])
                            for i in r["impacted"])
    changes_df = pd.DataFrame(changes, columns=CHANGES.column_names)
    changes_df = changes_df.astype({c.name: c.dtype for c in CHANGES.columns})
    impacted_df = pd.DataFrame(impacted, columns=["change_id", "test_key", "static_distance",
                                                  "path_has_subtype_edge"])
    # Two nested classes of one file collapse to the file: keep the shortest path.
    impacted_df = (impacted_df.sort_values("static_distance")
                   .drop_duplicates(["change_id", "test_key"]))
    return validate(changes_df, CHANGES), impacted_df, failed


# ---------------------------------------------------------------- 4. history


def history_features(runs: pd.DataFrame) -> pd.DataFrame:
    """History per (project, test_class, build_seq), from strictly earlier builds only.

    Example for one test with outcomes by build_seq 1: pass, 2: fail, 3: pass -> at build 3:
    hist_runs 2, hist_failures 1, hist_last_failure_age 1 (one project build since build 2).
    """
    keys = ["project", "test_class", "build_seq"]
    per_build = (runs.assign(_f=(runs["outcome"] == "failed").astype("int64"),
                             _d=runs["duration_s"])
                 .groupby(keys, sort=False)
                 .agg(_n=("_f", "size"), _f=("_f", "sum"), _dsum=("_d", "sum"),
                      _dcnt=("_d", "count"))
                 .reset_index()
                 .sort_values(keys, kind="stable"))
    # Project build index: 0, 1, 2, ... over distinct build_seq values (for "age" in builds).
    order = runs[["project", "build_seq"]].drop_duplicates()
    order["_idx"] = order.groupby("project")["build_seq"].rank(method="dense").astype("int64")
    per_build = per_build.merge(order, on=["project", "build_seq"], how="left")

    g = per_build.groupby(["project", "test_class"], sort=False)
    per_build["hist_runs"] = g["_n"].cumsum() - per_build["_n"]
    per_build["hist_failures"] = g["_f"].cumsum() - per_build["_f"]
    per_build["hist_recent_failures"] = g["_f"].transform(
        lambda s: s.shift(1).rolling(RECENT_WINDOW, min_periods=1).sum()).fillna(0)
    dsum = g["_dsum"].cumsum() - per_build["_dsum"]
    dcnt = g["_dcnt"].cumsum() - per_build["_dcnt"]
    per_build["hist_mean_duration_s"] = (dsum / dcnt.replace(0, np.nan)).astype("float64")
    last_fail = per_build["_idx"].where(per_build["_f"] > 0)
    previous_fail = last_fail.groupby([per_build["project"], per_build["test_class"]]).transform(
        lambda s: s.shift(1).ffill())
    per_build["hist_last_failure_age"] = (per_build["_idx"] - previous_fail).astype("Int64")
    for column in ("hist_runs", "hist_failures", "hist_recent_failures"):
        per_build[column] = per_build[column].astype("Int64")
    return per_build[keys + ["hist_runs", "hist_failures", "hist_recent_failures",
                             "hist_last_failure_age", "hist_mean_duration_s"]]


# ---------------------------------------------------------------- 5. pairs


def align_test_names(analyzer_names: set[str], run_names: set[str]) -> dict[str, str]:
    """Map analyzer test names to the dataset's names when the dataset used path-like names.

    Some TCP-CI projects name tests after the file path, e.g. ``src.test.beast.FooTest`` for the
    Java class ``test.beast.FooTest``. An analyzer name with no exact match is mapped to the one
    dataset name that ends with ``"." + name``; ambiguous or missing names stay unmapped.

    Example: {"test.beast.FooTest"} vs {"src.test.beast.FooTest"} -> that single mapping.
    """
    by_simple: dict[str, list[str]] = {}
    for n in run_names:
        by_simple.setdefault(n.rsplit(".", 1)[-1], []).append(n)
    mapping = {}
    for a in analyzer_names - run_names:
        hits = [n for n in by_simple.get(a.rsplit(".", 1)[-1], []) if n.endswith("." + a)]
        if len(hits) == 1:
            mapping[a] = hits[0]
    return mapping


def build_pairs(runs: pd.DataFrame, changes: pd.DataFrame, impacted: pd.DataFrame,
                label_source: LabelSource) -> pd.DataFrame:
    """One row per (job, test class) for jobs whose commit was analysed.

    ``runs`` must hold the project's full TEST_RUNS (history needs every earlier build).
    """
    runs = runs.assign(_noise=same_commit_flips(runs) | mass_failure_builds(runs))
    history = history_features(runs)
    rows = runs[runs["commit_sha"].isin(set(changes["change_id"]))]
    rows = rows.merge(history, on=["project", "test_class", "build_seq"], how="left")
    rows = rows.assign(change_id=rows["commit_sha"], test_key=rows["test_class"].map(top_level))
    mapping = align_test_names(set(impacted["test_key"]), set(rows["test_key"]))
    if mapping:
        # .map + fillna, not .replace: replace with a large dict is very slow on millions of rows
        renamed = impacted["test_key"].map(mapping).fillna(impacted["test_key"])
        impacted = (impacted.assign(test_key=renamed)
                    .sort_values("static_distance", kind="stable")
                    .drop_duplicates(["change_id", "test_key"]))
    rows = rows.merge(impacted, on=["change_id", "test_key"], how="left")

    label = rows["outcome"].map({"failed": 1, "passed": 0}).astype("Int64")
    label[rows["_noise"]] = pd.NA
    out = pd.DataFrame({
        "source": rows["source"], "project": rows["project"], "build_id": rows["build_id"],
        "build_seq": rows["build_seq"], "change_id": rows["change_id"],
        "test_class": rows["test_class"],
        "static_distance": rows["static_distance"], "path_has_subtype_edge":
            rows["path_has_subtype_edge"],
        "hist_runs": rows["hist_runs"], "hist_failures": rows["hist_failures"],
        "hist_recent_failures": rows["hist_recent_failures"],
        "hist_last_failure_age": rows["hist_last_failure_age"],
        "hist_mean_duration_s": rows["hist_mean_duration_s"],
        "label_fails": label, "label_source": label_source.value,
    })
    out = out.astype({c.name: c.dtype for c in PAIRS.columns})
    return validate(out.reset_index(drop=True), PAIRS)
