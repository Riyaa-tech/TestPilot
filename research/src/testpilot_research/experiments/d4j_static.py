"""Experiment E1: how well does static impact analysis find the tests that reveal real bugs?

For every active Defects4J bug:

1. ``before`` = the fixed revision (correct code, Defects4J's tests).
2. ``after``  = ``before`` + ``patches/<id>.src.patch``. That patch goes fixed -> buggy,
   so ``after`` is the minimized buggy program. Simple example: if a fix changed ``a - b`` to
   ``a + b``, the patch changes it back, which is exactly "a developer introduces a bug".
3. Run the TestPilot analyzer on before -> after and compare its impacted test classes with
   * trigger tests (tests that really fail on the bug; the ground truth for "is the bug caught?"),
   * ``relevant_tests`` (Defects4J's dynamic list: test classes that load a modified class).

Ground truth is Defects4J's, not ours, so this is not circular. Known limits (also in the report):
trigger tests were often written together with the fix, and the change is minimized.
"""

from __future__ import annotations

import argparse
import csv
import json
import shutil
import subprocess
import sys
import tempfile
import time
from concurrent.futures import ThreadPoolExecutor
from dataclasses import asdict, dataclass, fields
from pathlib import Path

from testpilot_research.sources.defects4j import trigger_tests

REPO_NAMES = {
    "Chart": "jfreechart", "Cli": "commons-cli", "Closure": "closure-compiler",
    "Codec": "commons-codec", "Collections": "commons-collections",
    "Compress": "commons-compress", "Csv": "commons-csv", "Gson": "gson",
    "JacksonCore": "jackson-core", "JacksonDatabind": "jackson-databind",
    "JacksonXml": "jackson-dataformat-xml", "Jsoup": "jsoup", "JxPath": "commons-jxpath",
    "Lang": "commons-lang", "Math": "commons-math", "Mockito": "mockito", "Time": "joda-time",
}
SVN_PROJECTS = {"Chart"}


@dataclass
class BugResult:
    project: str
    bug_id: int
    status: str                     # ok | patch_failed | analysis_failed | checkout_failed
    complete: bool | None = None    # analyzer's own "analysis was complete" flag
    test_classes: int | None = None  # runnable test classes found by the analyzer
    selected: int | None = None     # impacted test classes
    trigger_classes: int | None = None
    trigger_found: int | None = None
    max_trigger_distance: int | None = None
    relevant: int | None = None     # Defects4J relevant_tests (dynamic)
    relevant_selected: int | None = None
    relevant_undiscovered: int | None = None  # relevant tests not found as test classes at all
    categories: str = ""
    seconds: float | None = None
    note: str = ""


def normalize(name: str) -> str:
    """Top-level class of a test name: the analyzer works per source file, so a nested test class
    ``Outer$Inner`` (Defects4J spelling) counts as its file's class ``Outer``."""
    return name.strip().split("$")[0]


def compare(analysis: dict, triggers: set[str], relevant: set[str]) -> dict:
    """Pure comparison of one analyzer result with Defects4J's lists (all names normalized)."""
    impacted = {normalize(t["testFqn"]): t["distance"] for t in analysis["impactedTests"]}
    discovered = {normalize(t["fqn"]) for t in analysis["testClasses"]}
    found = [impacted[t] for t in triggers if t in impacted]
    return {
        "complete": analysis["complete"],
        "test_classes": len(analysis["testClasses"]),
        "selected": len(impacted),
        "trigger_classes": len(triggers),
        "trigger_found": len(found),
        "max_trigger_distance": max(found) if found else None,
        "relevant": len(relevant),
        "relevant_selected": len(relevant & impacted.keys()),
        "relevant_undiscovered": len(relevant - discovered),
        "categories": "|".join(sorted(analysis["categories"])),
    }


