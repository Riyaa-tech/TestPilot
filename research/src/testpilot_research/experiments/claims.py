"""Score the pre-registered claims C1-C10 (docs/07, section 2) from result files.

Every rule below is copied from docs/07 and applied mechanically; nothing is tuned here.

Usage:
    python -m testpilot_research.experiments.claims --results results --tag _tcpci
"""

from __future__ import annotations

import argparse
import ast
from pathlib import Path

import pandas as pd


def _pooled(policies: pd.DataFrame, method: str, target: float | None) -> pd.Series:
    rows = policies[(policies["fold"] == "pooled") & (policies["method"] == method)]
    rows = rows[rows["target"].isna()] if target is None else rows[rows["target"] == target]
    if len(rows) != 1:
        raise ValueError(f"expected one pooled row for {method}@{target}, got {len(rows)}")
    return rows.iloc[0]


def _full_share(decisions: pd.DataFrame, method: str) -> float:
    rows = decisions[(decisions["method"] == method) & (decisions["decision"] == "FULL")]
    return float(rows["share"].sum())


def part_a(results: Path, tag: str) -> list[dict]:
    policies = pd.read_csv(results / f"e3_policies{tag}.csv")
    decisions = pd.read_csv(results / f"e3_decisions{tag}.csv")
    matched = pd.read_csv(results / f"e3_matched_time{tag}.csv")
    novelty = pd.read_csv(results / f"e3_novelty{tag}.csv")
    paired = pd.read_csv(results / f"e3_paired{tag}.csv")
    out = []

    full = {m: _full_share(decisions, m) for m in ("B5_80_50_calibrated", "B5_80_50_balanced")}
    out.append({"claim": "C1", "confirmed": all(v >= 0.80 for v in full.values()),
                "evidence": ", ".join(f"{m} FULL {v:.3f}" for m, v in full.items())})

    b4 = {t: float(_pooled(policies, "B4_ml", t)["failing_jobs_caught"]) for t in (0.9, 0.95)}
    out.append({"claim": "C2", "confirmed": all(b4[t] < t for t in b4),
                "evidence": ", ".join(f"B4@{t} catch {v:.3f}" for t, v in b4.items())})

    ok, ev3 = True, []
    for t in (0.9, 0.95):
        p = float(_pooled(policies, "P", t)["failing_jobs_caught"])
        row = paired[(paired["a"] == f"P@{t}") & (paired["b"] == f"B4_ml@{t}")].iloc[0]
        low = ast.literal_eval(row["time_diff_ci"])[0]
        ok &= (t - p) < (t - b4[t]) and low > 0
        ev3.append(f"@{t}: P {p:.3f} vs B4 {b4[t]:.3f}, time P-B4 {row['time_diff']:.3f} "
                   f"CI {row['time_diff_ci']}")
    out.append({"claim": "C3", "confirmed": bool(ok), "evidence": "; ".join(ev3)})

    row = matched[(matched["method"] == "P") & (matched["target"] == 0.95)].iloc[0]
    cost, p_best = row["B4_cost_aware_best_at_same_time"], row["P_best_at_same_time"]
    out.append({"claim": "C4", "confirmed": bool(cost >= p_best - 0.01),
                "evidence": f"at P@0.95 time {row['time_run_share']:.3f}: B4_cost best "
                            f"{cost:.3f}, P best {p_best:.3f}"})

    c99 = _pooled(policies, "B4_cost_aware", 0.99)
    p95 = _pooled(policies, "P", 0.95)
    ok = (c99["failing_jobs_caught"] >= p95["failing_jobs_caught"] - 0.02
          and c99["time_run_share"] < p95["time_run_share"])
    out.append({"claim": "C5", "confirmed": bool(ok),
                "evidence": f"B4_cost@0.99 {c99['failing_jobs_caught']:.3f}/"
                            f"{c99['time_run_share']:.3f} vs P@0.95 "
                            f"{p95['failing_jobs_caught']:.3f}/{p95['time_run_share']:.3f}"})

    nov = novelty[(novelty["method"] == "B4_cost_aware") & (novelty["target"] == 0.95)]
    new = nov[nov["group"].str.startswith("new code")].iloc[0]
    plain = nov[nov["group"] == "no new or untested code"].iloc[0]
    out.append({"claim": "C6",
                "confirmed": bool(new["failing_jobs_caught"]
                                  >= plain["failing_jobs_caught"] - 0.05),
                "evidence": f"B4_cost@0.95 new code {new['failing_jobs_caught']:.3f} "
                            f"(n={new['failing_jobs']}) vs none "
                            f"{plain['failing_jobs_caught']:.3f} (n={plain['failing_jobs']})"})
    return out


