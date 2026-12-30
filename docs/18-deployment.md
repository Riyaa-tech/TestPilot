# Deployment (M14)

How to run TestPilot on the internet with HTTPS, so a real GitHub repository can use it and it
can be shown in a demo. Everything here is in the repository: `deploy/` and
`.github/workflows/deploy.yml`.

## 1. Recommended setup (zero hosting cost), and why

**Dashboard on Vercel (Hobby, free). Everything else on one Oracle Cloud "Always Free" ARM
server, using the same Docker Compose stack, with Caddy for HTTPS.**

```
 Browser ── HTTPS ──► Vercel (React dashboard, static files)
                         │ rewrites /api, /oauth2, /login/oauth2  (HTTPS)
                         ▼
 GitHub ── HTTPS ──► Oracle Cloud Always Free VM (Docker Compose)
 (webhooks, Action)    caddy :443 ──► frontend (nginx) ──► backend ──► postgres
                       (Let's Encrypt)                        └──► ml-service
```

**Why this split.**
- **Vercel** serves static sites and short serverless functions. It cannot run the
  Spring Boot backend, which is a long-running JVM with a job worker. It also cannot run the ML
  service: the model's Python libraries are far larger than a Vercel function may be. So Vercel
  hosts only the dashboard. That works because the React app uses relative addresses and
  `frontend/vercel.json` forwards the API and sign-in paths to the backend. For the browser
  everything stays on one address, so **no CORS is needed and the session cookie stays
  first-party**.
- **Oracle Cloud Always Free** is the only option found that runs the whole backend stack
  free, without sleeping and without deleting the database:
  - **Size:** Ampere A1 (ARM) with up to 2 CPUs and 12 GB memory in total, 200 GB disk and
    10 TB of outgoing data a month. These were Oracle's figures on 2026-12-29; the allowance
    was cut from 4 CPUs and 24 GB during 2026.
  - **What fits:** TestPilot's five containers are limited to about 2.2 GB together.
  - **ARM support:** all base images and all pinned Python packages exist for ARM. Deploy
    builds the images on GitHub's ARM machines (free for public repositories). CI runs the
    ML tests on ARM too, with the real model.
- **Database:** PostgreSQL in the same Compose stack, on the VM's disk. It has no expiry date
  and no separate account. Back it up with `backup.sh`.
- **HTTPS without buying a domain:**
  - `sslip.io` turns the VM's IP into a name, e.g. `203-0-113-7.sslip.io`, and Caddy gets a
    Let's Encrypt certificate for it.
  - The dashboard's address is the free `*.vercel.app` one.

**Alternatives checked and rejected (2026-12-29):**

| Option | Why not |
|---|---|
| Render free | The web service sleeps after 15 min idle and takes about a minute to wake, so GitHub webhooks (10 s timeout) would be lost. The free Postgres **expires after 30 days** and is deleted 14 days later |
| Koyeb free | One instance, 512 MB memory and 0.1 CPU, which is too small for Spring Boot plus the ML service. It scales to zero after 1 h idle |
| Neon free Postgres | Would work for the database (it suspends but keeps data), but adds a second account and network latency for no gain, because Postgres fits on the VM |
| Vercel for everything | Not possible, see above |

**Limits of the free setup, stated honestly:**
- **Card check at sign-up.** Oracle asks for a payment card to verify identity. Always Free
  resources are not charged. Charges only become possible if you choose to **upgrade** the
  account. **Do not upgrade. Use only shapes marked "Always Free-eligible".** The 30-day
  trial credit that comes with a new account is separate and ends; Always Free resources
  keep running after it.
