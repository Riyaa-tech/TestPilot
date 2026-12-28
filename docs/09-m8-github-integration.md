# M8: GitHub integration

**Goal:** connect TestPilot to real repositories safely. GitHub tells TestPilot about pushes; a repository's own workflow asks TestPilot which tests to run, runs them, and reports back; TestPilot posts a short summary on the commit.

**What M8 deliberately does *not* do yet:** skip tests. Every answer is "run the full suite". Our research showed that a new project needs its own history before any threshold is safe (docs/08, C10). So M8 builds the safe plumbing and starts collecting that history.

---

## 1. How it works

```mermaid
sequenceDiagram
  participant Dev as Developer
  participant GH as GitHub
  participant TP as TestPilot backend
  participant R as Actions runner (user's workflow)

  Dev->>GH: git push (commit abc123)
  GH->>TP: webhook "push" (HMAC-signed)
  TP->>TP: verify signature, skip duplicates, store commit
  GH->>R: start workflow
  R->>GH: request OIDC token (audience "testpilot")
  R->>TP: POST /api/v1/selections (Bearer token)
  TP-->>R: FULL, "learning: 3 of 20 full runs recorded"
  Note over R: timeout or any error → FULL anyway
  R->>R: mvn test
  R->>R: read JUnit XML on the runner → JSON summary
  R->>TP: POST /api/v1/runs/{id}/results (Bearer token)
  TP->>GH: check run "TestPilot" on abc123 (narrow installation token)
```

**Pull model** (docs/01, section 2.2): the workflow asks TestPilot. Example: if TestPilot's server crashes on a Friday evening, every workflow still runs all its tests; nothing hangs and nothing is skipped. The webhook is only a hint: if one is lost, the workflow's own request registers the commit.

### The stages of a repository

| Stage | When | Answer |
|---|---|---|
| learning | fewer than 20 full runs recorded | FULL, "learning: *n* of 20" |
| shadow | 20 or more full runs | FULL, "shadow mode" (selection is computed later, but not used) |
| disabled | turned off by an admin | FULL |

Shadow mode is how the selector will be evaluated on real repositories in a later milestone: TestPilot can compare what it *would* have skipped with what actually failed, without risk to anyone.

---

## 2. Security design (and how each point is tested)

