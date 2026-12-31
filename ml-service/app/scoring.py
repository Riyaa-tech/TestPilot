"""Policy P in shadow mode: score one change's test classes with the trained model.

Everything that decides a number here is the research package's own code, called unchanged:
``pairs.history_features`` (history per test), ``evaluate.features`` (the 39 model inputs),
``policy.change_facts`` and ``policy.proposed`` (Layers 0-3 and the risk budget). This module
only turns the backend's JSON into the tables those functions expect. So the live shadow
scores are computed exactly the way the research results were.

Example: a change touches ``InterestCalculator``; ``InterestTest`` reaches it at distance 1 and
failed twice in the last 10 runs, so it gets a high failure probability and is selected.

**This is shadow mode only.** The answer is recorded next to the full run for later scoring.
It never decides which tests GitHub Actions runs (docs/17: P is not shown safe on unseen
projects).
"""

from __future__ import annotations

import hashlib
import json
import os
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import pandas as pd
from testpilot_research import evaluate
from testpilot_research import pairs as rpairs
from testpilot_research import policy as pol

# The live candidate recorded in the model manifest (docs/15): fold B, target 0.95.
MODEL_FILE = "model_foldB.joblib"
SELECTOR = "P_shadow"

_PROJECT = "repo"      # one repository per request; the research code wants a project column
_BUILD_ID = "current"  # the job being scored


class ModelUnavailable(RuntimeError):
    """The model files are missing or don't match the manifest."""


@dataclass(frozen=True)
class LoadedModel:
    version: str
    classifier: object
    calibrator: object
    feature_names: list[str]
    config: pol.PolicyConfig
    target: float

    def proba(self, x: pd.DataFrame) -> np.ndarray:
        raw = self.classifier.predict_proba(x[self.feature_names])[:, 1]
        return np.clip(self.calibrator.predict(raw), 0.0, 1.0)


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def load(model_dir: str | os.PathLike | None = None) -> LoadedModel:
    """Loads the live-candidate model, after checking its SHA-256 against the manifest.

    A joblib file can run code when loaded, so a file that doesn't match is never opened.
    """
    import joblib  # imported here: only needed once a model is really loaded

    directory = Path(model_dir or os.environ.get("TESTPILOT_MODEL_DIR", "model"))
    manifest_path = directory / "manifest.json"
    model_path = directory / MODEL_FILE
    if not manifest_path.is_file() or not model_path.is_file():
        raise ModelUnavailable(f"model files not found in {directory}")
    manifest = json.loads(manifest_path.read_text())
    expected = manifest["files_sha256"][MODEL_FILE]
    if sha256(model_path) != expected:
        raise ModelUnavailable(f"{MODEL_FILE} does not match its SHA-256 in manifest.json")
    live = manifest["live_candidate"]
    stored = joblib.load(model_path)
    return LoadedModel(
        version=manifest["name"],
        classifier=stored["classifier"],
        calibrator=stored["calibrator"],
        feature_names=list(manifest["feature_names"]),
        config=pol.PolicyConfig(alpha=float(live["alpha"]), novelty_full=live["novelty_full"]),
        target=float(live["target"]),
    )


# ---------------------------------------------------------------- request -> research tables


def change_row(change: dict) -> pd.DataFrame:
    """The CHANGES row for this change, from the analyzer's compact summary.

    Same field mapping as ``pairs.read_batch`` (the research pipeline's reader).
    """
    stats = change.get("stats") or {}
    row = {
        "project": _PROJECT, "change_id": _BUILD_ID,
        "categories": ";".join(change.get("categories", [])),
        "files_changed": change["filesChanged"],
        "java_main_files": change["javaMainFilesChanged"],
        "java_test_files": change["javaTestFilesChanged"],
        "lines_added": change["linesAdded"], "lines_deleted": change["linesDeleted"],
        "changed_types": change["changedTypes"],
        "new_types": stats.get("newTypes", 0), "new_methods": stats.get("newMethods", 0),
        "unreached_changed_types": change["unreachedChangedTypes"],
        "test_classes": change["testClasses"], "impacted_tests": len(change.get("impacted", [])),
        "changed_parse_problems": change.get("changedParseProblems"),
        "analysis_complete": change.get("complete", True),
    }
    return pd.DataFrame([row])


