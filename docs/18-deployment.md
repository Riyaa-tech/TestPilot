# Deployment (M14)

How to run TestPilot on the internet with HTTPS, so a real GitHub repository can use it and it
can be shown in a demo. Everything here is in the repository: `deploy/` and
`.github/workflows/deploy.yml`.

## 1. Recommended setup, and why

**One small Linux server running Docker Compose, with Caddy for HTTPS.**

```
 GitHub (webhooks, Actions, sign-in)          Browser
              │  HTTPS                           │ HTTPS
              ▼                                  ▼
      ┌──────────────── one server (Docker Compose) ─────────────────┐
      │ caddy :443 ──► frontend (nginx) ──► backend ──► postgres      │
      │  (Let's Encrypt)   /api, /oauth2 ─┘      └──► ml-service      │
      └───────────────────────────────────────────────────────────────┘
```

| Need | How this setup meets it |
|---|---|
| Reliable | `restart: unless-stopped` on every service; health checks; the backend reports ready only after the database migrations ran |
| Secure | Only Caddy is reachable (ports 80, 443). HTTPS with automatic certificates; HTTP redirects to HTTPS; HSTS. Database and ML service are internal. Secrets live in `.env` and one key file on the server, never in git. Containers run as non-root users. Signed webhooks and OIDC tokens as before (docs/09) |
| Affordable | One server with **2–4 GB RAM**. No managed database, no Kubernetes. Check current prices with providers such as Hetzner, DigitalOcean or AWS Lightsail; the GitHub Student Developer Pack has included hosting credit and a free domain in the past, so check it first |
| Easy to demonstrate | One web address; the dashboard, the API and the GitHub App all go through it |
| Reproducible | Images are built by GitHub Actions from a commit and tagged with its SHA; the server only pulls them. Redeploying an older SHA is a rollback |

**Why not Kubernetes or a platform with many separate services?** Five small containers fit on one
server. More moving parts would add cost and failure points without benefit at this size.

**What this setup does not give you:** high availability (one server, so a server outage stops
TestPilot) and managed backups (use `backup.sh`, section 5). Both are acceptable for a student
project and a demo.

## 2. One-time server setup (about 30 minutes)

1. **Create the server.** Ubuntu 24.04 LTS, x86-64 (the images are built for amd64), 2 GB RAM
   or more, 20 GB disk. Allow inbound ports 22, 80 and 443 only.
2. **Point a domain at it.** An `A` record, e.g. `testpilot.example.com → <server IP>`. Caddy
   needs it to get the certificate.
