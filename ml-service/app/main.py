"""FastAPI entry point.

In M2 this service only reports that it is alive. The backend calls /health and keeps working
(with safe fallbacks) when this service is down, so it can be developed and deployed separately.
"""

from fastapi import FastAPI

from app import __version__

app = FastAPI(title="TestPilot ML Service", version=__version__)


@app.get("/health")
def health() -> dict:
    # model_version stays None until a trained model is loaded (M5/M6).
    return {"status": "UP", "version": __version__, "model_version": None}
