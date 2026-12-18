"""Experiment E3: selection policies (RQ3, RQ4) on real CI data.

Two rolling-origin folds per project (time order, no overlap between test windows):

* fold A: train = oldest 40% of builds, validation = 40-60%, test = 60-80%;
* fold B: train = oldest 60%, validation = 60-80%, test = newest 20% (the E2 split).

Per fold, nothing is fitted or tuned on the test window:

1. Gradient-boosted trees on train; isotonic calibration on validation -> ``p`` (B4, P, B5-cal).
   A second model with balanced class weights and no calibration gives the score a naive
   implementation of the 80/50 table would read as "confidence" (B5-bal).
2. For each target share of failing jobs caught (0.90, 0.95, 0.99), on validation:
   B4's threshold and P's risk budget ``alpha`` (plus P's novelty threshold, from a small fixed
   set) are the cheapest settings that reach the target.
3. Everything is evaluated once on the test window. Folds are pooled (different jobs).

Outputs (``--out``): ``e3_policies.csv`` (methods x targets, pooled and per fold, with bootstrap
intervals), ``e3_decisions.csv`` (why jobs went FULL/EXPANDED), ``e3_novelty.csv`` (RQ4: catch
rate on jobs with and without new/untested code), ``e3_curves.csv`` (catch rate vs. time when
the knob is swept on test - descriptive only), ``e3_paired.csv`` (P minus B4, paired bootstrap)
and ``e3_summary.json``.

Usage::

    python -m testpilot_research.experiments.e3_policies --data <processed/rtptorrent> --out <dir>
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import numpy as np
import pandas as pd
from sklearn.ensemble import HistGradientBoostingClassifier

from testpilot_research import evaluate as ev
from testpilot_research import policy as pol
from testpilot_research.experiments.e2_baselines import load
from testpilot_research.splits import check_time_split, time_split

TARGETS = (0.90, 0.95, 0.99)
NOVELTY_CHOICES = (None, 1.0, 0.5)


def folds(pairs: pd.DataFrame) -> dict[str, pd.Series]:
    outer = time_split(pairs, (0.6, 0.2, 0.2), time_col="build_seq")
    check_time_split(pairs, outer, time_col="build_seq")
    early = pairs[outer != "test"]
    inner = time_split(early, (0.5, 0.25, 0.25), time_col="build_seq")
    check_time_split(early, inner, time_col="build_seq")
    return {"A": inner.reindex(pairs.index), "B": outer}


def balanced_scores(x, y, rows, x_test, seed: int = 0, neg_rate: float = 1.0) -> np.ndarray:
    """Balanced-class model trained on rows ``rows`` of ``x``, scored on ``x_test``."""
    clf = HistGradientBoostingClassifier(max_iter=300, learning_rate=0.05, max_leaf_nodes=31,
                                         l2_regularization=1.0, early_stopping=False,
                                         class_weight="balanced", random_state=seed)
    # class_weight="balanced" re-balances the classes itself, so no extra sample weights.
    ev.fit_rows(clf, x, y, rows, seed, neg_rate, weighted=False)
    return clf.predict_proba(x_test)[:, 1]


def p_variants() -> dict[str, pol.PolicyConfig]:
    """P and its ablations (alpha and novelty threshold are tuned per target)."""
    return {
        "P": pol.PolicyConfig(alpha=0),
        "P_cost_aware": pol.PolicyConfig(alpha=0, cost_aware=True),
        "P_no_layer3": pol.PolicyConfig(alpha=0, novelty_full=None, expand_on_novelty=False,
                                        max_time_share=None),
        "P_no_layer0": pol.PolicyConfig(alpha=0, use_layer0=False),
    }


def time_of(rows: pd.DataFrame, selected: np.ndarray) -> float:
    d = rows["duration_s"].fillna(0).to_numpy()
    return float(d[selected].sum() / d.sum())


def tune_p(val, facts_val, p_val, base: pol.PolicyConfig, targets=TARGETS):
    """Per target: the cheapest (alpha, novelty_full) on validation reaching the target catch
    rate. Novelty choices come from a small fixed set; alpha from ``pol.ALPHA_GRID``."""
    choices = NOVELTY_CHOICES if base.expand_on_novelty else (base.novelty_full,)
    curves = {nov: pol.alpha_curve(val, facts_val, p_val,
                                   pol.PolicyConfig(**{**base.__dict__, "novelty_full": nov}))
              for nov in choices}
    tuned = {}
    for target in targets:
        best = None
        for nov, curve in curves.items():
            ok = curve[curve["catch"] >= target]
            if ok.empty:
                continue
            row = ok.loc[ok["time"].idxmin()]
            if best is None or row["time"] < best[2]:
                best = (nov, float(row["alpha"]), float(row["time"]))
        nov, alpha = (best[0], best[1]) if best else (base.novelty_full, 0.0)
        tuned[target] = pol.PolicyConfig(**{**base.__dict__, "novelty_full": nov,
                                            "alpha": alpha})
    return tuned


def run_fold(name, pairs, changes, x, y, split, facts, seed=0, neg_rate=1.0):
    part = {s: (split == s).to_numpy() for s in ("train", "val", "test")}
    train_rows = np.flatnonzero(part["train"])
    x_val, x_test = x[part["val"]], x[part["test"]]
    model = ev.train_rows(x, y, train_rows, x_val, y[part["val"]], 0.95, seed, neg_rate)
    val = pairs[part["val"]].reset_index(drop=True)
    test = pairs[part["test"]].reset_index(drop=True)
    p_val, p_test = model.proba(x_val), model.proba(x_test)
    score_bal = balanced_scores(x, y, train_rows, x_test, seed, neg_rate)
    del x_val, x_test
    f_val = facts.merge(val[pol.JOB].drop_duplicates(), on=pol.JOB)
    f_test = facts.merge(test[pol.JOB].drop_duplicates(), on=pol.JOB)

    sel: dict[tuple[str, float | None], np.ndarray] = {}
    jobs: dict[tuple[str, float | None], pd.DataFrame] = {}
    tuned: dict[str, dict] = {}
    sel[("B1_full", None)] = np.ones(len(test), bool)
    sel[("B2_static", None)] = test["static_distance"].notna().to_numpy()
    sel[("B3_history", None)] = (test["hist_recent_failures"].fillna(0) > 0).to_numpy()
    for label, score in (("B5_80_50_calibrated", p_test), ("B5_80_50_balanced", score_bal)):
        s, j = pol.fixed_80_50(test, f_test, score)
        sel[(label, None)], jobs[(label, None)] = s.to_numpy(), j
    tuned_cfg = {label: tune_p(val, f_val, p_val, base) for label, base in p_variants().items()}
    # B4_cost_aware: same model, tests ranked by p / estimated duration (no layers).
    c_val = p_val / pol.estimated_duration(val).to_numpy()
    c_test = p_test / pol.estimated_duration(test).to_numpy()
    for target in TARGETS:
        t = pol.tune_threshold(val, p_val, target)
        sel[("B4_ml", target)] = p_test >= t
        tuned[f"B4_ml@{target}"] = {"threshold": t}
        tc = pol.tune_threshold(val, c_val, target)
        sel[("B4_cost_aware", target)] = c_test >= tc
        tuned[f"B4_cost_aware@{target}"] = {"threshold": tc}
        for label in p_variants():
            cfg = tuned_cfg[label][target]
            s, j = pol.proposed(test, f_test, p_test, cfg)
            sel[(label, target)], jobs[(label, target)] = s.to_numpy(), j
            tuned[f"{label}@{target}"] = {"alpha": cfg.alpha, "novelty_full": cfg.novelty_full}
    return {"test": test, "p": p_test, "c": c_test, "facts": f_test, "sel": sel, "jobs": jobs,
            "tuned": tuned, "fold": name,
            "val_failing_jobs": int(val.loc[val["label_fails"] == 1, pol.JOB].drop_duplicates()
                                    .shape[0])}


def evaluate_methods(results: list[dict], seed=0) -> pd.DataFrame:
    rows = []
    keys = results[0]["sel"].keys()
    for key in keys:
        method, target = key
        tests = pd.concat([r["test"] for r in results], ignore_index=True)
        chosen = np.concatenate([r["sel"][key] for r in results])
        s = pd.Series(chosen)
        rows.append({"fold": "pooled", "method": method, "target": target,
                     **ev.selection_metrics(tests, s), **ev.bootstrap(tests, s, seed=seed),
                     **decision_shares([r["jobs"].get(key) for r in results])})
        for r in results:
            rows.append({"fold": r["fold"], "method": method, "target": target,
                         **ev.selection_metrics(r["test"], pd.Series(r["sel"][key])),
                         **decision_shares([r["jobs"].get(key)])})
    return pd.DataFrame(rows)


def decision_shares(job_tables: list[pd.DataFrame | None]) -> dict:
    tables = [t for t in job_tables if t is not None]
    if not tables:
        return {}
    d = pd.concat(tables)["decision"].value_counts(normalize=True)
    return {f"jobs_{k.lower()}": round(float(d.get(k, 0.0)), 4)
            for k in (pol.FULL, pol.EXPANDED, pol.SELECTIVE)}


def decisions_table(results: list[dict]) -> pd.DataFrame:
    out = []
    for key in results[0]["jobs"]:
        j = pd.concat([r["jobs"][key] for r in results])
        counts = j.groupby(["decision", "reason"]).size().rename("jobs").reset_index()
        counts.insert(0, "target", key[1])
        counts.insert(0, "method", key[0])
        counts["share"] = (counts["jobs"] / len(j)).round(4)
        out.append(counts)
    return pd.concat(out, ignore_index=True)


def novelty_table(results: list[dict]) -> pd.DataFrame:
    """RQ4: catch rate per group of failing jobs, by what the change looks like."""
    tests = pd.concat([r["test"] for r in results], ignore_index=True)
    facts = pd.concat([r["facts"] for r in results], ignore_index=True)
    groups = {
        "new code (class/method/signature)": facts["new_code"],
        "untested changed class": facts["untested_share"] > 0,
        "no new or untested code": ~facts["new_code"] & (facts["untested_share"] == 0),
    }
    out = []
    for gname, mask in groups.items():
        keys = pd.MultiIndex.from_frame(facts.loc[mask.to_numpy(), pol.JOB])
        in_group = pd.MultiIndex.from_frame(tests[pol.JOB]).isin(keys)
        sub = tests[in_group]
        for key in results[0]["sel"]:
            if key[0] not in ("B2_static", "B4_ml", "B4_cost_aware", "P", "P_cost_aware",
                              "P_no_layer3", "B5_80_50_balanced"):
                continue
            chosen = np.concatenate([r["sel"][key] for r in results])[in_group]
            m = ev.selection_metrics(sub, pd.Series(chosen))
            out.append({"group": gname, "method": key[0], "target": key[1],
                        "jobs": m["jobs"], "failing_jobs": m["failing_jobs"],
                        "failing_jobs_caught": m["failing_jobs_caught"],
                        "time_run_share": m["time_run_share"]})
    return pd.DataFrame(out)


def curves(results: list[dict], tuned_cfg: dict[str, pol.PolicyConfig]) -> pd.DataFrame:
    """Sweep each knob directly on test (descriptive: shows the whole trade-off)."""
    tests = pd.concat([r["test"] for r in results], ignore_index=True)
    p = np.concatenate([r["p"] for r in results])
    out = []
    for q in np.unique(np.quantile(p, np.linspace(0, 1, 201))):
        s = p >= q
        out.append({"method": "B4_ml", "knob": float(q), "time_run_share": time_of(tests, s),
                    "failing_jobs_caught": pol.catch_rate(tests, s)})
    c = np.concatenate([r["c"] for r in results])
    for q in np.unique(np.quantile(c, np.linspace(0, 1, 201))):
        s = c >= q
        out.append({"method": "B4_cost_aware", "knob": float(q),
                    "time_run_share": time_of(tests, s),
                    "failing_jobs_caught": pol.catch_rate(tests, s)})
    for label, cfg in tuned_cfg.items():
        for alpha in pol.ALPHA_GRID:
            s = np.concatenate([
                pol.proposed(r["test"], r["facts"], r["p"],
                             pol.PolicyConfig(**{**cfg.__dict__, "alpha": float(alpha)}))[0]
                .to_numpy() for r in results])
            out.append({"method": label, "knob": float(alpha),
                        "time_run_share": time_of(tests, s),
                        "failing_jobs_caught": pol.catch_rate(tests, s)})
    return pd.DataFrame(out)


def at_time(curve: pd.DataFrame, method: str, time_share: float) -> float:
    """Best catch rate of ``method`` using at most ``time_share`` of the test time."""
    c = curve[(curve["method"] == method) & (curve["time_run_share"] <= time_share + 1e-9)]
    return float(c["failing_jobs_caught"].max()) if len(c) else float("nan")


def paired(results: list[dict], a: tuple, b: tuple, n=1000, seed=0) -> dict:
    """Paired bootstrap over jobs of (a - b) in catch rate and time share."""
    tests = pd.concat([r["test"] for r in results], ignore_index=True)
    g = pd.factorize(pd.MultiIndex.from_frame(tests[pol.JOB]))[0]
    fail = (tests["label_fails"] == 1).to_numpy()
    dur = tests["duration_s"].fillna(0).to_numpy()
    per = {}
    for name, key in (("a", a), ("b", b)):
        s = np.concatenate([r["sel"][key] for r in results])
        df = pd.DataFrame({"g": g, "f": fail, "c": fail & s, "d": dur, "ds": np.where(s, dur, 0)})
        per[name] = df.groupby("g").agg(f=("f", "any"), c=("c", "any"), d=("d", "sum"),
                                        ds=("ds", "sum"))
    f = per["a"]["f"].to_numpy()
    ca, cb = per["a"]["c"].to_numpy(), per["b"]["c"].to_numpy()
    d, da, db = per["a"]["d"].to_numpy(), per["a"]["ds"].to_numpy(), per["b"]["ds"].to_numpy()
    rng = np.random.default_rng(seed)
    dc, dt = [], []
    for _ in range(n):
        i = rng.integers(0, len(f), len(f))
        fi = f[i]
        dc.append(ca[i][fi].mean() - cb[i][fi].mean())
        dt.append((da[i].sum() - db[i].sum()) / d[i].sum())
    only_a = int((ca & ~cb & f).sum())
    only_b = int((cb & ~ca & f).sum())
    return {"a": f"{a[0]}@{a[1]}", "b": f"{b[0]}@{b[1]}",
            "catch_diff": round(float(ca[f].mean() - cb[f].mean()), 4),
            "catch_diff_ci": tuple(round(float(v), 4) for v in np.percentile(dc, [2.5, 97.5])),
            "time_diff": round(float((da.sum() - db.sum()) / d.sum()), 4),
            "time_diff_ci": tuple(round(float(v), 4) for v in np.percentile(dt, [2.5, 97.5])),
            "failing_jobs_caught_only_by_a": only_a, "failing_jobs_caught_only_by_b": only_b}


def run(data: Path, out: Path, seed: int = 0, projects: list[str] | None = None,
        neg_rate: float = 1.0, tag: str = "") -> dict:
    pairs, changes = load(data)
    if projects:
        pairs = pairs[pairs["project"].isin(projects)].reset_index(drop=True)
    x = ev.features(pairs, changes)
    y = pairs["label_fails"].astype(int).to_numpy()
    facts = pol.change_facts(pairs, changes)
    results = []
    for name, split in folds(pairs).items():
        print(f"fold {name} ...", flush=True)
        results.append(run_fold(name, pairs, changes, x, y, split, facts, seed, neg_rate))

    table = evaluate_methods(results, seed)
    decisions = decisions_table(results)
    novelty = novelty_table(results)
    # P's curve uses fold B's tuned novelty setting at 0.95 (the knob swept is alpha).
    nov = results[-1]["tuned"]["P@0.95"]["novelty_full"]
    nov_c = results[-1]["tuned"]["P_cost_aware@0.95"]["novelty_full"]
    curve = curves(results, {"P": pol.PolicyConfig(alpha=0, novelty_full=nov),
                             "P_cost_aware": pol.PolicyConfig(alpha=0, novelty_full=nov_c,
                                                              cost_aware=True),
                             "P_no_layer3": p_variants()["P_no_layer3"]})
    pooled = table[table["fold"] == "pooled"].set_index(["method", "target"], drop=False)
    matched = []
    for method, target in pooled.index:
        tshare = pooled.loc[(method, target), "time_run_share"]
        matched.append({"method": method, "target": target, "time_run_share": tshare,
                        "failing_jobs_caught": pooled.loc[(method, target), "failing_jobs_caught"],
                        **{f"{m}_best_at_same_time": at_time(curve, m, tshare)
                           for m in ("B4_ml", "B4_cost_aware", "P", "P_cost_aware")}})
    pairs_tbl = pd.DataFrame(
        [paired(results, ("P", t), ("B4_ml", t), seed=seed) for t in TARGETS]
        + [paired(results, ("P_cost_aware", t), ("B4_cost_aware", t), seed=seed)
           for t in TARGETS]
        + [paired(results, ("P", t), ("P_no_layer3", t), seed=seed) for t in TARGETS])

    out.mkdir(parents=True, exist_ok=True)
    table.to_csv(out / f"e3_policies{tag}.csv", index=False)
    decisions.to_csv(out / f"e3_decisions{tag}.csv", index=False)
    novelty.to_csv(out / f"e3_novelty{tag}.csv", index=False)
    curve.to_csv(out / f"e3_curves{tag}.csv", index=False)
    pd.DataFrame(matched).to_csv(out / f"e3_matched_time{tag}.csv", index=False)
    pairs_tbl.to_csv(out / f"e3_paired{tag}.csv", index=False)
    summary = {
        "folds": {r["fold"]: {"test_jobs": int(r["test"][pol.JOB].drop_duplicates().shape[0]),
                              "test_failing_jobs": int(r["test"].loc[r["test"]["label_fails"] == 1,
                                                                     pol.JOB]
                                                       .drop_duplicates().shape[0]),
                              "val_failing_jobs": r["val_failing_jobs"],
                              "tuned": r["tuned"]} for r in results},
        "seed": seed, "neg_rate": neg_rate,
    }
    (out / f"e3_summary{tag}.json").write_text(json.dumps(summary, indent=2, default=str) + "\n")
    return {"table": table, "summary": summary, "paired": pairs_tbl, "matched": matched}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--data", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--projects", nargs="*", help="subset (smoke runs only)")
    parser.add_argument("--neg-rate", type=float, default=1.0,
                        help="share of label-0 training rows kept (memory rule, docs/07)")
    parser.add_argument("--tag", default="", help="suffix for output files, e.g. _tcpci")
    args = parser.parse_args(argv)
    result = run(args.data, args.out, projects=args.projects, neg_rate=args.neg_rate,
                 tag=args.tag)
    t = result["table"]
    cols = ["method", "target", "failing_jobs", "failing_jobs_caught", "failing_jobs_caught_ci",
            "time_run_share", "time_run_share_ci", "jobs_full"]
    with pd.option_context("display.width", 250, "display.max_columns", 20):
        print(t[t["fold"] == "pooled"][cols].to_string(index=False))
        print(result["paired"].to_string(index=False))
    print(json.dumps(result["summary"], indent=2, default=str))
    return 0


if __name__ == "__main__":
    sys.exit(main())
