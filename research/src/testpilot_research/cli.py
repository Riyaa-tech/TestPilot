"""``tp-data``: command-line entry point for the research pipeline.

Each data source registers a subcommand (added milestone by milestone)::

    tp-data info                 show data folder and what has been processed
"""

from __future__ import annotations

import argparse
import sys

from testpilot_research import __version__
from testpilot_research.paths import data_dir


def _info(_: argparse.Namespace) -> int:
    root = data_dir()
    print(f"testpilot-research {__version__}")
    print(f"data dir: {root}")
    processed = root / "processed"
    if processed.exists():
        for source in sorted(p for p in processed.iterdir() if p.is_dir()):
            tables = sorted(f.name for f in source.glob("*.parquet"))
            print(f"  {source.name}: {', '.join(tables) or '(no tables)'}")
    else:
        print("  nothing processed yet")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="tp-data", description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("info", help="show data folder and processed sources").set_defaults(func=_info)
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
