"""Literature search, retrieval only (docs/paper/lit-search/protocol.md §3, §8).

    python3 research/litsearch/search.py --raw <scratch dir> --out docs/paper/lit-search

Runs the frozen strings S1-S3 on OpenAlex, saves the raw responses (with abstracts) to a
scratch directory, and writes metadata-only ``records.csv`` (merged, de-duplicated by DOI,
then by normalised title). It makes no screening decision. Standard library only.
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import json
import re
import time
import urllib.parse
import urllib.request
from pathlib import Path

A = ('("test selection" OR "test case selection" OR "regression test selection" OR '
     '"test prioritization" OR "test case prioritization" OR "test prioritisation" OR '
     '"test case prioritisation")')
STRINGS = {
    "S1": A + ' AND ("machine learning" OR "predictive" OR "prediction" OR "learning-based" '
               'OR "reinforcement learning" OR "history-based" OR "continuous integration") '
               'AND ("calibration" OR "calibrated" OR "confidence" OR "uncertainty" OR '
               '"conformal" OR "fallback" OR "safe" OR "safety" OR "risk" OR "threshold")',
    "S2": A + ' AND ("machine learning" OR "predictive" OR "prediction" OR "learning-based" '
               'OR "reinforcement learning" OR "deep learning") AND ("continuous integration" '
               'OR "CI pipeline" OR "CI build" OR "CI environment")',
    "S3": '("RTPTorrent" OR "TCP-CI")',
}
API = "https://api.openalex.org/works"
FIELDS = ("id,doi,title,display_name,publication_year,type,primary_location,"
          "abstract_inverted_index,authorships,language")


def fetch(query: str) -> list[dict]:
    """All records for a string, by page-number paging (cursor paging now needs an API key).
    Checks that the unique records add up to OpenAlex's reported count."""
    out, page, count = [], 1, None
    while True:
        url = (f"{API}?per-page=200&page={page}&sort=publication_date:asc&select={FIELDS}"
               f"&filter=title_and_abstract.search:{urllib.parse.quote(query)}")
        req = urllib.request.Request(url, headers={"User-Agent": "litsearch-script/1.0"})
        with urllib.request.urlopen(req, timeout=120) as r:
            data = json.load(r)
        count = data["meta"]["count"]
        if not data["results"]:
            break
        out += data["results"]
        page += 1
        time.sleep(0.5)
    ids = {w["id"] for w in out}
    if len(ids) != count:
        raise SystemExit(f"paging gave {len(ids)} unique records, OpenAlex reports {count}")
    return out


def abstract(inv: dict | None) -> str:
    if not inv:
        return ""
    pos = sorted((p, w) for w, ps in inv.items() for p in ps)
    return " ".join(w for _, w in pos)


def norm_title(t: str) -> str:
    return re.sub(r"[^a-z0-9]+", " ", (t or "").lower()).strip()


def venue(w: dict) -> str:
    src = ((w.get("primary_location") or {}).get("source") or {})
    return src.get("display_name") or ""


def merge(hits: dict[str, list[dict]]) -> list[dict]:
    """One row per study; ``strings`` lists every string that found it."""
    rows: dict[str, dict] = {}
    alias: dict[str, str] = {}
    for sid, works in hits.items():
        for w in works:
            doi = (w.get("doi") or "").lower().removeprefix("https://doi.org/")
            title = w.get("display_name") or w.get("title") or ""
            keys = [k for k in (f"doi:{doi}" if doi else "", f"t:{norm_title(title)}") if k]
            key = next((alias[k] for k in keys if k in alias), w["id"])
            row = rows.setdefault(key, {
                "openalex_id": w["id"].rsplit("/", 1)[-1], "doi": doi, "title": title,
                "year": w.get("publication_year") or "", "type": w.get("type") or "",
                "venue": venue(w), "language": w.get("language") or "",
                "first_author": ((w.get("authorships") or [{}])[0].get("author") or {})
                .get("display_name", ""),
                "has_abstract": bool(w.get("abstract_inverted_index")), "strings": set()})
            row["strings"].add(sid)
            for k in keys:
                alias.setdefault(k, key)
    for r in rows.values():
        r["strings"] = "+".join(sorted(r["strings"]))
    return sorted(rows.values(), key=lambda r: (r["strings"], str(r["year"]), r["title"]))


def main(argv: list[str] | None = None) -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--raw", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    a = ap.parse_args(argv)
    if (a.out / "records.csv").exists():
        raise SystemExit("records.csv exists; refusing to overwrite a completed retrieval")
    a.raw.mkdir(parents=True, exist_ok=True)
    when = dt.datetime.now(dt.UTC).strftime("%Y-%m-%d %H:%M UTC")
    hits = {}
    for sid, q in STRINGS.items():
        hits[sid] = fetch(q)
        (a.raw / f"{sid}.json").write_text(json.dumps(hits[sid]))
    rows = merge(hits)
    with (a.raw / "abstracts.jsonl").open("w") as f:
        seen = set()
        for works in hits.values():
            for w in works:
                i = w["id"].rsplit("/", 1)[-1]
                if i not in seen:
                    seen.add(i)
                    f.write(json.dumps({"openalex_id": i, "abstract":
                                        abstract(w.get("abstract_inverted_index"))}) + "\n")
    with (a.out / "records.csv").open("w", newline="") as f:
        wr = csv.DictWriter(f, fieldnames=list(rows[0]))
        wr.writeheader()
        wr.writerows(rows)
    log = [f"## Retrieval {when} (OpenAlex)", ""]
    log += [f"- {sid}: {len(hits[sid])} records; query `{STRINGS[sid]}`" for sid in STRINGS]
    log += [f"- merged and de-duplicated: **{len(rows)}** studies "
            f"({sum(not r['has_abstract'] for r in rows)} without an abstract in OpenAlex)", ""]
    with (a.out / "search-log.md").open("a") as f:
        f.write("\n".join(log) + "\n")
    print("\n".join(log))


if __name__ == "__main__":
    main()
