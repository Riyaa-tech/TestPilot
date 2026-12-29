# Built from the repository root (see docker-compose.yml), because the service reuses the
# research package's own feature and policy code and loads the trained model from
# research/models/: docker build -f ml-service/Dockerfile .
# What goes into the build context: ml-service/Dockerfile.dockerignore.
FROM python:3.13-slim
RUN useradd --create-home --shell /usr/sbin/nologin mlservice
WORKDIR /app
COPY ml-service/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
# The research package without extra dependencies: its pinned ones are installed above.
COPY research/pyproject.toml /opt/research/
COPY research/src /opt/research/src
RUN pip install --no-cache-dir --no-deps /opt/research
# Only the live-candidate model; its SHA-256 is checked against the manifest at start-up.
COPY research/models/p-tcpci-v1/manifest.json research/models/p-tcpci-v1/model_foldB.joblib /app/model/
COPY ml-service/app ./app
ENV TESTPILOT_MODEL_DIR=/app/model
USER mlservice
EXPOSE 8000
HEALTHCHECK --interval=10s --timeout=3s --retries=5 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8000/health')" || exit 1
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
