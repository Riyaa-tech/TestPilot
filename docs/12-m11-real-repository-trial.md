# M11: Trial on a real GitHub repository

**Goal:** run TestPilot on real GitHub, with real GitHub Actions runs on real code changes, and collect live shadow-mode data for the paper.

**In one example:** you copy the last 40 commits of `apache/commons-csv` into your own repository, one push at a time. Each push starts a GitHub Actions run. TestPilot answers "run all tests" (as always in this version), quietly works out which tests its two shadow selectors *would* have picked, and later checks that guess against the real results. At the end you export the numbers to CSV.

---

## 1. What changed in M11

### 1.1 Fixes found by preparing for real use

| Problem in real use | Example | Fix |
|---|---|---|
| A lost webhook leaves a repository unknown, so the Action gets "not installed". | The tunnel restarts with a new address while you install the App: GitHub's `installation` webhook goes to the old address. | **Installation sync**: at startup and every 10 minutes TestPilot asks GitHub (as the App) where it is installed and on which repositories. It only adds or updates, never deletes. |
| JUnit 5 nested classes were dropped from the results. | Surefire writes `LoanTest$WhenLate` as its own report; the Action skipped names with `$`, so a failure there was lost. | The Action counts `Outer$Inner` towards `Outer`, which is the file TestPilot selects. |
| nginx refuses bodies over 1 MB. | A large push webhook (up to 25 MB) gets HTTP 413 and is lost. | `client_max_body_size 26m` (the backend still applies its own, smaller limit per endpoint). |
| Behind an https tunnel, nginx told the backend the scheme was `http`. | GitHub refuses the sign-in because the callback address is `http://…` instead of `https://…`. | nginx keeps the `X-Forwarded-Proto` the tunnel sends. |
| Hard to tell whether the server is set up. | You can't tell whether the webhook secret was loaded. | System info and the status card show yes/no checks: App configured, webhook secret set, sign-in configured. No secrets are shown. |

### 1.2 The trial kit (`trial/`)

| File | What it does |
|---|---|
| `workflow/testpilot-trial.yml` | The trial's GitHub Actions workflow: select, `mvn test`, report. It reads the server address from a repository variable, so a new tunnel address needs no new commit. |
| `replay.py` | Copies a real project's history into your trial repository, one commit per push, and waits for each run. |
| `preflight.py` | Checks the server from the outside, as GitHub sees it, and prints the addresses to paste into GitHub. It never prints a secret. |
| `export.sh` | Exports the trial to `trial_runs.csv` and `trial_shadow.csv` (views from migration V6), then summarises it. |
| `summarize.py` | Writes `summary.md`: runs, analysis times, Layer 0 reasons, and per selector the misses (with a 95% Wilson interval) and the test-time share. |

The Docker Compose file has an optional `tunnel` service (a cloudflared quick tunnel) that gives the dashboard a temporary public `https://` address.

### 1.3 How the replay builds each commit

For each upstream commit C (first-parent history, oldest first), `replay.py` builds a commit C′:

- **Files:** C's files, minus C's own `.github/workflows/` (so the project's own CI doesn't run in your repository), plus the trial workflow and a copy of the TestPilot Action in `.github/testpilot-action/`. These additions are the same in every C′, so **the change from one C′ to the next is the upstream change** (tested).
- **Message and author:** neutral, for example `Replay 3/40 of commons-csv@ab12cd3` by "TestPilot replay". Original messages aren't copied: a `Fixes #12` would close issue 12 in *your* repository, and `@mentions` would notify people who never joined the trial. The upstream sha stays in the message, so every row can be traced back.
- **One at a time:** it pushes C′, waits for its run to finish, then pushes the next. Progress is saved in `replay-state.json`, so you can stop and resume.

The Action is copied into the trial repository because a private `riyaa-tech/testpilot` can't be used by other repositories without extra settings.

