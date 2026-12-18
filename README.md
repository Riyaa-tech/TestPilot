# TestPilot

An intelligent regression testing and test optimization platform (final-year B.Tech CSE capstone + research paper).

TestPilot watches GitHub pushes, works out which tests a change can affect, and tells GitHub Actions to run only those, falling back to the full test suite whenever it isn't confident enough.

**Current stage:** Milestone 6 (selection policy and experiment E3) complete; a scope decision on the paper claim is open (docs/06 section 6). See the roadmap in the evaluation report.

## Quick start

```bash
docker compose up --build
```

- Dashboard: http://localhost:8081
- API docs: http://localhost:8080/swagger-ui.html

## Repository layout

| Folder | What |
|---|---|
| `analyzer/` | Java library + CLI: change analysis, dependency graph, test discovery, static test impact |
| `backend/` | Spring Boot 4 (Java 21): REST API, GitHub integration, analysis, selection |
| `ml-service/` | Python FastAPI: serves the trained test-failure model |
| `frontend/` | React + TypeScript dashboard |
| `research/` | Python data pipeline: dataset loaders, leak-free splits, experiments, result summaries |
| `docs/` | Reports and design documents |

## Documents

1. [Project evaluation report (M1)](docs/01-project-evaluation-report.md): research, gap, architecture, roadmap
2. [Foundations (M2)](docs/02-m2-foundations.md): what was built, why, how to run, milestone report
3. [Analysis core (M3)](docs/03-m3-analysis-core.md): how change analysis works, tests with hand-derived answers, real-project check
4. [Research data pipeline (M4)](docs/04-m4-data-pipeline.md): datasets, noise rules, leak-free splits, experiment E1 on 854 real bugs
5. [Training data and baselines (M5)](docs/05-m5-training-data-and-baselines.md): PAIRS from 13,328 real CI commits, flaky-rule correction, experiment E2 (baselines B1–B4 with confidence intervals)
6. [Selection policy (M6)](docs/06-m6-selection-policy.md): Layers 0–3, the 80/50 baseline, experiment E3 on 330 failing CI jobs, decision needed on the paper claim