def part_b(results: Path, tag: str) -> list[dict]:
    table = pd.read_csv(results / f"e4_confirm_{tag.lstrip('_')}.csv")
    mean = table.groupby(["config", "method"])[["catch", "time"]].mean()
    ok, ev7 = True, []
    for config in ("cost@0.95", "p@0.95"):
        b, f = mean.loc[(config, "B")], mean.loc[(config, "fixed+full")]
        ok &= b["catch"] <= f["catch"] + 0.01 and b["time"] > f["time"]
        ev7.append(f"{config}: B {b['catch']:.3f}/{b['time']:.3f} vs fixed+full "
                   f"{f['catch']:.3f}/{f['time']:.3f}")
    oracle = mean.loc[("cost@0.95", "B_oracle")]
    return [{"claim": "C7", "confirmed": bool(ok), "evidence": "; ".join(ev7)},
            {"claim": "C8", "confirmed": bool(oracle["catch"] < 0.95),
             "evidence": f"B_oracle cost@0.95 catch {oracle['catch']:.3f}, "
                         f"time {oracle['time']:.3f}"}]


def part_c(results: Path) -> list[dict]:
    table = pd.read_csv(results / "e5_cross_project.csv")
    pooled = table[table["project"] == "ALL"].set_index("model")
    per = table[table["project"] != "ALL"].pivot(index="project", columns="model",
                                                 values=["pr_auc", "failing_jobs"])
    big = per[per[("failing_jobs", "seen")] >= 5]
    wins = int((big[("pr_auc", "seen")] > big[("pr_auc", "lopo")]).sum())
    seen, lopo = pooled.loc["seen"], pooled.loc["lopo"]
    c9 = seen["pr_auc"] > lopo["pr_auc"] and wins > len(big) / 2
    gap_seen, gap_lopo = abs(seen["catch"] - 0.95), abs(lopo["catch"] - 0.95)
    c10 = gap_lopo > gap_seen or (lopo["catch"] >= seen["catch"] - 0.01
                                  and lopo["time"] > seen["time"] + 0.05)
    return [{"claim": "C9", "confirmed": bool(c9),
             "evidence": f"pooled PR-AUC seen {seen['pr_auc']:.4f} vs LOPO "
                         f"{lopo['pr_auc']:.4f}; seen wins {wins}/{len(big)} projects "
                         f"with >= 5 failing jobs"},
            {"claim": "C10", "confirmed": bool(c10),
             "evidence": f"catch/time seen {seen['catch']:.3f}/{seen['time']:.3f}, "
                         f"LOPO {lopo['catch']:.3f}/{lopo['time']:.3f}"}]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--results", required=True, type=Path)
    parser.add_argument("--tag", default="_tcpci")
    args = parser.parse_args(argv)
    claims = pd.DataFrame(part_a(args.results, args.tag) + part_b(args.results, args.tag)
                          + part_c(args.results))
    claims.to_csv(args.results / f"claims{args.tag}.csv", index=False)
    with pd.option_context("display.width", 250, "display.max_colwidth", 200):
        print(claims.to_string(index=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
