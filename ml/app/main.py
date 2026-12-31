"""TestPilot ML service: scores test classes for one code update.

POST /score
    {"tests": [{"testClass": "shop.OrderServiceTest", "features": {"reachable": 1, ...}}, ...]}
 -> {"modelVersion": "tp-gbm-1", "scores": {"shop.OrderServiceTest": 0.93, ...}}

The features are computed by the backend's analyzer (FeatureExtractor). Every feature the model was
trained on must be present; unknown extra features are refused too, so a mismatch between the
backend and the model shows up as an error (and the backend falls back to dependency analysis)
instead of silently wrong scores.
"""

from __future__ import annotations

import json
import os
from pathlib import Path

import joblib
import numpy as np
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

MODEL_DIR = Path(os.environ.get("TESTPILOT_MODEL_DIR", Path(__file__).resolve().parent.parent / "model"))
MAX_TESTS = 20_000

META = json.loads((MODEL_DIR / "model.json").read_text())
MODEL = joblib.load(MODEL_DIR / "model.joblib")
FEATURES: list[str] = META["features"]

app = FastAPI(title="TestPilot ML service", version=META["version"])


class TestRow(BaseModel):
    testClass: str = Field(min_length=1, max_length=500)
    features: dict[str, float]


class ScoreRequest(BaseModel):
    tests: list[TestRow] = Field(max_length=MAX_TESTS)


@app.get("/health")
def health() -> dict:
    return {"status": "UP", "modelVersion": META["version"], "features": FEATURES,
            "threshold": META["threshold"], "trainingData": META["trainingData"]}


@app.post("/score")
def score(request: ScoreRequest) -> dict:
    if not request.tests:
        return {"modelVersion": META["version"], "scores": {}}
    expected = set(FEATURES)
    for row in request.tests:
        if set(row.features) != expected:
            missing = sorted(expected - set(row.features))
            extra = sorted(set(row.features) - expected)
            raise HTTPException(422, f"feature mismatch for {row.testClass}: missing {missing}, unexpected {extra}")
    X = np.array([[row.features[name] for name in FEATURES] for row in request.tests], dtype=float)
    if not np.isfinite(X).all():
        raise HTTPException(422, "features must be finite numbers")
    probabilities = MODEL.predict_proba(X)[:, 1]
    return {"modelVersion": META["version"],
            "scores": {row.testClass: round(float(p), 4) for row, p in zip(request.tests, probabilities)}}
