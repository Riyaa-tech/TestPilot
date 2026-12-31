"""End-to-end check of the whole system on this machine, with real git and real Maven.

What it does (no fake GitHub; nothing is sent to GitHub):
  1. Creates a TestPilot account and a project through the same API the dashboard uses.
  2. Copies examples/demo-shop into a new, real git repository in a temporary folder.
  3. For each scenario, makes a real commit, then runs the real Action script
     (action/testpilot.py select) exactly as GitHub Actions would, with the push's before/after SHAs.
  4. Runs `mvn test` with only the selected tests, checks that only those ran, and sends the
     JUnit results back (action/testpilot.py report).
  5. Reads the update history back from the API and checks it.

Needs: TestPilot running (docker compose up), git, Java 21 and Maven.
    python3 e2e/run_local.py [--url http://localhost:8081]
"""

import argparse
import http.cookiejar
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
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


class Client:
    def __init__(self, url: str):
        self.url = url.rstrip("/")
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def call(self, method: str, path: str, body=None):
        headers = {"Accept": "application/json"}
        if body is not None:
            headers["Content-Type"] = "application/json"
        xsrf = next((c.value for c in self.jar if c.name == "XSRF-TOKEN"), None)
        if xsrf:
            headers["X-XSRF-TOKEN"] = xsrf
        req = urllib.request.Request(self.url + path, method=method, headers=headers,
                                     data=None if body is None else json.dumps(body).encode())
        try:
            with self.opener.open(req, timeout=60) as r:
                text = r.read().decode()
                return r.status, json.loads(text) if text else None
        except urllib.error.HTTPError as e:
            text = e.read().decode()
            return e.code, json.loads(text) if text.startswith("{") else text


def git(repo: Path, *args: str) -> str:
    return subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True, text=True).stdout.strip()


def check(condition: bool, message: str, failures: list[str]) -> None:
    print(("  PASS  " if condition else "  FAIL  ") + message)
    if not condition:
        failures.append(message)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://localhost:8081")
    args = parser.parse_args()
    failures: list[str] = []
    client = Client(args.url)

    print("1. Account and project")
    client.call("GET", "/api/auth/options")          # gets the CSRF cookie
    name = f"e2e{int(time.time())}"
    status, _ = client.call("POST", "/api/auth/register",
                            {"username": name, "email": f"{name}@example.com", "password": "e2e-password-123"})
    check(200 <= status < 300, f"register user {name} (HTTP {status})", failures)
    repository = f"local-e2e/{name}-demo-shop"   # not a real GitHub repository: nothing is fetched from GitHub
    status, project = client.call("POST", "/api/projects", {"name": "Demo shop (local e2e)",
                                                             "repositoryUrl": f"https://github.com/{repository}"})
    check(200 <= status < 300 and str(project.get("token", "")).startswith("tp_"), "create project, token shown once",
          failures)
    if failures:
        return 1
    token = project["token"]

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
        env = {**os.environ, "TESTPILOT_URL": args.url, "TESTPILOT_TOKEN": token, "TESTPILOT_ALLOW_HTTP": "1",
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
    status, updates = client.call("GET", f"/api/projects/{project['id']}/updates")
    check(status == 200 and len(updates) == len(SCENARIOS), f"{len(SCENARIOS)} updates stored", failures)
    if status == 200 and updates:
        newest = updates[0]
        check(newest["selection"]["mode"] == "FULL", "newest update is the build-file change", failures)
        tax = next((u for u in updates if u["message"] == SCENARIOS[0][0]), None)
        check(tax is not None and tax["results"] is not None and tax["results"]["failed"] == 0,
              "test results stored for the tax change", failures)
        check(tax is not None and any(b["path"].endswith("TaxRules.java") for b in tax["blame"]),
              "git blame of the changed lines stored", failures)
        check(tax is not None and tax["selection"]["modelVersion"] not in ("none", "unknown"),
              f"the ML model scored the tests (model {tax and tax['selection']['modelVersion']})", failures)
        check(tax is not None and all(0 <= t["confidence"] <= 1 and t["reason"] for t in tax["selection"]["tests"]),
              "every selected test has a reason and a confidence", failures)
        for u in reversed(updates):
            s = u["selection"]
            print(f"        {u['message']:<28} {s['mode']:<9} {s['selectedCount']}/{s['totalTests']} tests")

    shutil.rmtree(work, ignore_errors=True)
    print(f"\n{'ALL CHECKS PASSED' if not failures else f'{len(failures)} CHECK(S) FAILED'}")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
