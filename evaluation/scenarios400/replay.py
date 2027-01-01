#!/usr/bin/env python3
"""Replays the 400 materialized scenarios through the running TestPilot, the way GitHub Actions would.

Per scenario, in sequence order per project:
  1. check out the scenario's commit in a clean working copy;
  2. run the real Action script `action/testpilot.py select` with a GitHub push event (the dataset's
     event, with the real before/after SHAs in place of the placeholders);
  3. read TestPilot's stored decision from its database (mode, reason, selected tests with
     confidence/reason/source, analysis time, detected changed classes and dependents);
  4. run the selected tests like the Action does (`mvn clean test` with the selection's -Dtest=...;
     nothing for NONE; everything for FULL), then `testpilot.py report` with the JUnit XML;
  5. run the full suite (`mvn clean test`) for comparison (reused when TestPilot chose FULL).

Each project gets a TestPilot user and project (rows written to the database, as e2e/run_local.py
does, because dashboard sign-in needs GitHub). Results are appended to work/replay.jsonl; a rerun
resumes after the last finished scenario. Needs: docker compose stack up, Java 21, Maven (offline).

    python3 evaluation/scenarios400/replay.py [--url http://localhost:8081] [--only TP-ECOM-01]
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import secrets
import shlex
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / "work"
ACTION = ROOT / "action" / "testpilot.py"
PSQL = ["docker", "compose", "exec", "-T", "postgres", "psql", "-U", "testpilot", "-d", "testpilot",
        "-v", "ON_ERROR_STOP=1", "-Atq", "-F", "\t"]


def sql(query: str, **params: object) -> list[list[str]]:
    cmd = list(PSQL)
    for key, value in params.items():
        cmd += ["-v", f"{key}={value}"]
    out = subprocess.run(cmd, input=query, cwd=ROOT, capture_output=True, text=True, check=True).stdout
    return [line.split("\t") for line in out.splitlines() if line]


def git(repo: Path, *args: str) -> str:
    return subprocess.run(["git", "-C", str(repo), *args], check=True, capture_output=True, text=True).stdout.strip()


def surefire(repo: Path) -> dict[str, dict]:
    out = {}
    for f in sorted((repo / "target" / "surefire-reports").glob("TEST-*.xml")):
        try:
            s = ET.parse(f).getroot()
        except ET.ParseError:
            continue
        out[s.get("name", "")] = {k: int(float(s.get(k) or 0)) for k in ("tests", "failures", "errors", "skipped")} | {
            "time_s": float((s.get("time") or "0").replace(",", ""))}
    return out


def mvn(repo: Path, extra: list[str]) -> dict:
    """`mvn test` (offline) from a clean checkout, target/ deleted first. Wall time includes compiling and the JVM."""
    shutil.rmtree(repo / "target", ignore_errors=True)
    start = time.perf_counter()
    p = subprocess.run(["mvn", "-o", "-B", "-q", "test", *extra], cwd=repo, capture_output=True, text=True, check=False)
    wall = time.perf_counter() - start
    classes = surefire(repo)
    tail = "\n".join(line for line in (p.stdout + p.stderr).splitlines() if "ERROR" in line)[-1500:]
    return {"exit": p.returncode, "wall_s": round(wall, 3), "classes": classes,
            "test_time_s": round(sum(c["time_s"] for c in classes.values()), 3),
            "tests_run": sum(c["tests"] for c in classes.values()),
            "failed": sorted(n for n, c in classes.items() if c["failures"] or c["errors"]),
            "build_error": (tail if p.returncode and not classes else ""), "error_tail": tail}


def create_project(stamp: int, repo_name: str) -> tuple[int, str]:
    owner = int(sql("""insert into users (username, email, github_id, github_login)
                       values (:'u', :'e', :g, :'u') returning id;""",
                    u=f"eval-{stamp}", e=f"eval-{stamp}@example.invalid", g=-stamp)[0][0]) \
        if not sql("select id from users where username = :'u';", u=f"eval-{stamp}") else \
        int(sql("select id from users where username = :'u';", u=f"eval-{stamp}")[0][0])
    token = "tp_" + secrets.token_urlsafe(32)
    pid = int(sql("""insert into projects (owner_id, name, repo_owner, repo_name, default_branch, token_hash, token_hint)
                     values (:o, :'n', 'local-eval', :'r', 'main', :'h', :'t') returning id;""",
                  o=owner, n=f"{repo_name} (400-scenario evaluation)", r=repo_name,
                  h=hashlib.sha256(token.encode()).hexdigest(), t=token[-4:])[0][0])
    return pid, token


def decision(update_id: int) -> dict:
    row = sql("""select s.mode, s.reason, s.total_tests, s.selected_count, s.model_version, s.duration_ms,
                        u.changed_classes::text, u.changed_files::text
                 from selections s join updates u on u.id = s.update_id where s.update_id = :i;""", i=update_id)
    if not row:
        return {}
    mode, reason, total, count, model, ms, classes, files = row[0]
    tests = [{"test_class": t, "confidence": float(c), "reason": r, "source": src}
             for t, c, r, src in sql("""select test_class, confidence, reason, source from selected_tests
                                        where update_id = :i order by id;""", i=update_id)]
    return {"mode": mode, "reason": reason, "total_tests": int(total), "selected_count": int(count),
            "model_version": model, "analysis_ms": int(ms), "changed_classes": json.loads(classes),
            "changed_files": json.loads(files), "selected": tests}


def run_scenario(s: dict, e: dict, repo: Path, project_id: int, token: str, url: str, tmp: Path) -> dict:
    git(repo, "checkout", "-q", "--force", e["after"])
    git(repo, "clean", "-q", "-fdx")
    commit = dict(s["github_push_event"]["commits"][0], id=e["after"])
    event = {**s["github_push_event"], "before": e["before"] or "0" * 40, "after": e["after"],
             "commits": [commit], "head_commit": commit,
             "repository": {**s["github_push_event"]["repository"], "full_name": f"local-eval/{repo.name}"},
             "testpilot_evaluation": {"scenario_id": s["scenario_id"], "placeholder_before": s["github_push_event"]["before"],
                                      "placeholder_after": s["github_push_event"]["after"]}}
    (tmp / "event.json").write_text(json.dumps(event))
    (tmp / "out.txt").write_text("")
    env = {**os.environ, "TESTPILOT_URL": url, "TESTPILOT_TOKEN": token, "TESTPILOT_ALLOW_HTTP": "1",
           "GITHUB_WORKSPACE": str(repo), "GITHUB_SHA": e["after"], "GITHUB_REPOSITORY": f"local-eval/{repo.name}",
           "GITHUB_REF_NAME": "testpilot-eval", "GITHUB_EVENT_PATH": str(tmp / "event.json"),
           "GITHUB_OUTPUT": str(tmp / "out.txt")}
    env.pop("GITHUB_STEP_SUMMARY", None)
    start = time.perf_counter()
    p = subprocess.run([sys.executable, str(ACTION), "select"], env=env, capture_output=True, text=True, check=False)
    select_s = time.perf_counter() - start
    out = dict(line.split("=", 1) for line in (tmp / "out.txt").read_text().splitlines() if "=" in line)
    r = {"scenario_id": s["scenario_id"], "project_id": project_id, "before": e["before"], "after": e["after"],
         "action_exit": p.returncode, "action_log": (p.stdout + p.stderr)[-2000:], "select_wall_s": round(select_s, 3),
         "action_outputs": out}
    uid = out.get("update-id", "")
    r["update_id"] = int(uid) if uid.isdigit() else None
    r["testpilot"] = decision(r["update_id"]) if r["update_id"] else {}
    mode = out.get("mode", "FULL")

    # 4. the tests the Action would run
    if mode == "NONE":
        r["selected_run"] = {"exit": 0, "wall_s": 0.0, "classes": {}, "test_time_s": 0.0, "tests_run": 0,
                             "failed": [], "build_error": "", "skipped": "mode NONE: the Action runs no tests"}
    else:
        r["selected_run"] = mvn(repo, shlex.split(out.get("maven-args", "")) if mode != "FULL" else [])
    if r["update_id"]:
        rep = subprocess.run([sys.executable, str(ACTION), "report"], capture_output=True, text=True, cwd=repo, check=False,
                             env={**env, "TESTPILOT_UPDATE_ID": str(r["update_id"]), "TESTPILOT_MODE": mode,
                                  "TESTPILOT_REPORTS": "target/surefire-reports/TEST-*.xml"})
        r["report_log"] = (rep.stdout + rep.stderr)[-500:]
        r["results_stored"] = int(sql("select count(*) from test_results where update_id = :i;", i=r["update_id"])[0][0])

    # 5. full suite for comparison
    r["full_run"] = r["selected_run"] if mode == "FULL" else mvn(repo, [])
    return r


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--url", default="http://localhost:8081")
    ap.add_argument("--only", help="scenario id prefix, e.g. TP-ECOM-01")
    args = ap.parse_args()
    manifest = json.loads((WORK / "manifest.json").read_text())
    scenarios = {json.loads(l)["scenario_id"]: json.loads(l)
                 for l in (HERE / "input" / "testpilot_400_scenarios.jsonl").read_text().splitlines() if l.strip()}
    results = WORK / "replay.jsonl"
    done = {json.loads(l)["scenario_id"] for l in results.read_text().splitlines()} if results.exists() else set()
    projects_file = WORK / "replay_projects.json"
    projects = json.loads(projects_file.read_text()) if projects_file.exists() else {}
    tmp = WORK / "replay_tmp"
    tmp.mkdir(exist_ok=True)
    stamp = int(time.time())
    for source, info in manifest["projects"].items():
        entries = sorted((e for e in manifest["scenarios"] if e["source_repository"] == source),
                         key=lambda e: e["sequence_number"])
        if args.only and not any(e["scenario_id"].startswith(args.only) for e in entries):
            continue
        src = Path(info["repo"]) if Path(info["repo"]).is_absolute() else HERE / info["repo"]
        run_repo = WORK / "run" / src.name
        if not run_repo.exists():
            subprocess.run(["git", "clone", "-q", "--no-local", str(src), str(run_repo)], check=True)
            git(run_repo, "remote", "remove", "origin")   # no remote: nothing can be pushed
        if source not in projects:
            pid, token = create_project(stamp, src.name)
            projects[source] = {"project_id": pid, "token": token, "repo": src.name}
            projects_file.write_text(json.dumps(projects, indent=1))
        p = projects[source]
        for e in entries:
            if e["scenario_id"] in done or (args.only and not e["scenario_id"].startswith(args.only)):
                continue
            t0 = time.perf_counter()
            try:
                r = run_scenario(scenarios[e["scenario_id"]], e, run_repo, p["project_id"], p["token"], args.url, tmp)
            except Exception as ex:  # noqa: BLE001  recorded per scenario, never silently skipped
                r = {"scenario_id": e["scenario_id"], "harness_error": f"{type(ex).__name__}: {ex}"}
            r["scenario_wall_s"] = round(time.perf_counter() - t0, 3)
            with results.open("a") as f:
                f.write(json.dumps(r) + "\n")
            tp = r.get("testpilot", {})
            print(f"{e['scenario_id']} {r.get('action_outputs', {}).get('mode', '?'):<9} "
                  f"{tp.get('selected_count', '-')}/{tp.get('total_tests', '-')} "
                  f"analysis {tp.get('analysis_ms', '-')} ms {r.get('harness_error', '')}", flush=True)


if __name__ == "__main__":
    main()
