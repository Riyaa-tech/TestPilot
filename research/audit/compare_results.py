"""Compare a re-run's result files with the originals, number by number (docs/15 §5, level 2).

    python3 research/audit/compare_results.py ORIGINAL_DIR RERUN_DIR FILE [FILE ...]

CSV: same columns, same row order; numbers must agree when rounded to 4 decimals, text must be
equal. JSON: same structure; numbers likewise. Prints every difference; exit 1 if any.
Standard library only.
"""

from __future__ import annotations

import csv
import json
import math
import sys
from pathlib import Path


def same(a: str, b: str, places: int = 4) -> bool:
    if a == b:
        return True
    try:
        x, y = float(a), float(b)
    except ValueError:
        return False
    if math.isnan(x) and math.isnan(y):
        return True
    return round(x, places) == round(y, places)


def compare_csv(old: Path, new: Path) -> list[str]:
    with old.open(newline="") as f:
        a = list(csv.reader(f))
    with new.open(newline="") as f:
        b = list(csv.reader(f))
    if a[:1] != b[:1]:
        return [f"{old.name}: columns differ"]
    if len(a) != len(b):
        return [f"{old.name}: {len(a) - 1} rows vs {len(b) - 1}"]
    out = []
    for i, (ra, rb) in enumerate(zip(a[1:], b[1:], strict=True), start=2):
        for col, x, y in zip(a[0], ra, rb, strict=True):
            if not same(x, y):
                out.append(f"{old.name} line {i} {col}: {x} vs {y}")
    return out


def compare_json(a, b, where: str) -> list[str]:
    if isinstance(a, dict) and isinstance(b, dict):
        if a.keys() != b.keys():
            return [f"{where}: keys differ {sorted(set(a) ^ set(b))}"]
        return [d for k in a for d in compare_json(a[k], b[k], f"{where}.{k}")]
    if isinstance(a, list) and isinstance(b, list):
        if len(a) != len(b):
            return [f"{where}: length {len(a)} vs {len(b)}"]
        return [d for i, (x, y) in enumerate(zip(a, b, strict=True))
                for d in compare_json(x, y, f"{where}[{i}]")]
    return [] if same(str(a), str(b)) else [f"{where}: {a} vs {b}"]


def main(argv: list[str]) -> int:
    old_dir, new_dir, *names = map(Path, argv)
    problems, cells = [], 0
    for name in names:
        old, new = old_dir / name, new_dir / name
        if not new.exists():
            problems.append(f"{name}: missing in re-run")
            continue
        if name.suffix == ".json":
            problems += compare_json(json.loads(old.read_text()), json.loads(new.read_text()),
                                     name.name)
        else:
            problems += compare_csv(old, new)
            with old.open(newline="") as f:
                cells += sum(len(r) for r in csv.reader(f))
        print(f"{name}: checked")
    for p in problems[:50]:
        print("DIFF", p)
    print(f"{len(names)} files, {cells} CSV cells, {len(problems)} differences")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
