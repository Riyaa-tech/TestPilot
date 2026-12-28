"""Independent audit of E7 (docs/16), written before the E7 results were seen.

    research/.venv/bin/python research/audit/e7_check.py research/results

Recomputes the decision-relevant numbers from the raw per-job (E7a) and per-bug (E7b) files
with code that does not use ``e7_common``, ``e7a_lopo.analyze`` or ``e7b_defects4j.analyze``,
and compares them with the stored outputs. Cross-checks against earlier results:

* P-seen (frozen fold B model, same rows) must reproduce E3 fold B's P numbers
  (``e3_policies_tcpci.csv``): failing jobs, catch rate.
* B2 on Defects4J must reproduce the E1 re-run's fully covered value bug by bug.
* P-frozen must send every Defects4J bug to the full suite ("little history").

Exit 1 on any disagreement.
"""

from __future__ import annotations

import csv
import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd
from scipy.stats import binomtest, wilcoxon

PROBLEMS: list[str] = []


def check(name: str, ok: bool, detail: str = "") -> None:
    print(f"{'OK  ' if ok else 'FAIL'} {name}{': ' + detail if detail else ''}")
    if not ok:
        PROBLEMS.append(name)


def close(a: float, b: float, tol: float = 1e-9) -> bool:
    return abs(float(a) - float(b)) <= tol


def e7a(results: Path) -> None:
    d = results / "e7" / "e7a"
    jobs = pd.read_parquet(d / "e7a_jobs.parquet")
    pooled = pd.read_csv(d / "e7a_pooled.csv").set_index("method")
    hyp = json.loads((d / "e7a_hypotheses.json").read_text())
    projects = pd.read_csv(d / "e7a_projects.csv")

    check("E7a: every listed project has results",
          set(jobs["project"]) == set(projects["project"]), f"{len(projects)} projects")
    for m, g in jobs.groupby("method"):
        failing = g[g["failing"]]
        catch = failing["caught"].mean()
        time = g["dur_sel"].sum() / g["dur"].sum()
        check(f"E7a pooled {m}", close(catch, pooled.loc[m, "catch"])
              and close(time, pooled.loc[m, "time"]), f"catch {catch:.4f} time {time:.4f}")

    # H1 point estimate and rule (the interval itself is re-derived below)
    main = jobs[(jobs["method"] == "P_lopo@0.95") & jobs["failing"]]
    catch = main["caught"].mean()
    check("E7a H1 point", close(catch, hyp["H1"]["pooled_catch"]), f"{catch:.4f}")
    # independent cluster bootstrap with a different seed: the stored interval should agree
    # to about 0.01 (Monte Carlo error), and the H1 verdict should not depend on the seed
    by_p = main.groupby("project")["caught"].agg(["sum", "size"])
    rng = np.random.default_rng(12345)
    idx = rng.integers(0, len(by_p), size=(4000, len(by_p)))
    sims = by_p["sum"].to_numpy()[idx].sum(1) / by_p["size"].to_numpy()[idx].sum(1)
    lo = float(np.percentile(sims, 2.5))
    check("E7a H1 interval (other seed, within 0.01)", abs(lo - hyp["H1"]["ci_low"]) <= 0.01,
          f"low {lo:.4f} vs stored {hyp['H1']['ci_low']:.4f}")
    verdict = catch >= 0.93 and hyp["H1"]["ci_low"] >= 0.90
    check("E7a H1 verdict", verdict == hyp["H1"]["supported"], f"supported={verdict}")
    if (catch >= 0.93) and ((lo >= 0.90) != (hyp["H1"]["ci_low"] >= 0.90)):
        print("NOTE H1 verdict is sensitive to the bootstrap seed (interval near 0.90)")

    # H2
    big = projects.loc[projects["failing_test_jobs"] >= 10, "project"]
    below = []
    for q in big:
        f = main[main["project"] == q]
        if f["caught"].mean() < 0.80:
            below.append(q)
    check("E7a H2", sorted(below) == sorted(hyp["H2"]["below_0.80"])
          and (len(below) == 0) == hyp["H2"]["supported"], f"{len(big)} judged, below {below}")

    # cross-check: P-seen = E3 fold B P (same frozen model, same rows)
    with (results / "e3_policies_tcpci.csv").open() as f:
        e3 = {(r["method"], r["target"]): r for r in csv.DictReader(f) if r["fold"] == "B"}
    for t in ("0.9", "0.95", "0.99"):
        g = jobs[jobs["method"] == f"P_seen@{t}"]
        r = e3[("P", t)]
        n_fail = int(g["failing"].sum())
        catch = g.loc[g["failing"], "caught"].mean()
        check(f"E7a P-seen@{t} = E3 fold B P", n_fail == int(r["failing_jobs"])
              and round(catch, 4) == float(r["failing_jobs_caught"]),
              f"failing {n_fail} vs {r['failing_jobs']}, catch {catch:.4f} vs "
              f"{r['failing_jobs_caught']}")


