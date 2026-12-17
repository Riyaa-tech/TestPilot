"""Part C: find open-source Java projects we could collect our own CI data from.

Only public metadata is read: GitHub search results and each repository's file list, taken from a
shallow, blobless ``git clone`` (file names only, no file contents). No code is run.
Every rule is a plain function, so the shortlist can be re-created and argued about.

Rules (a project must pass all of them):

* licence is permissive (we must be allowed to analyse the code and publish derived data)
* not archived, not a fork, pushed in the last ``ACTIVE_DAYS`` days
* Maven or Gradle build file at the repository root
* GitHub Actions workflows exist (``.github/workflows/*.yml``)
* at least ``MIN_TEST_CLASSES`` test classes in ``src/test*/java`` folders
* at most ``MAX_JAVA_FILES`` Java files (analysis must stay fast) and a complete file tree
"""

from __future__ import annotations

import json
import re
import subprocess
import tempfile
from datetime import UTC, datetime, timedelta

LICENSES = ("apache-2.0", "mit", "bsd-3-clause", "bsd-2-clause", "epl-2.0")
MIN_STARS = 200
ACTIVE_DAYS = 90
MIN_TEST_CLASSES = 50
MAX_JAVA_FILES = 5000

_TEST_CLASS = re.compile(r"(?:^|/)src/[^/]*[Tt]est[^/]*/java/.*(?:Test|Tests|TestCase|IT)\.java$")
_BUILD_FILES = {"pom.xml", "build.gradle", "build.gradle.kts"}


def tree_stats(paths: list[str]) -> dict:
    """Counts from a repository's file list. Example: ``core/src/test/java/a/FooTest.java`` is
    one test class; ``core/pom.xml`` is one build file (a second one means multi-module)."""
    names = [p.rsplit("/", 1)[-1] for p in paths]
    return {
        "java_files": sum(p.endswith(".java") for p in paths),
        "test_classes": sum(bool(_TEST_CLASS.search(p)) for p in paths),
        "build_files": sum(n in _BUILD_FILES for n in names),
        "root_build": ("maven" if "pom.xml" in paths else
                       "gradle" if {"build.gradle", "build.gradle.kts"} & set(paths) else ""),
        "workflows": sum(p.startswith(".github/workflows/") and p.endswith((".yml", ".yaml"))
                         for p in paths),
    }


def screen(repo: dict, stats: dict, truncated: bool, now: datetime) -> list[str]:
    """Reasons a project is rejected (empty list = accepted)."""
    reasons = []
    if (repo.get("license") or {}).get("key") not in LICENSES:
        reasons.append("licence")
    if repo.get("archived") or repo.get("fork"):
        reasons.append("archived_or_fork")
    pushed = datetime.fromisoformat(repo["pushed_at"].replace("Z", "+00:00"))
    if now - pushed > timedelta(days=ACTIVE_DAYS):
        reasons.append("inactive")
    if truncated:
        reasons.append("tree_too_large")
    if not stats["root_build"]:
        reasons.append("no_maven_gradle_root")
    if stats["workflows"] == 0:
        reasons.append("no_github_actions")
    if stats["test_classes"] < MIN_TEST_CLASSES:
        reasons.append("few_tests")
    if stats["java_files"] > MAX_JAVA_FILES:
        reasons.append("too_many_java_files")
    return reasons


def _gh(path: str, **params: str) -> dict:
    args = ["gh", "api", "-X", "GET", path] + [f"-f{k}={v}" for k, v in params.items()]
    result = subprocess.run(args, capture_output=True, text=True, check=True)
    return json.loads(result.stdout)


def search(pages: int, now: datetime) -> list[dict]:
    """Java repositories per permissive licence, most stars first (deduplicated)."""
    since = (now - timedelta(days=ACTIVE_DAYS)).date().isoformat()
    found: dict[str, dict] = {}
    for licence in LICENSES:
        query = (f"language:Java stars:>={MIN_STARS} archived:false fork:false "
                 f"pushed:>={since} license:{licence}")
        for page in range(1, pages + 1):
            items = _gh("search/repositories", q=query, sort="stars", order="desc",
                        per_page="100", page=str(page))["items"]
            for item in items:
                found.setdefault(item["full_name"], item)
            if len(items) < 100:
                break
    return sorted(found.values(), key=lambda r: -r["stargazers_count"])


def file_list(full_name: str) -> list[str]:
    """Paths of all files on the default branch, without downloading file contents."""
    with tempfile.TemporaryDirectory(prefix="tp-tree-") as tmp:
        subprocess.run(["git", "clone", "-q", "--depth", "1", "--filter=blob:none", "--no-checkout",
                        f"https://github.com/{full_name}.git", tmp],
                       capture_output=True, text=True, check=True, timeout=300)
        listing = subprocess.run(["git", "-C", tmp, "ls-tree", "-r", "--name-only", "HEAD"],
                                 capture_output=True, text=True, check=True)
    return listing.stdout.splitlines()


def inspect(repo: dict, now: datetime) -> dict:
    stats = tree_stats(file_list(repo["full_name"]))
    reasons = screen(repo, stats, truncated=False, now=now)
    return {
        "repo": repo["full_name"],
        "stars": repo["stargazers_count"],
        "license": (repo.get("license") or {}).get("spdx_id"),
        "pushed_at": repo["pushed_at"],
        **stats,
        "accepted": not reasons,
        "rejected_because": "|".join(reasons),
    }


def discover(max_repos: int, pages: int = 2) -> list[dict]:
    now = datetime.now(UTC)
    rows = []
    for repo in search(pages, now)[:max_repos]:
        try:
            rows.append(inspect(repo, now))
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as error:
            detail = (getattr(error, "stderr", "") or "").strip()[:80]
            rows.append({"repo": repo["full_name"], "accepted": False,
                         "rejected_because": f"clone_error:{detail}"})
    return rows
