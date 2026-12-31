"""Policy P's shadow endpoint, with the real trained model and small hand-made histories."""

import json
import shutil
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from testpilot_research import evaluate

from app import main, scoring
from tests.conftest import MODEL_DIR

CHANGE = {  # analyzer compact summary: one method body changed in InterestCalculator
    "categories": ["METHOD_BODY"], "filesChanged": 1, "javaMainFilesChanged": 1,
    "javaTestFilesChanged": 0, "linesAdded": 3, "linesDeleted": 1, "changedTypes": 1,
    "unreachedChangedTypes": 0, "testClasses": 3, "changedParseProblems": 0, "complete": True,
    "stats": {"newTypes": 0, "newMethods": 0, "newFields": 0},
    "impacted": [{"test": "com.bank.InterestTest", "distance": 1, "viaSubtype": False}],
}
TESTS = [
    {"test": "com.bank.InterestTest", "distance": 1, "viaSubtype": False},
    {"test": "com.bank.AccountTest", "distance": None},
    {"test": "com.bank.ReportTest", "distance": None},
]


def history(builds: int, flaky_report: bool = False) -> list[dict]:
    """Every test passes in every earlier build; ReportTest fails in the last 3 if asked."""
    out = []
    for b in range(1, builds + 1):
        for t in ("com.bank.InterestTest", "com.bank.AccountTest", "com.bank.ReportTest"):
            failed = flaky_report and t == "com.bank.ReportTest" and b > builds - 3
            out.append({"build": b, "testClass": t, "outcome": "failed" if failed else "passed",
                        "durationS": 1.5})
    return out


@pytest.fixture(scope="module")
def client():
    with TestClient(main.app) as c:
        yield c


def post(client, change=CHANGE, tests=TESTS, hist=()):
    r = client.post("/v1/shadow/p", json={"change": change, "tests": tests, "history": list(hist)})
    assert r.status_code == 200, r.text
    return r.json()


def test_little_history_means_full_suite(client):
    body = post(client, hist=history(5))

    assert body["decision"] == "FULL"
    assert body["reason"] == "little history"
    assert body["historyBuilds"] == 5
    assert all(t["selected"] for t in body["tests"])


def test_build_file_change_means_full_suite(client):
    change = {**CHANGE, "categories": ["BUILD_FILE", "METHOD_BODY"]}
    body = post(client, change=change, hist=history(30))

    assert (body["decision"], body["reason"]) == ("FULL", "build or CI file")


def test_enough_history_gives_probabilities_and_reasons(client):
    body = post(client, hist=history(30, flaky_report=True))
    by_name = {t["test"]: t for t in body["tests"]}

    assert body["modelVersion"] == "p-tcpci-v1"
    assert body["alpha"] == pytest.approx(0.050119)
    assert all(0.0 <= t["probability"] <= 1.0 for t in body["tests"])
    # Distance 1 is mandatory in P (Layer 1), whatever the probability.
    assert by_name["com.bank.InterestTest"]["selected"]
    assert "reaches changed code (distance 1)" in by_name["com.bank.InterestTest"]["reasons"]
    assert "failed in 3 of the last 10 runs" in by_name["com.bank.ReportTest"]["reasons"]
    # Recent failures raise the risk compared with a test that never failed.
    report, account = by_name["com.bank.ReportTest"], by_name["com.bank.AccountTest"]
    assert report["probability"] > account["probability"]
    # Sorted by risk, highest first.
    probs = [t["probability"] for t in body["tests"]]
    assert probs == sorted(probs, reverse=True)


def test_feature_columns_match_the_model_manifest():
    manifest = json.loads((MODEL_DIR / "manifest.json").read_text())
    model = scoring.load(MODEL_DIR)
    rows = scoring.change_row(CHANGE)  # any CHANGES row: only the column names matter
    assert model.feature_names == manifest["feature_names"]
    assert list(evaluate.ROW_FEATURES) == manifest["feature_names"][: len(evaluate.ROW_FEATURES)]
    assert len(rows) == 1


def test_a_model_file_that_does_not_match_its_sha256_is_never_loaded(tmp_path):
    shutil.copy(MODEL_DIR / "manifest.json", tmp_path / "manifest.json")
    (tmp_path / scoring.MODEL_FILE).write_bytes(b"not the model")

    with pytest.raises(scoring.ModelUnavailable, match="SHA-256"):
        scoring.load(tmp_path)


def test_no_model_answers_503(client, monkeypatch):
    monkeypatch.setitem(main.state, "model", None)
    r = client.post("/v1/shadow/p", json={"change": CHANGE, "tests": TESTS, "history": []})
    assert r.status_code == 503


def test_bad_input_is_rejected(client):
    bad = [{"build": 1, "testClass": "X", "outcome": "exploded"}]
    r = client.post("/v1/shadow/p", json={"change": CHANGE, "tests": TESTS, "history": bad})
    assert r.status_code == 422


def test_a_real_backend_request_is_accepted_unchanged(client):
    """Contract with the Java backend: tests/fixtures/backend_request.json was captured from
    PShadowIntegrationTest (what PShadowRecorder really sends, one earlier full run)."""
    request = json.loads((Path(__file__).parent / "fixtures" / "backend_request.json").read_text())

    r = client.post("/v1/shadow/p", json=request)

    assert r.status_code == 200, r.text
    body = r.json()
    assert (body["decision"], body["reason"]) == ("FULL", "little history")
    assert body["historyBuilds"] == 1
    by_name = {t["test"]: t for t in body["tests"]}
    assert by_name["com.bank.InterestTest"]["reasons"] == [
        "reaches changed code (distance 1)", "failed in 1 of the last 1 runs"]
    assert by_name["com.bank.AccountTest"]["reasons"] == ["no failures in 1 earlier runs"]


def test_a_repositorys_first_run_with_no_history_at_all(client):
    """Found by the end-to-end test (e2e/run_e2e.py): an empty history used to give HTTP 500."""
    r = client.post("/v1/shadow/p", json={"change": CHANGE, "tests": TESTS, "history": []})

    assert r.status_code == 200, r.text
    body = r.json()
    assert (body["decision"], body["reason"]) == ("FULL", "little history")
    assert body["historyBuilds"] == 0
    assert {t["test"] for t in body["tests"]} == {t["test"] for t in TESTS}
    assert all(0 <= t["probability"] <= 1 for t in body["tests"])