def e7b(results: Path) -> None:
    d = results / "e7" / "e7b"
    per_bug = pd.read_csv(d / "e7b_per_bug.csv")
    hyp = json.loads((d / "e7b_hypotheses.json").read_text())
    e1 = pd.read_csv(results / "e7" / "e1_rerun" / "e1_d4j_static.csv")
    excluded = pd.read_csv(d / "e7b_excluded.csv")
    n_bugs = per_bug.groupby("approach").size()
    check("E7b: every approach covers the same bugs", n_bugs.nunique() == 1,
          f"{n_bugs.iloc[0]} bugs, {len(excluded)} excluded")
    check("E7b: evaluated + excluded = E1 re-run bugs",
          n_bugs.iloc[0] + len(excluded) == len(e1))

    e1_cols = e1.rename(columns={c: f"{c}_e1" for c in e1.columns
                                 if c not in ("project", "bug_id")})
    b2 = per_bug[per_bug["approach"] == "B2_static"].merge(e1_cols, on=["project", "bug_id"])
    e1_cover = b2["trigger_found_e1"] == b2["trigger_classes_e1"]
    check("E7b: B2 fully covered = E1 re-run, bug by bug",
          bool((b2["fully_covered"] == e1_cover).all()),
          f"{int((b2['fully_covered'] != e1_cover).sum())} differ")
    check("E7b: B2 class share = E1 selected/test_classes (where class lists agree)",
          bool(np.allclose(b2.loc[b2["test_classes"] == b2["test_classes_e1"], "class_share"],
                           (b2["selected_e1"] / b2["test_classes_e1"])
                           [b2["test_classes"] == b2["test_classes_e1"]])),
          f"{int((b2['test_classes'] != b2['test_classes_e1']).sum())} bugs with extra classes")
    frozen = per_bug[per_bug["approach"] == "P_frozen"]
    check("E7b: P-frozen is FULL for every bug", bool((frozen["decision"] == "FULL").all()),
          frozen["reason"].value_counts().to_dict().__repr__())

    cold = per_bug[per_bug["approach"] == "P_cold"].set_index(["project", "bug_id"]).sort_index()
    stat = b2.set_index(["project", "bug_id"]).sort_index()
    n = len(cold)
    fc = int(cold["fully_covered"].sum())
    ci = binomtest(fc, n).proportion_ci(0.95, method="exact")
    h5 = fc / n >= 0.95 and ci.low >= 0.90
    check("E7b H5", close(fc / n, hyp["H5"]["fully_covered_share"]) and close(
        ci.low, hyp["H5"]["ci_low"], 1e-6) and h5 == hyp["H5"]["supported"],
        f"{fc}/{n} = {fc / n:.4f}, CI low {ci.low:.4f}, supported={h5}")
    diff = (cold["class_share"] - stat["class_share"]).to_numpy()
    med = float(np.median(diff))
    p = float(wilcoxon(diff).pvalue) if (diff != 0).any() else 1.0
    only_static = int((~cold["fully_covered"] & stat["fully_covered"]).sum())
    safety = (fc / n >= stat["fully_covered"].mean() - 0.02) and only_static / n <= 0.01
    stored = hyp["H6"]
    # cost condition needs the stored bootstrap interval for the median difference
    paired = json.loads((d / "e7b_paired.json").read_text())
    cost = med <= -0.10 and paired["median_diff_ci"][1] < 0 and p < 0.05
    check("E7b H6", close(med, paired["median_class_share_diff"]) and close(p, paired["wilcoxon_p"])
          and cost == stored["cost_condition"] and safety == stored["safety_condition"],
          f"median diff {med:.4f}, Wilcoxon p {p:.3g}, only-static {only_static}, "
          f"cost={cost}, safety={safety}")


def main(argv: list[str]) -> int:
    results = Path(argv[0])
    e7a(results)
    e7b(results)
    print(f"{len(PROBLEMS)} problems")
    return 1 if PROBLEMS else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