def test_dir(meta: Path, revision: str) -> str | None:
    with (meta / "dir-layout.csv").open() as handle:
        for row in csv.reader(handle):
            if row and row[0] == revision:
                return row[2]
    return None


def _run(cmd: list[str], **kwargs) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, capture_output=True, text=True, **kwargs)


def checkout(repos: Path, project: str, revision: str, dest: Path) -> None:
    name = REPO_NAMES[project]
    if project in SVN_PROJECTS:
        result = _run(["svn", "export", "-q", "--force", "-r", revision,
                       f"file://{repos / name}/trunk", str(dest)])
    else:
        dest.mkdir(parents=True)
        archive = subprocess.Popen(["git", f"--git-dir={repos / (name + '.git')}", "archive",
                                    revision], stdout=subprocess.PIPE)
        result = _run(["tar", "-x", "-C", str(dest)], stdin=archive.stdout)
        if archive.wait() != 0:
            raise RuntimeError(f"git archive {revision} failed")
    if result.returncode != 0:
        raise RuntimeError(result.stderr.strip()[:300])


def patched_paths(patch: Path) -> list[str]:
    """Target paths of a unified diff, without ``a/`` ``b/`` prefixes or timestamps."""
    paths = []
    for line in patch.read_text(errors="replace").splitlines():
        if line.startswith("+++ "):
            path = line[4:].split("\t")[0].strip()
            paths.append(path[2:] if path.startswith("b/") else path)
    return paths


def project_root(folder: Path, patch: Path) -> Path:
    """The folder the patch's paths are relative to. Usually the checkout itself; old Joda-Time
    revisions keep the project in ``JodaTime/`` (Defects4J special-cases this too)."""
    paths = patched_paths(patch)
    if not paths or (folder / paths[0]).exists():
        return folder
    for sub in sorted(p for p in folder.iterdir() if p.is_dir()):
        if (sub / paths[0]).exists():
            return sub
    return folder


def apply_patch(folder: Path, patch: Path) -> str | None:
    """Apply a patch like Defects4J does: try -p1 (git ``a/`` ``b/`` paths), then -p0 (old SVN
    patches such as Chart's), then -p2. Returns None on success, otherwise the error text."""
    error = ""
    for level in ("-p1", "-p0", "-p2"):
        base = ["patch", level, "-s", "-f", "-d", str(folder), "-i", str(patch)]
        if _run([*base, "--dry-run"]).returncode == 0:
            result = _run(base)
            if result.returncode == 0:
                return None
            error = result.stdout.strip()
    return error or "patch does not apply with -p1, -p0 or -p2"


def save_analysis(result_json: Path, save_dir: Path | None, project: str, bug_id: int) -> None:
    """Keep the analyzer's full output as ``<save_dir>/<project>-<bug_id>.json`` (E7b builds its
    rows from it, docs/16 §3.2). Does not change any E1 column."""
    if save_dir is not None:
        save_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(result_json, save_dir / f"{project}-{bug_id}.json")


def run_bug(framework: Path, repos: Path, jar: Path, project: str, bug_id: int,
            fixed: str, work: Path, analyzer_args: tuple[str, ...] = (),
            save_dir: Path | None = None) -> BugResult:
    meta = framework / "projects" / project
    started = time.monotonic()
    base, head, out = work / "before", work / "after", work / "result.json"
    try:
        checkout(repos, project, fixed, base)
    except (RuntimeError, OSError) as error:
        return BugResult(project, bug_id, "checkout_failed", note=str(error)[:300])
    patch = meta / "patches" / f"{bug_id}.src.patch"
    root = project_root(base, patch)
    if root != base:  # analyse the project folder only, as Defects4J does
        base = root
        head = work / "after" / root.name
    shutil.copytree(base, head, symlinks=True)
    patched = apply_patch(head, patch)
    if patched is not None:
        return BugResult(project, bug_id, "patch_failed", note=patched[:300])

    cmd = ["java", "-Xmx3g", "-jar", str(jar), "--base-dir", str(base), "--head-dir", str(head),
           "--out", str(out), *analyzer_args]
    tests = test_dir(meta, fixed)
    if tests:
        cmd += ["--test-dirs", tests]
    analysed = _run(cmd, timeout=1800)
    if analysed.returncode != 0:
        return BugResult(project, bug_id, "analysis_failed", note=analysed.stderr.strip()[-300:])

    analysis = json.loads(out.read_text())["analysis"]
    save_analysis(out, save_dir, project, bug_id)
    trigger_file = meta / "trigger_tests" / str(bug_id)
    triggers = {normalize(t.split("::")[0]) for t in trigger_tests(trigger_file)}
    relevant_file = meta / "relevant_tests" / str(bug_id)
    relevant = {normalize(line) for line in relevant_file.read_text().split() if line.strip()}
    return BugResult(project, bug_id, "ok", seconds=round(time.monotonic() - started, 1),
                     **compare(analysis, triggers, relevant))