def history_rows(history: list[dict], current_seq: int) -> pd.DataFrame:
    """TEST_RUNS-like rows: earlier full runs plus one placeholder row per scored test.

    The placeholders sit at ``current_seq`` so that ``history_features`` returns, for each test,
    the history from strictly earlier builds, exactly as in the research pipeline.
    """
    runs = pd.DataFrame(history, columns=["build", "testClass", "outcome", "durationS"])
    runs = runs.rename(columns={"build": "build_seq", "testClass": "test_class",
                                "durationS": "duration_s"})
    # Fixed types: with no earlier runs the empty table would get "object" columns, and the
    # research code's running sums fail on those (a repository's very first run).
    return runs.astype({"build_seq": "int64", "test_class": "object", "outcome": "object",
                        "duration_s": "float64"})


def score(model: LoadedModel, change: dict, tests: list[dict], history: list[dict]) -> dict:
    """Policy P's shadow answer for one change.

    ``tests``: every test class that would run, with its static path if any:
    ``{"test": "com.bank.InterestTest", "distance": 1, "viaSubtype": false}`` (distance null =
    not statically reachable). ``history``: one entry per test class per earlier full run,
    ``{"build": 3, "testClass": ..., "outcome": "failed"|"passed", "durationS": 0.8}``, with
    ``build`` counting the repository's full runs 1, 2, 3, ... in time order.
    """
    names = sorted({t["test"] for t in tests})
    if not names:
        return {"selector": SELECTOR, "modelVersion": model.version, "decision": "FULL",
                "reason": "no test classes found", "tests": []}
    earlier = sorted({int(h["build"]) for h in history})
    current_seq = (earlier[-1] + 1) if earlier else 1

    runs = history_rows(history, current_seq)
    placeholders = pd.DataFrame({"build_seq": current_seq, "test_class": names,
                                 "outcome": "passed", "duration_s": np.nan})
    runs = pd.concat([runs, placeholders], ignore_index=True)
    runs["project"] = _PROJECT
    hist = rpairs.history_features(runs)
    hist = hist[hist["build_seq"] == current_seq].drop_duplicates("test_class")

    static = {t["test"]: t for t in tests}
    rows = pd.DataFrame({"project": _PROJECT, "build_id": _BUILD_ID, "build_seq": current_seq,
                         "change_id": _BUILD_ID, "test_class": names})
    rows["static_distance"] = [static[n].get("distance") for n in names]
    rows["static_distance"] = rows["static_distance"].astype("Float64")
    rows["path_has_subtype_edge"] = [
        bool(static[n].get("viaSubtype")) if static[n].get("distance") is not None else pd.NA
        for n in names]
    rows["path_has_subtype_edge"] = rows["path_has_subtype_edge"].astype("boolean")
    rows = rows.merge(hist.drop(columns=["project", "build_seq"]), on="test_class", how="left")

    changes = change_row(change)
    x = evaluate.features(rows, changes)
    p = model.proba(x)

    facts = pol.change_facts(rows, changes)
    # change_facts counts builds inside the given rows; the real count is the earlier full runs.
    facts["project_builds_before"] = float(len(earlier))
    selected, jobs = pol.proposed(rows, facts, p, model.config)
    job = jobs.iloc[0]

    ordered = np.argsort(-p, kind="stable")
    out_tests = []
    for i in ordered:
        r = rows.iloc[i]
        out_tests.append({
            "test": r["test_class"],
            "probability": round(float(p[i]), 6),
            "selected": bool(selected.iloc[i]),
            "reasons": explain(r),
        })
    return {
        "selector": SELECTOR,
        "modelVersion": model.version,
        "target": model.target,
        "alpha": model.config.alpha,
        "decision": str(job["decision"]),
        "reason": str(job["reason"]),
        "historyBuilds": len(earlier),
        "tests": out_tests,
    }


def explain(row: pd.Series) -> list[str]:
    """Short, factual reasons a person can check, e.g. "reaches changed code (distance 1)"."""
    reasons = []
    if pd.notna(row["static_distance"]):
        reasons.append(f"reaches changed code (distance {int(row['static_distance'])})")
    runs = row.get("hist_runs")
    if pd.notna(runs) and runs > 0:
        recent = int(row["hist_recent_failures"]) if pd.notna(row["hist_recent_failures"]) else 0
        if recent:
            reasons.append(f"failed in {recent} of the last {min(int(runs), 10)} runs")
        failures = int(row["hist_failures"]) if pd.notna(row["hist_failures"]) else 0
        if failures and not recent:
            reasons.append(f"failed {failures} time(s) in {int(runs)} earlier runs")
        if not failures:
            reasons.append(f"no failures in {int(runs)} earlier runs")
    else:
        reasons.append("no earlier runs recorded")
    return reasons
