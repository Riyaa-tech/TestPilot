# Milestone 2 — Foundations

**Goal:** a running skeleton of every part of TestPilot, connected together, tested, and built by CI.
There is no "intelligence" yet. This milestone builds the base that every later milestone uses.

![Dashboard status page](images/m2-dashboard-status.png)

---

## 1. What was built

```
TestPilot/
├── backend/        Spring Boot 4 (Java 21) — REST API, database, security
├── ml-service/     Python FastAPI — will serve the trained model (M6)
├── frontend/       React + TypeScript + Tailwind — the dashboard
├── docker-compose.yml   runs all four parts together
└── .github/workflows/ci.yml   builds and tests everything on every push
```

| Part | What it does now | What it will do later |
|---|---|---|
| **backend** | `/api/v1/system/info` reports version, database schema version, ML service status. Security denies every other URL. | Webhooks (M7), change analysis (M3), selection policy (M6), dashboard API (M8) |
| **PostgreSQL + Flyway** | Creates the first 7 tables (repositories, commits, webhook deliveries, job queue, …) | More tables per milestone, each as a new migration file |
| **ml-service** | `/health` | `/score`: calibrated failure probability per test (M6) |
| **frontend** | "System status" card, refreshes every 10 s | Project dashboards, commit history, selection explanations |
| **CI** | Builds and tests the 3 parts, then builds the Docker images | Same, plus the end-to-end demo checks |

---

## 2. Why each piece, and what the alternatives were

### 2.1 Spring Boot 4.2 on Java 21

- **What:** the Java framework for the backend.
- **Why:** you know Java, and Spring is what most Java backend jobs use. Version 4.2 is the newest, so the project won't be out of date when you present it.
- **Alternative:** Spring Boot 3.5 (older, more tutorials online). Most of what you learn on 3.x still applies. The main visible difference: some starter names changed, e.g. `spring-boot-starter-webmvc` instead of `spring-boot-starter-web`.

### 2.2 Flyway migrations (instead of letting Hibernate create tables)

- **What:** each change to the database is a numbered SQL file, e.g. `V1__foundation_schema.sql`. Flyway runs any file the database hasn't seen yet, in order, and records it in a `flyway_schema_history` table.
- **Why:** example: in M7 we add a `selections` table. We write `V2__selection_tables.sql`. Your laptop, CI and the demo server all apply V2 the same way. With Hibernate's `ddl-auto=update`, each machine could end up with a slightly different schema, and nobody could tell what changed when.
- **Setting:** `ddl-auto: validate`. Hibernate only *checks* that Java entities match the tables; it never changes them.

### 2.3 Job queue inside PostgreSQL (no Redis yet)

