"""``tp-data``: command-line entry point for the research pipeline.

Each data source registers a subcommand (added milestone by milestone)::

    tp-data info                 show data folder and what has been processed
    tp-data defects4j --root D   load Defects4J metadata from a defects4j checkout
    tp-data tcpci --root D       load TCP-CI test histories (D = unpacked datasets/ folder)
    tp-data rtptorrent --root D  load RTPTorrent test histories (D = unpacked folder)
    tp-data discover             screen GitHub Java projects for our own data collection
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

from testpilot_research import __version__
from testpilot_research.paths import data_dir, processed_dir

RESULTS_DIR = Path(__file__).resolve().parents[2] / "results"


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


def _defects4j(args: argparse.Namespace) -> int:
    from testpilot_research.sources import defects4j

    root = Path(args.root)
    bugs = defects4j.load_bugs(root)
    out = processed_dir("defects4j")
    out.mkdir(parents=True, exist_ok=True)
    bugs.to_parquet(out / "bugs.parquet", index=False)
    defects4j.manifest(root).write(out)

    summary = defects4j.summarize(bugs)
    RESULTS_DIR.mkdir(exist_ok=True)
    summary.to_csv(RESULTS_DIR / "defects4j_summary.csv")
    active = bugs[bugs["active"]]
    print(summary.to_string())
    print(f"\nactive bugs: {len(active)} in {active['project'].nunique()} projects; "
          f"deprecated: {int((~bugs['active']).sum())}")
    print(f"written: {out / 'bugs.parquet'}, {RESULTS_DIR / 'defects4j_summary.csv'}")
    return 0


def _tcpci(args: argparse.Namespace) -> int:
    from testpilot_research.sources import tcpci

    runs = tcpci.load_all(Path(args.root))
    out = processed_dir("tcpci")
    out.mkdir(parents=True, exist_ok=True)
    runs.to_parquet(out / "test_runs.parquet", index=False)
    tcpci.manifest(Path(args.archive) if args.archive else None).write(out)

    summary = tcpci.summarize(runs)
    RESULTS_DIR.mkdir(exist_ok=True)
    summary.to_csv(RESULTS_DIR / "tcpci_summary.csv")
    print(summary.to_string())
    print(f"\nexecutions: {len(runs)}; projects: {runs['project'].nunique()}")
    print(f"written: {out / 'test_runs.parquet'}, {RESULTS_DIR / 'tcpci_summary.csv'}")
    return 0


def _rtptorrent(args: argparse.Namespace) -> int:
    import pandas as pd

    from testpilot_research.sources import rtptorrent, tcpci

    root = Path(args.root)
    commits = rtptorrent.read_commits(root)
    frames = [rtptorrent.load_project(p, commits) for p in rtptorrent.project_folders(root)]
    runs = pd.concat(frames, ignore_index=True)
    out = processed_dir("rtptorrent")
    out.mkdir(parents=True, exist_ok=True)
    runs.to_parquet(out / "test_runs.parquet", index=False)
    rtptorrent.manifest(Path(args.archive) if args.archive else None).write(out)

    summary = tcpci.summarize(runs)  # same columns, so the two summaries line up
    tcpci_file = processed_dir("tcpci") / "test_runs.parquet"
    if tcpci_file.exists():
        tcp_projects = set(pd.read_parquet(tcpci_file, columns=["project"])["project"])
        summary["also_in_tcpci"] = summary.index.isin(tcp_projects)
    RESULTS_DIR.mkdir(exist_ok=True)
    summary.to_csv(RESULTS_DIR / "rtptorrent_summary.csv")
    print(summary.to_string())
    print(f"\nexecutions: {len(runs)}; projects: {runs['project'].nunique()}")
    return 0


def _discover(args: argparse.Namespace) -> int:
    import pandas as pd

    from testpilot_research import discovery

    rows = pd.DataFrame(discovery.discover(args.max_repos))
    RESULTS_DIR.mkdir(exist_ok=True)
    out = RESULTS_DIR / "candidate_projects.csv"
    rows.to_csv(out, index=False)
    reasons = rows["rejected_because"].fillna("").str.split("|").explode()
    print(f"screened {len(rows)}, accepted {int(rows['accepted'].sum())}")
    print(reasons[reasons != ""].value_counts().to_string())
    print(f"written: {out}")
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="tp-data", description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("info", help="show data folder and processed sources").set_defaults(func=_info)
    d4j = sub.add_parser("defects4j", help="load Defects4J bug metadata")
    d4j.add_argument("--root", required=True, help="path to a clone of github.com/rjust/defects4j")
    d4j.set_defaults(func=_defects4j)
    tcp = sub.add_parser("tcpci", help="load TCP-CI real CI test histories")
    tcp.add_argument("--root", required=True, help="folder holding one <owner@repo> folder each")
    tcp.add_argument("--archive", help="downloaded archive, to record its verified md5")
    tcp.set_defaults(func=_tcpci)
    rtp = sub.add_parser("rtptorrent", help="load RTPTorrent real CI test histories")
    rtp.add_argument("--root", required=True, help="folder holding one <owner@repo> folder each")
    rtp.add_argument("--archive", help="downloaded package.zip, to record its verified md5")
    rtp.set_defaults(func=_rtptorrent)
    disc = sub.add_parser("discover", help="screen GitHub Java projects (public metadata only)")
    disc.add_argument("--max-repos", type=int, default=300)
    disc.set_defaults(func=_discover)
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
