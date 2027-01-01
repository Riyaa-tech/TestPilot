# TestPilot

TestPilot makes GitHub Actions run **only the tests that a code change can affect**, instead of the
whole test suite, for Java projects built with Maven or Gradle.

**Example.** In a shop project with 5 test classes, you change one line in `TaxRules.taxOn()` and
push. Before the tests run, the workflow sends TestPilot the update (git log, diff and blame).
TestPilot works out that `TaxRulesTest`, `PriceCalculatorTest` and `CheckoutServiceTest` use that
code, and GitHub Actions runs only those 3 test classes. If you change only the README, no tests
run. If you change `pom.xml`, every test runs.

> **Status: a final-year project, not a proven safety tool.** The ML model was trained and evaluated
> on a **synthetic** dataset (see [Evaluation](docs/evaluation.md)). On that data, the selection
> policy ran every affected test for 99.3% of updates; for 0.7% (3 of 408) it missed at least one.
> Nothing here proves it is safe on real projects. For important branches, also run the full suite
> regularly (for example nightly).

## How it works

```
 VS Code ──git push──▶ GitHub ──▶ GitHub Actions workflow
                                    │ 1. action/testpilot.py builds the update record:
                                    │    git log, git diff, git blame, Java sources
                                    ▼
                         TestPilot backend (Spring Boot)        ML service (Python)
                           2. parse git output                  ┌─────────────────┐
                           3. JavaParser: dependency graph       │ gradient-boosted│
                           4. 16 features per test class ──────▶│ trees: P(test is│
                           5. selection policy ◀──── scores ─────│ affected)       │
                           6. store update + selection          └─────────────────┘
                              (PostgreSQL), notify dashboard (WebSocket)
                                    │
                                    ▼ 7. selected tests
                         GitHub Actions: mvn test -Dtest=A,B,C
                                    │ 8. JUnit results back to TestPilot
                                    ▼
                         Dashboard (React): projects, source, tests, history
```

The **selection policy** (in `analyzer/.../select/TestSelector.java`):

| Situation | What runs | Mode |
|---|---|---|
| Only comments, imports, docs or other non-code files changed | nothing | `NONE` |
| Build file (`pom.xml`, `build.gradle`) or a resource under `src/` changed, code can't be parsed, or no test reaches a changed class | every test (last resort) | `FULL` |
| Normal code change | tests with model confidence ≥ 0.5, plus changed test files | `SELECTIVE` |
| The model is unsure (score 0.05–0.5) about a test that reaches changed code, or a changed class has no confident test | the above, plus those tests from dependency analysis | `EXPANDED` |
| The ML service is down | every test that reaches changed code (dependency analysis only) | `EXPANDED` |
| TestPilot can't be reached at all | every test (the Action falls back by itself) | `FULL` |

Each selected test gets a **reason** ("Calls TaxRules.taxOn, which changed.") and a **confidence**
(the model's score, 0–100%). Details: [docs/architecture.md](docs/architecture.md).

## What is in this repository

| Folder | What it is | Stack |
|---|---|---|
| `analyzer/` | Reads git output, builds the dependency graph, computes features, selects tests | Java 21, JavaParser |
| `backend/` | Accounts, GitHub sign-in, projects, the API the Action calls, history, WebSocket | Spring Boot 4, PostgreSQL, Flyway |
| `ml/` | Model training and the scoring service | Python, scikit-learn, FastAPI |
| `frontend/` | The dashboard | React, TypeScript, Bootstrap, Vite |
| `action/` | The GitHub Action (one Python file, no dependencies) | Python 3 standard library |
| `datasets/` | Generator and labeller for the 408 synthetic update records | Python, git, JaCoCo |
| `examples/demo-shop/` | A small Java project for the live demo | Maven, JUnit |
| `e2e/` | End-to-end check: real git, real Maven, the real Action script and backend | Python |

## Run it on your computer

Needs Docker. From the repository root:

```bash
docker compose up --build
```

Open http://localhost:8081 and **Sign in with GitHub** (the only way in; set up the GitHub OAuth
App first, see [docs/setup.md](docs/setup.md)). Then **Add project**, pick one of your repositories,
and on its **Setup** tab click **Install workflow**: TestPilot adds the workflow file to the
repository for you, and it needs no secrets.

To try the whole flow without GitHub (real git repository in a temporary folder, real `mvn test`),
with Java 21 and Maven installed:

```bash
python3 e2e/run_local.py
```

It makes 5 real commits to a copy of `examples/demo-shop`, runs the Action script for each, runs only
the selected tests, and checks the results in TestPilot. Add `--owner YOUR_GITHUB_LOGIN` to put the
project under your own account and see it in the dashboard.

## Development

```bash
mvn verify                                   # analyzer + backend tests (backend needs Docker)
cd frontend && npm ci && npm test && npm run build
pip install -r ml/requirements-dev.txt && pytest ml/tests action/tests
```

CI (`.github/workflows/ci.yml`) runs all of these and then the end-to-end check on Docker Compose.

## Choices and limits

- **Java only** (Maven or Gradle projects). The analysis uses JavaParser; Tree-sitter was not needed.
- **Class-level selection**: TestPilot picks test classes, not single test methods.
- **Static analysis only**: code reached through reflection, dependency injection by name, or
  configuration files is invisible to it. That is one reason the policy runs the full suite when
  resources change.
- **JaCoCo** is used to measure the ground truth of the dataset, not at run time.
- **MongoDB, Kubernetes and GitHub webhooks are not used**: PostgreSQL holds everything; one Docker
  Compose file runs the system; the GitHub Action sends the update itself, before the tests run,
  which a webhook can't do.
- **GitHub access tokens are never stored**: they stay in the user's session only; the token for
  installing a workflow is forgotten right after the file is written.
- **One workflow file per repository is still needed**: GitHub Actions only runs workflows stored in
  the repository. TestPilot writes that file itself (one click, commit or pull request), and it
  authenticates with GitHub's OIDC token, so there is no secret to set up.
