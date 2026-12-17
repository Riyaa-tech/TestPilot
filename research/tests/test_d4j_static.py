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
