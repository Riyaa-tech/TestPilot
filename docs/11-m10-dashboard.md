# M10: Dashboard with GitHub login

**Goal:** let people see what TestPilot is doing on their repositories: which runs it saw, what changed, what the shadow selectors would have picked, and how often they would have missed a failure. People sign in with GitHub and see **only** the repositories they can see on GitHub.

The dashboard is **read-only**. Nothing in it changes TestPilot's behaviour, so a stolen session can show data but can't turn anything on or off.

![Repository page with sample data](images/m10-repository-page.png)

*Repository page. The numbers are **sample data** made up for this screenshot, not results.*

![Run page with sample data](images/m10-run-page.png)

*Run page: what changed, what each selector would have run, and the real per-class outcome (sample data).*

---

## 1. Signing in

```mermaid
sequenceDiagram
  participant B as Browser
  participant TP as TestPilot
  participant GH as GitHub

  B->>TP: GET /oauth2/authorization/github
  TP-->>B: redirect to GitHub (state + PKCE challenge)
  B->>GH: "Authorize TestPilot?"
  GH-->>B: redirect back with a one-time code
  B->>TP: GET /login/oauth2/code/github?code=…&state=…
  TP->>GH: swap code (+ App secret + PKCE verifier) for a user token
  TP->>GH: GET /user, /user/installations, …/repositories (user token)
  TP->>TP: store "Asha may see bank (viewer), shop (admin)"; forget the token
  TP-->>B: session cookie, redirect to /
```

- **Same GitHub App, no new App.** Login uses the App's own "user authorization". Only the App's **client secret** is new (`GITHUB_APP_CLIENT_SECRET`). Without it, login stays off and the sign-in page says so.
- **Access comes from GitHub, at every login.** Example: Asha can read `demo-org/bank` on GitHub, but not `demo-org/payroll`. Both have TestPilot installed. She sees only `bank`. If someone removes her from `bank` on GitHub, she loses it in TestPilot at her next login (or when her session ends, after 2 hours idle).
- **The person's GitHub token is not kept.** It is used once to read their repository list, then dropped. TestPilot never acts as the person.
- **Fails closed.** If GitHub can't answer "what may this person see?", the login fails ("Sign-in didn't work") instead of showing a dashboard built on unknown access.

### 1.1 How each part is protected (and tested)

| Risk | Defence | Test |
|---|---|---|
| A login link forged by another site | `state` check (Spring Security) | `aForgedStateIsRejected` |
| A stolen one-time code | PKCE: the code is useless without this browser's secret verifier | `signingInCopies…` checks `code_challenge_method=S256` and the verifier |
| Client secret exposed in the browser | The code is swapped server-to-server; the secret never reaches the browser | `signingInCopies…` |
| Seeing another team's repository | Every query starts from `user_repo_access`; others answer **404**, the same as "doesn't exist", so ids can't be probed | `anotherRepositoryLooksExactlyLikeOneThatDoesNotExist` |
| A workflow token used on the dashboard | Two separate security chains: Actions tokens only open the Action endpoints | `theDashboardNeedsAPersonNotAWorkflowToken` |
| Cross-site request forgery | Session cookie is `HttpOnly`, `SameSite=Lax`, `Secure`; state-changing requests (logout) need the CSRF token from the `XSRF-TOKEN` cookie | `loggingOutNeedsTheCsrfTokenAndEndsTheSession` |
| Stale access after GitHub changes | Access is replaced at each login; 2-hour idle sessions | `signingInAgainReplacesOldAccess` |
| A suspended installation | Its repositories disappear from the dashboard | `aSuspendedInstallationHidesItsRepositories` |
| Changing data through the dashboard | No write endpoints; anything else is denied | `nothingCanBeChanged` |

**What the dashboard shows** is only TestPilot's own records: test class names, outcomes, durations, file paths in safety reasons, and commit SHAs. It never stores or shows source code or test logs.

---

## 2. The API (read-only)

| Endpoint | Returns |
|---|---|
| `GET /api/v1/auth/config` (public) | whether login is configured, and the sign-in URL |
| `GET /api/v1/me` | login name and avatar; also sets the CSRF cookie |
| `GET /api/v1/dashboard/repositories` | your repositories: stage (learning / shadow / disabled), full runs recorded, last run |
| `GET /api/v1/dashboard/repositories/{id}?before={runId}` | shadow summary per selector + runs, 50 per page, newest first |
| `GET /api/v1/dashboard/runs/{id}` | one run: decision, change analysis, shadow guesses with missed classes, per-class results |
| `POST /api/v1/auth/logout` | ends the session (needs the CSRF header) |

---

## 3. Setting it up (steps only you can do)

In the GitHub App's settings (the same App as in docs/09, section 3.1):

1. **Callback URL:** `https://<your-dashboard-address>/login/oauth2/code/github`. For local testing: `http://localhost:8081/login/oauth2/code/github`.
2. Click **Generate a new client secret**. Copy it.
3. Leave "Expire user authorization tokens" on (TestPilot drops the token anyway).
4. Add to `.env` next to `docker-compose.yml`:

```bash
GITHUB_APP_CLIENT_SECRET=<the client secret>
```

5. Start the stack and open the dashboard:

```bash
docker compose up --build
```

Then go to `http://localhost:8081` and click **Sign in with GitHub**.

Session cookies are marked `Secure` by default. Browsers accept that on `http://localhost`. For any other plain-HTTP address (not recommended), set `TESTPILOT_SECURE_COOKIES=false`.

---

## 4. Milestone report (M10)

**Completed**
- **GitHub sign-in** with PKCE and state checks; repository access copied from GitHub at login; the person's token dropped; fails closed.
- **Two security chains**: machine credentials (Actions OIDC, webhook HMAC) and people (session + CSRF) can't open each other's doors.
- **Read-only dashboard API** scoped to each person's repositories, with paging.
- **Dashboard pages**: repositories, repository (shadow summary tiles + runs), run details. Status is always shown as icon + word, not colour alone.
- Migration V5; nginx and Vite forward the sign-in paths; Docker Compose takes the client secret.

**Tests**
- Backend 86/86 (was 71): 7 login tests against a fake GitHub (full OAuth flow), 7 dashboard API tests, 1 more system test.
- Frontend 14/14 (was 2): sign-in states, repository list, repository page, run page, router.
- Analyzer 61/61, Action 29/29, research 76/76 (unchanged).
- Pages checked visually in a headless browser with sample data (screenshots above).

**Known issues / not done**
- **Not yet run against real GitHub** (needs the App registration, client secret and callback URL, section 3). The sign-in flow is tested against a local fake that follows GitHub's documented endpoints.
- Access changes on GitHub reach TestPilot only at the next login (at most 2 idle hours later). A webhook-driven refresh (`member`, `installation_repositories` events) could make this faster.
- No admin actions yet (for example turning a repository off): the dashboard is read-only on purpose. Admins are recorded (`ADMIN` role) for later.
- No charts yet: headline numbers and tables only. A trend chart (time share and misses over time) fits once real data exists.

**Overall progress: ~84%.**

**Next milestone (M11), proposed:**
- the ML ranker (calibrated B4 from docs/05) as a third shadow selector, served by the ML service;
- then a first real-repository trial (needs your GitHub App registration) to collect live shadow data for the paper.
