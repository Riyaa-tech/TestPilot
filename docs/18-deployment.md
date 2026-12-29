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
- **Idle reclaim.** Oracle may reclaim an Always Free VM it considers idle. That happens when,
  over 7 days, CPU (95th percentile), network **and** memory use are all below 20%. TestPilot's
  CPU and network use will be low, so the VM is sized to keep **memory above 20%**: **2 CPUs,
  6 GB** (about 1.5–2 GB is used). Check the instance's memory graph in the OCI console after
  the first week.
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
   - Ubuntu images on OCI also block ports in the VM's own firewall. Open them:
     ```bash
     sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 80 -j ACCEPT
     sudo iptables -I INPUT 6 -m state --state NEW -p tcp --dport 443 -j ACCEPT
     sudo netfilter-persistent save
     ```
2. **Name:** with public IP `A.B.C.D` the name is `A-B-C-D.sslip.io`. There is nothing to
   register. (If you prefer a name that survives an IP change, a free DuckDNS subdomain also
   works.)
3. **Install Docker** (Docker's official instructions for Ubuntu; ARM is supported), then create a deploy user:
   ```bash
   sudo adduser --disabled-password deploy
   sudo usermod -aG docker deploy
   sudo mkdir -p /opt/testpilot/secrets && sudo chown -R deploy:deploy /opt/testpilot
   ```
4. **Files on the server** (as `deploy`, in `/opt/testpilot`):
   - copy `deploy/env.example` to `.env`, fill it in (`TESTPILOT_DOMAIN`,
     `TESTPILOT_PUBLIC_URL`, passwords and App settings), then `chmod 600 .env`;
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
   | Variable | `TESTPILOT_PUBLIC_URL` | `https://A-B-C-D.sslip.io` (optional: checked after each deploy) |
   | Variable | `DEPLOY_ARCH` | leave unset for the ARM VM; `amd64` only for an x86 server |

   Also create an Actions **environment** named `production` (Settings → Environments). You
   can require your own approval there before each deploy.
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
| `https://<project>.vercel.app/` (and the VM's own address) | the dashboard; System status shows Backend up, schema version, ML service UP with model `p-tcpci-v1`, GitHub App / webhook secret / sign-in configured |
| `http://<vm-name>/` | redirect (308) to https |
| Sign in on the Vercel address | GitHub asks for approval, then you are back on the Vercel address, signed in |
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
