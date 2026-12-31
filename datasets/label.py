#!/usr/bin/env python3
"""Adds measured ground truth to the generated update records (run after generate.py).

For every version of every project it compiles the code and runs each test class under JaCoCo
(labeler/, built with `mvn -q -f datasets/labeler/pom.xml package`). Then, for each update:

  affected test  =  a test class that executes a line the update changed:
                    an added or changed line, in the new version's coverage, or
                    a removed or changed line, in the old version's coverage
                 or a test class whose own file was added or changed.

A changed region with no executable line (a field, a method signature, a constant) counts for every
test that executes any line of that file, unless the region is only comments, imports or blank lines.
A change to a build file (pom.xml, build.gradle, ...) needs the full suite.

    python datasets/label.py               # rewrites datasets/data/<project>.jsonl.gz with "groundTruth"
"""

from __future__ import annotations

import argparse
import gzip
import json
import re
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent
LABELER = ROOT / "labeler" / "target"
BUILD_NAMES = {"pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts",
               "gradle.properties"}
HUNK = re.compile(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@")
# Lines that change no behaviour: blank, comments, imports, package.
NO_BEHAVIOUR = re.compile(r"^\s*(//.*|/\*.*|\*.*|\*/.*|import\s.*|package\s.*)?$")


def parse_diff(diff: str) -> list[dict]:
    """Per file: old path, new path, hunks (old lines, new lines, removed text, added text)."""
    files: list[dict] = []
    cur = None
    for line in diff.splitlines():
        if line.startswith("diff --git "):
            cur = {"old": None, "new": None, "hunks": []}
            files.append(cur)
        elif cur is None:
            continue
        elif line.startswith("--- "):
            cur["old"] = None if line[4:] == "/dev/null" else line[6:]
        elif line.startswith("+++ "):
            cur["new"] = None if line[4:] == "/dev/null" else line[6:]
        elif line.startswith("@@"):
            m = HUNK.match(line)
            if m:
                os_, oc, ns, nc = int(m[1]), int(m[2] or 1), int(m[3]), int(m[4] or 1)
                cur["hunks"].append({"old": list(range(os_, os_ + oc)), "new": list(range(ns, ns + nc)),
                                     "removed": [], "added": []})
        elif cur["hunks"] and line[:1] in "+-":
            cur["hunks"][-1]["removed" if line[0] == "-" else "added"].append(line[1:])
    return files


def class_of(path: str) -> str | None:
    if path and path.startswith("src/test/java/") and path.endswith(".java"):
        return path[len("src/test/java/"):-5].replace("/", ".")
    return None


def ground_truth(row: dict, old: dict, new: dict) -> dict:
    record = row["record"]
    all_tests = sorted(new.get("tests", {}))
    truth = {"compiled": bool(new.get("compiled")) and bool(old.get("compiled")), "allTests": all_tests,
             "failingTests": sorted(t for t, v in new.get("tests", {}).items() if not v["passed"])}
    names = [line.split("\t")[-1] for line in record["git"]["nameStatus"].splitlines() if line.strip()]
    if any(n.split("/")[-1] in BUILD_NAMES for n in names):
        return {**truth, "fullSuiteRequired": True, "affectedTests": all_tests,
                "reason": "build file changed"}
    affected: set[str] = set()
    for f in parse_diff(record["git"]["diff"]):
        test_class = class_of(f["new"])
        if test_class:
            if test_class in new.get("tests", {}):
                affected.add(test_class)
            continue
        paths = [p for p in (f["old"], f["new"]) if p]
        if not any(p.startswith("src/main/java/") and p.endswith(".java") for p in paths):
            continue
        for h in f["hunks"]:
            hit = False
            for side, version, path in (("new", new, f["new"]), ("old", old, f["old"])):
                if not path:
                    continue
                lines = set(h[side]) & set(version.get("executable", {}).get(path, []))
                if lines:
                    hit = True
                    for t, v in version.get("tests", {}).items():
                        if t in new.get("tests", {}) and lines & set(v["covered"].get(path, [])):
                            affected.add(t)
            text = h["removed"] + h["added"]
            if not hit and not all(NO_BEHAVIOUR.match(x) for x in text):
                for side, version, path in (("new", new, f["new"]), ("old", old, f["old"])):
                    if path:
                        for t, v in version.get("tests", {}).items():
                            if t in new.get("tests", {}) and v["covered"].get(path):
                                affected.add(t)
    return {**truth, "fullSuiteRequired": False, "affectedTests": sorted(affected), "reason": "coverage"}


def label_project(path: Path, work: Path) -> tuple[int, int]:
    with gzip.open(path, "rt", encoding="utf-8") as f:
        rows = [json.loads(line) for line in f]
    repo = work / rows[0]["project"]
    shas = [rows[0]["record"]["before"]] + [r["record"]["after"] for r in rows]
    with tempfile.TemporaryDirectory(prefix="tp-versions-") as tmp:
        dirs = []
        for i, sha in enumerate(shas):
            d = Path(tmp) / f"{i:03d}_{sha[:12]}"
            d.mkdir()
            archive = subprocess.run(["git", "-C", str(repo), "archive", sha], check=True, capture_output=True)
            subprocess.run(["tar", "-x", "-C", str(d)], input=archive.stdout, check=True)
            dirs.append(str(d))
        out = Path(tmp) / "coverage.json"
        lib = LABELER / "lib"
        agent = next(lib.glob("org.jacoco.agent-*-runtime.jar"))
        cp = ":".join([str(next(LABELER.glob("coverage-labeler-*.jar")))] +
                      [str(j) for j in lib.glob("*.jar") if j != agent])
        subprocess.run(["java", "-Xmx1g",
                        (f"-javaagent:{agent}=output=none,excludes=testpilot.*:org.junit.*:org.opentest4j.*"
                         ":org.apiguardian.*:org.jacoco.*:org.objectweb.*"),
                        "-cp", cp, "testpilot.labeler.CoverageLabeler", str(out), *dirs],
                       check=True, capture_output=True)
        versions = json.loads(out.read_text())["versions"]
    by_sha = dict(zip(shas, versions))
    broken = 0
    for row in rows:
        old, new = by_sha[row["record"]["before"]], by_sha[row["record"]["after"]]
        row["groundTruth"] = ground_truth(row, old, new)
        broken += not row["groundTruth"]["compiled"]
    with gzip.open(path, "wt", encoding="utf-8") as f:
        for row in rows:
            f.write(json.dumps(row, sort_keys=True) + "\n")
    return len(rows), broken


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--data", type=Path, default=ROOT / "data")
    ap.add_argument("--work", type=Path, default=ROOT / "work")
    ap.add_argument("--only", nargs="*")
    args = ap.parse_args()
    for path in sorted(args.data.glob("*.jsonl.gz")):
        name = path.name.removesuffix(".jsonl.gz")
        if args.only and name not in args.only:
            continue
        n, broken = label_project(path, args.work)
        print(f"{name:14s} {n} records labelled, {broken} did not compile")


if __name__ == "__main__":
    main()
