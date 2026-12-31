FROM python:3.13-slim
WORKDIR /srv
COPY ml/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY ml/app ./app
COPY ml/model ./model
RUN useradd --uid 10002 --no-create-home ml
USER ml
EXPOSE 8000
HEALTHCHECK --interval=15s --timeout=3s --retries=5 CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8000/health')"
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
