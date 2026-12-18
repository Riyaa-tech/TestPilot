# TestPilot GitHub Action

Two small steps for a repository's own test workflow:

1. **`action/select`** asks TestPilot which tests to run for this commit.
2. **`action/report`** uploads the test results afterwards.

**The safety rule:** if *anything* goes wrong (TestPilot down, slow, misconfigured, a strange answer), all tests run. TestPilot can make CI faster, but it can never make CI skip tests because of an error.

## Example workflow (Maven)

```yaml
name: Tests
on: [push, pull_request]

permissions:
  contents: read
  id-token: write   # lets the job get a GitHub-signed token to prove who it is to TestPilot

jobs:
  test:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: "21", cache: maven }

      - id: testpilot
        uses: riyaa-tech/testpilot/action/select@main
        with:
          server-url: https://testpilot.example.com

      - name: Run tests
        env:
          # Through env, not pasted into the script (avoids script injection).
          TESTPILOT_ARGS: ${{ steps.testpilot.outputs.maven-args }}
        run: mvn -B test $TESTPILOT_ARGS

      - if: always()   # report even when tests fail: failures are the most useful data
        uses: riyaa-tech/testpilot/action/report@main
        with:
          server-url: https://testpilot.example.com
          selection-id: ${{ steps.testpilot.outputs.selection-id }}
          decision: ${{ steps.testpilot.outputs.decision }}
```

Pin `@main` to a tag or commit SHA in real use.

## Outputs of `select`

| Output | Example | Meaning |
|---|---|---|
| `decision` | `FULL` | `FULL`, `EXPANDED` or `SELECTIVE` |
| `maven-args` | *(empty)* or `-Dtest=com.bank.InterestTest,... -Dsurefire.failIfNoSpecifiedTests=false` | add to `mvn test` |
| `tests` | `com.bank.InterestTest,com.bank.AccountTest` | the selected test classes |
| `selection-id` | `42` | pass to `report` |
| `reason` | `learning` | why (`learning`, `shadow`, `unavailable`, `no-token`, ...) |

In this version TestPilot always answers `FULL`. It first collects 20 full runs per repository ("learning"), then runs in "shadow" mode until selection is turned on.

## Security

- **No secrets in your repository.** The job gets a short-lived GitHub OIDC token (audience `testpilot`). TestPilot checks GitHub's signature and reads the repository and run from the token.
- **Test names are checked before they reach the shell.** Only names like `com.bank.InterestTest` (letters, digits, `_`, `.`) are accepted. Anything else means all tests run.
- **The server never parses your XML.** `report` reads the JUnit XML on the runner and sends a small JSON summary: one line per test class with counts and time. No source code or logs are sent.
- Only `https://` server URLs are accepted.

## Requirements

`python3` on the runner (present on GitHub-hosted runners). Without it, `select` answers `FULL` and `report` skips the upload.
