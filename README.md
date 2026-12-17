# TestPilot

An intelligent regression testing and test optimization platform (final-year B.Tech CSE capstone + research paper).

TestPilot watches GitHub pushes, works out which tests a change can affect, and tells GitHub Actions to run only those, falling back to the full test suite whenever it isn't confident enough.

**Current stage:** Milestone 2 (foundations) complete. See the roadmap in the evaluation report.

## Quick start

```bash
docker compose up --build
```

- Dashboard: http://localhost:8081
- API docs: http://localhost:8080/swagger-ui.html

## Repository layout

| Folder | What |
|---|---|
| `backend/` | Spring Boot 4 (Java 21): REST API, GitHub integration, analysis, selection |
| `ml-service/` | Python FastAPI: serves the trained test-failure model |
| `frontend/` | React + TypeScript dashboard |
| `docs/` | Reports and design documents |

## Documents

1. [Project evaluation report (M1)](docs/01-project-evaluation-report.md): research, gap, architecture, roadmap
2. [Foundations (M2)](docs/02-m2-foundations.md): what was built, why, how to run, milestone report