**Checked here (not on GitHub):** 5 real commons-csv commits were replayed into a local repository. The replayed tree builds with the workflow's Maven command and runs 43 test classes with 1,766 tests in about 30 seconds; the Action reads the same 1,766 tests from the reports.

---

## 2. Choosing the project

The trial needs a project that is: open source with a licence that allows copying (Apache-2.0); a single Maven module (what the analyzer supports today); quick to test (a few minutes at most); and with JUnit test classes.

**Suggested: `apache/commons-csv`** (Apache-2.0, single module, about 30 s of tests). Other similar choices: `apache/commons-cli`, `apache/commons-codec`, `apache/commons-text`. Note that commons projects appear in the offline datasets (Defects4J) as well; the trial uses only their newest commits, run live, so this is new data, not a re-run of a dataset.

Keep the trial repository **public** if you can: GitHub Actions minutes are free for public repositories. A private one uses your free monthly minutes (40 runs × ~2 minutes ≈ 80 minutes).

---

## 3. Runbook: steps only you can do

These steps need your GitHub account, so they can't be done for you. Allow about an hour for the setup and one to two hours for 40 runs.

### Step 1: start TestPilot with a tunnel

```bash
cp .env.example .env
```

```bash
docker compose --profile tunnel up --build -d
```

```bash
docker compose logs tunnel | grep -o 'https://[a-z0-9-]*\.trycloudflare\.com'
```

Note the address, for example `https://quiet-river-1234.trycloudflare.com`. **It changes every time the tunnel restarts**; if that happens, repeat the parts of steps 2 and 4 that use it (the installation sync fills in anything missed meanwhile).

### Step 2: register the GitHub App

GitHub → Settings → Developer settings → GitHub Apps → **New GitHub App**:

| Setting | Value |
|---|---|
| Homepage URL | your tunnel address |
| Callback URL | `<tunnel address>/login/oauth2/code/github` |
| Webhook URL | `<tunnel address>/api/v1/github/webhook` |
| Webhook secret | output of `openssl rand -hex 32` |
| Repository permissions | **Checks: Read and write**; **Contents: Read-only**; **Pull requests: Read-only**; Metadata: Read-only (automatic) |
| Subscribe to events | **Push**, **Pull request** |
| Where can it be installed | Only on this account |

Then: note the **Client ID**, click **Generate a new client secret** (for dashboard sign-in) and **Generate a private key** (save the `.pem` file outside this repository).

Fill in `.env`:

```bash
GITHUB_WEBHOOK_SECRET=<the webhook secret>
GITHUB_APP_CLIENT_ID=<Client ID>
GITHUB_APP_CLIENT_SECRET=<client secret>
GITHUB_APP_PRIVATE_KEY_FILE=/absolute/path/outside/the/repo/testpilot.private-key.pem
```

Restart the backend so it reads them (the tunnel keeps its address):

```bash
docker compose up -d backend
```

### Step 3: create the trial repository and install the App

1. Create an **empty** repository, for example `commons-csv-trial` (no README, so the replay can push the first commit).
2. In the App's settings → **Install App** → your account → **Only select repositories** → the trial repository.
3. In the trial repository → Settings → Secrets and variables → Actions → **Variables** → add `TESTPILOT_URL` = your tunnel address.
4. Settings → Actions → General: Actions must be allowed (the default).

### Step 4: preflight

```bash
python3 trial/preflight.py --url https://quiet-river-1234.trycloudflare.com --env .env
```

Every line should say `OK`. If the GitHub App line says `FIX`, check the key path in `.env`. Then sign in to the dashboard at the tunnel address: the trial repository should be listed (within 10 minutes at most, thanks to the installation sync).

### Step 5: replay

The script pushes with your own git login and waits using the GitHub CLI (`gh auth login` first).

```bash
python3 trial/replay.py --upstream https://github.com/apache/commons-csv.git --count 40 --target https://github.com/<you>/commons-csv-trial.git --github-repo <you>/commons-csv-trial
```

