#!/usr/bin/env python3
"""OFFLINE reconstruction of the ML model's raw score for every test of every scenario.

This is NOT a live selection and NOT a shadow selector (TestPilot has none). The live backend stores
model scores only for the tests it returns, so to check confidence calibration for all tests this
script recomputes the same features offline (the analyzer's FeatureExport, the same code the backend
uses) from the oracle's dataset-format rows and scores them with the same model file.
FeatureExport skips scenarios with a build-file change or a version that doesn't compile.

    python3 evaluation/scenarios400/offline_scores.py     (needs the ML venv: joblib, scikit-learn, pandas)
Writes work/features.csv and work/model_scores.csv (id, test_class, score, label).
"""

from __future__ import annotations

import json
import subprocess
from pathlib import Path

import joblib
import pandas as pd

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / "work"


def main() -> None:
    analyzer = ROOT / "analyzer"
    classpath = (analyzer / "target" / "classpath.txt").read_text().strip()
    subprocess.run(["java", "-cp", f"{analyzer / 'target' / 'classes'}:{classpath}",
                    "io.testpilot.analyzer.tools.FeatureExport", str(WORK / "dataset"), str(WORK / "features.csv")],
                   check=True)
    meta = json.loads((ROOT / "ml" / "model" / "model.json").read_text())
    model = joblib.load(ROOT / "ml" / "model" / "model.joblib")
    df = pd.read_csv(WORK / "features.csv")
    df["score"] = model.predict_proba(df[meta["features"]].to_numpy(dtype=float))[:, 1]
    df[["id", "test_class", "score", "label"]].to_csv(WORK / "model_scores.csv", index=False)
    print(f"{len(df)} test rows from {df['id'].nunique()} scenarios scored with {meta['version']}")


if __name__ == "__main__":
    main()
