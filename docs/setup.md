# Setup

## 1. Start TestPilot

```bash
cp .env.example .env        # settings; never commit .env
docker compose up --build
```

The dashboard and the API are at http://localhost:8081.

GitHub Actions runs on GitHub's computers, so for real pushes it needs a **public https address**
for TestPilot (for example a server, or a tunnel such as `cloudflared tunnel --url http://localhost:8081`
for a demo). Put that address in `.env` as `TESTPILOT_PUBLIC_URL` and set
`TESTPILOT_SECURE_COOKIES=true`.

## 2. "Sign in with GitHub" (required)

Signing in with GitHub is the only way into the dashboard: TestPilot has no passwords of its own.

1. GitHub → **Settings → Developer settings → OAuth Apps → New OAuth App**.
2. Homepage URL: your TestPilot address, for example `https://testpilot.example.com`.
3. Authorization callback URL: `<address>/login/oauth2/code/github`, for example
   `https://testpilot.example.com/login/oauth2/code/github`.
   (Installing a workflow returns to `<address>/login/oauth2/code/github/install`. GitHub allows this
   because it is a path *below* the callback URL, so the OAuth App needs only this one URL.)
4. Copy the **Client ID**, create a **client secret**, and put both in `.env`:
   ```
   GITHUB_CLIENT_ID=...
   GITHUB_CLIENT_SECRET=...
   ```
5. `docker compose up -d backend` to restart the backend with them.

Without these two values the login page says that sign-in is not configured, and nobody can open
the dashboard (the API the GitHub Action uses still works).

What TestPilot asks GitHub for:

| When | Scopes | Used for |
|---|---|---|
| Sign in | `read:user`, `user:email` | your name and email; listing your repositories when you add a project |
| "Install workflow" (asked only then) | `public_repo`, `workflow` (`GITHUB_INSTALL_SCOPES`) | writing one file, `.github/workflows/testpilot.yml` |

GitHub tokens stay in your session only; the install token is forgotten as soon as the file is
written. For **private** repositories set `GITHUB_INSTALL_SCOPES=repo,workflow` (GitHub has no
smaller scope that can write to private repositories).

## 3. Connect a repository (one click)

1. **Projects → Add project**, and choose the repository from the list (or paste its URL).
2. On the project's **Setup** tab, choose how TestPilot should add the workflow:
   - **Commit directly** to the default branch (fastest), or
   - **Open a pull request** (for protected branches, or to review it first; then merge it).
3. Click **Install workflow**. GitHub asks you once to allow the install scopes; you come back to
   the Setup tab, which shows "Installed" (or "Pull request open") with a link to GitHub.

From the next push on, GitHub Actions sends each push to TestPilot and runs only the selected tests.
There is **no secret to copy and no file to write by hand**.

How it works without a secret: the installed workflow has `permissions: id-token: write`. On each
run, GitHub gives the job a short-lived token signed by GitHub (OpenID Connect) that says which
repository it is running for, with TestPilot's address as the audience. TestPilot checks GitHub's
signature, the issuer, the audience and the expiry, and files the push under the projects for that
repository. Another repository can't pretend to be yours, because it can't get a token signed for
your repository.

The installed file (`TESTPILOT_PUBLIC_URL` is filled in; the Setup tab shows the exact file):

```yaml
name: TestPilot

on:
  push:
  workflow_dispatch:

permissions:
  contents: read
  id-token: write   # proves to TestPilot which repository this job runs for (no secret needed)

jobs:
  tests:
    name: Selected tests
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with:
          fetch-depth: 0   # TestPilot reads git log, diff and blame of the push
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "21"
      - uses: riyaa-tech/testpilot/action@main
        with:
          server-url: "https://testpilot.example.com"
```

> The Action is referenced as `TESTPILOT_ACTION` (default `riyaa-tech/testpilot/action@main`). Until
> this code is merged into `main`, set `TESTPILOT_ACTION=riyaa-tech/testpilot/action@claude/clever-wright-gqw97i`
> in `.env` before installing.

If the repository already has a workflow that runs every test on each push (for example an older
`tests.yml` with `TESTPILOT_TOKEN`), delete it or run it on a schedule as a safety net, so the
tests don't run twice.

### Why a workflow file is still needed

GitHub Actions only runs workflows that are stored as files in the repository; an outside service
can't start test runs in someone's repository any other way. (GitHub's organization-wide "required
workflows" run only on pull requests, not on pushes, and only for organizations.) And TestPilot must
not run other people's code on its own server. So instead of asking users to write the file,
TestPilot writes it for them with one click, and the file needs no secrets.

### Manual setup (optional)

You can also call the Action from your own workflow. Either add `permissions: id-token: write` and
set only `server-url`, or use a **project token**: **Setup → Create a new token**, copy it with the
copy button, store it as the Actions secret `TESTPILOT_TOKEN`, and pass `token: ${{ secrets.TESTPILOT_TOKEN }}`.
The Action's inputs and outputs are listed in `action/action.yml`. With `run-tests: false` it only
outputs the selection (`maven-args`, `gradle-args`, `tests`, `mode`) so you can run the tests in
your own step.

## 4. Live demo with examples/demo-shop

1. Create a new GitHub repository (for example `demo-shop`) and push the contents of
   `examples/demo-shop` to it.
2. Do step 3 above for it.
3. Open the repository in VS Code, change a line, commit, push. In GitHub's **Actions** tab, the run
   shows TestPilot's choice in its summary and runs only those tests. In the dashboard, the new
   update appears straight away (WebSocket).

Good changes to show:

| Change | Expected |
|---|---|
| `TaxRules.taxOn` | `TaxRulesTest`, `PriceCalculatorTest`, `CheckoutServiceTest` |
| `InventoryService.reserve` | `InventoryServiceTest`, `CheckoutServiceTest` |
| `Money.format` | `MoneyTest` |
| A comment, or `README.md` | no tests |
| `pom.xml` | all 5 test classes |

## 5. Check everything locally

```bash
python3 e2e/run_local.py                       # or: --owner YOUR_GITHUB_LOGIN
```

This uses a real git repository and real `mvn test` against the running TestPilot (no GitHub
needed, nothing is sent to GitHub). Because dashboard sign-in needs GitHub, the script creates its
user and project directly in the database. With `--owner`, the project is added to your own
TestPilot user (sign in with GitHub once first), so you can look at the results in the dashboard.
