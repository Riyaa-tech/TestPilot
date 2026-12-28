"""Independent re-check of the stored research results (docs/14).

    python3 research/audit/claims_check.py research/results

1. Recomputes the pre-registered claims C1-C10 (docs/07 section 2) from the committed result
   files, with code that does not use ``claims.py``, and compares with ``claims_tcpci.csv``.
2. Re-checks the SUBTYPE ablation (``e1_ablation_paired.csv``): misses, exact McNemar test and
   paired differences in the share of test classes selected.

Standard library only. Exit code 1 if any verdict differs from the stored one.
"""

from __future__ import annotations

import csv
import statistics
import sys
from math import comb
from pathlib import Path


def rows(folder: Path, name: str) -> list[dict[str, str]]:
    with (folder / name).open(newline="") as f:
        return list(csv.DictReader(f))


def low(ci: str) -> float:
    return float(ci.strip("()").split(",")[0])


def claims(folder: Path) -> dict[str, tuple[bool, str]]:
    pol = {(r["method"], r["target"]): r for r in rows(folder, "e3_policies_tcpci.csv")
           if r["fold"] == "pooled"}

    def get(method: str, target: str, key: str) -> float:
        return float(pol[(method, target)][key])

    out: dict[str, tuple[bool, str]] = {}
    cal = get("B5_80_50_calibrated", "", "jobs_full")
    bal = get("B5_80_50_balanced", "", "jobs_full")
    out["C1"] = (cal >= 0.8 and bal >= 0.8, f"FULL share calibrated {cal}, balanced {bal}")

    c90 = get("B4_ml", "0.9", "failing_jobs_caught")
    c95 = get("B4_ml", "0.95", "failing_jobs_caught")
    out["C2"] = (c90 < 0.9 and c95 < 0.95, f"B4 catch {c90} @0.90, {c95} @0.95")

    paired = {(r["a"], r["b"]): r for r in rows(folder, "e3_paired_tcpci.csv")}
    ok, notes = True, []
    for t in ("0.9", "0.95"):
        gap_p = float(t) - get("P", t, "failing_jobs_caught")
        gap_b = float(t) - get("B4_ml", t, "failing_jobs_caught")
        ci_low = low(paired[(f"P@{t}", f"B4_ml@{t}")]["time_diff_ci"])
        ok = ok and gap_p < gap_b and ci_low > 0
        notes.append(f"@{t}: target gap P {gap_p:.4f} vs B4 {gap_b:.4f}, time CI low {ci_low}")
    out["C3"] = (ok, "; ".join(notes))

    curves = rows(folder, "e3_curves_tcpci.csv")
    t_p = get("P", "0.95", "time_run_share")

    def best(method: str) -> float:
        return max(float(r["failing_jobs_caught"]) for r in curves
                   if r["method"] == method and float(r["time_run_share"]) <= t_p + 1e-12)

    b_cost, b_p = best("B4_cost_aware"), best("P")
    out["C4"] = (b_cost >= b_p - 0.01,
                 f"at time {t_p}: cost-aware best {b_cost:.4f}, P best {b_p:.4f}")

    c99 = get("B4_cost_aware", "0.99", "failing_jobs_caught")
    t99 = get("B4_cost_aware", "0.99", "time_run_share")
    c_p = get("P", "0.95", "failing_jobs_caught")
    out["C5"] = (c99 >= c_p - 0.02 and t99 < t_p, f"cost@0.99 {c99}/{t99} vs P@0.95 {c_p}/{t_p}")

    nov = {(r["group"], r["method"], r["target"]): r for r in rows(folder, "e3_novelty_tcpci.csv")}
    new = float(nov[("new code (class/method/signature)", "B4_cost_aware", "0.95")]
                ["failing_jobs_caught"])
    other = float(nov[("no new or untested code", "B4_cost_aware", "0.95")]
                  ["failing_jobs_caught"])
    out["C6"] = (new >= other - 0.05, f"new code {new} vs other {other}")

    e4 = rows(folder, "e4_confirm_tcpci.csv")

    def mean(config: str, method: str, key: str) -> float:
        return statistics.mean(float(r[key]) for r in e4
                               if r["config"] == config and r["method"] == method)

    ok, notes = True, []
    for config in ("cost@0.95", "p@0.95"):
        b_c, f_c = mean(config, "B", "catch"), mean(config, "fixed+full", "catch")
        b_t, f_t = mean(config, "B", "time"), mean(config, "fixed+full", "time")
        ok = ok and b_c <= f_c + 0.01 and b_t > f_t
        notes.append(f"{config}: B {b_c:.4f}/{b_t:.4f} vs fixed+full {f_c:.4f}/{f_t:.4f}")
    out["C7"] = (ok, "; ".join(notes))
    oracle = mean("cost@0.95", "B_oracle", "catch")
    out["C8"] = (oracle < 0.95, f"B_oracle catch {oracle:.4f}")

    e5 = rows(folder, "e5_cross_project.csv")
    pooled = {r["model"]: r for r in e5 if r["project"] == "ALL"}
    projects: dict[str, dict[str, dict[str, str]]] = {}
    for r in e5:
        if r["project"] != "ALL":
            projects.setdefault(r["project"], {})[r["model"]] = r
    eligible = [p for p, d in projects.items() if int(d["seen"]["failing_jobs"]) >= 5]
    wins = sum(float(projects[p]["seen"]["pr_auc"]) > float(projects[p]["lopo"]["pr_auc"])
               for p in eligible)
    seen, lopo = float(pooled["seen"]["pr_auc"]), float(pooled["lopo"]["pr_auc"])
    out["C9"] = (seen > lopo and wins > len(eligible) / 2,
                 f"pooled PR-AUC {seen:.4f} vs {lopo:.4f}; seen wins {wins} of {len(eligible)}")
    s_c, l_c = float(pooled["seen"]["catch"]), float(pooled["lopo"]["catch"])
    s_t, l_t = float(pooled["seen"]["time"]), float(pooled["lopo"]["time"])
    c10 = abs(l_c - 0.95) > abs(s_c - 0.95) or (l_c >= s_c - 0.01 and l_t > s_t + 0.05)
    out["C10"] = (c10, f"catch/time seen {s_c:.4f}/{s_t:.4f}, LOPO {l_c:.4f}/{l_t:.4f}")
    return out