def active_bugs(framework: Path, projects: list[str] | None) -> list[tuple[str, int, str]]:
    bugs = []
    for project in sorted(REPO_NAMES):
        if projects and project not in projects:
            continue
        with (framework / "projects" / project / "active-bugs.csv").open() as handle:
            for row in csv.DictReader(handle):
                bugs.append((project, int(row["bug.id"]), row["revision.id.fixed"]))
    return bugs


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--framework", required=True, type=Path, help="defects4j/framework")
    parser.add_argument("--repos", required=True, type=Path, help="defects4j/project_repos")
    parser.add_argument("--jar", required=True, type=Path, help="testpilot-analyzer-*-cli.jar")
    parser.add_argument("--out", required=True, type=Path, help="results CSV (resumable)")
    parser.add_argument("--projects", nargs="*", help="only these projects")
    parser.add_argument("--limit", type=int, help="at most this many bugs per project")
    parser.add_argument("--workers", type=int, default=2)
    parser.add_argument("--no-subtype-edges", action="store_true",
                        help="ablation: analyzer dependency graph with USES edges only")
    parser.add_argument("--save-analysis", type=Path,
                        help="also keep each bug's full analyzer output in this folder (E7b)")
    args = parser.parse_args(argv)

    bugs = active_bugs(args.framework, args.projects)
    if args.limit:
        bugs = [b for b in bugs if b[1] in sorted(c[1] for c in bugs if c[0] == b[0])[:args.limit]]
    names = [f.name for f in fields(BugResult)]
    done = set()
    if args.out.exists():
        with args.out.open() as handle:
            done = {(r["project"], int(r["bug_id"])) for r in csv.DictReader(handle)}
    else:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        with args.out.open("w", newline="") as handle:
            csv.writer(handle).writerow(names)
    todo = [b for b in bugs if (b[0], b[1]) not in done]
    print(f"{len(bugs)} bugs, {len(done)} already done, {len(todo)} to run", flush=True)

    def one(bug: tuple[str, int, str]) -> BugResult:
        with tempfile.TemporaryDirectory(prefix="d4j-") as tmp:
            try:
                return run_bug(args.framework, args.repos, args.jar, *bug, Path(tmp),
                               ("--no-subtype-edges",) if args.no_subtype_edges else (),
                               args.save_analysis)
            except Exception as error:  # noqa: BLE001 - record and keep going
                return BugResult(bug[0], bug[1], "analysis_failed", note=repr(error)[:300])

    with ThreadPoolExecutor(args.workers) as pool, args.out.open("a", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=names)
        for i, result in enumerate(pool.map(one, todo), 1):
            writer.writerow(asdict(result))
            handle.flush()
            print(f"[{i}/{len(todo)}] {result.project}-{result.bug_id} {result.status} "
                  f"found {result.trigger_found}/{result.trigger_classes} "
                  f"selected {result.selected}/{result.test_classes} {result.seconds}s", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