- **What:** a `jobs` table. A worker takes a job with `SELECT … FOR UPDATE SKIP LOCKED`, which means "give me one pending job that no other worker has locked".
- **Why:** example: a push arrives → we insert one row "analyse commit abc123" and answer GitHub within milliseconds. A worker picks it up a moment later. Postgres handles thousands of jobs per second, far more than a capstone needs, and it's one less service to run.
- **When to add Redis:** only if we *measure* a need (we probably won't).

### 2.4 Security: "deny by default"

- Only `/actuator/health`, `/actuator/prometheus`, `/api/v1/system/**` and the API docs are public. **Every other URL returns 403.**
- **Why:** if someone adds a new endpoint and forgets to protect it, it stays blocked instead of being open to the internet. Real login (GitHub), webhook signature checks and Action tokens come in M7.
- There are no passwords in TestPilot at all. Users will log in with GitHub.

### 2.5 The ML service is a separate Python process

- **Why:** the ML libraries (scikit-learn, LightGBM) are Python. Keeping them in their own service means the Java side and the Python side can be changed, tested and restarted independently.
- **Safety rule, already tested:** if the ML service is down, the backend still works and reports `DOWN`. In M6 this becomes: "ML down → run the full test suite". *Safe by default.*
- The ML service is **not published** to the host machine. Only the backend can reach it, over Docker's internal network.

### 2.6 React + TypeScript + Vite + Tailwind + TanStack Query

- **Vite:** fast dev server and build tool.
- **TypeScript:** catches mistakes such as reading `data.schemaVersoin` (a typo) at build time instead of in the browser.
- **Tailwind:** styling with small utility classes, no separate CSS files to maintain.
- **TanStack Query:** handles loading, errors, caching and auto-refresh for API calls, so components stay short.
- **nginx in the container** serves the built files and forwards `/api/*` to the backend. To the browser, everything comes from one address, so no CORS setup is needed.

### 2.7 Docker images

- **Multi-stage builds:** stage 1 has the heavy build tools (Maven, Node); stage 2 only has what's needed to *run*. Smaller images and fewer tools for an attacker to use.
- **Non-root users** in all three images.
- **Health checks** so Docker (and you) can see when a service is ready.
- PostgreSQL is bound to `127.0.0.1` only, so it isn't reachable from the network.

### 2.8 Tests

| Test | What it proves |
|---|---|
| `SystemApiIntegrationTest` (3 tests) | Status endpoint works with a **real PostgreSQL** (via Testcontainers); ML-down is handled safely; unknown URLs are denied |
| `FoundationSchemaIntegrationTest` (3 tests) | Same commit can't be stored twice; same webhook delivery can't be stored twice; risk target α defaults to 1% and must be between 0 and 1 |
| `test_health.py` (1 test) | ML service health response |
| `SystemStatus.test.tsx` (2 tests) | Dashboard shows the status correctly, and shows a clear message when the backend is unreachable |

**Why Testcontainers and not H2 (an in-memory database)?** H2 behaves differently from PostgreSQL. For example, our `jobs` table uses `JSONB` and partial indexes, which H2 does not support the same way. Testing against the real engine avoids "works in tests, breaks in production".

---

## 3. How to run it

Requirements: Docker Desktop (or Docker Engine + Compose).

```bash
docker compose up --build
```

- Dashboard: http://localhost:8081
- API docs (Swagger): http://localhost:8080/swagger-ui.html
- Backend status: http://localhost:8080/api/v1/system/info

Run tests without Docker Compose:

```bash
cd backend && mvn verify
```

```bash
cd ml-service && python -m venv .venv && .venv/bin/pip install -r requirements-dev.txt && .venv/bin/pytest
```

```bash
cd frontend && npm ci && npm test
```

The backend tests need Docker running (Testcontainers starts PostgreSQL).

For day-to-day frontend work: start the backend, then run `npm run dev` in `frontend/`. Vite forwards `/api` calls to `localhost:8080`.

---

## 4. Milestone report

**Completed**
- Repository structure, `.gitignore`, `.env.example`
- Backend: Spring Boot 4.2, Flyway migration V1 (7 tables), deny-by-default security, status endpoint, Prometheus metrics, OpenAPI docs
- ML service: FastAPI skeleton with health check, ruff linting
- Frontend: React 19 + TypeScript + Tailwind + TanStack Query status dashboard
- Dockerfiles for all three, `docker-compose.yml` for the full stack
- GitHub Actions CI (backend, ML, frontend, Docker build), least-privilege permissions, cancels outdated runs

**Tests passed (in this session)**
- Backend: 6/6 (integration, real PostgreSQL 16)
- ML service: 1/1, lint clean
- Frontend: 2/2, lint clean, production build OK
- Full stack started with Docker Compose: dashboard → nginx → backend → PostgreSQL + ML service all connected; stopping the ML service gave `DOWN` without errors

**Known issues**
- In the cloud sandbox where this was built, Docker *image builds* could not download Maven/pip packages because of the sandbox's network proxy. I verified the stack using the already-built jar and frontend files instead. The real Dockerfiles have not been built yet; the `Docker images build` job in CI will be their first real test. If it fails, that's the first thing to fix in M3.
- `/actuator/prometheus` is public for now (fine locally). Before a public deployment it should only be reachable from the Prometheus container.
- Swagger UI is enabled; we'll disable it in the production profile.

**Overall progress:** ~14% (M1 + M2 of the roadmap).

**Next milestone — M3: Analysis core**
Given two versions of a Java project: find changed classes and methods, detect change types (new class, new method, changed signature, build file changed, …), build the class dependency graph, and find test classes. It will be built as a plain Java library so that both the live backend and the offline research pipeline (M4) use **exactly the same code**. That's important for the paper: the features we train on are the features we use in production.
