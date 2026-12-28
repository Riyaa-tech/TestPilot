"""E7b (docs/16 §3): exploratory stress test of cold-start P on Defects4J.

Inputs: the E1 re-run (per-bug CSV and each bug's full analyzer output, saved with
``d4j_static --save-analysis``), Defects4J's trigger tests and the frozen p-tcpci-v1 fold B
model with P's frozen setting at target 0.95. Nothing is fitted or tuned here.

Per bug (status ok in the E1 re-run):

* the change row uses the same formulas as the analyzer's batch summary
  (``BatchAnalysis.compact``), so features mean what they meant in training;
* one row per test class of the buggy version, with ``static_distance`` and
  ``path_has_subtype_edge`` from the impacted tests, and the never-run history encoding
  (``e7_common.cold_start``);
* approaches: B1 full suite, B2 static (impacted classes), P-cold (the "< 20 earlier builds"
  rule off via ``min_history_builds=0``; everything else frozen) and P-frozen.

A bug is **fully covered** if every trigger test class is selected (E1's ``caught``) and
**detected** if at least one is. A FULL decision runs every test, so it covers both.

Usage::

    python -m testpilot_research.experiments.e7b_defects4j --e1 <e1_rerun/e1_d4j_static.csv> \\
        --analyses <folder of Project-Id.json> --framework <defects4j/framework> \\
        --model research/models/p-tcpci-v1 --out research/results/e7/e7b
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd
from scipy import stats

from testpilot_research import evaluate as ev
from testpilot_research import policy as pol
from testpilot_research.experiments import e7_common as e7
from testpilot_research.experiments.d4j_static import normalize
from testpilot_research.experiments.e7a_lopo import load_seen
from testpilot_research.experiments.train_p_model import git_commit, sha256
from testpilot_research.sources.defects4j import trigger_tests

SEED, TARGET = 0, 0.95
APPROACHES = ("B1_full", "B2_static", "P_cold", "P_frozen")


def change_row(analysis: dict, change_id: str, project: str) -> dict:
    """CHANGES columns from a full analysis, mirroring ``BatchAnalysis.compact``."""
    files = analysis["fileChanges"]
    changed = {f["path"] for f in files if f["kind"] != "DELETED"}
    return {
        "project": project, "change_id": change_id,
        "categories": ";".join(sorted(analysis["categories"])),
        "files_changed": len(files),
        "java_main_files": sum(f["category"] == "JAVA_MAIN" for f in files),
        "java_test_files": sum(f["category"] == "JAVA_TEST" for f in files),
        "lines_added": sum(max(0, f["linesAdded"]) for f in files),
        "lines_deleted": sum(max(0, f["linesDeleted"]) for f in files),
        "changed_types": len(analysis["changedTypes"]),
        "new_types": analysis["stats"]["newTypes"],
        "new_methods": analysis["stats"]["newMethods"],
        "unreached_changed_types": len(analysis["unreachedChangedTypes"]),
        "changed_parse_problems": sum(p["path"] in changed for p in analysis["parseProblems"]),
        "analysis_complete": analysis["complete"],
        "test_classes": len(analysis["testClasses"]),
        "impacted_tests": len(analysis["impactedTests"]),
    }


def test_rows(analysis: dict, change_id: str, project: str) -> pd.DataFrame:
    """One row per test class (nested classes count as their file's class, as in E1 and
    ``pairs.top_level``); the shortest impact path decides distance and SUBTYPE flag."""
    impacted = sorted(((normalize(t["testFqn"]), t["distance"], "SUBTYPE" in t["edgeKinds"])
                       for t in analysis["impactedTests"]), key=lambda r: r[1])
    best: dict[str, tuple[int, bool]] = {}
    for name, dist, sub in impacted:
        best.setdefault(name, (dist, sub))
    classes = sorted({normalize(t["fqn"]) for t in analysis["testClasses"]} | set(best))
    rows = pd.DataFrame({
        "project": project, "build_id": change_id, "build_seq": 0, "change_id": change_id,
        "test_class": classes,
        "static_distance": [float(best[c][0]) if c in best else np.nan for c in classes],
        "path_has_subtype_edge": [float(best[c][1]) if c in best else np.nan for c in classes],
    })
    return e7.cold_start(rows)


def outcome(selected: set[str], universe: int, full: bool, triggers: set[str]) -> dict:
    found = len(triggers) if full else len(triggers & selected)
    return {"fully_covered": found == len(triggers), "detected": found >= 1,
            "class_share": 1.0 if full else len(selected) / universe,
            "triggers_found": found}


def evaluate_bug(analysis: dict, project: str, bug_id: int, triggers: set[str], model,
                 cfg_cold: pol.PolicyConfig, cfg_frozen: pol.PolicyConfig,
                 feature_names: list[str]) -> list[dict]:
    cid = f"{project}-{bug_id}"
    # each bug is its own "project" with no earlier builds (no CI history exists)
    changes = pd.DataFrame([change_row(analysis, cid, cid)])
    rows = test_rows(analysis, cid, cid)
    x = ev.features(rows, changes)
    if list(x.columns) != feature_names:
        raise RuntimeError("feature columns differ from the model's manifest")
    p = model.proba(x)
    facts = pol.change_facts(rows, changes)
    names = rows["test_class"].to_numpy()
    out = []
    base = {"project": project, "bug_id": bug_id, "test_classes": len(rows),
            "trigger_classes": len(triggers)}
    static = set(names[rows["static_distance"].notna().to_numpy()])
    out.append({**base, "approach": "B1_full", "decision": pol.FULL, "reason": "",
                **outcome(set(names), len(rows), True, triggers)})
    out.append({**base, "approach": "B2_static", "decision": "", "reason": "",
                **outcome(static, len(rows), False, triggers)})
    for label, cfg in (("P_cold", cfg_cold), ("P_frozen", cfg_frozen)):
        sel, jobs = pol.proposed(rows, facts, p, cfg)
        decision = jobs["decision"].iloc[0]
        out.append({**base, "approach": label, "decision": decision,
                    "reason": jobs["reason"].iloc[0],
                    **outcome(set(names[sel.to_numpy()]), len(rows), decision == pol.FULL,
                              triggers)})
    return out


def run(e1_csv: Path, analyses: Path, framework: Path, model_dir: Path) -> tuple[pd.DataFrame,
                                                                                  pd.DataFrame]:
    model, tuned = load_seen(model_dir)
    manifest = json.loads((model_dir / "manifest.json").read_text())
    setting = tuned[f"P@{TARGET}"]
    cfg_frozen = pol.PolicyConfig(alpha=setting["alpha"], novelty_full=setting["novelty_full"])
    cfg_cold = pol.PolicyConfig(**{**cfg_frozen.__dict__, "min_history_builds": 0})
    e1 = pd.read_csv(e1_csv)
    results, excluded = [], []
    for r in e1.itertuples():
        path = analyses / f"{r.project}-{r.bug_id}.json"
        if r.status != "ok" or not path.exists():
            excluded.append({"project": r.project, "bug_id": r.bug_id,
                             "reason": r.status if r.status != "ok" else "no analyzer output"})
            continue
        trig_file = framework / "projects" / r.project / "trigger_tests" / str(r.bug_id)
        triggers = {normalize(t.split("::")[0]) for t in trigger_tests(trig_file)}
        analysis = json.loads(path.read_text())["analysis"]
        try:
            results += evaluate_bug(analysis, r.project, int(r.bug_id), triggers, model,
                                    cfg_cold, cfg_frozen, manifest["feature_names"])
        except (KeyError, ValueError) as error:  # counted, never silently dropped
            excluded.append({"project": r.project, "bug_id": r.bug_id,
                             "reason": f"P could not run: {error!r}"[:200]})
    return pd.DataFrame(results), pd.DataFrame(excluded, columns=["project", "bug_id", "reason"])


# ---------------------------------------------------------------- analysis


def boot_median(values: np.ndarray, n: int = 2000, seed: int = SEED) -> tuple[float, float]:
    rng = np.random.default_rng(seed)
    meds = np.median(values[rng.integers(0, len(values), size=(n, len(values)))], axis=1)
    lo, hi = np.percentile(meds, [2.5, 97.5])
    return (float(lo), float(hi))


def summary_row(g: pd.DataFrame) -> dict:
    n = len(g)
    fc, det = int(g["fully_covered"].sum()), int(g["detected"].sum())
    share = g["class_share"].to_numpy(float)
    return {"bugs": n, "fully_covered": fc, "fully_covered_share": fc / n,
            "fully_covered_ci": e7.clopper_pearson(fc, n), "detected": det,
            "detected_share": det / n, "detected_ci": e7.clopper_pearson(det, n),
            "class_share_median": float(np.median(share)),
            "class_share_q1": float(np.percentile(share, 25)),
            "class_share_q3": float(np.percentile(share, 75)),
            "class_share_mean": float(share.mean()),
            "class_share_median_ci": boot_median(share),
            "full_decisions": int((g["decision"] == pol.FULL).sum())}


def cluster_shares(per_bug: pd.DataFrame, approach: str, n: int = 2000,
                   seed: int = SEED) -> dict:
    """Secondary: pooled shares with a project-cluster bootstrap (docs/16 §4)."""
    g = per_bug[per_bug["approach"] == approach]
    sums = g.groupby("project")[["fully_covered", "detected"]].sum()
    sizes = g.groupby("project").size()
    rng = np.random.default_rng(seed)
    idx = rng.integers(0, len(sums), size=(n, len(sums)))
    out = {}
    for col in ("fully_covered", "detected"):
        v = sums[col].to_numpy(float)[idx].sum(1) / sizes.to_numpy(float)[idx].sum(1)
        out[f"{col}_cluster_ci"] = tuple(float(x) for x in np.percentile(v, [2.5, 97.5]))
    return out


def analyze(per_bug: pd.DataFrame) -> dict:
    table = []
    for a in APPROACHES:
        g = per_bug[per_bug["approach"] == a]
        table.append({"approach": a, "project": "ALL", **summary_row(g),
                      **cluster_shares(per_bug, a)})
        for project, gp in g.groupby("project"):
            table.append({"approach": a, "project": project, **summary_row(gp),
                          "tested_separately": len(gp) >= 5})
    table = pd.DataFrame(table)

    key = ["project", "bug_id"]
    cold = per_bug[per_bug["approach"] == "P_cold"].set_index(key).sort_index()
    static = per_bug[per_bug["approach"] == "B2_static"].set_index(key).sort_index()
    n = len(cold)
    diff = (cold["class_share"] - static["class_share"]).to_numpy(float)
    nonzero = diff[diff != 0]
    wil = (stats.wilcoxon(diff).pvalue if len(nonzero) else 1.0)
    paired = {"bugs": n, "median_class_share_diff": float(np.median(diff)),
              "median_diff_ci": boot_median(diff), "mean_class_share_diff": float(diff.mean()),
              "wilcoxon_p": float(wil), "zero_differences": int((diff == 0).sum())}
    for col in ("fully_covered", "detected"):
        only_cold = int((cold[col] & ~static[col]).sum())
        only_static = int((~cold[col] & static[col]).sum())
        paired[col] = {"only_p_cold": only_cold, "only_static": only_static,
                       "mcnemar_p": e7.mcnemar_exact(only_cold, only_static)}

    overall = table[table["project"] == "ALL"].set_index("approach")
    pc, b2 = overall.loc["P_cold"], overall.loc["B2_static"]
    cost = bool(paired["median_class_share_diff"] <= -0.10 and paired["median_diff_ci"][1] < 0
                and paired["wilcoxon_p"] < 0.05)
    safety = bool(pc["fully_covered_share"] >= b2["fully_covered_share"] - 0.02
                  and paired["fully_covered"]["only_static"] / n <= 0.01)
    wording = {
        (True, True): "Cold-start P selected fewer test classes than static selection without "
                      "losing fully covered bugs (exploratory stress test)",
        (True, False): "a trade-off: fewer classes but more missed bugs (not an improvement)",
        (False, True): "no meaningful improvement over static selection",
        (False, False): "worse than static selection on this test",
    }[(cost, safety)]
    hypotheses = {
        "H5": {"fully_covered_share": pc["fully_covered_share"],
               "ci_low": pc["fully_covered_ci"][0],
               "rule": "fully covered share >= 0.95 and exact CI low >= 0.90",
               "supported": bool(pc["fully_covered_share"] >= 0.95
                                 and pc["fully_covered_ci"][0] >= 0.90)},
        "H6": {"cost_condition": cost, "safety_condition": safety, "supported": cost and safety,
               "wording": wording,
               "rule": "cost: median diff <= -0.10, CI high < 0, Wilcoxon p < 0.05; safety: "
                       "fully covered share >= B2's - 0.02 and only-static <= 1% of bugs"},
    }
    return {"table": table, "paired": paired, "hypotheses": hypotheses}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--e1", required=True, type=Path)
    parser.add_argument("--analyses", required=True, type=Path)
    parser.add_argument("--framework", required=True, type=Path)
    parser.add_argument("--model", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args(argv)
    if args.out.exists():
        print(f"{args.out} exists; refusing to overwrite", file=sys.stderr)
        return 2
    per_bug, excluded = run(args.e1, args.analyses, args.framework, args.model)
    res = analyze(per_bug)
    args.out.mkdir(parents=True)
    per_bug.to_csv(args.out / "e7b_per_bug.csv", index=False)
    excluded.to_csv(args.out / "e7b_excluded.csv", index=False)
    res["table"].to_csv(args.out / "e7b_comparison.csv", index=False)
    (args.out / "e7b_paired.json").write_text(json.dumps(res["paired"], indent=2) + "\n")
    (args.out / "e7b_hypotheses.json").write_text(json.dumps(res["hypotheses"], indent=2,
                                                             default=float) + "\n")
    (args.out / "e7b_run.json").write_text(json.dumps({
        "preregistration": "docs/16 (frozen 5f39a69)", "git_commit": git_commit(),
        "seed": SEED, "target": TARGET, "e1_rerun_sha256": sha256(args.e1),
        "model_manifest_sha256": sha256(args.model / "manifest.json"),
        "bugs_evaluated": int(per_bug["bug_id"].count() / len(APPROACHES)),
        "bugs_excluded": len(excluded)}, indent=2) + "\n")
    print(json.dumps(res["hypotheses"], indent=2, default=float))
    return 0


if __name__ == "__main__":
    sys.exit(main())