def ablation(folder: Path) -> list[str]:
    a = rows(folder, "e1_ablation_paired.csv")
    full = [r["caught_full"] == "True" for r in a]
    uses = [r["caught_uses"] == "True" for r in a]
    only_full = sum(f and not u for f, u in zip(full, uses, strict=True))
    only_uses = sum(u and not f for f, u in zip(full, uses, strict=True))
    n = only_full + only_uses
    tail = sum(comb(n, k) for k in range(min(only_full, only_uses) + 1))
    p = min(1.0, 2 * tail / 2 ** n) if n else 1.0
    diffs = [float(r["selected_share_full"]) - float(r["selected_share_uses"]) for r in a]
    return [f"bugs {len(a)}; caught with SUBTYPE {sum(full)}, USES only {sum(uses)}",
            f"discordant {only_full} vs {only_uses}; exact McNemar p = {p:.3f}",
            f"selected-share difference per bug: median {statistics.median(diffs):.3f}, "
            f"mean {statistics.mean(diffs):.3f}, > 0.10 in {sum(d > 0.10 for d in diffs)} bugs"]


def main(argv: list[str]) -> int:
    folder = Path(argv[1]) if len(argv) > 1 else Path("research/results")
    stored = {r["claim"]: r["confirmed"] == "True" for r in rows(folder, "claims_tcpci.csv")}
    result = claims(folder)
    for claim, (ok, note) in result.items():
        same = "matches" if ok == stored[claim] else "DIFFERS"
        print(f"{claim:4} {'confirmed' if ok else 'not confirmed':13} ({same} stored)  {note}")
    print(f"confirmed: {sum(ok for ok, _ in result.values())} of {len(result)}")
    print("SUBTYPE ablation:")
    for line in ablation(folder):
        print("  " + line)
    return 0 if all(ok == stored[c] for c, (ok, _) in result.items()) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
