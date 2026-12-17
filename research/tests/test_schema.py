import pandas as pd
import pytest

from testpilot_research.schema import TEST_RUNS, SchemaError, empty, validate


def _one_run(**overrides):
    row = {
        "source": "unit",
        "project": "demo/bank",
        "build_id": "1",
        "build_time": pd.Timestamp("2026-01-01", tz="UTC"),
        "build_seq": 1,
        "commit_sha": "a" * 40,
        "test_class": "com.bank.AccountTest",
        "outcome": "passed",
        "methods_run": 3,
        "methods_failed": 0,
        "duration_s": 0.5,
        "label_source": "real_ci",
    }
    row.update(overrides)
    df = pd.DataFrame([row])
    return df.astype({c.name: c.dtype for c in TEST_RUNS.columns})


def test_valid_table_passes():
    validate(_one_run(), TEST_RUNS)


def test_empty_table_has_the_schema_dtypes():
    validate(empty(TEST_RUNS), TEST_RUNS)


def test_unknown_label_source_is_rejected():
    with pytest.raises(SchemaError, match="label_source"):
        validate(_one_run(label_source="synthetic_guess"), TEST_RUNS)


def test_unknown_outcome_is_rejected():
    with pytest.raises(SchemaError, match="outcome"):
        validate(_one_run(outcome="flaky"), TEST_RUNS)


def test_duplicate_keys_are_rejected():
    df = pd.concat([_one_run(), _one_run()], ignore_index=True)
    with pytest.raises(SchemaError, match="duplicate"):
        validate(df, TEST_RUNS)


def test_missing_required_value_is_rejected():
    with pytest.raises(SchemaError, match="nulls"):
        validate(_one_run(test_class=None), TEST_RUNS)


def test_missing_column_is_rejected():
    with pytest.raises(SchemaError, match="missing columns"):
        validate(_one_run().drop(columns=["duration_s"]), TEST_RUNS)
