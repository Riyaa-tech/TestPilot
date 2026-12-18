import pandas as pd

from testpilot_research.flaky import same_commit_flips


def _row(build, sha, test, outcome):
    return {"project": "p", "build_id": build, "commit_sha": sha, "test_class": test,
            "outcome": outcome}


def test_flags_failures_on_a_commit_where_the_test_also_passed():
    runs = pd.DataFrame([
        _row("1", "abc", "Foo", "failed"),  # Foo flips on commit abc -> flaky
        _row("2", "abc", "Foo", "passed"),
        _row("1", "abc", "Bar", "failed"),  # Bar fails in both builds -> real failure
        _row("2", "abc", "Bar", "failed"),
        _row("3", None, "Foo", "failed"),   # unknown commit -> never flagged
        _row("4", "def", "Bar", "passed"),  # other commit = other code -> no effect
    ])
    assert list(same_commit_flips(runs)) == [True, False, False, False, False, False]


def test_mass_failure_builds_are_flagged():
    from testpilot_research.flaky import mass_failure_builds

    runs = pd.DataFrame([
        _row("1", "a", "A", "failed"), _row("1", "a", "B", "failed"), _row("1", "a", "C", "passed"),
        _row("2", "b", "A", "failed"), _row("2", "b", "B", "passed"), _row("2", "b", "C", "passed"),
    ])
    # build 1: 2/3 failed (> 50%) -> mass failure; build 2: 1/3 -> normal
    assert list(mass_failure_builds(runs)) == [True, True, True, False, False, False]


def test_flip_within_one_build_matrix_is_not_flaky():
    runs = pd.DataFrame([
        _row("1", "abc", "Foo", "failed"),   # JDK 7 job of build A
        _row("2", "abc", "Foo", "passed"),   # JDK 8 job of build A -> environment, keep label
        _row("9", "def", "Bar", "failed"),   # build B
        _row("10", "def", "Bar", "passed"),  # same build B
        _row("99", "def", "Bar", "passed"),  # rebuild C of def -> Bar's failure is flaky
    ]).assign(ci_build=["A", "A", "B", "B", "C"])
    assert list(same_commit_flips(runs)) == [False, False, True, False, False]
