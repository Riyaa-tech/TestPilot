"""Paper figures, drawn only from committed result files (no new computation of results).

    research/.venv/bin/python -m testpilot_research.figures --results research/results \
        --out docs/paper/figures

Needs the optional ``figures`` extra (matplotlib). Writes PDF (for the paper) and PNG (for
review) per figure. Light mode, static: identity is carried by direct labels, not colour alone.
"""

from __future__ import annotations

import argparse
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402
import pandas as pd  # noqa: E402

# Reference palette (dataviz skill, light mode): first three categorical slots, text inks.
BLUE, ORANGE, AQUA = "#257de0", "#f47230", "#00b894"
INK, INK2, GRID, SURFACE = "#191919", "#666666", "#e6e6e6", "#ffffff"


def style() -> None:
    plt.rcParams.update({
        "font.size": 8, "axes.edgecolor": INK2, "axes.labelcolor": INK, "text.color": INK,
        "xtick.color": INK2, "ytick.color": INK2, "axes.grid": True, "grid.color": GRID,
        "grid.linewidth": 0.6, "axes.spines.top": False, "axes.spines.right": False,
        "axes.facecolor": SURFACE, "figure.facecolor": SURFACE, "legend.frameon": False,
        "pdf.fonttype": 42, "lines.solid_capstyle": "round"})


def save(fig, out: Path, name: str) -> None:
    out.mkdir(parents=True, exist_ok=True)
    fig.savefig(out / f"{name}.pdf", bbox_inches="tight", metadata={"CreationDate": None})
    fig.savefig(out / f"{name}.png", dpi=200, bbox_inches="tight")
    plt.close(fig)


def fig_tradeoff(results: Path, out: Path) -> None:
    """Fig. 1: catch vs test time on TCP-CI (M7). Curves are descriptive sweeps on the test
    windows; markers are the tuned operating points at target 0.95."""
    curves = pd.read_csv(results / "e3_curves_tcpci.csv")
    points = pd.read_csv(results / "e3_matched_time_tcpci.csv")
    fig, ax = plt.subplots(figsize=(3.5, 2.7))
    series = [("B4_cost_aware", "cost-aware ranking", BLUE),
              ("B4_ml", "ranking by p", ORANGE), ("P", "P (layers 0–3)", AQUA)]
    label_at = {"B4_cost_aware": (0.16, 0.985), "B4_ml": (0.12, 0.66), "P": (0.40, 0.60)}
    for method, label, colour in series:
        c = curves[curves.method == method].sort_values("time_run_share")
        ax.plot(c.time_run_share, c.failing_jobs_caught, color=colour, lw=2)
        pt = points[(points.method == method) & (points.target == 0.95)].iloc[0]
        ax.plot(pt.time_run_share, pt.failing_jobs_caught, "o", ms=6, color=colour,
                mec=SURFACE, mew=1.5, zorder=5)
        ax.text(*label_at[method], label, color=INK, fontsize=7.5)
        ax.plot([], [], color=colour, lw=2, label=label)
    for method, label, dx in [("B2_static", "static (B2)", 0.02), ("B3_history",
                                                                  "history (B3)", 0.02)]:
        pt = points[points.method == method].iloc[0]
        ax.plot(pt.time_run_share, pt.failing_jobs_caught, "s", ms=5, color=INK2)
        ax.text(pt.time_run_share + dx, pt.failing_jobs_caught, label, color=INK2,
                fontsize=7, va="center")
    ax.axhline(0.95, color=INK2, lw=0.8, ls=(0, (3, 3)))
    ax.text(0.99, 0.94, "target 0.95", ha="right", va="top", fontsize=6.5, color=INK2)
    ax.set_xlim(0, 1)
    ax.set_ylim(0.3, 1.01)
    ax.set_xlabel("share of full-suite test time run")
    ax.set_ylabel("share of failing jobs caught")
    ax.legend(loc="lower right", fontsize=7)
    save(fig, out, "fig1_tradeoff_tcpci")


def fig_e7a(results: Path, out: Path) -> None:
    """Fig. 3: E7a per-project catch at target 0.95 with exact 95% intervals (exploratory)."""
    pp = pd.read_csv(results / "e7" / "e7a" / "e7a_per_project.csv")
    lopo = pp[pp.method == "P_lopo@0.95"].sort_values("failing_jobs")
    seen = pp[pp.method == "P_seen@0.95"].set_index("project")
    fig, ax = plt.subplots(figsize=(3.5, 4.2))
    y = list(range(len(lopo)))
    up = [i + 0.17 for i in y]  # held-out row sits slightly above the seen row
    down = [i - 0.17 for i in y]
    for i, r in zip(up, lopo.itertuples(), strict=True):
        ax.plot([r.catch_ci_low, r.catch_ci_high], [i, i], color=BLUE, lw=2, alpha=0.35)
    ax.plot(lopo.catch, up, "o", ms=5, color=BLUE, label="P, project held out (P-LOPO)")
    ax.plot(seen.loc[lopo.project, "catch"], down, "D", ms=4, mfc=SURFACE, mec=ORANGE,
            mew=1.5, label="P, project seen (P-seen)", ls="none")
    ax.axvline(0.80, color=INK2, lw=0.8, ls=(0, (3, 3)))
    ax.text(0.79, len(lopo) - 0.2, "H2 floor 0.80", ha="right", fontsize=6.5, color=INK2)
    names = [f"{p.split('/')[1]} ({n})" + ("" if j else " *")
             for p, n, j in zip(lopo.project, lopo.failing_jobs, lopo.judged_alone,
                                strict=True)]
    ax.set_yticks(y, names, fontsize=6.5)
    ax.set_xlim(0, 1.02)
    ax.set_xlabel("share of failing jobs caught (exact 95% CI)")
    ax.grid(axis="y", visible=False)
    ax.legend(loc="upper center", bbox_to_anchor=(0.45, -0.12), fontsize=7, ncol=1)
    save(fig, out, "fig3_e7a_per_project")


def fig_ceiling(results: Path, out: Path) -> None:
    """Fig. 2: E6 ceiling on TCP-CI, share of the suite ranked at or above each failing job's
    best failing test (cumulative, log x)."""
    e6 = pd.read_csv(results / "e6_ceiling_tcpci.csv")
    fig, ax = plt.subplots(figsize=(3.5, 2.5))
    for score, label, colour, at, ha in [("p", "ranking by p", ORANGE, (0.0085, 0.62), "right"),
                                         ("cost", "cost-aware ranking", BLUE, (0.045, 0.40),
                                          "left")]:
        s = e6[e6.score == score].needed_share.sort_values().reset_index(drop=True)
        frac = (s.index + 1) / len(s)
        ax.step(s, frac, where="post", color=colour, lw=2)
        ax.text(*at, label, color=INK, fontsize=7.5, ha=ha)
        ax.plot([], [], color=colour, lw=2, label=label)
    ax.set_xscale("log")
    ax.set_xlim(left=max(1e-4, e6.needed_share[e6.needed_share > 0].min() * 0.8), right=1)
    ax.set_ylim(0, 1.01)
    ax.set_xlabel("share of tests that must run to catch the job (log scale)")
    ax.set_ylabel("share of failing jobs")
    ax.legend(loc="upper left", fontsize=7)
    save(fig, out, "fig2_ceiling_tcpci")


def main(argv: list[str] | None = None) -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--results", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    a = ap.parse_args(argv)
    style()
    fig_tradeoff(a.results, a.out)
    fig_e7a(a.results, a.out)
    fig_ceiling(a.results, a.out)


if __name__ == "__main__":
    main()
