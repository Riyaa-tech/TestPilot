from testpilot_research.experiments.d4j_static import compare, normalize


def test_nested_test_classes_map_to_their_file_class():
    assert normalize("p.OuterTest$InnerTest") == "p.OuterTest"
    assert normalize(" p.ATest\n") == "p.ATest"


def test_compare_counts_found_triggers_and_relevant_overlap():
    analysis = {
        "complete": True,
        "categories": ["METHOD_BODY"],
        "testClasses": [{"fqn": n} for n in ["p.ATest", "p.BTest", "p.CTest"]],
        "impactedTests": [{"testFqn": "p.ATest", "distance": 1},
                          {"testFqn": "p.BTest", "distance": 3}],
    }
    row = compare(analysis, triggers={"p.BTest", "p.CTest"},
                  relevant={"p.ATest", "p.CTest", "p.Missing"})
    assert row["trigger_found"] == 1            # BTest found, CTest missed
    assert row["max_trigger_distance"] == 3
    assert row["selected"] == 2 and row["test_classes"] == 3
    assert row["relevant_selected"] == 1        # only ATest
    assert row["relevant_undiscovered"] == 1    # p.Missing is not a discovered test class


def test_compare_with_no_trigger_found():
    analysis = {"complete": False, "categories": [], "testClasses": [], "impactedTests": []}
    row = compare(analysis, triggers={"p.T"}, relevant=set())
    assert row["trigger_found"] == 0 and row["max_trigger_distance"] is None


def test_apply_patch_handles_git_and_svn_style_paths(tmp_path):
    from testpilot_research.experiments.d4j_static import apply_patch

    (tmp_path / "src").mkdir()
    (tmp_path / "src" / "A.java").write_text("int x = 1;\n")
    svn_style = tmp_path / "svn.patch"     # no a/ b/ prefixes -> needs -p0
    svn_style.write_text("--- src/A.java\n+++ src/A.java\n@@ -1 +1 @@\n-int x = 1;\n+int x = 2;\n")
    assert apply_patch(tmp_path, svn_style) is None
    assert (tmp_path / "src" / "A.java").read_text() == "int x = 2;\n"

    git_style = tmp_path / "git.patch"     # a/ b/ prefixes -> -p1
    git_style.write_text(
        "--- a/src/A.java\n+++ b/src/A.java\n@@ -1 +1 @@\n-int x = 2;\n+int x = 3;\n")
    assert apply_patch(tmp_path, git_style) is None
    assert (tmp_path / "src" / "A.java").read_text() == "int x = 3;\n"

    wrong = tmp_path / "wrong.patch"
    wrong.write_text(
        "--- a/src/A.java\n+++ b/src/A.java\n@@ -1 +1 @@\n-int y = 0;\n+int y = 1;\n")
    assert apply_patch(tmp_path, wrong) is not None


def test_summary_metrics():
    import pandas as pd

    from testpilot_research.experiments.d4j_summary import summarize

    results = pd.DataFrame([
        {"project": "P", "bug_id": 1, "status": "ok", "test_classes": 10, "selected": 2,
         "trigger_classes": 1, "trigger_found": 1, "max_trigger_distance": 1, "relevant": 2,
         "relevant_selected": 2, "relevant_undiscovered": 0},
        {"project": "P", "bug_id": 2, "status": "ok", "test_classes": 10, "selected": 6,
         "trigger_classes": 2, "trigger_found": 1, "max_trigger_distance": 3, "relevant": 4,
         "relevant_selected": 3, "relevant_undiscovered": 1},
        {"project": "P", "bug_id": 3, "status": "patch_failed"},
    ])
    row = summarize(results).loc["P"]
    assert row["bugs"] == 2 and row["caught_pct"] == 50.0
    assert row["median_selected_pct"] == 40.0          # median of 20% and 60%
    assert row["relevant_covered_pct"] == 50.0
    assert row["not_ok"] == 1


def test_project_root_finds_subfolder_layout(tmp_path):
    from testpilot_research.experiments.d4j_static import patched_paths, project_root

    (tmp_path / "JodaTime" / "src").mkdir(parents=True)
    (tmp_path / "JodaTime" / "src" / "A.java").write_text("x\n")
    patch = tmp_path / "p.patch"
    patch.write_text("--- a/src/A.java\n+++ b/src/A.java\n@@ -1 +1 @@\n-x\n+y\n")
    assert patched_paths(patch) == ["src/A.java"]
    assert project_root(tmp_path, patch) == tmp_path / "JodaTime"
    (tmp_path / "src").mkdir()
    (tmp_path / "src" / "A.java").write_text("x\n")
    assert project_root(tmp_path, patch) == tmp_path  # root wins when it has the file


def test_save_analysis_copies_full_output_or_does_nothing(tmp_path):
    from testpilot_research.experiments.d4j_static import save_analysis
    out = tmp_path / "result.json"
    out.write_text('{"analysis": {"complete": true}}')
    save_analysis(out, None, "Csv", 1)
    assert sorted(p.name for p in tmp_path.iterdir()) == ["result.json"]
    save_analysis(out, tmp_path / "saved", "Csv", 1)
    assert (tmp_path / "saved" / "Csv-1.json").read_text() == out.read_text()
