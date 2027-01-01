#!/usr/bin/env python3
"""Execution-based test-impact oracle for the 400 materialized scenarios. Independent of TestPilot's
selection code: it measures, it doesn't predict.

For every scenario it builds the update record with the real Action code (action/testpilot.py,
exactly what TestPilot receives), then runs every test class of the old and the new version under
JaCoCo (datasets/labeler, the tool that labelled TestPilot's training data). A test class is
IMPACTED when:

  C1  its own file was added or changed;
  C2  it executes a line the scenario added or changed (new version's coverage), or removed or
      changed (old version's coverage);
  C3  a changed region has no executable line (a field, a signature) and is not only comments,
      imports or blank lines: every test that executes any line of that file;
  C4  a build file changed (pom.xml): every test (the dependencies of the whole suite changed);
  C6  the new version does not compile (the dataset's delete scenarios remove classes their tests
      still use): the test classes still present in the new tree that, in the OLD version, executed
      a removed or changed line (C2/C3 on the old side) or whose file changed. They are impacted:
      they would fail to compile.
  C5  a file under src/main/resources changed: every test whose own source names that resource
      (its file name, or "db/migration" for migration scripts), and every test that executes a main
      class whose source names it.

C1-C4 are datasets/label.py unchanged (imported, not copied). C5 is added here because JaCoCo can't
see resource reads. Tests of removed test files are not counted (they no longer exist).

    python3 evaluation/scenarios400/oracle.py
Writes work/oracle.jsonl and work/dataset/<project>.jsonl.gz (dataset format, for the offline
feature export).
"""

from __future__ import annotations

import gzip
import importlib.util
import json
import subprocess
import sys
import tempfile
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / "work"