3. **Install Docker** (Docker's official instructions for Ubuntu), then create a deploy user:
   ```bash
   sudo adduser --disabled-password deploy
   sudo usermod -aG docker deploy
   sudo mkdir -p /opt/testpilot/secrets && sudo chown -R deploy:deploy /opt/testpilot
   ```
4. **Files on the server** (as `deploy`, in `/opt/testpilot`):
   - copy `deploy/env.example` to `.env`, fill it in, then `chmod 600 .env`;
   - put the GitHub App's private key at `secrets/github-app.pem`, then
     `sudo chown 10001:10001 secrets/github-app.pem && sudo chmod 400 secrets/github-app.pem`
     (only the backend's user, uid 10001, can read it; `deploy.sh` checks this).
5. **SSH key for GitHub Actions.** On your own computer: `ssh-keygen -t ed25519 -f testpilot-deploy`.
   Add `testpilot-deploy.pub` to `/home/deploy/.ssh/authorized_keys` on the server.
6. **Repository settings** (Settings → Secrets and variables → Actions):

   | Kind | Name | Value |
   |---|---|---|
   | Secret | `DEPLOY_HOST` | the server's address |
   | Secret | `DEPLOY_USER` | `deploy` |
   | Secret | `DEPLOY_SSH_KEY` | contents of the private key `testpilot-deploy` |
   | Secret | `DEPLOY_KNOWN_HOSTS` | output of `ssh-keyscan <server address>` (pins the host key) |
   | Variable | `DEPLOY_PATH` | `/opt/testpilot` (the default) |
   | Variable | `TESTPILOT_PUBLIC_URL` | `https://testpilot.example.com` (optional: checked after each deploy) |

   Also create an Actions **environment** named `production` (Settings → Environments). You
   can require your own approval there before each deploy.
7. **GitHub App settings** (docs/09 §3 and docs/11 §3), with the new address:
   - Webhook URL: `https://testpilot.example.com/api/v1/github/webhook`
   - Callback URL: `https://testpilot.example.com/login/oauth2/code/github`
8. In each repository that uses TestPilot, set the Actions variable `TESTPILOT_URL` to
   `https://testpilot.example.com` (docs/09 §3).

## 3. Deploying

- **Automatic:** every push to `main` builds the three images, pushes them to
  `ghcr.io/<owner>/testpilot-{backend,ml-service,frontend}:<sha>`, and deploys that SHA.
- **By hand / rollback:** Actions → Deploy → Run workflow. Leave the tag empty to build and
  deploy the chosen branch, or enter an older SHA to roll back to it.
- **On the server directly:** `cd /opt/testpilot && ./deploy.sh <sha>`. This needs the images to
  be public, or a prior `docker login ghcr.io`.

`deploy.sh` pulls the images, starts them, and waits up to 3 minutes for the backend to report
ready. The deploy job then checks `https://…/api/v1/system/info` from outside.

**Registry access.** While the images are private, the deploy job passes its short-lived
`GITHUB_TOKEN` to the server for the pull, then logs out. No long-lived registry password is
stored on the server.

**Database migrations** (Flyway, `backend/src/main/resources/db/migration`) run when the backend
starts. They only add to the schema. Take a backup before deploying a version with a new
migration (section 5).

## 4. Checking that it works

| Check | Expected |
|---|---|
| `https://<domain>/` | the dashboard; System status shows Backend up, schema version, ML service UP with model `p-tcpci-v1`, GitHub App / webhook secret / sign-in configured |
| `http://<domain>/` | redirect (308) to https |
| `docker compose -f docker-compose.prod.yml ps` | every service `Up`; postgres and ml-service `healthy` |
| An unsigned POST to `/api/v1/github/webhook` | `401` |
| Push to a connected repository | a check run on the commit; the run appears in the dashboard with shadow selectors after the results upload |

**Logs:** `docker compose -f docker-compose.prod.yml logs -f backend` (or `caddy`, `ml-service`, …).
Each service keeps at most 5 × 10 MB of logs. Metrics for Prometheus are at
`/actuator/prometheus` inside the network. They are not exposed publicly.

## 5. Backups and restore

`backup.sh` writes `backups/testpilot-<time>.sql.gz` and keeps the last 14 dumps. Run it daily from
cron, e.g. `17 3 * * * /opt/testpilot/backup.sh`. Copy the dumps off the server now and then.
The restore command is in the script's header.

## 6. What was verified, and how

All checks below were run on 2026-12-29 in the development container:
- **The production stack itself.** `deploy/docker-compose.prod.yml` was run unchanged (domain
  `localhost`, with Caddy's local certificate). The **real ML service image** was built from
  `ml-service/Dockerfile`. The backend and frontend images were stand-ins built from the same jar
  and `dist/`, because this sandbox cannot run their Maven/npm builds. CI builds the real ones
  on every push. Results:
  - HTTPS answered;
  - HTTP redirected to HTTPS, and HSTS was set;
  - all migrations were applied (schema version 7);
  - the ML service reported UP with model `p-tcpci-v1`;
  - all three GitHub settings were detected;
  - an unsigned webhook got 401;
  - the backend ran as uid 10001;
  - the API docs were not reachable.
- **Failure cases:**
  - ML service stopped → the backend reports it DOWN and keeps serving;
  - Postgres restarted → the backend reconnects;
  - backend restarted → it comes back with the model connected.
- **Found and fixed during this check:** the backend could not read a key file that only its owner could read, so setup now gives the file to uid 10001.
- **Not yet verified:**
  - the GitHub Actions deploy job against a real server (it needs the server and the `DEPLOY_*` secrets);
  - Let's Encrypt with a real domain.
