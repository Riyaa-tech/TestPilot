"""Human verification of the first-pass screening (protocol.md §5 steps 3-4).

    python3 research/litsearch/verify.py --dir docs/paper/lit-search            # progress

(run from the repository root; imports check_sample from screen.py next to it)
    python3 research/litsearch/verify.py --dir docs/paper/lit-search --expand   # recheck rule
    python3 research/litsearch/verify.py --dir docs/paper/lit-search --freeze   # final file

The author fills, for every row with ``in_check = yes`` in ``screening.csv``:
``author_decision`` (include or exclude; never uncertain), ``author_code`` (X1-X6 when
excluding), optional ``author_note``, and ``verified_by``. The first-pass columns
(decision, code, reason, screener) are never edited, so agreement can be measured.

Recheck rule: if any *sampled* exclude is changed to include, every exclude with that
first-pass code must be checked. ``--expand`` marks those rows ``in_check = yes``.

``--freeze`` refuses until every row to check is verified and no recheck is pending, then
writes ``screening-verified.csv`` (final decision per record) once, never overwriting it.
"""

from __future__ import annotations

import argparse
import csv
from collections import Counter
from pathlib import Path

from screen import check_sample  # same seed-0 draw as the first pass

CODES = {"X1", "X2", "X3", "X4", "X5", "X6"}


def problems(r: dict) -> str:
    d, c = r["author_decision"].strip(), r["author_code"].strip()
    if not r["verified_by"].strip():
        return "not verified"
    if d not in ("include", "exclude"):
        return f"author_decision must be include or exclude, got {d!r}"
    if (d == "exclude") != (c in CODES):
        return f"author_code {c!r} does not fit decision {d!r}"
    return ""


def status(rows: list[dict]) -> dict:
    check = [r for r in rows if r["in_check"] == "yes"]
    done = [r for r in check if not problems(r)]
    bad = [(r["openalex_id"], problems(r)) for r in check
           if problems(r) and problems(r) != "not verified"]
    sample = check_sample([r["openalex_id"] for r in rows if r["decision"] == "exclude"])
    in_sample = [r for r in rows if r["openalex_id"] in sample]
    s_done = [r for r in done if r["openalex_id"] in sample]
    expanded = [r for r in check if r["decision"] == "exclude" and r["openalex_id"] not in sample]
    e_done = [r for r in done if r in expanded]
    missed = [r for r in s_done if r["author_decision"] == "include"]
    triggered = sorted({r["code"] for r in missed})
    pending = [r for r in rows if r["code"] in triggered and r["in_check"] != "yes"]

    def agree(part: list[dict]) -> dict:
        return dict(Counter((r["decision"], r["author_decision"]) for r in part))

    first_pass_in = [r for r in done if r["decision"] != "exclude"]
    return {"to_check": len(check), "verified": len(done), "invalid": bad,
            "agreement_all_verified (interim)": agree(done),
            "includes_and_U: verified / total":
                f"{len(first_pass_in)} / {sum(r['decision'] != 'exclude' for r in check)}",
            "random_sample (seed 0): verified / size": f"{len(s_done)} / {len(in_sample)}",
            "random_sample agreement": agree(s_done),
            "wrongly_excluded_in_random_sample": [r["openalex_id"] for r in missed],
            "expansion (recheck rule): verified / size": f"{len(e_done)} / {len(expanded)}",
            "expansion agreement": agree(e_done),
            "codes_to_recheck": triggered, "recheck_rows_not_yet_marked": len(pending)}


def main(argv: list[str] | None = None) -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--dir", type=Path, required=True)
    ap.add_argument("--expand", action="store_true")
    ap.add_argument("--freeze", action="store_true")
    a = ap.parse_args(argv)
    path = a.dir / "screening.csv"
    rows = list(csv.DictReader(path.open()))
    s = status(rows)
    for k, v in s.items():
        print(f"{k}: {v}")
    if a.expand and s["recheck_rows_not_yet_marked"]:
        for r in rows:
            if r["code"] in s["codes_to_recheck"]:
                r["in_check"] = "yes"
        with path.open("w", newline="") as f:
            wr = csv.DictWriter(f, fieldnames=list(rows[0]))
            wr.writeheader()
            wr.writerows(rows)
        print(f"marked all excludes with codes {s['codes_to_recheck']} for checking")
    if a.freeze:
        out = a.dir / "screening-verified.csv"
        if out.exists():
            raise SystemExit("screening-verified.csv exists; it is frozen")
        if s["verified"] < s["to_check"] or s["recheck_rows_not_yet_marked"]:
            raise SystemExit("not ready to freeze: verification incomplete or recheck pending")
        final = []
        for r in rows:
            human = r["in_check"] == "yes"
            final.append({"openalex_id": r["openalex_id"], "doi": r["doi"], "title": r["title"],
                          "final_decision": r["author_decision"] if human else r["decision"],
                          "final_code": r["author_code"] if human else r["code"],
                          "decided_by": "author" if human else "first pass (not sampled)"})
        with out.open("w", newline="") as f:
            wr = csv.DictWriter(f, fieldnames=list(final[0]))
            wr.writeheader()
            wr.writerows(final)
        print("frozen:", Counter(x["final_decision"] for x in final))


if __name__ == "__main__":
    main()
