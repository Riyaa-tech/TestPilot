# TestPilot

An intelligent regression testing and test optimization platform (final-year B.Tech CSE capstone + research paper).

TestPilot watches GitHub pushes, works out which tests a change can affect, and records which tests a selector *would* have run next to what really failed (shadow mode). **It always tells GitHub Actions to run the full test suite.** Selective execution is not switched on: our evaluation did not show that the selection policy is safe enough (docs/17, docs/paper/claims-review.md).

## What works today

| Part | Status |
|---|---|
| GitHub App: signed webhooks, installation and repository sync, check run on each commit | Implemented, tested |
| GitHub Action (`action/`): asks TestPilot what to run (OIDC, no stored secret), uploads JUnit results | Implemented, tested; used in a real-repository trial (docs/12, docs/13) |
| Change analysis: changed files and Java members, dependency graph, test discovery, static test impact | Implemented, tested (`analyzer/`); repository code is only parsed, never run |
| Live decision returned to GitHub Actions | **Always the full suite** (`learning` → `shadow` stage) |
| Shadow selectors, scored against every full run | `B2_static` (tests that reach the change), `B2_B3_history` (+ recently failing tests), `P_shadow` (trained model, policy P) |
| Policy P in shadow mode: per-test failure probability, decision, short reasons | Implemented (ML service + backend); **research prototype, never used to choose tests** |
| Dashboard: GitHub sign-in, per-person repository access, runs, shadow results, P's risk table | Implemented, tested |
| Production deployment at zero hosting cost: dashboard on Vercel, backend stack (Docker Compose, Caddy HTTPS) on an Oracle Cloud Always Free ARM VM, GitHub Actions deploy | Implemented (docs/18); verified locally, not yet on the real hosts |
| Selective execution (running fewer tests) | **Not implemented on purpose.** Future work, once a selector is validated |

## Quick start (local)

```bash
docker compose up --build
```

- Dashboard: http://localhost:8081
- API docs: http://localhost:8080/swagger-ui.html

To test the whole system on your computer (real stack plus a stand-in GitHub, 35 checks):
`python e2e/run_e2e.py`. See [e2e/README.md](e2e/README.md).

To deploy publicly with HTTPS at zero hosting cost: [docs/18-deployment.md](docs/18-deployment.md).

## Repository layout

| Folder | What |
|---|---|
| `analyzer/` | Java library + CLI: change analysis, dependency graph, test discovery, static test impact |
| `backend/` | Spring Boot 4 (Java 21): REST API, GitHub integration, analysis, selection |
| `action/` | Reusable GitHub Action for user repositories: ask TestPilot which tests to run, upload results |
| `trial/` | Kit for a trial on a real GitHub repository: history replay, preflight check, data export, reconciliation and correction (docs/12, docs/13) |
| `ml-service/` | Python FastAPI: policy P's trained model in shadow mode, using the research package's own feature and policy code |
| `e2e/` | End-to-end test: the whole stack with a stand-in GitHub, driven through the real Action |
| `deploy/` | Production Docker Compose, Caddy (HTTPS), deploy and backup scripts |
| `frontend/` | React + TypeScript dashboard |
| `research/` | Python data pipeline: dataset loaders, leak-free splits, experiments, result summaries |
| `docs/` | Reports and design documents |

## Documents

1. [Project evaluation report (M1)](docs/01-project-evaluation-report.md): research, gap, architecture, roadmap
2. [Foundations (M2)](docs/02-m2-foundations.md): what was built, why, how to run, milestone report
3. [Analysis core (M3)](docs/03-m3-analysis-core.md): how change analysis works, tests with hand-derived answers, real-project check
4. [Research data pipeline (M4)](docs/04-m4-data-pipeline.md): datasets, noise rules, leak-free splits, experiment E1 on 854 real bugs
5. [Training data and baselines (M5)](docs/05-m5-training-data-and-baselines.md): PAIRS from 13,328 real CI commits, flaky-rule correction, experiment E2 (baselines B1–B4 with confidence intervals)
6. [Selection policy (M6)](docs/06-m6-selection-policy.md): Layers 0–3, the 80/50 baseline, experiment E3 on 330 failing CI jobs
7. [Pre-registration (M7)](docs/07-preregistration.md): claims C1–C10, pass/fail rules and frozen settings, fixed before any held-out (TCP-CI) result
8. [Confirmation results (M7)](docs/08-m7-confirmation-results.md): 6 of 10 claims confirmed on 733 held-out failing CI jobs (first reported as 5, see docs/14); milestone report
9. [GitHub integration (M8)](docs/09-m8-github-integration.md): signed webhooks, OIDC-authenticated Action, results upload, check runs, setup guide
10. [Shadow mode (M9)](docs/10-m9-shadow-mode.md): safe code download, job queue, shadow selectors scored against real full runs
11. [Dashboard (M10)](docs/11-m10-dashboard.md): GitHub sign-in, per-person repository access, read-only dashboard, setup steps
12. [Real repository trial (M11)](docs/12-m11-real-repository-trial.md): real-world fixes, history replay, preflight, export, step-by-step runbook
13. [Trial data repair (M12)](docs/13-m12-data-repair.md): every run accounted for, the replay bug, correction rules, corrected dataset
14. [Research audit](docs/14-research-audit.md): independent re-check of the pre-registration, claims C1–C10, Defects4J and the SUBTYPE ablation; findings for the paper and M13
15. [M13 step 0–1: reproducibility check and retrain](docs/15-m13-reproducibility-check.md): P's pipeline, data checks, retrained model `research/models/p-tcpci-v1` (all 36 recorded settings and the E3 results reproduce exactly)
16. [Pre-registration E7, exploratory, FROZEN](docs/16-preregistration-e7-unseen-projects.md): P on projects its model never saw (TCP-CI leave-one-out, Defects4J cold-start stress test)
17. [E7 results (exploratory)](docs/17-e7-results.md): P not shown safe on unseen projects (H1, H2 not supported); cold-start P falls back to the full suite; H6 (improvement over static selection on Defects4J) not supported
18. [Paper draft: results section](docs/paper/05-results.md) (draft 2, scope frozen, figures 1–3): E1, RQ1 partial and RQ2 (development set), M7 confirmatory, E7 exploratory, kept apart
19. [Results-and-claims review](docs/paper/claims-review.md): every RQ, hypothesis and contribution checked against the evidence; proposed reframing (Decision 7)
20. [Paper plan and Decision 7](docs/paper/00-paper-plan.md): reframed title, scope of the pre-registration, order of work
21. [Literature search protocol](docs/paper/lit-search/protocol.md): frozen before any record was retrieved
22. [Deployment (M14)](docs/18-deployment.md): free hosting (Vercel + Oracle Cloud Always Free), Docker Compose, HTTPS, GitHub Actions deploy; what was verified
