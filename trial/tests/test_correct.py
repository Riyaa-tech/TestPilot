"""correct.py on small hand-made rows (test fixtures, not trial data)."""

from __future__ import annotations

import csv
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import correct  # noqa: E402


def run(sid, sha, attempt="1", kind="FULL", at="10:00"):
    return {"repository": "me/trial", "selection_id": sid, "run_id": f"r{sha}", "run_attempt": attempt,
            "sha": sha, "selected_at": f"2026-12-28 {at}", "run_kind": kind, "duration_ms": "1000",
            "failing_classes": "0", "analysis_status": "DONE", "layer0_reasons": "", "analysis_ms": "1",
            "analysis_job_seconds": "1", "analysis_attempts": "1"}


def gh(sha, attempt="1", valid=True, event="push", reason=""):
    return {"run_id": f"r{sha}", "run_attempt": attempt, "workflow": "TestPilot trial", "event": event,
            "trial_sha": sha, "valid_change": "true" if valid else "false", "invalid_reason": reason,
            "replay_label": f"Replay {sha}", "upstream_sha": "u" + sha}


def shadow(sid, selector, picked="1", ms="100"):
    return {"selection_id": sid, "selector": selector, "evaluated": "t", "full_suite": "f",
            "picked": picked, "caught": "0", "failing_classes": "0", "missed_tests": "",
            "classes_selected": picked, "selected_ms": ms, "total_ms": "1000"}


def both(sid, history_picked="1"):
    return [shadow(sid, "B2_static"), shadow(sid, "B2_B3_history", picked=history_picked)]


def test_applies_each_rule_and_lists_every_exclusion():
    runs = [run("1", "a"), run("2", "b"), run("3", "c", kind=""), run("4", "d"),
            run("5", "d", attempt="2", at="11:00"), run("6", "e", attempt="2"), run("7", "f", attempt="2"),
            run("8", "z")]
    github = [gh("a"), gh("b", valid=False, reason="replay artifact: x"), gh("c"), gh("d"),
              gh("d", attempt="2"), gh("e", attempt="2"), gh("f", attempt="2")]
    rows = [r for sid in "1245678" for r in both(sid, history_picked="2" if sid == "7" else "1")]

    kept, kept_shadow, excluded = correct.correct(runs, rows, github)

    assert [r["selection_id"] for r in kept] == ["1", "4", "6", "7"]
    assert {r["selection_id"]: r["re_executed"] for r in kept} == {"1": "false", "4": "false",
                                                                   "6": "true", "7": "true"}
    assert [(e["selection_id"], e["rule"]) for e in excluded] == [
        ("2", "R1"), ("3", "R2"), ("8", "R6"), ("5", "R3"), ("7", "R5")]
    assert excluded[-1]["selector"] == "B2_B3_history"
    # Selection 7 keeps its static row only; values are copied, never changed.
    assert [(s["selection_id"], s["selector"]) for s in kept_shadow if s["selection_id"] == "7"] == [
        ("7", "B2_static")]
    assert all(s in rows for s in kept_shadow)


def test_a_manual_run_counts_as_re_executed():
    kept, _, _ = correct.correct([run("1", "a")], both("1"), [gh("a", event="workflow_dispatch")])
    assert kept[0]["re_executed"] == "true"


def write_csv(path: Path, rows: list[dict]) -> None:
    with path.open("w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)


def test_never_writes_into_the_raw_export(tmp_path, capsys):
    raw = tmp_path / "raw"
    raw.mkdir()
    write_csv(raw / "trial_runs.csv", [run("1", "a")])
    write_csv(raw / "trial_shadow.csv", both("1"))
    write_csv(tmp_path / "github_runs.csv", [gh("a")])
    before = {p.name: p.read_bytes() for p in raw.iterdir()}

    assert correct.main(["--export", str(raw), "--runs", str(tmp_path / "github_runs.csv"),
                         "--out", str(raw)]) == 2
    assert correct.main(["--export", str(raw), "--runs", str(tmp_path / "github_runs.csv"),
                         "--out", str(tmp_path / "corrected")]) == 0

    assert {p.name: p.read_bytes() for p in raw.iterdir()} == before
    summary = (tmp_path / "corrected" / "summary.md").read_text()
    assert "**Data:** DERIVED from REAL data" in summary
    assert "Valid replayed changes on GitHub: 1; with a scored run: 1" in summary
