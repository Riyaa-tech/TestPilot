# Setup

## 1. Start TestPilot

```bash
cp .env.example .env        # optional settings; never commit .env
docker compose up --build
```

The dashboard and the API are at http://localhost:8081.

GitHub Actions runs on GitHub's computers, so for real pushes it needs a **public https address**
for TestPilot (for example a server, or a tunnel such as `cloudflared tunnel --url http://localhost:8081`
for a demo). Put that address in `.env` as `TESTPILOT_PUBLIC_URL` and set
`TESTPILOT_SECURE_COOKIES=true`.

## 2. "Sign in with GitHub" (optional)

Username + email + password accounts work without this.

1. GitHub → **Settings → Developer settings → OAuth Apps → New OAuth App**.
2. Homepage URL: your TestPilot address, for example `http://localhost:8081`.
3. Authorization callback URL: `<address>/login/oauth2/code/github`, for example
   `http://localhost:8081/login/oauth2/code/github`.
4. Copy the **Client ID**, create a **client secret**, and put both in `.env`:
   ```
   GITHUB_CLIENT_ID=...
   GITHUB_CLIENT_SECRET=...
   ```
5. `docker compose up -d backend` to restart the backend with them.

Signed-in users can also connect GitHub to an existing account (**Settings → Connect GitHub**). To
view the code of **private** repositories, add `repo` to `GITHUB_SCOPES` (GitHub offers no read-only
scope for private repositories). The GitHub token stays in the user's session and is never stored.

## 3. Connect a repository

1. In TestPilot: **Projects → Add project**, with the GitHub repository URL. Copy the token (shown
   once).
2. In the GitHub repository: **Settings → Secrets and variables → Actions**:
   - secret `TESTPILOT_TOKEN` = the token,
   - variable `TESTPILOT_URL` = TestPilot's public https address.
3. Add `.github/workflows/tests.yml` (the project's **Setup** tab shows it):

```yaml
name: Tests
on:
  push:
  workflow_dispatch:
permissions:
  contents: read
jobs:
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with:
          fetch-depth: 0          # TestPilot needs the history for git log, diff and blame
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "21"
      - uses: riyaa-tech/testpilot/action@main
        with:
          server-url: ${{ vars.TESTPILOT_URL }}
          token: ${{ secrets.TESTPILOT_TOKEN }}
```

> Until this code is merged into `main`, use `riyaa-tech/testpilot/action@claude/clever-wright-gqw97i`.

The Action's inputs and outputs are listed in `action/action.yml`. With `run-tests: false` it only
outputs the selection (`maven-args`, `gradle-args`, `tests`, `mode`) so you can run the tests in
your own step.

## 4. Live demo with examples/demo-shop

1. Create a new GitHub repository (for example `demo-shop`) and push the contents of
   `examples/demo-shop` to it, including `.github/workflows/tests.yml`.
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
python3 e2e/run_local.py
```

This uses a real git repository and real `mvn test` against the running TestPilot (no GitHub
needed, nothing is sent to GitHub).
