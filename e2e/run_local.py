"""End-to-end check of the whole system on this machine, with real git and real Maven.

What it does (no fake GitHub; nothing is sent to GitHub):
  1. Creates a user and a project in TestPilot's database. (Dashboard sign-in is only with GitHub,
     which a script can't do, so the script writes these two rows itself.)
  2. Copies examples/demo-shop into a new, real git repository in a temporary folder.
  3. For each scenario, makes a real commit, then runs the real Action script
     (action/testpilot.py select) exactly as GitHub Actions would, with the push's before/after SHAs.
  4. Runs `mvn test` with only the selected tests, checks that only those ran, and sends the
     JUnit results back (action/testpilot.py report).
  5. Reads the stored history back from the database and checks it.
  6. Inside GitHub Actions with `permissions: id-token: write` (CI), it also authenticates one update
     with a real GitHub OIDC token instead of the project token, the way the installed workflow does.

Needs: TestPilot running (docker compose up), git, Java 21 and Maven.
    python3 e2e/run_local.py [--url http://localhost:8081] [--owner YOUR_GITHUB_LOGIN]

With --owner, the project belongs to your TestPilot user (sign in with GitHub once first), so you can
look at the results in the dashboard.
"""

import argparse
import hashlib
import json
import os
import secrets
import shlex
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ACTION = ROOT / "action" / "testpilot.py"
DEMO = ROOT / "examples" / "demo-shop"
PKG = "src/main/java/com/demoshop"

# (name, file to change, (old text, new text), tests that must be selected, expected modes)
SCENARIOS = [
    ("Change tax calculation", f"{PKG}/service/TaxRules.java",
     ("return amountCents * rateBasisPoints / 10_000;", "return Math.round(amountCents * rateBasisPoints / 10_000.0);"),
     {"TaxRulesTest", "PriceCalculatorTest", "CheckoutServiceTest"}, {"SELECTIVE", "EXPANDED"}),
    ("Change stock reservation", f"{PKG}/service/InventoryService.java",
     ("if (quantity <= 0 || have < quantity) {", "if (quantity < 1 || have < quantity) {"),
     {"InventoryServiceTest", "CheckoutServiceTest"}, {"SELECTIVE", "EXPANDED"}),
    ("Change money formatting", f"{PKG}/util/Money.java",
     ('return String.format("%d.%02d", cents / 100, Math.abs(cents % 100));',
      'return String.format("%d.%02d", cents / 100, Math.abs(cents) % 100);'),
     {"MoneyTest"}, {"SELECTIVE", "EXPANDED"}),
    ("Edit README only", "README.md", ("A small Java project", "A small Java example project"), set(), {"NONE"}),
    ("Change the build file", "pom.xml", ("<version>3.5.4</version>", "<version>3.5.4</version><!-- pinned -->"),
     set(), {"FULL"}),
]


PSQL = "docker compose exec -T postgres psql -U testpilot -d testpilot -v ON_ERROR_STOP=1 -Atq -F |"


def sql(query: str, **params: object) -> list[list[str]]:
    """Runs SQL in TestPilot's database; values are passed as psql variables (:'name'), never pasted in."""
    cmd = shlex.split(os.environ.get("TESTPILOT_PSQL", PSQL))
    for key, value in params.items():
        cmd += ["-v", f"{key}={value}"]
    out = subprocess.run(cmd, input=query, cwd=ROOT, capture_output=True, text=True, check=True).stdout
    return [line.split("|") for line in out.splitlines() if line]


def create_project(owner_id: int, repository: str) -> tuple[int, str]:
    token = "tp_" + secrets.token_urlsafe(32)
    repo_owner, repo_name = repository.split("/")
    rows = sql("""insert into projects (owner_id, name, repo_owner, repo_name, default_branch, token_hash, token_hint)
                  values (:owner, :'name', :'ro', :'rn', 'main', :'hash', :'hint') returning id;""",
               owner=owner_id, name=f"{repo_name} (e2e)", ro=repo_owner, rn=repo_name,
               hash=hashlib.sha256(token.encode()).hexdigest(), hint=token[-4:])
    return int(rows[0][0]), token


def git(repo: Path, *args: str) -> str:
    return subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True, text=True).stdout.strip()


def check(condition: bool, message: str, failures: list[str]) -> None:
    print(("  PASS  " if condition else "  FAIL  ") + message)
    if not condition:
        failures.append(message)


