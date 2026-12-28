"""E7a (docs/16 §2): policy P on TCP-CI projects its model has never seen (exploratory).

For each held-out project q (every TCP-CI project with >= 1 failing job in its fold B test
window), using the frozen procedure of p-tcpci-v1 (seed 0, neg_rate 0.2):

1. train on the fold B train windows of all projects **except q**, calibrate on their
   validation windows (no row of q is used; asserted);
2. tune P (``e3_policies.tune_p``) and B4_cost_aware (``policy.tune_threshold``) on the other
   projects' pooled validation windows, at 0.90 / 0.95 / 0.99;
3. evaluate once on q's test window: B1, B2, B3, B2+B3, B4_cost_aware-LOPO, P-LOPO, P-seen
   (frozen p-tcpci-v1 fold B model and settings) and P-LOPO-cold (§2.4).

``run`` writes per-job outcomes (``e7a_jobs.parquet``) and is resumable per project;
``analyze`` computes every reported number from that file alone.

Usage::

    python -m testpilot_research.experiments.e7a_lopo run --data <processed/tcpci> \\
        --model research/models/p-tcpci-v1 --out research/results/e7/e7a
    python -m testpilot_research.experiments.e7a_lopo analyze --out research/results/e7/e7a
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd

from testpilot_research import evaluate as ev
from testpilot_research import policy as pol
from testpilot_research.experiments import e7_common as e7
from testpilot_research.experiments.e2_baselines import load
from testpilot_research.experiments.e3_policies import TARGETS, folds, tune_p
from testpilot_research.experiments.train_p_model import git_commit, input_fingerprints, sha256

SEED, NEG_RATE, MAIN = 0, 0.2, 0.95


# ---------------------------------------------------------------- per-job outcomes


def job_outcomes(rows: pd.DataFrame, selected: np.ndarray, method: str,
                 decisions: pd.DataFrame | None = None) -> pd.DataFrame:
    """One row per job: failing, caught, real duration (total, selected), test counts."""
    fail = (rows["label_fails"] == 1).to_numpy()
    sel = np.asarray(selected, bool)
    d = rows["duration_s"].fillna(0).to_numpy()
    df = pd.DataFrame({"project": rows["project"].astype(str).to_numpy(),
                       "build_id": rows["build_id"].astype(str).to_numpy(),
                       "f": fail, "c": fail & sel, "dur": d, "dur_sel": np.where(sel, d, 0.0),
                       "s": sel})
    out = df.groupby(["project", "build_id"], sort=False).agg(
        failing=("f", "any"), caught=("c", "any"), dur=("dur", "sum"),
        dur_sel=("dur_sel", "sum"), tests=("s", "size"), tests_sel=("s", "sum")).reset_index()
    out["method"] = method
    if decisions is not None:
        dec = decisions[["project", "build_id", "decision"]].astype({"project": str,
                                                                    "build_id": str})
        out = out.merge(dec, on=["project", "build_id"], how="left")
    else:
        out["decision"] = None
    return out


# ---------------------------------------------------------------- run


def eligible_projects(pairs: pd.DataFrame, split: pd.Series) -> pd.DataFrame:
    test = pairs[(split == "test").to_numpy()]
    failing = test.loc[test["label_fails"] == 1, ["project", "build_id"]].drop_duplicates()
    counts = failing.groupby("project").size().rename("failing_test_jobs")
    jobs = test[["project", "build_id"]].drop_duplicates().groupby("project").size()
    table = pd.DataFrame({"test_jobs": jobs, "failing_test_jobs": counts}).fillna(0)
    table = table[table["failing_test_jobs"] >= 1].astype(int).reset_index(names="project")
    return table.sort_values("project", ignore_index=True)


def load_seen(model_dir: Path) -> tuple[ev.Model, dict]:
    """Frozen p-tcpci-v1 fold B model, after checking its SHA-256 against the manifest."""
    import joblib

    manifest = json.loads((model_dir / "manifest.json").read_text())
    path = model_dir / "model_foldB.joblib"
    if sha256(path) != manifest["files_sha256"][path.name]:
        raise RuntimeError(f"{path} does not match its manifest")
    parts = joblib.load(path)
    return ev.Model(parts["classifier"], parts["calibrator"], 0.0), manifest["folds"]["B"]["tuned"]


def evaluate_project(q, pairs, changes, x, y, split, facts, seen, seen_tuned,
                     seed=SEED, neg_rate=NEG_RATE) -> tuple[pd.DataFrame, dict, pd.DataFrame]:
    mine = (pairs["project"] == q).to_numpy()
    part = {s: (split == s).to_numpy() for s in ("train", "val", "test")}
    train_idx = np.flatnonzero(part["train"] & ~mine)
    val_mask = part["val"] & ~mine
    assert not mine[train_idx].any() and not (val_mask & mine).any(), "held-out rows leaked"
    model = ev.train_rows(x, y, train_idx, x[val_mask], y[val_mask], MAIN, seed, neg_rate)
    val = pairs[val_mask].reset_index(drop=True)
    p_val = model.proba(x[val_mask])
    f_val = facts.merge(val[pol.JOB].drop_duplicates(), on=pol.JOB)
    tuned_p = tune_p(val, f_val, p_val, pol.PolicyConfig(alpha=0))
    c_val = p_val / pol.estimated_duration(val).to_numpy()
    thr = {t: pol.tune_threshold(val, c_val, t) for t in TARGETS}
    del val, p_val, f_val, c_val

    tmask = part["test"] & mine
    test = pairs[tmask].reset_index(drop=True)
    f_test = facts.merge(test[pol.JOB].drop_duplicates(), on=pol.JOB)
    p = model.proba(x[tmask])
    c = p / pol.estimated_duration(test).to_numpy()
    p_seen = seen.proba(x[tmask])
    cold = e7.cold_start(test)
    p_cold = model.proba(ev.features(cold, changes))

    static = test["static_distance"].notna().to_numpy()
    history = (test["hist_recent_failures"].fillna(0) > 0).to_numpy()
    results = [("B1_full", np.ones(len(test), bool), None), ("B2_static", static, None),
               ("B3_history", history, None), ("B2_B3", static | history, None)]
    tuned = {"project": q}
    for t in TARGETS:
        results.append((f"B4_cost_aware_lopo@{t}", c >= thr[t], None))
        cfg = tuned_p[t]
        s, j = pol.proposed(test, f_test, p, cfg)
        results.append((f"P_lopo@{t}", s.to_numpy(), j))
        seen_cfg = pol.PolicyConfig(alpha=seen_tuned[f"P@{t}"]["alpha"],
                                    novelty_full=seen_tuned[f"P@{t}"]["novelty_full"])
        s, j = pol.proposed(test, f_test, p_seen, seen_cfg)
        results.append((f"P_seen@{t}", s.to_numpy(), j))
        cold_cfg = pol.PolicyConfig(**{**cfg.__dict__, "min_history_builds": 0})
        s, j = pol.proposed(cold, f_test, p_cold, cold_cfg)
        results.append((f"P_lopo_cold@{t}", s.to_numpy(), j))
        tuned[f"P_lopo@{t}"] = {"alpha": cfg.alpha, "novelty_full": cfg.novelty_full}
        tuned[f"B4_cost_aware_lopo@{t}"] = {"threshold": thr[t]}
    jobs = pd.concat([job_outcomes(test, s, m, j) for m, s, j in results], ignore_index=True)
    ci = []
    for m, s, _ in results:
        b = ev.bootstrap(test, pd.Series(s), seed=seed, keys=("time_run_share",))
        ci.append({"project": q, "method": m, "time_ci_low": b["time_run_share_ci"][0],
                   "time_ci_high": b["time_run_share_ci"][1]})
    return jobs, tuned, pd.DataFrame(ci)


def run(data: Path, model_dir: Path, out: Path, seed: int = SEED,
        projects: list[str] | None = None) -> None:
    pairs, changes = load(data)
    split = folds(pairs)["B"]
    table = eligible_projects(pairs, split)
    out.mkdir(parents=True, exist_ok=True)
    parts = out / "parts"
    parts.mkdir(exist_ok=True)
    if not (out / "e7a_projects.csv").exists():  # written before any metric (docs/16 §2.2)
        table.to_csv(out / "e7a_projects.csv", index=False)
        (out / "e7a_run.json").write_text(json.dumps({
            "preregistration": "docs/16 (frozen 5f39a69)", "git_commit": git_commit(),
            "seed": seed, "neg_rate": NEG_RATE, "data_sha256": input_fingerprints(data),
            "model_manifest_sha256": sha256(model_dir / "manifest.json")}, indent=2) + "\n")
    seen, seen_tuned = load_seen(model_dir)
    x = ev.features(pairs, changes)
    y = pairs["label_fails"].astype(int).to_numpy()
    facts = pol.change_facts(pairs, changes)
    for q in table["project"]:
        if projects and q not in projects:
            continue
        name = q.replace("/", "@")
        if (parts / f"{name}.json").exists():
            continue
        print(f"held out: {q} ...", flush=True)
        jobs, tuned, ci = evaluate_project(q, pairs, changes, x, y, split, facts, seen,
                                           seen_tuned, seed)
        jobs.to_parquet(parts / f"{name}.parquet", index=False)
        ci.to_csv(parts / f"{name}_time_ci.csv", index=False)
        (parts / f"{name}.json").write_text(json.dumps(tuned, indent=2) + "\n")  # marks done


def collect(out: Path) -> tuple[pd.DataFrame, pd.DataFrame, list[dict]]:
    table = pd.read_csv(out / "e7a_projects.csv")
    names = [q.replace("/", "@") for q in table["project"]]
    missing = [n for n in names if not (out / "parts" / f"{n}.json").exists()]
    if missing:
        raise RuntimeError(f"projects not finished: {missing}")
    jobs = pd.concat([pd.read_parquet(out / "parts" / f"{n}.parquet") for n in names],
                     ignore_index=True)
    ci = pd.concat([pd.read_csv(out / "parts" / f"{n}_time_ci.csv") for n in names],
                   ignore_index=True)
    tuned = [json.loads((out / "parts" / f"{n}.json").read_text()) for n in names]
    return jobs, ci, tuned


# ---------------------------------------------------------------- analysis


def analyze(jobs: pd.DataFrame, projects: pd.DataFrame, time_ci: pd.DataFrame,
            seed: int = SEED, n_boot: int = 2000) -> dict[str, object]:
    methods = list(dict.fromkeys(jobs["method"]))
    boot = e7.cluster_bootstrap(jobs, methods, n=n_boot, seed=seed)
    big = set(projects.loc[projects["failing_test_jobs"] >= 10, "project"])

    per_project = []
    for (m, q), g in jobs.groupby(["method", "project"], sort=False):
        s = e7.pooled(g)
        k = int((g["failing"] & g["caught"]).sum())
        lo, hi = e7.clopper_pearson(k, s["failing_jobs"])
        dec = g["decision"].value_counts(normalize=True)
        per_project.append({"method": m, "project": q, **s, "caught_jobs": k,
                            "catch_ci_low": lo, "catch_ci_high": hi,
                            "tests_share": g["tests_sel"].sum() / g["tests"].sum(),
                            "judged_alone": q in big,
                            **{f"jobs_{d.lower()}": float(dec.get(d, 0.0))
                               for d in (pol.FULL, pol.EXPANDED, pol.SELECTIVE)}})
    per_project = pd.DataFrame(per_project).merge(time_ci, on=["project", "method"], how="left")

    pooled_rows = []
    for m in methods:
        g = jobs[jobs["method"] == m]
        pp = per_project[per_project["method"] == m]
        small = g[~g["project"].isin(big)]
        pooled_rows.append({
            "method": m, **e7.pooled(g),
            "catch_ci_low": boot[m]["catch"][0], "catch_ci_high": boot[m]["catch"][1],
            "time_ci_low": boot[m]["time"][0], "time_ci_high": boot[m]["time"][1],
            "tests_share": g["tests_sel"].sum() / g["tests"].sum(),
            "macro_catch": float(pp["catch"].mean()), "macro_time": float(pp["time"].mean()),
            "small_projects_catch": e7.pooled(small)["catch"],
            "small_projects_failing_jobs": int(small["failing"].sum())})
    pooled_table = pd.DataFrame(pooled_rows)

    main = f"P_lopo@{MAIN}"
    paired = []
    for other in (f"B4_cost_aware_lopo@{MAIN}", f"P_seen@{MAIN}", "B2_static", "B3_history",
                  "B2_B3", f"P_lopo_cold@{MAIN}", "B1_full"):
        a, b = e7.pooled(jobs[jobs["method"] == main]), e7.pooled(jobs[jobs["method"] == other])
        key = (main, other) if (main, other) in boot["paired"] else (other, main)
        sign = 1 if key == (main, other) else -1
        ci_c = sorted(sign * v for v in boot["paired"][key]["catch_diff"])
        ci_t = sorted(sign * v for v in boot["paired"][key]["time_diff"])
        paired.append({"a": main, "b": other, "catch_diff": a["catch"] - b["catch"],
                       "catch_diff_ci_low": ci_c[0], "catch_diff_ci_high": ci_c[1],
                       "time_diff": a["time"] - b["time"],
                       "time_diff_ci_low": ci_t[0], "time_diff_ci_high": ci_t[1],
                       **e7.discordant(jobs, main, other)})
    paired = pd.DataFrame(paired)

    row = pooled_table.set_index("method").loc[main]
    judged = per_project[(per_project["method"] == main) & per_project["judged_alone"]]
    vs_cost = paired.set_index("b").loc[f"B4_cost_aware_lopo@{MAIN}"]
    hypotheses = {
        "H1": {"pooled_catch": row["catch"], "ci_low": row["catch_ci_low"],
               "rule": "pooled catch >= 0.93 and cluster-bootstrap CI low >= 0.90",
               "supported": bool(row["catch"] >= 0.93 and row["catch_ci_low"] >= 0.90)},
        "H2": {"projects_judged": int(len(judged)),
               "below_0.80": judged.loc[judged["catch"] < 0.80, "project"].tolist(),
               "rule": "every project with >= 10 failing test jobs has catch >= 0.80",
               "supported": bool(len(judged) and (judged["catch"] >= 0.80).all())},
        "H3": {k: paired.set_index("b").loc[f"P_seen@{MAIN}", k]
               for k in ("catch_diff", "catch_diff_ci_low", "catch_diff_ci_high", "time_diff",
                         "time_diff_ci_low", "time_diff_ci_high")},
        "H4": {"catch_diff": vs_cost["catch_diff"], "time_diff": vs_cost["time_diff"],
               "comparable": bool(abs(vs_cost["catch_diff"]) <= 0.02
                                  and abs(vs_cost["time_diff"]) <= 0.05),
               "rule": "descriptive; comparable only if |catch diff| <= 0.02 and "
                       "|time diff| <= 0.05 (point estimates); no direction claimed"},
    }
    return {"pooled": pooled_table, "per_project": per_project, "paired": paired,
            "hypotheses": hypotheses}


def write_analysis(out: Path, seed: int = SEED) -> dict:
    jobs, ci, tuned = collect(out)
    res = analyze(jobs, pd.read_csv(out / "e7a_projects.csv"), ci, seed)
    jobs.to_parquet(out / "e7a_jobs.parquet", index=False)
    pd.DataFrame([{"project": t["project"], "setting": k, **v} for t in tuned
                  for k, v in t.items() if k != "project"]).to_csv(out / "e7a_tuned.csv",
                                                                    index=False)
    for name in ("pooled", "per_project", "paired"):
        res[name].to_csv(out / f"e7a_{name}.csv", index=False)
    (out / "e7a_hypotheses.json").write_text(json.dumps(res["hypotheses"], indent=2,
                                                        default=float) + "\n")
    return res


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    r = sub.add_parser("run")
    r.add_argument("--data", required=True, type=Path)
    r.add_argument("--model", required=True, type=Path)
    r.add_argument("--out", required=True, type=Path)
    a = sub.add_parser("analyze")
    a.add_argument("--out", required=True, type=Path)
    args = parser.parse_args(argv)
    if args.cmd == "run":
        run(args.data, args.model, args.out)
    else:
        res = write_analysis(args.out)
        print(json.dumps(res["hypotheses"], indent=2, default=float))
    return 0


if __name__ == "__main__":
    sys.exit(main())
