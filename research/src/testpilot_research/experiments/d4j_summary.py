"""Summarise E1 results (the CSV written by ``d4j_static``) per project and overall.

Metrics per bug:

* ``caught``: every trigger test class was selected (the bug would be detected).
* ``selected_share``: selected test classes / all test classes (smaller = more saving).
* ``relevant_covered``: every Defects4J relevant test class was selected (static ⊇ dynamic).
"""

from __future__ import annotations

import sys
from pathlib import Path

import pandas as pd


def per_bug(results: pd.DataFrame) -> pd.DataFrame:
    ok = results[results["status"] == "ok"].copy()
    ok["caught"] = ok["trigger_found"] == ok["trigger_classes"]
    ok["selected_share"] = ok["selected"] / ok["test_classes"]
    ok["relevant_covered"] = ok["relevant_selected"] == ok["relevant"]
    return ok


def summarize(results: pd.DataFrame) -> pd.DataFrame:
    bugs = per_bug(results)

    def block(group: pd.DataFrame) -> pd.Series:
        return pd.Series({
            "bugs": len(group),
            "caught_pct": round(100 * group["caught"].mean(), 1),
            "median_selected_pct": round(100 * group["selected_share"].median(), 1),
            "mean_selected_pct": round(100 * group["selected_share"].mean(), 1),
            "relevant_covered_pct": round(100 * group["relevant_covered"].mean(), 1),
            "median_trigger_distance": group["max_trigger_distance"].median(),
            "undiscovered_relevant": int(group["relevant_undiscovered"].sum()),
        })

    table = bugs.groupby("project").apply(block, include_groups=False)
    table.loc["ALL"] = block(bugs)
    statuses = results.groupby("project")["status"].apply(lambda s: int((s != "ok").sum()))
    table["not_ok"] = statuses.reindex(table.index).fillna(int((results["status"] != "ok").sum()))
    return table


def main(argv: list[str] | None = None) -> int:
    args = argv if argv is not None else sys.argv[1:]
    results = pd.read_csv(Path(args[0]))
    table = summarize(results)
    print(table.to_string())
    if len(args) > 1:
        table.to_csv(Path(args[1]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
