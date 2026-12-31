#!/usr/bin/env python3
"""Trains the TestPilot test-selection model.

Input: ml/data/features.csv (written by the analyzer's FeatureExport from the labelled dataset).
Each row is one (update, test class) pair; label 1 means the update really affects the test
(measured with JaCoCo coverage).

Evaluation is leave-one-domain-out: the model that scores e-commerce updates was trained only on
the other five domains, and so on. Those out-of-fold scores go to ml/reports/predictions.csv, which
the Java PolicyEvaluation uses to test the full selection policy. The final model is then trained
on every row and saved to ml/model/.

    python ml/train.py
"""

from __future__ import annotations

import json
from datetime import datetime, timezone
from pathlib import Path

import joblib
import numpy as np
import pandas as pd
import sklearn
from sklearn.ensemble import GradientBoostingClassifier
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import average_precision_score, precision_score, recall_score, roc_auc_score
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

ROOT = Path(__file__).resolve().parent
META = ["id", "project", "domain", "change_type", "test_class"]
THRESHOLD = 0.5
VERSION = "tp-gbm-1"


def gbm() -> GradientBoostingClassifier:
    return GradientBoostingClassifier(n_estimators=200, max_depth=3, learning_rate=0.05, subsample=0.9,
                                      random_state=7)


def logistic():
    return make_pipeline(StandardScaler(), LogisticRegression(max_iter=2000))


def metrics(y: np.ndarray, p: np.ndarray) -> dict:
    pred = p >= THRESHOLD
    return {"rows": int(len(y)), "positives": int(y.sum()),
            "rocAuc": round(float(roc_auc_score(y, p)), 4) if 0 < y.sum() < len(y) else None,
            "averagePrecision": round(float(average_precision_score(y, p)), 4) if y.sum() else None,
            "precisionAt0.5": round(float(precision_score(y, pred, zero_division=0)), 4),
            "recallAt0.5": round(float(recall_score(y, pred, zero_division=0)), 4)}


def main() -> None:
    data = pd.read_csv(ROOT / "data" / "features.csv")
    features = [c for c in data.columns if c not in META + ["label"]]
    X, y = data[features].to_numpy(float), data["label"].to_numpy(int)

    oof = {"gbm": np.zeros(len(data)), "logistic": np.zeros(len(data))}
    folds = {}
    for domain in sorted(data["domain"].unique()):
        test = (data["domain"] == domain).to_numpy()
        for name, make in (("gbm", gbm), ("logistic", logistic)):
            model = make().fit(X[~test], y[~test])
            oof[name][test] = model.predict_proba(X[test])[:, 1]
        folds[domain] = metrics(y[test], oof["gbm"][test])

    report = {
        "synthetic": True,
        "evaluation": "leave-one-domain-out (6 folds, 2 projects per domain)",
        "threshold": THRESHOLD,
        "outOfFold": {name: metrics(y, p) for name, p in oof.items()},
        "byDomain": folds,
    }
    pd.DataFrame({"id": data["id"], "test_class": data["test_class"], "probability": oof["gbm"].round(6)}) \
        .to_csv(ROOT / "reports" / "predictions.csv", index=False)

    final = gbm().fit(X, y)
    joblib.dump(final, ROOT / "model" / "model.joblib")
    importances = sorted(zip(features, final.feature_importances_), key=lambda t: -t[1])
    meta = {
        "version": VERSION, "features": features, "threshold": THRESHOLD,
        "algorithm": "GradientBoostingClassifier(n_estimators=200, max_depth=3, learning_rate=0.05)",
        "sklearn": sklearn.__version__, "trainedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "trainingRows": int(len(data)), "trainingUpdates": int(data["id"].nunique()),
        "trainingData": "synthetic dataset (datasets/), labels from JaCoCo coverage",
        "featureImportance": {k: round(float(v), 4) for k, v in importances},
        "outOfFold": report["outOfFold"]["gbm"],
    }
    (ROOT / "model" / "model.json").write_text(json.dumps(meta, indent=2) + "\n")
    report["featureImportance"] = meta["featureImportance"]
    (ROOT / "reports" / "model_evaluation.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps(report["outOfFold"], indent=2))
    print("top features:", ", ".join(f"{k} {v:.2f}" for k, v in importances[:6]))


if __name__ == "__main__":
    main()
