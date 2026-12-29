"""Reading aid for the author's screening check (protocol.md §5 step 3).

    python3 research/litsearch/aid.py --dir docs/paper/lit-search [--abstracts <jsonl>]

Writes ``<dir>/local/verification-aid.html``: one card per record with ``in_check = yes``
(title, link, metadata, first-pass decision and reason, abstract). ``local/`` is
git-ignored because abstracts are publisher text (protocol §8). Abstracts come from the
retrieval's ``abstracts.jsonl`` if given, otherwise they are fetched again from OpenAlex by
id, so the aid can always be rebuilt. It shows decisions; it changes none.
"""

from __future__ import annotations

import argparse
import csv
import html
import json
import time
import urllib.request
from pathlib import Path

API = "https://api.openalex.org/works"


def fetch_abstracts(ids: list[str]) -> dict[str, str]:
    out: dict[str, str] = {}
    for i in range(0, len(ids), 50):
        chunk = ids[i:i + 50]
        url = (f"{API}?per-page=50&select=id,abstract_inverted_index"
               f"&filter=openalex_id:{'|'.join(chunk)}")
        req = urllib.request.Request(url, headers={"User-Agent": "litsearch-script/1.0"})
        with urllib.request.urlopen(req, timeout=120) as r:
            for w in json.load(r)["results"]:
                inv = w.get("abstract_inverted_index") or {}
                pos = sorted((p, t) for t, ps in inv.items() for p in ps)
                out[w["id"].rsplit("/", 1)[-1]] = " ".join(t for _, t in pos)
        time.sleep(0.5)
    return out


def main(argv: list[str] | None = None) -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--dir", type=Path, required=True)
    ap.add_argument("--abstracts", type=Path)
    a = ap.parse_args(argv)
    recs = list(csv.DictReader((a.dir / "records.csv").open()))
    pos = {r["openalex_id"]: i for i, r in enumerate(recs)}
    meta = {r["openalex_id"]: r for r in recs}
    rows = [r for r in csv.DictReader((a.dir / "screening.csv").open()) if r["in_check"] == "yes"]
    if a.abstracts and a.abstracts.exists():
        ab = {d["openalex_id"]: d["abstract"]
              for d in map(json.loads, a.abstracts.read_text().splitlines())}
    else:
        ab = fetch_abstracts([r["openalex_id"] for r in rows])
    e = html.escape
    out = ['<!DOCTYPE html><meta charset="utf-8"><title>Screening verification aid</title>',
           "<style>body{font:15px/1.5 system-ui,sans-serif;max-width:860px;margin:2em auto;"
           "padding:0 1em;color:#1d1d1f}h2{margin-top:2em;border-bottom:1px solid #ccc}"
           ".r{border:1px solid #ddd;border-radius:6px;padding:.7em 1em;margin:1em 0}"
           ".m{color:#555;font-size:13px}.d{font-weight:600}.no{color:#a00}</style>",
           "<h1>Screening verification: reading aid</h1><p>Record decisions in "
           "<code>screening.csv</code> (see <code>verification.md</code>). #N is the row in "
           "records.csv. Not committed: abstracts are publisher text.</p>"]
    groups = (("Excludes to check (10% sample, seed 0, plus any recheck-rule expansion)",
               "exclude"),
              ("Uncertain", "uncertain"), ("Includes", "include"))
    for title, d in groups:
        part = [r for r in rows if r["decision"] == d]
        out.append(f"<h2>{title}: {len(part)}</h2>")
        for r in part:
            m = meta[r["openalex_id"]]
            link = (f"https://doi.org/{r['doi']}" if r["doi"]
                    else f"https://openalex.org/{r['openalex_id']}")
            text = ab.get(r["openalex_id"], "")
            code = f" {r['code']}" if r["code"] else ""
            auth = (f'<div class="d">Author ({e(r["verified_by"])}): {e(r["author_decision"])} '
                    f'{e(r["author_code"])}: {e(r["author_note"])}</div>'
                    if r["verified_by"] else '<div class="m">Author: not yet checked</div>')
            out.append(
                f'<div class="r"><a href="{e(link)}">{e(r["title"])}</a>'
                f'<div class="m">#{pos[r["openalex_id"]]} · {e(m["year"])} · {e(m["type"])} · '
                f'{e(m["venue"])} · {e(m["first_author"])} · {r["openalex_id"]}</div>'
                f'<div class="d">First pass: {d}{code}: {e(r["reason"])}</div>{auth}'
                f'<div>{e(text) if text else "<span class=no>No abstract: open the link.</span>"}'
                "</div></div>")
    (a.dir / "local").mkdir(exist_ok=True)
    (a.dir / "local" / "verification-aid.html").write_text("\n".join(out))
    print(f"{len(rows)} records, {sum(bool(ab.get(r['openalex_id'])) for r in rows)} with abstract")


if __name__ == "__main__":
    main()
