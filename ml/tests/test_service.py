import json
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app.main import FEATURES, app

client = TestClient(app)
ROOT = Path(__file__).resolve().parent.parent


def row(name: str, **overrides) -> dict:
    features = {f: 0.0 for f in FEATURES}
    features.update(overrides)
    return {"testClass": name, "features": features}


def test_health_reports_model_and_features():
    body = client.get("/health").json()
    assert body["status"] == "UP"
    assert body["features"] == FEATURES
    assert body["modelVersion"] == json.loads((ROOT / "model" / "model.json").read_text())["version"]


def test_a_test_that_reaches_a_changed_method_scores_higher_than_an_unrelated_one():
    affected = row("shop.OrderServiceTest", reachable=1, min_distance=1, inv_distance=1, reached_changed_count=1,
                   reached_changed_fraction=1, direct_reference=1, calls_changed_method=1,
                   reaches_changed_method_caller=1, name_match=1, changed_classes=1, changed_lines_log=1.6,
                   max_dependents_log=1.1, test_reach_log=1.4, changed_methods=1)
    unrelated = row("shop.PaymentServiceTest", min_distance=10, changed_classes=1, changed_lines_log=1.6,
                    max_dependents_log=1.1, test_reach_log=1.4, changed_methods=1)
    scores = client.post("/score", json={"tests": [affected, unrelated]}).json()["scores"]
    assert 0 <= scores["shop.PaymentServiceTest"] < 0.1
    assert scores["shop.OrderServiceTest"] > 0.5


def test_empty_request_gives_empty_scores():
    assert client.post("/score", json={"tests": []}).json()["scores"] == {}


@pytest.mark.parametrize("change", ["missing", "extra"])
def test_feature_mismatch_is_refused(change):
    r = row("t.T")
    if change == "missing":
        r["features"].pop(FEATURES[0])
    else:
        r["features"]["surprise"] = 1.0
    response = client.post("/score", json={"tests": [r]})
    assert response.status_code == 422
    assert "feature mismatch" in response.json()["detail"]


def test_scores_match_the_out_of_fold_feature_table_shape():
    """The model was trained on exactly the analyzer's feature names, in this order."""
    header = (ROOT / "data" / "features.csv").read_text().splitlines()[0].split(",")
    assert header[5:-1] == FEATURES