def load(name: str, path: Path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


label = load("tp_label", ROOT / "datasets" / "label.py")
action = load("tp_action", ROOT / "action" / "testpilot.py")


def coverage(repo: Path, shas: list[str]) -> dict[str, dict]:
    lib = label.LABELER / "lib"
    agent = next(lib.glob("org.jacoco.agent-*-runtime.jar"))
    cp = ":".join([str(next(label.LABELER.glob("coverage-labeler-*.jar")))] + [str(j) for j in lib.glob("*.jar") if j != agent])
    with tempfile.TemporaryDirectory(prefix="tp-oracle-") as tmp:
        dirs = []
        for sha in shas:
            d = Path(tmp) / sha
            d.mkdir()
            archive = subprocess.run(["git", "-C", str(repo), "archive", sha], check=True, capture_output=True)
            subprocess.run(["tar", "-x", "-C", str(d)], input=archive.stdout, check=True)
            (d / "src/main/java").mkdir(parents=True, exist_ok=True)
            (d / "src/test/java").mkdir(parents=True, exist_ok=True)
            dirs.append(str(d))
        out = Path(tmp) / "coverage.json"
        subprocess.run(["java", "-Xmx2g",
                        (f"-javaagent:{agent}=output=none,excludes=testpilot.*:org.junit.*:org.opentest4j.*"
                         ":org.apiguardian.*:org.jacoco.*:org.objectweb.*"),
                        "-cp", cp, "testpilot.labeler.CoverageLabeler", str(out), *dirs],
                       check=True, capture_output=True, cwd=tmp)
        versions = json.loads(out.read_text())["versions"]
        sources = {}
        for sha, d in zip(shas, dirs):
            files = {}
            for p in Path(d).rglob("*.java"):
                files[str(p.relative_to(d))] = p.read_text()
            sources[sha] = files
    result = {}
    for sha, v in zip(shas, versions):
        v["sources"] = sources[sha]
        result[sha] = v
    return result


def resource_impact(resources: list[str], new: dict) -> dict[str, list[str]]:
    """C5: tests that name a changed resource, or execute main code that names it."""
    hits: dict[str, list[str]] = defaultdict(list)
    for res in resources:
        needles = {res.rsplit("/", 1)[-1]}
        if "/db/migration/" in res:
            needles.add("db/migration")
        naming_main = {p for p, text in new.get("sources", {}).items()
                       if p.startswith("src/main/java/") and any(n in text for n in needles)}
        for t, v in new.get("tests", {}).items():
            test_src = new["sources"].get("src/test/java/" + t.replace(".", "/") + ".java", "")
            if any(n in test_src for n in needles) or naming_main & set(v.get("covered", {})):
                hits[t].append(res)
    return hits


def main() -> None:
    manifest = json.loads((WORK / "manifest.json").read_text())
    scenarios = {json.loads(l)["scenario_id"]: json.loads(l)
                 for l in (HERE / "input" / "testpilot_400_scenarios.jsonl").read_text().splitlines() if l.strip()}
    by_repo = defaultdict(list)
    for e in manifest["scenarios"]:
        by_repo[e["source_repository"]].append(e)
    (WORK / "dataset").mkdir(parents=True, exist_ok=True)
    out = []
    for source, entries in by_repo.items():
        repo = Path(manifest["projects"][source]["repo"])
        repo = repo if repo.is_absolute() else HERE / repo
        shas = sorted({e["after"] for e in entries} | {e["before"] for e in entries if e["before"]})
        print(f"{source}: {len(shas)} versions under JaCoCo", flush=True)
        cov = coverage(repo, shas)
        empty = {"compiled": True, "tests": {}, "executable": {}, "sources": {}}
        rows = []
        for e in entries:
            s = scenarios[e["scenario_id"]]
            event = {**s["github_push_event"], "before": e["before"] or action.ZERO_SHA, "after": e["after"]}
            record = action.build_record(repo, e["before"], e["after"], repository=f"local-eval/{repo.name}", event=event)
            old = cov[e["before"]] if e["before"] else empty
            new = cov[e["after"]]
            row = {"id": e["scenario_id"], "record": record}
            rule_c6 = False
            if not new.get("compiled"):
                present = {p[len("src/test/java/"):-5].replace("/", ".") for p in new["sources"]
                           if p.startswith("src/test/java/") and p.endswith("Test.java")}
                new = {**new, "compiled": False, "executable": {},
                       "tests": {t: v for t, v in old.get("tests", {}).items() if t in present}}
                rule_c6 = True
            truth = label.ground_truth(row, old, new)
            names = [line.split("\t")[-1] for line in record["git"]["nameStatus"].splitlines() if line.strip()]
            resources = [n for n in names if n.startswith("src/main/resources/")]
            extra = {}
            if resources and not truth["fullSuiteRequired"]:
                extra = resource_impact(resources, new)
                truth["affectedTests"] = sorted(set(truth["affectedTests"]) | set(extra))
            rule = ("C4 build file" if truth["fullSuiteRequired"] else
                    ("C6 old coverage (new version does not compile)" if rule_c6 else "C1-C3 coverage")
                    + (" + C5 resources" if extra else ""))
            o = {"scenario_id": e["scenario_id"], "compiled_before": bool(old.get("compiled")),
                 "compiled_after": not rule_c6 and bool(new.get("compiled")),
                 "compile_error_after": (new.get("error") or "")[:500],
                 "all_tests": truth["allTests"], "failing_after": truth["failingTests"],
                 "impacted": truth["affectedTests"], "full_suite_required": truth["fullSuiteRequired"],
                 "rule": rule, "resource_hits": extra,
                 "tests_before": sorted(old.get("tests", {}))}
            out.append(o)
            rows.append({"id": e["scenario_id"], "project": repo.name, "domain": s["domain"], "changeType": s["operation"],
                         "record": record, "groundTruth": truth})
        with gzip.open(WORK / "dataset" / f"{repo.name}.jsonl.gz", "wt", encoding="utf-8") as f:
            for r in rows:
                f.write(json.dumps(r) + "\n")
    with open(WORK / "oracle.jsonl", "w") as f:
        for o in out:
            f.write(json.dumps(o) + "\n")
    bad = [o["scenario_id"] for o in out if not o["compiled_after"]]
    red = [o["scenario_id"] for o in out if o["compiled_after"] and o["failing_after"]]
    print(f"{len(out)} scenarios; after-version does not compile: {len(bad)}; compiles with failing tests: {len(red)}")
    print("not compiling:", bad)
    print("failing:", [(o["scenario_id"], o["failing_after"]) for o in out if o["scenario_id"] in red][:40])


if __name__ == "__main__":
    main()
