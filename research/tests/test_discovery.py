from datetime import UTC, datetime

from testpilot_research.discovery import screen, tree_stats

NOW = datetime(2026, 12, 17, tzinfo=UTC)


def _repo(**changes):
    repo = {"license": {"key": "apache-2.0"}, "archived": False, "fork": False,
            "pushed_at": "2026-12-01T00:00:00Z"}
    repo.update(changes)
    return repo


def _paths(tests=60):
    return (["pom.xml", "core/pom.xml", ".github/workflows/ci.yml", "core/src/main/java/a/A.java"]
            + [f"core/src/test/java/a/T{i}Test.java" for i in range(tests)]
            + ["core/src/test/java/a/Helper.java", "README.md"])


def test_tree_stats_counts_tests_builds_and_workflows():
    stats = tree_stats(_paths(3))
    assert stats == {"java_files": 5, "test_classes": 3, "build_files": 2,
                     "root_build": "maven", "workflows": 1}
    assert tree_stats(["build.gradle.kts"])["root_build"] == "gradle"


def test_good_project_is_accepted():
    assert screen(_repo(), tree_stats(_paths()), truncated=False, now=NOW) == []


def test_each_rule_gives_a_reason():
    stats = tree_stats(_paths())
    assert screen(_repo(license={"key": "gpl-3.0"}), stats, False, NOW) == ["licence"]
    assert screen(_repo(license=None), stats, False, NOW) == ["licence"]
    assert screen(_repo(fork=True), stats, False, NOW) == ["archived_or_fork"]
    assert screen(_repo(pushed_at="2026-01-01T00:00:00Z"), stats, False, NOW) == ["inactive"]
    assert screen(_repo(), stats, True, NOW) == ["tree_too_large"]
    assert screen(_repo(), tree_stats(_paths(10)), False, NOW) == ["few_tests"]
    no_ci = tree_stats([p for p in _paths() if not p.startswith(".github")])
    assert screen(_repo(), no_ci, False, NOW) == ["no_github_actions"]
    no_build = tree_stats([p for p in _paths() if p != "pom.xml"])
    assert screen(_repo(), no_build, False, NOW) == ["no_maven_gradle_root"]