| Threat | Defence | Test |
|---|---|---|
| Someone fakes a webhook | HMAC-SHA256 over the raw body, constant-time comparison, no secret = reject all | `WebhookSignatureVerifierTest` (incl. GitHub's published example), `WebhookIntegrationTest` (unsigned, wrong secret, changed body) |
| GitHub retries a webhook | `X-GitHub-Delivery` stored; repeats skipped (failed ones may be retried) | `aRepeatedDeliveryIsHandledOnlyOnce` |
| Huge request to exhaust memory | at most 25 MB (webhook) / 5 MB (results) read | size-limit tests |
| A workflow pretends to be another repository | repository, commit and run come **only** from the GitHub-signed OIDC token | forged, expired, wrong-issuer, wrong-audience tokens → 401 |
| A token made for another service is replayed | audience must be `testpilot` | `sts.amazonaws.com` audience → 401 |
| Uploading results into someone else's selection | selection must match the token's repository **and** run; else 404 | `onlyTheRunThatReceivedTheSelectionMayUploadForIt` |
| Malicious XML (XXE, "billion laughs") | the server never parses XML; the Action sends checked JSON | invalid/XML bodies → 400 |
| A hacked server injects a shell command via a "test name" | the Action accepts only `[A-Za-z0-9_.]` names, else runs everything | 8 injection attempts in `test_testpilot_action.py` |
| Leaked or over-powered GitHub token | installation tokens narrowed to **one repository** and `checks: write`, kept in memory, never logged | `checkRunUsesATokenNarrowedToOneRepositoryAndOnePermission` |
| Private key in Git | key file mounted read-only from outside; `.env` and `*.pem` git-ignored | — |
| A forgotten endpoint is public | deny by default; an Actions token opens only the two Action endpoints | `unknownEndpointsAreDeniedByDefault` |
| User code run on our server | none: TestPilot only receives metadata and test counts | by design |

What TestPilot stores: repository names and ids, commit SHAs, branch names, commit messages and authors, test class names with counts and times. **No source code, no diffs, no test logs, no tokens.**

---

## 3. Setting it up (steps only you can do)

These steps need your GitHub account and a public HTTPS address, so I could not do them from here.

### 3.1 Register the GitHub App

GitHub → Settings → Developer settings → GitHub Apps → **New GitHub App**:

| Setting | Value |
|---|---|
| Webhook URL | `https://<your-server>/api/v1/github/webhook` (for local tests, the `tunnel` profile in docs/12) |
| Webhook secret | a long random string, e.g. from `openssl rand -hex 32` |
| Repository permissions | **Checks: Read and write**; **Contents: Read-only**; **Pull requests: Read-only**; Metadata: Read-only (automatic) |
| Subscribe to events | **Push**, **Pull request** (installation events are always sent) |
| Where can it be installed | Only on this account (for the capstone) |

Contents and Pull requests (read-only) are needed to receive the push and pull-request events. From M9, Contents (read-only) is also used to download a commit for shadow-mode analysis (docs/10). TestPilot has **no write access to code**. After creating the App, note its **Client ID** and click **Generate a private key**. Save the `.pem` file outside the repository.

### 3.2 Configure the server

Create `.env` next to `docker-compose.yml` (git-ignored):

```bash
GITHUB_WEBHOOK_SECRET=<the webhook secret>
GITHUB_APP_CLIENT_ID=<the Client ID, e.g. Iv23li...>
GITHUB_APP_PRIVATE_KEY_FILE=/absolute/path/to/testpilot.private-key.pem
```

Then start the stack:

```bash
docker compose up --build
```

GitHub's PKCS#1 key file works as downloaded (no conversion needed).

### 3.3 Use it in a repository

Install the App on the repository, then add the two Action steps to its test workflow (see [action/README.md](../action/README.md)). If `riyaa-tech/testpilot` is private, other repositories can only use the Action after you allow it (repository Settings → Actions → General → Access), or after you copy the `action/` folder into a public repository.

---

## 4. Milestone report (M8)

**Completed**
- **Webhook receiver:** signed, size-limited, duplicate-safe. Installation, repository, push and pull-request events are stored as metadata.
- **Action authentication** with GitHub OIDC tokens; no API keys in user repositories.
- **Selection API** (`POST /api/v1/selections`): idempotent per run attempt; learning → shadow stages; works even if the webhook was lost.
- **Results API** (`POST /api/v1/runs/{id}/results`): strict JSON validation, idempotent, only from the run that got the selection.
- **GitHub App client:** App JWT, narrowed installation tokens, reads GitHub's key format; a "TestPilot" check run is posted on the commit after results arrive.
- **Reusable Action** (`action/select`, `action/report`): falls back to the full suite on any problem; injection-proof outputs; standard library only.
- Database migrations V2 and V3; Docker Compose wiring for secrets; CI job for the Action.

**Tests**
- Backend 37/37: unit tests plus integration tests on real PostgreSQL and a fake GitHub server, including the full selection → results → check-run loop.
- Action 29/29.
- Analyzer 61/61 and research 76/76 (unchanged).

**Known issues / not done**
- **Not yet run against real GitHub.** That needs the App registration and a public HTTPS URL (section 3). Everything is tested against local stand-ins that follow GitHub's documented formats. The first real run may still surface small differences.
- **No selection yet:** every answer is FULL (by design, see the top of this file). The analyzer and ML model aren't called by the backend yet.
- Flaky-test re-runs (docs/01, Problem C) aren't in the Action yet.
- Gradle isn't covered by `maven-args` (results upload works for Gradle reports through the `reports` input).
- No dashboard login yet: the API for people is still closed (deny by default).

**Overall progress: ~72%.**

**Next milestone (M9), proposed:**
- the shadow selector: analyzer + cost-aware ranking computed for each run in shadow mode, stored next to what actually failed;
- dashboard pages (projects, commits, selections) with GitHub login.
