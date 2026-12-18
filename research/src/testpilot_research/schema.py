"""The TestPilot dataset schema.

Three tables (see docs/01-project-evaluation-report.md, section 8.3):

* ``test_runs``   one row per (build, test class): what really happened when a test ran.
* ``changes``     one row per change (commit or reconstructed change).
* ``pairs``       one row per (change, test class): the table the ML models learn from.

Every row carries ``label_source`` so real and derived data can never be mixed silently:

* ``real_ci``                   outcomes recorded by a real CI system (RTPTorrent, TCP-CI, our runs)
* ``real_fault_reconstructed``  a real bug (Defects4J) turned into a "bug-introducing change"
* ``mutation_derived``          faults inserted on purpose by mutation testing
"""

from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum

import pandas as pd


class LabelSource(StrEnum):
    REAL_CI = "real_ci"
    REAL_FAULT_RECONSTRUCTED = "real_fault_reconstructed"
    MUTATION_DERIVED = "mutation_derived"


class Outcome(StrEnum):
    PASSED = "passed"
    FAILED = "failed"  # at least one test method failed or errored
    SKIPPED = "skipped"  # all test methods skipped


@dataclass(frozen=True)
class Column:
    name: str
    dtype: str  # pandas dtype name
    nullable: bool = False
    doc: str = ""


@dataclass(frozen=True)
class Table:
    name: str
    key: tuple[str, ...]
    columns: tuple[Column, ...]

    @property
    def column_names(self) -> list[str]:
        return [c.name for c in self.columns]


TEST_RUNS = Table(
    name="test_runs",
    key=("source", "project", "build_id", "test_class"),
    columns=(
        Column("source", "string", doc="dataset the row comes from, e.g. rtptorrent"),
        Column("project", "string", doc="owner/repo"),
        Column("build_id", "string", doc="CI job/build identifier within the project"),
        Column("build_time", "datetime64[ns, UTC]", nullable=True, doc="when the build ran"),
        Column("build_seq", "Int64", doc="build order within the project (equal = same "
               "point in time); time splits use it because not every source has timestamps"),
        Column("commit_sha", "string", nullable=True, doc="commit the build tested, if known"),
        Column("test_class", "string", doc="fully qualified test class name"),
        Column("outcome", "string", doc="passed | failed | skipped"),
        Column("methods_run", "Int64", nullable=True, doc="test methods executed"),
        Column("methods_failed", "Int64", nullable=True, doc="failed + errored test methods"),
        Column("duration_s", "float64", nullable=True, doc="execution time in seconds"),
        Column("label_source", "string", doc="see LabelSource"),
    ),
)

CHANGES = Table(
    name="changes",
    key=("source", "project", "change_id"),
    columns=(
        Column("source", "string"),
        Column("project", "string"),
        Column("change_id", "string", doc="commit SHA, bug id, or mutant id"),
        Column("base_sha", "string", nullable=True),
        Column("head_sha", "string", nullable=True),
        Column("categories", "string", doc="semicolon-separated ChangeCategory names"),
        Column("files_changed", "Int64"),
        Column("java_main_files", "Int64", doc="production Java files changed"),
        Column("java_test_files", "Int64", doc="test Java files changed"),
        Column("lines_added", "Int64"),
        Column("lines_deleted", "Int64"),
        Column("changed_types", "Int64"),
        Column("new_types", "Int64"),
        Column("new_methods", "Int64"),
        Column("new_fields", "Int64"),
        Column("unreached_changed_types", "Int64", doc="changed classes no test reaches (novelty)"),
        Column("unmapped_files", "Int64"),
        Column("parse_problems", "Int64"),
        Column("changed_parse_problems", "Int64"),
        Column("test_classes", "Int64", doc="runnable test classes the analyzer found"),
        Column("impacted_tests", "Int64", doc="test classes statically reachable"),
        Column("analysis_complete", "boolean"),
        Column("analyzer_version", "string"),
        Column("label_source", "string"),
    ),
)

PAIRS = Table(
    name="pairs",
    key=("source", "project", "build_id", "test_class"),
    columns=(
        Column("source", "string"),
        Column("project", "string"),
        Column("build_id", "string", doc="CI build or job (one change can be built by several)"),
        Column("build_seq", "Int64", doc="time order, as in TEST_RUNS"),
        Column("change_id", "string"),
        Column("test_class", "string"),
        Column("static_distance", "Int64", nullable=True, doc="null = not statically reachable"),
        Column("path_has_subtype_edge", "boolean", nullable=True),
        Column("hist_runs", "Int64", doc="earlier runs of this test (strictly earlier build_seq)"),
        Column("hist_failures", "Int64", doc="earlier observed failures (strictly earlier)"),
        Column("hist_recent_failures", "Int64",
               doc="failures in the last 10 earlier builds where this test ran"),
        Column("hist_last_failure_age", "Int64", nullable=True,
               doc="project builds since this test last failed; null = never failed before"),
        Column("hist_mean_duration_s", "float64", nullable=True),
        Column("label_fails", "Int64", nullable=True,
               doc="1 failed, 0 passed; null = noise (flaky flip or mass failure) or skipped"),
        Column("label_source", "string"),
    ),
)

TABLES = {t.name: t for t in (TEST_RUNS, CHANGES, PAIRS)}


class SchemaError(ValueError):
    pass


def validate(df: pd.DataFrame, table: Table) -> pd.DataFrame:
    """Checks columns, dtypes, nulls, key uniqueness and enum values. Returns ``df`` unchanged.

    Fails loudly: a silently malformed table would invalidate every result built on it.
    """
    missing = [c for c in table.column_names if c not in df.columns]
    extra = [c for c in df.columns if c not in table.column_names]
    if missing or extra:
        raise SchemaError(f"{table.name}: missing columns {missing}, unexpected columns {extra}")

    for column in table.columns:
        actual = str(df[column.name].dtype)
        if actual != column.dtype:
            raise SchemaError(
                f"{table.name}.{column.name}: dtype {actual}, expected {column.dtype}"
            )
        if not column.nullable and df[column.name].isna().any():
            raise SchemaError(f"{table.name}.{column.name}: contains nulls")

    duplicated = df.duplicated(subset=list(table.key)).sum()
    if duplicated:
        raise SchemaError(f"{table.name}: {duplicated} duplicate keys {table.key}")

    bad_sources = set(df["label_source"].dropna()) - {s.value for s in LabelSource}
    if bad_sources:
        raise SchemaError(f"{table.name}.label_source: unknown values {bad_sources}")
    if "outcome" in df.columns:
        bad = set(df["outcome"].dropna()) - {o.value for o in Outcome}
        if bad:
            raise SchemaError(f"{table.name}.outcome: unknown values {bad}")
    return df


def empty(table: Table) -> pd.DataFrame:
    """An empty DataFrame with the table's columns and dtypes."""
    return pd.DataFrame({c.name: pd.Series(dtype=c.dtype) for c in table.columns})
