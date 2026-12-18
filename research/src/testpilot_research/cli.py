"""``tp-data``: command-line entry point for the research pipeline.

Each data source registers a subcommand (added milestone by milestone)::

    tp-data info                 show data folder and what has been processed
    tp-data defects4j --root D   load Defects4J metadata from a defects4j checkout
    tp-data tcpci --root D       load TCP-CI test histories (D = unpacked datasets/ folder)
    tp-data rtptorrent --root D  load RTPTorrent test histories (D = unpacked folder)
    tp-data pairs --repos D --jar J [--source tcpci]   CHANGES + PAIRS from CI commits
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


def _pairs(args: argparse.Namespace) -> int:
    import json
    import shutil
    import time

    import pandas as pd

    from testpilot_research import pairs
    from testpilot_research.schema import LabelSource
    from testpilot_research.sources.rtptorrent import ci_builds

    source = args.source
    out_dir = processed_dir(source)
    runs_file = out_dir / "test_runs.parquet"
    all_projects = set(pd.read_parquet(runs_file, columns=["project"])["project"])
    if source == "rtptorrent":
        # Projects also in TCP-CI are taken from TCP-CI (no double counting).
        tcp_projects = set(pd.read_parquet(processed_dir("tcpci") / "test_runs.parquet",
                                           columns=["project"])["project"])
        projects = sorted(all_projects - tcp_projects)
    else:
        projects = sorted(all_projects)
    if args.projects:
        projects = [p for p in projects if p in args.projects]

    # One file per project, written as soon as it is done (memory stays at one project; a
    # crash loses one project). Readers open the folder "pairs.parquet" as one table.
    parts = Path(args.work) / f"_parts_{source}"
    parts.mkdir(parents=True, exist_ok=True)
    report = []
    for project in projects:
        started = time.monotonic()
        stem = project.replace("/", "@", 1)
        done = parts / f"{stem}.report.json"
        if args.resume and done.exists():
            report.append(json.loads(done.read_text()))
            print(f"resume {project}", flush=True)
            continue
        runs = pd.read_parquet(runs_file, filters=[("project", "==", project)])
        if source == "rtptorrent":
            # RTPTorrent rows are Travis jobs; group matrix jobs of one build (docs/05 2.3).
            runs = runs.assign(ci_build=ci_builds(runs))
            repo = Path(args.repos) / project.replace("/", "@", 1)
        else:
            # TCP-CI rows are already whole CI builds; repos cloned as owner__name.git.
            repo = Path(args.repos) / (project.replace("/", "__", 1) + ".git")
        if not repo.exists():
            print(f"skip {project}: no repository at {repo}", flush=True)
            continue
        order = (runs.dropna(subset=["commit_sha"]).groupby("commit_sha")["build_seq"].min()
                 .sort_values())
        commit_pairs = pairs.commit_pairs(repo, list(order.index))
        commit_pairs = commit_pairs.assign(
            _seq=commit_pairs["change_id"].map(order)).sort_values("_seq")
        work = Path(args.work) / project.replace("/", "@", 1)
        batch = pairs.run_batch(Path(args.jar), repo, commit_pairs, work)
        changes, impacted, failed = pairs.read_batch(batch, source, project,
                                                     LabelSource.REAL_CI)
        table = pairs.build_pairs(runs, changes, impacted, LabelSource.REAL_CI)
        changes.to_parquet(parts / f"{stem}.changes.parquet", index=False)
        table.to_parquet(parts / f"{stem}.pairs.parquet", index=False)
        labelled = table.dropna(subset=["label_fails"])
        fails = labelled[labelled["label_fails"] == 1]
        report.append({
            "project": project,
            "jobs": runs["build_id"].nunique(),
            "single_commit_jobs": runs.dropna(subset=["commit_sha"])["build_id"].nunique(),
            "distinct_commits": len(order),
            "commits_in_repo_with_parent": len(commit_pairs),
            "merge_commits": int((commit_pairs["parents"] > 1).sum()),
            "analysed": len(changes),
            "analysis_failed": failed,
            "incomplete_analyses": int((~changes["analysis_complete"]).sum()),
            "pair_jobs": table["build_id"].nunique(),
            "pair_rows": len(table),
            "labelled_rows": len(labelled),
            "failing_rows": len(fails),
            "failing_jobs": fails["build_id"].nunique(),
            "failing_rows_statically_reached": int(fails["static_distance"].notna().sum()),
            "minutes": round((time.monotonic() - started) / 60, 1),
        })
        done.write_text(json.dumps(report[-1]))
        print(report[-1], flush=True)
        del runs, table, changes, impacted

    stems = [p.replace("/", "@", 1) for p in projects
             if (parts / f"{p.replace('/', '@', 1)}.pairs.parquet").exists()]
    changes = pd.concat([pd.read_parquet(parts / f"{s}.changes.parquet") for s in stems],
                        ignore_index=True)
    changes.to_parquet(out_dir / "changes.parquet", index=False)
    target = out_dir / "pairs.parquet"
    if target.is_dir():
        shutil.rmtree(target)
    elif target.exists():
        target.unlink()
    target.mkdir()
    rows = 0
    for s in stems:
        shutil.copy(parts / f"{s}.pairs.parquet", target / f"{s}.parquet")
        rows += pd.read_parquet(parts / f"{s}.pairs.parquet", columns=["project"]).shape[0]
    RESULTS_DIR.mkdir(exist_ok=True)
    name = "pairs_coverage.csv" if source == "rtptorrent" else f"pairs_coverage_{source}.csv"
    pd.DataFrame(report).to_csv(RESULTS_DIR / name, index=False)
    print(f"changes: {len(changes)}, pair rows: {rows}")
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
    prs = sub.add_parser("pairs", help="build CHANGES and PAIRS from CI commits")
    prs.add_argument("--source", choices=("rtptorrent", "tcpci"), default="rtptorrent")
    prs.add_argument("--repos", required=True, help="folder of bare Git repos")
    prs.add_argument("--jar", required=True, help="testpilot-analyzer CLI jar (batch mode)")
    prs.add_argument("--work", required=True, help="scratch folder for batch files")
    prs.add_argument("--projects", nargs="*", help="only these projects (owner/repo)")
    prs.add_argument("--resume", action="store_true", help="skip projects already written")
    prs.set_defaults(func=_pairs)
    disc = sub.add_parser("discover", help="screen GitHub Java projects (public metadata only)")
    disc.add_argument("--max-repos", type=int, default=300)
    disc.set_defaults(func=_discover)
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