- **Idle reclaim (Oracle's rule, as written on its Always Free page).** Oracle *may* reclaim
  an Always Free VM it deems idle. A VM counts as idle when, over a 7-day period, **all** of
  these are true: CPU use at the 95th percentile is below 20%, network use is below 20%, and
  (for A1 shapes) memory use is below 20%. One of them being 20% or more is enough to keep it
  from counting as idle.
  - TestPilot adds **no artificial load**, and should not.
  - The size, **2 OCPUs and 6 GB**, is chosen for the real workload: the JVM, model scoring and
    Postgres, with headroom. That is the whole free CPU allowance (2 OCPUs) and half the free memory (12 GB), so it stays
    within Always Free.
  - A demo VM that sits unused for a week could still count as idle. Real use (pushes, CI runs,
    the dashboard) is what keeps it active. Watch the real figures: `./status.sh` on the server
    (section 4), and the instance's *Metrics* page in the OCI console.
  - If it is ever reclaimed, the recovery is: new VM, `deploy.sh`, then restore the latest
    backup (section 5). That is why the backups are copied off the server.
- **Capacity.** Free ARM capacity is sometimes "out of host capacity" in a region. Retry later
  or try another availability domain. **The region is fixed at sign-up**, and free VMs must be
  in that home region.
- **Vercel Hobby** is for personal, non-commercial use, which suits a student project.
  Requests forwarded to the backend time out after Vercel's proxy limit (about 30–120 s).
  Dashboard requests are far shorter.
- **Not highly available:** one VM. If Oracle reclaims it, redeploy and restore a backup
  (section 5).

**What goes where:**

| Who | Uses | Address |
|---|---|---|
| People (dashboard, sign-in) | Vercel | `https://<project>.vercel.app` |
| GitHub webhooks | the VM directly | `https://<ip-dashes>.sslip.io/api/v1/github/webhook` |
| GitHub Action (`TESTPILOT_URL`) | the VM directly (no Vercel limits on result uploads) | `https://<ip-dashes>.sslip.io` |

Security is unchanged:
- signed webhooks;
- OIDC tokens for the Action, with a fixed audience `testpilot`, so the change of address does
  not affect them;
- PKCE sign-in;
- HTTPS everywhere, with only ports 80 and 443 open on the VM.

The VM also serves the dashboard at its own address. Sign-in from there still finishes on the
Vercel address, because the backend's return address is set to Vercel (`TESTPILOT_PUBLIC_URL`).

## 2. One-time setup (about 1 hour)

**Accounts you create yourself, all free:**
- Oracle Cloud Free Tier, with the card check described above;
- Vercel Hobby, signing in with GitHub.

Claude does not create accounts or enter payment details.

1. **Create the VM** (OCI console → Compute → Instances → Create):
   - Image: **Ubuntu 24.04** (or Canonical Ubuntu 22.04 if 24.04 isn't offered).
   - Shape: **VM.Standard.A1.Flex** ("Always Free-eligible"), **2 OCPUs, 6 GB**. Boot volume
     50 GB.
   - Networking: create a public subnet with a **public IPv4 address**, and paste in your SSH
     public key.
   - In the subnet's security list, add ingress rules for **TCP 80 and 443** from 0.0.0.0/0.
     22 is there by default.
2. **Name:** with public IP `A.B.C.D` the name is `A-B-C-D.sslip.io`. There is nothing to
   register. (If you prefer a name that survives an IP change, a free DuckDNS subdomain also
   works.) **Send Claude the IP and this name.** They are not secret; Claude puts the name in
   `frontend/vercel.json`.
3. **Prepare the server** (SSH in as `ubuntu`). `setup-server.sh` installs Docker from Docker's
   official repository, opens 80 and 443 in the VM's own firewall (Oracle's Ubuntu images block
   them), and creates the `deploy` user and `/opt/testpilot`. Read it first, it is short:
   ```bash
   B=https://raw.githubusercontent.com/riyaa-tech/testpilot/main/deploy
   curl -fsSLO "$B/setup-server.sh" && less setup-server.sh && sudo bash setup-server.sh
   sudo -u deploy curl -fsSL "$B/env.example" -o /opt/testpilot/.env
   ```
   (Until the branch is merged, use `.../testpilot/claude/clever-wright-gqw97i/deploy`.)
4. **Secrets on the server.** You do this yourself; never paste them into a chat.
   - `sudo -u deploy nano /opt/testpilot/.env`: fill every line, then `chmod 600` it:
     - `TESTPILOT_DOMAIN`: the VM's name;
     - `TESTPILOT_PUBLIC_URL`: the Vercel address from step 7 (leave it empty until then);
     - the database password: `openssl rand -base64 32`;
     - the GitHub App's client ID and client secret;
     - the webhook secret.
   - Put the GitHub App's private key at `/opt/testpilot/secrets/github-app.pem`, then
     `sudo chown 10001:10001 …/github-app.pem && sudo chmod 400 …/github-app.pem`.
     Only the backend's user (uid 10001) can read it, and `deploy.sh` checks this.
5. **SSH key for GitHub Actions.** On your own computer: `ssh-keygen -t ed25519 -f testpilot-deploy`
   (no passphrase; it is used by the workflow). On the server, add the **public** key to
   `/home/deploy/.ssh/authorized_keys` as one line starting with `restrict `, for example
   `restrict ssh-ed25519 AAAA… testpilot-deploy`. That turns off port forwarding, agent forwarding
   and terminals for this key. The `deploy` user can run Docker, which is as powerful as root on
   the VM, so the private key only goes into the GitHub secret. Delete your local copy after.
6. **Repository settings** (Settings → Secrets and variables → Actions):

   | Kind | Name | Value |
   |---|---|---|
   | Secret | `DEPLOY_HOST` | the server's address |
   | Secret | `DEPLOY_USER` | `deploy` |
   | Secret | `DEPLOY_SSH_KEY` | contents of the private key `testpilot-deploy` |
   | Secret | `DEPLOY_KNOWN_HOSTS` | output of `ssh-keyscan <server address>` (pins the host key) |
   | Variable | `DEPLOY_PATH` | `/opt/testpilot` (the default) |
   | Variable | `TESTPILOT_VM_URL` | `https://A-B-C-D.sslip.io`: `deploy/verify.sh` checks it after each deploy |
   | Variable | `TESTPILOT_DASHBOARD_URL` | `https://testpilot-xyz.vercel.app`: also checked (sign-in goes through Vercel) |
   | Variable | `DEPLOY_ARCH` | leave unset for the ARM VM; `amd64` only for an x86 server |

   Also create an Actions **environment** named `production` (Settings → Environments):
   - **Deployment branches and tags → Selected branches → `main`.** Only workflows running for
     `main` can then use the deploy secrets. Put the four `DEPLOY_*` secrets in this
     environment rather than at repository level.
   - Optional: **Required reviewers → you**, so each deploy waits for your click.
7. **Vercel** (vercel.com → Add New → Project → import this repository):
   - Root Directory: **`frontend`**. Vercel reads `frontend/vercel.json`.
   - Before the first deploy, replace `BACKEND_HOST` in `frontend/vercel.json` with the VM's
     name, e.g. `A-B-C-D.sslip.io`, and commit. The build stops with a clear message while
     the placeholder is still there.
   - Production branch: `main`. Vercel then redeploys the dashboard on each push by itself.
   - Note the project address, e.g. `https://testpilot-xyz.vercel.app`. That is
     `TESTPILOT_PUBLIC_URL` in the server's `.env`.
   - No secrets are needed on Vercel.
8. **GitHub App settings** (docs/09 §3 and docs/11 §3):
   - Webhook URL: `https://A-B-C-D.sslip.io/api/v1/github/webhook` (the VM)
   - Callback URL: `https://testpilot-xyz.vercel.app/login/oauth2/code/github` (Vercel)
9. In each repository that uses TestPilot, set the Actions variable `TESTPILOT_URL` to
   `https://A-B-C-D.sslip.io` (docs/09 §3).

## 3. Deploying

- **Automatic:** when **CI passes** for a push to `main`, the workflow builds the three images
  for the commit CI tested and pushes them to
  `ghcr.io/<owner>/testpilot-{backend,ml-service,frontend}:<sha>`. It then deploys that SHA.
  A commit whose CI fails is never deployed.
- **By hand / rollback:** Actions → Deploy → Run workflow, on `main` only. Leave the tag empty
  to build and deploy main's latest commit, or enter an older SHA to roll back to it. The tag
  must be a commit SHA; anything else is refused.
- **On the server directly:** `cd /opt/testpilot && ./deploy.sh <sha>`. This needs the images to
  be public, or a prior `docker login ghcr.io`.

`deploy.sh` pulls the images, starts them, and waits up to 3 minutes for the backend to report
ready. The deploy job then runs `deploy/verify.sh` from outside (18 checks, section 4).

**Registry access.** While the images are private, the deploy job passes its short-lived
`GITHUB_TOKEN` to the server for the pull, then logs out. No long-lived registry password is
stored on the server.

**Database migrations** (Flyway, `backend/src/main/resources/db/migration`) run when the backend
starts. They only add to the schema. Take a backup before deploying a version with a new
migration (section 5).

## 4. Checking that it works

**Automatic checks:** `deploy/verify.sh <vm-url> <dashboard-url>`. It needs no secrets and runs
after every deploy; you can also run it from any computer with `curl`. It checks:
- HTTPS works, and HTTP redirects to HTTPS with HSTS set;
- the migrations ran (schema 7 or later);
- the ML service is up, in shadow mode, with model `p-tcpci-v1`;
- the App, webhook secret and sign-in are configured;
- an unsigned webhook gets 401; the selection API without an OIDC token gets 401;
  dashboard data without sign-in gets 401; the API docs are not public;
- the Vercel dashboard loads and forwards `/api` to the backend;
- sign-in starts at GitHub, returns to the Vercel address, and its cookie is Secure and HttpOnly.

**Resource use:** `./status.sh` on the server. It shows memory, CPU load, disk, each
container's use and the latest backup.

**By hand, once, for the demo.** These need a person and a real repository:

| # | What to do | Expected | Proves |
|---|---|---|---|
| 1 | Open the Vercel address → **Sign in with GitHub** | GitHub asks you to authorise the App, then you are back on the Vercel address and signed in; your repositories are listed | GitHub login, access sync |
| 2 | GitHub App settings → Advanced → Recent Deliveries | the latest delivery has a green tick and response `200` | Webhooks reach the VM and pass signature checks |
| 3 | Push a commit to a repository with the TestPilot workflow (docs/09 §3, `TESTPILOT_URL` = the VM) | the Action log shows the decision `FULL`; JUnit results upload; a **TestPilot** check run appears on the commit | OIDC, selection API, results upload, **full-suite default unchanged** |
| 4 | Dashboard → that repository → the new run | changed files and impacted tests; shadow results for `B2_static`, `B2_B3_history` and `P_shadow`; P's risk table with reasons. P says `FULL` (`little history`) until 20 full runs exist | Analysis, ML scoring, dashboard |
| 5 | On the server: `docker compose -f docker-compose.prod.yml restart` (or reboot the VM), then reload the dashboard | the same runs are still there | Database persistence |
| 6 | `./backup.sh`, then `ls backups/` | a fresh `.sql.gz` | Backups |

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

**Free-hosting changes (2026-12-29):**
- **Checked:**
  - All seven base images have `linux/arm64` builds, and the ARM wheels for every pinned
    Python package downloaded (`pip download --platform …aarch64`).
  - CI now also runs the ML tests, real model included, on an ARM machine.
  - On the real backend server (not a test double), a sign-in start sends GitHub the Vercel
    return address set in `TESTPILOT_PUBLIC_URL`, even when the request arrives under the VM's
    name. Cookies carry no domain, so they belong to the address the browser used. Redirects
    stay relative (`Location: /?login=failed`).
  - `frontend/vercel.json` blocks a deploy while `BACKEND_HOST` is still the placeholder.
- **Not yet checked:**
  - a real Vercel deployment forwarding sign-in and cookies to the VM;
  - images built on GitHub's ARM machine and run on the Oracle VM.

  Both are checked at the first deployment.

**Deployment helpers (2026-12-29):** `verify.sh` was run against the production stack locally
(`VERIFY_INSECURE=1`, because Caddy uses a local certificate for `localhost`). All 18 checks
passed, and a wrong dashboard address made the dashboard checks fail. `status.sh` was run on
the same stack: about 0.5 GB of memory in use with nothing running. `setup-server.sh` passes a
syntax check but **has not yet been run on an Oracle VM**; it is run at the first setup.