Try `--dry-run` first if you like: it builds the commits and pushes nothing. **Use a new `--state` file and a new, empty repository for every replay** (since M12 the script refuses anything else; docs/13 explains the bug this prevents). While it runs, watch the runs in the trial repository's Actions tab and in the TestPilot dashboard. Each run gets a "TestPilot" check with the shadow-mode lines.

If a run fails because the tests fail, that is fine and useful: it is real data. If a run fails for another reason (for example the build needs a newer Java), set the repository variable `TESTPILOT_JAVA` (for example `17` or `21`) and re-run it from the Actions tab.

### Step 6: export

```bash
trial/export.sh research/results/trial/commons-csv
```

This writes two CSV files and `summary.md`. Commit them if you want them in the paper's artifact. They hold only TestPilot's own records (run ids, class names, counts, times), no source code or logs.

### Step 7: clean up

```bash
docker compose --profile tunnel down
```

Optionally uninstall the App from the trial repository, or delete the App's private key on GitHub.

---

## 4. What the trial can and cannot show (read before writing it up)

The trial data is **REAL**: live GitHub Actions runs, recorded by TestPilot. Two things to say clearly in the paper:

1. **Timing is compressed.** Replayed commits are real code changes, but they arrive minutes apart instead of days. Anything that depends on wall-clock time (for example how fast flaky tests come and go) isn't represented.
2. **Failures will be rare.** The newest commits of a well-kept project usually pass. With, say, 0–2 failing runs out of 40, a miss rate can't be estimated: "0 misses out of 2" has a 95% interval of 0%–66%. `summarize.py` prints a caution when there are fewer than 10 failing runs.

So the trial is evidence of **feasibility and cost**: the full GitHub loop works (webhooks, Actions OIDC, results upload, check runs, dashboard); how long analysis takes and how soon it is ready; how often Layer 0 says "full suite only"; and how much test time each selector would have saved. **Safety (how often a selector misses a failure) stays with the offline evaluation (docs/05–07)**, which has thousands of real failing builds.

If you want failing runs in the trial, the honest way is a clearly labelled **fault-injection** addition (for example, small seeded bugs on a separate branch). That data would be SYNTHETIC and reported separately. It isn't part of this milestone; say if you want it.

---

## 5. Milestone report (M11)

**Completed**
- Five real-world fixes (section 1.1): installation sync, nested JUnit 5 classes, nginx body limit, https behind a tunnel, setup checks.
- Trial kit (section 1.2): workflow, history replay, preflight, export views (V6), export and summary scripts, tunnel profile.
- Runbook for the steps that need your GitHub account (section 3).
- Checked on real code: commons-csv history replayed locally; the replayed tree builds and its 1,766 tests are read correctly by the Action.

**Tests**
- Backend 89/89 (was 86): 3 installation-sync tests (learns lost installations, never deletes, unreachable GitHub changes nothing); the system test checks the setup flags; the shadow test checks the export views.
- Action 30/30 (was 29): nested classes.
- Trial kit 11/11 (new, also in CI): replay (6, against local git repositories), preflight (3), summary (2).
- Frontend 14/14 (status card shows the setup checks). Analyzer 61/61, research 76/76 (unchanged).

**Known issues / not done**
- **The live trial itself hasn't run yet**: it needs steps 2–5, which only you can do. No trial results exist yet, and none are reported here.
- The quick tunnel's address changes on restart; for a longer trial, a named Cloudflare tunnel or a small server with a fixed address is better.
- Only single-module Maven projects are supported by the analyzer.
- The ML ranker (third shadow selector) is not started.

**Overall progress: ~88%.**

**Update:** the first trial ran on 28 Dec 2026; its data and a replay bug are dealt with in [docs/13](13-m12-data-repair.md).

**Next:** run the trial (steps 1–6), then write the paper draft using the offline results (docs/05–07) for safety and the trial for feasibility and cost.
