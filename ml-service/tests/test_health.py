from fastapi.testclient import TestClient

from app.main import app


def test_health_reports_up_and_the_loaded_shadow_model():
    with TestClient(app) as client:
        body = client.get("/health").json()

    assert body["status"] == "UP"
    assert body["model_version"] == "p-tcpci-v1"
    assert body["mode"] == "shadow"