def oidc_check(repo: Path, work: Path, owner_id: int, base_url: str, failures: list[str]) -> None:
    """Inside GitHub Actions (id-token: write): one update authenticated by a real GitHub OIDC token."""
    repository = os.environ.get("GITHUB_REPOSITORY", "")
    print("\n5. GitHub OIDC (no project token)")
    if not (os.environ.get("ACTIONS_ID_TOKEN_REQUEST_URL") and repository):
        print("        skipped: runs only inside GitHub Actions with 'permissions: id-token: write'")
        return
    project_id, _ = create_project(owner_id, repository)
    before = git(repo, "rev-parse", "HEAD")
    money = repo / "src/main/java/com/demoshop/util/Money.java"
    money.write_text(money.read_text().replace("cents / 100,", "cents / 100L,", 1))
    git(repo, "commit", "-qam", "Change money formatting (OIDC)")
    after = git(repo, "rev-parse", "HEAD")
    event = work / "event.json"
    event.write_text(json.dumps({"before": before, "after": after, "repository": {"full_name": repository}}))
    outputs = work / "outputs.txt"
    outputs.write_text("")
    env = {k: v for k, v in os.environ.items() if k != "TESTPILOT_TOKEN"}
    env.update(TESTPILOT_URL=base_url, TESTPILOT_ALLOW_HTTP="1", GITHUB_WORKSPACE=str(repo), GITHUB_SHA=after,
               GITHUB_REPOSITORY=repository, GITHUB_REF_NAME="main", GITHUB_EVENT_PATH=str(event),
               GITHUB_OUTPUT=str(outputs))
    subprocess.run([sys.executable, str(ACTION), "select"], env=env, check=True)
    out = dict(line.split("=", 1) for line in outputs.read_text().splitlines() if "=" in line)
    print(f"        mode={out.get('mode')} tests={out.get('tests') or '-'}")
    check(out.get("mode") in ("SELECTIVE", "EXPANDED") and "MoneyTest" in out.get("tests", ""),
          "a real GitHub OIDC token was accepted and MoneyTest selected", failures)
    stored = sql("select count(*) from updates where project_id = :p and after_sha = :'sha';", p=project_id, sha=after)
    check(stored == [["1"]], f"the update is stored for the {repository} project", failures)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://localhost:8081")
    parser.add_argument("--owner", help="your GitHub login: the project is added to your TestPilot user")
    args = parser.parse_args()
    failures: list[str] = []

    print("1. User and project (in the database)")
    stamp = int(time.time())
    if args.owner:
        found = sql("select id from users where lower(github_login) = lower(:'login');", login=args.owner)
        check(bool(found), f"TestPilot user for GitHub account {args.owner} exists", failures)
        if not found:
            print("        Sign in to the dashboard with GitHub once, then run this again.")
            return 1
        owner_id = int(found[0][0])
    else:   # a local user that can't sign in (negative GitHub id: no real account has one)
        owner_id = int(sql("""insert into users (username, email, github_id, github_login)
                              values (:'u', :'e', :g, :'u') returning id;""",
                           u=f"e2e-{stamp}", e=f"e2e-{stamp}@example.invalid", g=-stamp)[0][0])
    repository = f"local-e2e/demo-shop-{stamp}"   # not a real GitHub repository: nothing is fetched from GitHub
    project_id, token = create_project(owner_id, repository)
    check(project_id > 0, f"project {repository} created with a project token", failures)
    base_url = args.url.rstrip("/")

    work = Path(tempfile.mkdtemp(prefix="testpilot-e2e-"))
    repo = work / "demo-shop"
    shutil.copytree(DEMO, repo, ignore=shutil.ignore_patterns("target"))
    git(repo, "init", "-q", "-b", "main")
    git(repo, "config", "user.name", "E2E Developer")
    git(repo, "config", "user.email", "e2e@example.com")
    git(repo, "add", "-A")
    git(repo, "commit", "-qm", "Initial demo shop")
    print(f"\n2. Real git repository: {repo}")

    for i, (title, path, (old, new), must, modes) in enumerate(SCENARIOS, 1):
        print(f"\n3.{i} {title}")
        before = git(repo, "rev-parse", "HEAD")
        file = repo / path
        text = file.read_text()
        assert old in text, f"scenario text not found in {path}"
        file.write_text(text.replace(old, new, 1))
        git(repo, "commit", "-qam", title)
        after = git(repo, "rev-parse", "HEAD")

        event = work / "event.json"
        event.write_text(json.dumps({"ref": "refs/heads/main", "before": before, "after": after,
                                     "repository": {"full_name": repository}}))
        outputs = work / "outputs.txt"
        outputs.write_text("")
        env = {**os.environ, "TESTPILOT_URL": base_url, "TESTPILOT_TOKEN": token, "TESTPILOT_ALLOW_HTTP": "1",
               "GITHUB_WORKSPACE": str(repo), "GITHUB_SHA": after, "GITHUB_REPOSITORY": repository,
               "GITHUB_REF_NAME": "main", "GITHUB_EVENT_PATH": str(event), "GITHUB_OUTPUT": str(outputs)}
        subprocess.run([sys.executable, str(ACTION), "select"], env=env, check=True)
        out = dict(line.split("=", 1) for line in outputs.read_text().splitlines() if "=" in line)
        mode, selected = out.get("mode"), {t.rsplit(".", 1)[-1] for t in out.get("tests", "").split(",") if t}
        print(f"        mode={mode} selected={sorted(selected) or '-'}")
        check(mode in modes, f"mode is {' or '.join(sorted(modes))}", failures)
        check(must <= selected, f"selection includes {sorted(must) or 'nothing required'}", failures)

        if mode == "NONE":
            continue
        reports = repo / "target" / "surefire-reports"
        shutil.rmtree(reports, ignore_errors=True)
        cmd = ["mvn", "-B", "-q", "test", *out.get("maven-args", "").split()]
        result = subprocess.run(cmd, cwd=repo, capture_output=True, text=True, check=False)
        ran = {p.name[len("TEST-"):-len(".xml")].rsplit(".", 1)[-1] for p in reports.glob("TEST-*.xml")}
        check(result.returncode == 0, "mvn test passed", failures)
        if mode == "FULL":
            check(len(ran) == 5, f"all 5 test classes ran ({len(ran)})", failures)
        else:
            check(ran == selected, f"only the selected tests ran ({sorted(ran)})", failures)
        env.update(TESTPILOT_UPDATE_ID=out["update-id"], TESTPILOT_MODE=mode,
                   TESTPILOT_REPORTS=str(reports / "TEST-*.xml"))
        report = subprocess.run([sys.executable, str(ACTION), "report"], env=env, check=False)
        check(report.returncode == 0, "results sent to TestPilot", failures)

    print("\n4. History in TestPilot")
    rows = sql("""select u.id, u.message, s.mode, s.selected_count, s.total_tests, s.model_version,
                         jsonb_array_length(u.blame),
                         (select count(*) from selected_tests t where t.update_id = u.id
                            and (t.confidence < 0 or t.confidence > 1 or t.reason = '')),
                         (select coalesce(sum(r.tests), -1) from test_results r where r.update_id = u.id),
                         (select coalesce(sum(r.failures + r.errors), 0) from test_results r where r.update_id = u.id)
                  from updates u join selections s on s.update_id = u.id
                  where u.project_id = :p order by u.id;""", p=project_id)
    check(len(rows) == len(SCENARIOS), f"{len(SCENARIOS)} updates stored", failures)
    by_message = {r[1]: r for r in rows}
    tax = by_message.get(SCENARIOS[0][0])
    if rows:
        check(rows[-1][2] == "FULL", "newest update is the build-file change", failures)
    check(tax is not None and int(tax[8]) > 0 and int(tax[9]) == 0, "test results stored for the tax change",
          failures)
    check(tax is not None and int(tax[6]) > 0, "git blame of the changed lines stored", failures)
    check(tax is not None and tax[5] not in ("none", "unknown"),
          f"the ML model scored the tests (model {tax and tax[5]})", failures)
    check(all(int(r[7]) == 0 for r in rows), "every selected test has a reason and a confidence", failures)
    for r in rows:
        print(f"        {r[1]:<28} {r[2]:<9} {r[3]}/{r[4]} tests")

    oidc_check(repo, work, owner_id, base_url, failures)

    shutil.rmtree(work, ignore_errors=True)
    if args.owner:
        print(f"\nSign in to {base_url} as {args.owner} to see project {repository} in the dashboard.")
    print(f"\n{'ALL CHECKS PASSED' if not failures else f'{len(failures)} CHECK(S) FAILED'}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
