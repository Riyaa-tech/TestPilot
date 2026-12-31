# End-to-end test and local run

## 1. Run TestPilot on your own computer

Needs Docker Desktop (or Docker Engine with Compose v2). From the repository root:

```bash
docker compose up --build
```

- Dashboard: http://localhost:8081, API docs: http://localhost:8080/swagger-ui.html
- The first build takes several minutes (Maven, npm and the ML image).
- Without GitHub App settings, the dashboard shows the system status but sign-in is off. To use
  a real GitHub App locally, put its settings in a `.env` file next to `docker-compose.yml`
  (docs/11 §3; never commit it). Its callback URL is then
  `http://localhost:8081/login/oauth2/code/github`.
- Stop: `docker compose down` (add `-v` to also delete the local database).

## 2. Test the whole system: `run_e2e.py`

```bash
python e2e/run_e2e.py            # build, start, test, then stop and delete the test stack
python e2e/run_e2e.py --keep     # leave it running: look at http://localhost:8081 afterwards
python e2e/run_e2e.py --no-build # reuse the images from an earlier run (faster)
```

Needs Docker and Python 3.10+ (standard library only). It uses ports 8080, 8081, 5432 and 9900,
so stop your own `docker compose` stack first. It takes about 5 minutes after the build.
It runs as a separate Compose project (`testpilot-e2e`), so your own local database is not
touched.

**What it does.** It starts the real stack (Postgres, backend, ML service, dashboard) plus
`fake_github.py`, a stand-in for GitHub. The stand-in plays the REST API, "Sign in with GitHub"
and the Actions OIDC token issuer, with test-only keys made fresh at each start. The test then
plays a repository's life through the **real** GitHub Action script
(`action/scripts/testpilot_action.py`):

| # | Part | Checked |
|---|---|---|
| 1 | System | database migrated; ML service up with model `p-tcpci-v1`, shadow mode; dashboard served |
| 2 | Webhooks | unsigned and wrongly signed ones get 401; the App installation is accepted |
| 3 | OIDC | no token, another audience, another repository: all refused |
| 4 | Sign-in | GitHub login through the dashboard address; repository access; 401 without sign-in |
| 5 | 24 pushes | the live answer is always **FULL**; each change is downloaded and analysed (impact: `Interest` → `InterestTest`); results are uploaded; the three shadow selectors are scored |
| 6 | Policy P, check runs | "little history" at first; after 20 runs every class is scored with a probability and reasons, and the often-failing class ranks first; a `pom.xml` change forces the full suite; one check run per push, with a scoped token |
| 7 | Failures | ML service stopped → analysis and other selectors carry on, P is skipped; backend unreachable → the Action falls back to the full suite |
| 8 | Persistence | database and backend restarted → all runs still there |

**What it does not do.** The JUnit results are written by the test, not produced by running
Maven on the demo project. It checks how TestPilot handles results, not the demo project's
tests. The real GitHub, HTTPS, Vercel and the Oracle VM are checked after deployment
(`deploy/verify.sh` and the checklist in docs/18 §4).

**Bugs it found (2026-12-31), now fixed:**
- **Local sign-in.** Sign-in on `http://localhost:8081` sent GitHub a return address without
  the port, so local sign-in could not work. `frontend/nginx.conf` now passes the port on.
  Production on 443 was not affected.
- **First push of a new repository.** The ML service answered HTTP 500 when a repository had no
  earlier runs. Its empty history table got the wrong column types. It now answers FULL,
  "little history", and has a unit test.
