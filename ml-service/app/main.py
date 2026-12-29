"""FastAPI entry point.

Endpoints:
- ``GET /health``: alive, and which model is loaded (``model_version`` null = none).
- ``POST /v1/shadow/p``: policy P's shadow answer for one change (see ``scoring``).

The backend keeps working when this service is down or has no model: the live answer to GitHub
Actions is always the full suite, and the P shadow row is simply not recorded.
"""

import logging
from contextlib import asynccontextmanager

from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field

from app import __version__, scoring

log = logging.getLogger("testpilot.ml")
state: dict = {"model": None, "error": None}


@asynccontextmanager
async def lifespan(_app: FastAPI):
    try:
        state["model"] = scoring.load()
        log.info("loaded model %s", state["model"].version)
    except Exception as e:  # missing or mismatching files: run without a model
        state["model"], state["error"] = None, str(e)
        log.warning("no model loaded: %s", e)
    yield


app = FastAPI(title="TestPilot ML Service", version=__version__, lifespan=lifespan)

# Upper bounds that keep one request's memory small (a big repository: ~2,000 test classes
# and 300 earlier runs).
MAX_TESTS = 5_000
MAX_HISTORY = 1_500_000


class TestIn(BaseModel):
    test: str = Field(max_length=1000)
    distance: int | None = Field(default=None, ge=0)
    viaSubtype: bool = False


class RunIn(BaseModel):
    build: int = Field(ge=1)
    testClass: str = Field(max_length=1000)
    outcome: str = Field(pattern="^(failed|passed)$")
    durationS: float | None = Field(default=None, ge=0)


class ShadowRequest(BaseModel):
    change: dict
    tests: list[TestIn] = Field(max_length=MAX_TESTS)
    history: list[RunIn] = Field(default_factory=list, max_length=MAX_HISTORY)


@app.get("/health")
def health() -> dict:
    model = state["model"]
    return {"status": "UP", "version": __version__,
            "model_version": model.version if model else None,
            "mode": "shadow"}


@app.post("/v1/shadow/p")
def shadow_p(request: ShadowRequest) -> dict:
    model = state["model"]
    if model is None:
        raise HTTPException(status_code=503, detail="no model loaded")
    try:
        return scoring.score(model, request.change,
                             [t.model_dump() for t in request.tests],
                             [h.model_dump() for h in request.history])
    except KeyError as e:
        raise HTTPException(status_code=422, detail=f"change summary is missing {e}") from e
