from pathlib import Path

from testpilot_research.sources import defects4j

PATCH = """diff --git a/src/A.java b/src/A.java
--- a/src/A.java
+++ b/src/A.java
@@ -1,3 +1,2 @@
-    if (x == 0) return 0; // the fix
-    check(x);
+    check(x);  // the bug: zero no longer handled
"""


def _fake_project(root: Path) -> None:
    p = root / "framework" / "projects" / "Demo"
    (p / "trigger_tests").mkdir(parents=True)
    (p / "modified_classes").mkdir()
    (p / "relevant_tests").mkdir()
    (p / "patches").mkdir()
    (p / "active-bugs.csv").write_text(
        "bug.id,revision.id.buggy,revision.id.fixed,report.id,report.url\n"
        "1,aaa,bbb,DEMO-1,https://example.invalid/1\n")
    (p / "deprecated-bugs.csv").write_text(
        "bug.id,revision.id.buggy,revision.id.fixed,report.id,report.url,deprecated.version,"
        "deprecated.reason\n2,ccc,ddd,DEMO-2,https://example.invalid/2,2.0.0,JVM8.Not.Reproducible\n")
    (p / "trigger_tests" / "1").write_text(
        "--- demo.ATest::zero\njava.lang.ArithmeticException\n\tat demo.A.div(A.java:3)\n"
        "--- demo.ATest::negativeZero\njava.lang.ArithmeticException\n")
    (p / "modified_classes" / "1.src").write_text("demo.A\n")
    (p / "relevant_tests" / "1").write_text("demo.ATest\ndemo.BTest\n")
    (p / "patches" / "1.src.patch").write_text(PATCH)


def test_trigger_tests_skip_stack_traces(tmp_path):
    _fake_project(tmp_path)
    path = tmp_path / "framework/projects/Demo/trigger_tests/1"
    assert defects4j.trigger_tests(path) == ["demo.ATest::zero", "demo.ATest::negativeZero"]


def test_patch_stats_count_files_and_lines(tmp_path):
    path = tmp_path / "p.patch"
    path.write_text(PATCH)
    assert defects4j.patch_stats(path) == (1, 1, 2)


def test_load_bugs_reads_active_and_deprecated(tmp_path):
    _fake_project(tmp_path)
    bugs = defects4j.load_bugs(tmp_path)

    assert list(bugs["bug_id"]) == [1, 2]
    active = bugs.iloc[0]
    assert active["active"]
    assert active["trigger_test_classes"] == ["demo.ATest"]
    assert active["n_relevant_tests"] == 2
    assert active["trigger_classes_all_relevant"]
    deprecated = bugs.iloc[1]
    assert not deprecated["active"]
    assert deprecated["deprecated_reason"] == "JVM8.Not.Reproducible"

    summary = defects4j.summarize(bugs)
    assert summary.loc["Demo", "active_bugs"] == 1
    assert summary.loc["Demo", "deprecated_bugs"] == 1
