#!/usr/bin/env python3
"""Scores the replay against the oracle and the expected impact classes; writes the results.

Inputs (work/): replay.jsonl (what TestPilot did, live), oracle.jsonl (measured impact),
manifest.json (commits), model_scores.csv (OFFLINE model-only reconstruction, never counted as a
selection). Metric definitions: README.md ("Metric definitions", fixed before the replay).

Outputs (results/): execution_results.csv, metrics.json, tables.md, charts/*.png

    python3 evaluation/scenarios400/analyze.py          (needs pandas + matplotlib)
"""

from __future__ import annotations

import csv
import json
import statistics
from collections import Counter, defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
WORK = HERE / "work"
OUT = HERE / "results"

BLUE, ORANGE, AQUA, RED, GRAY, TEXT, GRID = "#257de0", "#f47230", "#00b894", "#dc3c3d", "#8a8a8a", "#191919", "#e7e7e7"


def short(name: str) -> str:
    return name.rsplit(".", 1)[-1]


def pkg(name: str) -> str:
    parts = name.split(".")
    return parts[-2] if len(parts) >= 2 else ""


def fallback_category(reason: str) -> str:
    r = reason or ""
    if r.startswith("Build configuration changed"):
        return "build file changed (pom.xml)"
    if r.startswith("Non-Java files under src/"):
        return "resource file changed"
    if "no test reaches it" in r:
        return "changed class reached by no test"
    if r.startswith("No test classes found"):
        return "project has no tests"
    if r.startswith("Could not parse"):
        return "Java parse error"
    if "does not include every changed source" in r:
        return "sources missing from record"
    return "other: " + r[:60]


def observed_class(mode: str, selected: set[str], all_tests: set[str], changed_tests: set[str]) -> str:
    if mode == "NONE" or not selected:
        return "NONE"
    if mode == "FULL" or (all_tests and selected >= all_tests):
        return "FULL"
    if selected <= changed_tests:
        return "TEST_ONLY"
    return "WIDE" if len({pkg(t) for t in selected}) > 1 else "TARGETED"


def ratio(a: float, b: float) -> float | None:
    return None if b == 0 else a / b


def main() -> None:
    OUT.mkdir(exist_ok=True)
    (OUT / "charts").mkdir(exist_ok=True)
    scenarios = [json.loads(l) for l in (HERE / "input" / "testpilot_400_scenarios.jsonl").read_text().splitlines() if l.strip()]
    oracle = {o["scenario_id"]: o for o in map(json.loads, (WORK / "oracle.jsonl").read_text().splitlines())}
    replay = {r["scenario_id"]: r for r in map(json.loads, (WORK / "replay.jsonl").read_text().splitlines())}
    manifest = {e["scenario_id"]: e for e in json.loads((WORK / "manifest.json").read_text())["scenarios"]}

    rows = []
    for s in scenarios:
        sid = s["scenario_id"]
        o, e = oracle[sid], manifest[sid]
        r = replay.get(sid)
        row = {"scenario_id": sid, "project": s["source_repository"], "domain": s["domain"],
               "sequence_number": s["sequence_number"], "project_lifecycle": s["project_lifecycle"],
               "operation": s["operation"], "change_kind": s["change_kind"], "module": s["module"],
               "expected_impact_class": s["expected_impact_class"], "changed_files": ";".join(s["changed_files"]),
               "fixture_prep_commit": bool(e["prep_commit"]), "commit_before": e["before"] or "", "commit_after": e["after"],
               "compiles_after": o["compiled_after"], "oracle_rule": o["rule"]}
        if r is None:
            row["execution_status"] = "NOT EXECUTED (missing from replay.jsonl)"
            rows.append(row)
            continue
        if "harness_error" in r:
            row["execution_status"] = "HARNESS ERROR"
            row["errors"] = r["harness_error"]
            rows.append(row)
            continue
        tp = r.get("testpilot") or {}
        out = r.get("action_outputs", {})
        mode = tp.get("mode", "")                      # TestPilot's stored decision (backend)
        executed_mode = out.get("mode", "FULL")        # what the Action ran (empty selection -> FULL)
        all_tests = set(o["all_tests"])
        impacted = set(o["impacted"])
        if not tp:   # the Action fell back by itself (TestPilot unreachable / error): it runs everything
            row["execution_status"] = "ACTION FALLBACK (no TestPilot decision)"
            row["errors"] = r.get("action_log", "")[-300:]
        if mode == "FULL":
            decided = set(all_tests) | {t["test_class"] for t in tp["selected"]}
        elif mode in ("SELECTIVE", "EXPANDED"):
            decided = {t["test_class"] for t in tp["selected"]}
        else:   # NONE, or no decision at all
            decided = set()
        if executed_mode == "FULL":
            executed = set(all_tests) | decided
        elif executed_mode == "NONE":
            executed = set()
        else:
            executed = {x for x in out.get("tests", "").split(",") if x}
        changed_tests = {c["name"] for c in tp.get("changed_classes", []) if c.get("test") and c.get("kind") != "DELETED"}

        def scores(selected: set[str], prefix: str, all_tests: set[str] = all_tests, impacted: set[str] = impacted) -> dict:
            universe = all_tests | selected | impacted
            hit, fn, fp = selected & impacted, impacted - selected, selected - impacted
            tn = universe - selected - impacted
            return {f"{prefix}selected_count": len(selected),
                    f"{prefix}true_positives": len(hit), f"{prefix}false_positives": len(fp),
                    f"{prefix}false_negatives": len(fn), f"{prefix}true_negatives": len(tn),
                    f"{prefix}missed_tests": ";".join(sorted(short(x) for x in fn)),
                    f"{prefix}unnecessary_tests": ";".join(sorted(short(x) for x in fp)),
                    f"{prefix}precision": ratio(len(hit), len(selected)), f"{prefix}recall": ratio(len(hit), len(impacted)),
                    f"{prefix}accuracy": ratio(len(hit) + len(tn), len(universe)),
                    f"{prefix}safe": not fn, f"{prefix}exact": selected == impacted}

        selected = executed
        obs = observed_class(executed_mode, executed, all_tests, changed_tests)
        decision_obs = observed_class(mode or "FULL", decided, all_tests, changed_tests)
        conf = {t["test_class"]: t["confidence"] for t in tp.get("selected", [])}
        src = {t["test_class"]: t["source"] for t in tp.get("selected", [])}
        classes = tp.get("changed_classes", [])
        behavioural = [c for c in classes if c.get("behavioural")]
        dependent_counts = {short(c["name"]): c.get("dependents", 0) for c in behavioural}
        chains = sorted({t["reason"].split("Reaches ", 1)[1].split(",")[0].split(" (")[0].rstrip(".")
                         for t in tp.get("selected", []) if "Reaches " in t["reason"]})
        sel_run, full_run = r.get("selected_run", {}), r.get("full_run", {})
        ran = set(sel_run.get("classes", {}))
        sel_wall, full_wall = sel_run.get("wall_s", 0.0), full_run.get("wall_s", 0.0)
        row.update({
            "execution_status": row.get("execution_status", "EXECUTED"),
            "detected_changes": ";".join(f"{short(c['name'])}:{c['kind']}{'' if c.get('behavioural') else '(non-behavioural)'}"
                                         for c in classes),
            "detected_behavioural_classes": len(behavioural),
            "detected_dependent_counts": ";".join(f"{k}={v}" for k, v in dependent_counts.items()),
            "dependency_chains_in_reasons": ";".join(chains),
            "affected_modules": ";".join(sorted({pkg(c["name"]) for c in behavioural} | {pkg(x) for x in selected})),
            "testpilot_mode": mode or "none (Action fallback)",
            "executed_mode": executed_mode,
            "selection_type": {"SELECTIVE": "targeted", "EXPANDED": "expanded", "FULL": "full-suite", "NONE": "no tests"}.get(executed_mode, "full-suite"),
            "observed_class": obs, "class_agreement": obs == s["expected_impact_class"],
            "decision_observed_class": decision_obs,
            "policy_reason": tp.get("reason", out.get("reason", "")),
            "full_suite_fallback": executed_mode == "FULL",
            "fallback_reason": (fallback_category(tp.get("reason", "")) if mode == "FULL"
                                else "empty selection: the Action ran the full suite" if executed_mode == "FULL" and tp
                                else "Action fallback (no TestPilot answer)" if executed_mode == "FULL" else ""),
            "model_version": tp.get("model_version", ""),
            "total_tests": len(all_tests), "impacted_count": len(impacted),
            "selected_tests": ";".join(sorted(short(t) for t in selected)),
            "decision_selected_tests": ";".join(sorted(short(t) for t in decided)),
            "confidences": ";".join(f"{short(t)}={conf[t]:.3f}" for t in sorted(conf, key=lambda x: -conf[x])) if mode != "FULL" else "",
            "selection_sources": ";".join(f"{short(t)}={src[t]}" for t in sorted(src)) if mode != "FULL" else "FULL_SUITE",
            "oracle_impacted_tests": ";".join(sorted(short(t) for t in impacted)),
            **scores(executed, ""), **scores(decided, "decision_"),
            "tests_run_by_action": len(ran),
            "ran_matches_selection": (ran == executed) if executed_mode != "NONE" else (not ran),
            "selected_run_exit": sel_run.get("exit"), "selected_run_failed": ";".join(short(t) for t in sel_run.get("failed", [])),
            "full_run_exit": full_run.get("exit"), "full_run_failed": ";".join(short(t) for t in full_run.get("failed", [])),
            "build_error": (full_run.get("build_error") or "")[:300].replace("\n", " | "),
            "selected_wall_s": sel_wall, "full_wall_s": full_wall,
            "time_saved_pct": None if not full_wall else round(100 * (1 - sel_wall / full_wall), 1),
            "selected_test_time_s": sel_run.get("test_time_s", 0.0), "full_test_time_s": full_run.get("test_time_s", 0.0),
            "analysis_ms": tp.get("analysis_ms"), "action_select_wall_s": r.get("select_wall_s"),
            "results_stored_in_testpilot": r.get("results_stored"),
            "errors": row.get("errors", ""),
            "fixture_notes": " | ".join(e["notes"] + (["prep: " + "; ".join(e["prep_reasons"])] if e["prep_reasons"] else []))[:600],
        })
        row["_sets"] = (decided, impacted, all_tests, conf, src, mode)
        rows.append(row)

    fields = [k for k in rows[0] if not k.startswith("_")]
    for r in rows:
        for k in r:
            if k not in fields and not k.startswith("_"):
                fields.append(k)
    with (OUT / "execution_results.csv").open("w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=fields, extrasaction="ignore")
        w.writeheader()
        for r in rows:
            w.writerow({k: ("" if r.get(k) is None else (round(r[k], 4) if isinstance(r.get(k), float) else r.get(k)))
                        for k in fields})

    ex = [r for r in rows if r.get("execution_status") == "EXECUTED"]

    def summary(group: list[dict], p: str = "") -> dict:
        if not group:
            return {}
        s_tp = sum(r[p + "true_positives"] for r in group)
        s_fp = sum(r[p + "false_positives"] for r in group)
        s_fn = sum(r[p + "false_negatives"] for r in group)
        s_tn = sum(r[p + "true_negatives"] for r in group)
        sel_w = sum(r["selected_wall_s"] for r in group)
        full_w = sum(r["full_wall_s"] for r in group)
        sel_t = sum(r["selected_test_time_s"] for r in group)
        full_t = sum(r["full_test_time_s"] for r in group)
        precs = [r[p + "precision"] for r in group if r[p + "precision"] is not None]
        recs = [r[p + "recall"] for r in group if r[p + "recall"] is not None]
        lat = [r["analysis_ms"] for r in group if r["analysis_ms"] is not None]
        return {
            "scenarios": len(group),
            "micro_precision": ratio(s_tp, s_tp + s_fp), "micro_recall": ratio(s_tp, s_tp + s_fn),
            "macro_precision": statistics.mean(precs) if precs else None,
            "macro_recall": statistics.mean(recs) if recs else None,
            "false_negative_rate": ratio(s_fn, s_tp + s_fn), "false_positive_rate": ratio(s_fp, s_fp + s_tn),
            "missed_tests": s_fn, "unnecessary_tests": s_fp, "impacted_tests": s_tp + s_fn,
            "selected_tests": s_tp + s_fp, "all_test_slots": s_tp + s_fp + s_fn + s_tn,
            "scenarios_with_missed_tests": sum(1 for r in group if not r[p + "safe"]),
            "safe_rate": ratio(sum(r[p + "safe"] for r in group), len(group)),
            "exact_rate": ratio(sum(r[p + "exact"] for r in group), len(group)),
            "mean_accuracy": statistics.mean(r[p + "accuracy"] for r in group if r[p + "accuracy"] is not None),
            "class_agreement": ratio(sum((r["decision_observed_class"] if p else r["observed_class"]) == r["expected_impact_class"]
                                         for r in group), len(group)),
            "full_suite_rate": ratio(sum((r["testpilot_mode"] == "FULL") if p else r["full_suite_fallback"] for r in group), len(group)),
            "modes": dict(Counter(r["testpilot_mode" if p else "executed_mode"] for r in group)),
            "test_reduction": 1 - ratio(s_tp + s_fp, s_tp + s_fp + s_fn + s_tn),
            # times are measured runs: only for what the Action executed, never for the stored decision
            "wall_time_saved": (1 - sel_w / full_w if full_w else None) if not p else None,
            "test_time_saved": (1 - sel_t / full_t if full_t else None) if not p else None,
            "analysis_ms_mean": statistics.mean(lat) if lat else None,
            "analysis_ms_median": statistics.median(lat) if lat else None,
            "analysis_ms_p95": sorted(lat)[int(0.95 * (len(lat) - 1))] if lat else None,
            "analysis_ms_max": max(lat) if lat else None,
        }

    def by(key: str) -> dict:
        groups = defaultdict(list)
        for r in ex:
            groups[r[key]].append(r)
        return {k: summary(v) for k, v in sorted(groups.items())}

    compiled = [r for r in ex if r["compiles_after"]]
    not_compiled = [r for r in ex if not r["compiles_after"]]
    select_wall = [r["action_select_wall_s"] for r in ex if r["action_select_wall_s"] is not None]
    metrics = {
        "input": {"scenarios": len(scenarios), "executed": len(ex),
                  "not_executed_or_error": [(r["scenario_id"], r["execution_status"], r.get("errors", "")) for r in rows
                                            if r.get("execution_status") != "EXECUTED"]},
        "overall": summary(ex), "compiling_only": summary(compiled), "non_compiling_deletes": summary(not_compiled),
        "decision_overall": summary(ex, "decision_"), "decision_compiling_only": summary(compiled, "decision_"),
        "decision_non_compiling_deletes": summary(not_compiled, "decision_"),
        "decision_by_operation": {k: summary([r for r in ex if r["operation"] == k], "decision_")
                                  for k in sorted({r["operation"] for r in ex})},
        "decision_vs_executed_mode": {f"{k[0]} -> {k[1]}": v for k, v in
                                      Counter((r["testpilot_mode"], r["executed_mode"]) for r in ex).items()},
        "action_select_wall_s": {"mean": statistics.mean(select_wall), "median": statistics.median(select_wall),
                                 "max": max(select_wall)} if select_wall else {},
        "by_domain": by("domain"), "by_project": by("project"), "by_operation": by("operation"),
        "by_change_kind": by("change_kind"), "by_expected_class": by("expected_impact_class"),
        "by_mode": by("testpilot_mode"), "by_executed_mode": by("executed_mode"),
        "fallback_reasons": dict(Counter(r["fallback_reason"] for r in ex if r["full_suite_fallback"])),
        "fallback_reasons_by_operation": {op: dict(Counter(r["fallback_reason"] for r in ex if r["operation"] == op and r["full_suite_fallback"]))
                                          for op in sorted({r["operation"] for r in ex})},
        "confusion_expected_vs_observed": {exp: dict(Counter(r["observed_class"] for r in ex if r["expected_impact_class"] == exp))
                                           for exp in ["FULL", "WIDE", "TARGETED", "TEST_ONLY", "NONE"]},
        "action_ran_exactly_the_selection": sum(r["ran_matches_selection"] for r in ex),
        "full_suite_red": [(r["scenario_id"], r["full_run_failed"], r["build_error"][:120]) for r in ex if r["full_run_exit"]],
        "selected_run_red": [(r["scenario_id"], r["selected_run_failed"]) for r in ex if r["selected_run_exit"]],
        "results_stored_mismatch": [r["scenario_id"] for r in ex if r["testpilot_mode"] != "NONE" and r["compiles_after"]
                                    and not r["results_stored_in_testpilot"]],
    }

    # confidence calibration: live confidences of MODEL/DEPENDENCY selections, and FULL-mode model scores
    live_bins = defaultdict(lambda: [0, 0])      # code changes: every score TestPilot stored
    nonjava_bins = defaultdict(lambda: [0, 0])   # FULL for a pom/resource change: the model cannot see these
    for r in ex:
        selected, impacted, _, conf, src, mode = r["_sets"]
        target = nonjava_bins if r["fallback_reason"] in ("build file changed (pom.xml)", "resource file changed") else live_bins
        for t, c in conf.items():
            if src.get(t) in ("MODEL", "DEPENDENCY", "FULL_SUITE"):
                b = min(int(c * 10), 9)
                target[b][0] += 1
                target[b][1] += t in impacted

    def calib(bins: dict) -> dict:
        return {f"{b / 10:.1f}-{(b + 1) / 10:.1f}": {"tests": n, "impacted": k, "impacted_share": k / n}
                for b, (n, k) in sorted(bins.items())}

    metrics["calibration_live"] = calib(live_bins)
    metrics["calibration_live_build_resource_full"] = calib(nonjava_bins)
    by_source = defaultdict(lambda: [0, 0])
    for r in ex:
        selected, impacted, _, conf, src, mode = r["_sets"]
        if mode in ("SELECTIVE", "EXPANDED"):
            for t in selected:
                by_source[src.get(t, "?")][0] += 1
                by_source[src.get(t, "?")][1] += t in impacted
    metrics["selected_by_source"] = {k: {"selected": n, "impacted": i, "precision": i / n} for k, (n, i) in by_source.items()}

    offline = {}
    scores_file = WORK / "model_scores.csv"
    if scores_file.exists():
        with scores_file.open() as f:
            srows = list(csv.DictReader(f))
        bins = defaultdict(lambda: [0, 0])
        tp_m = fp_m = fn_m = 0
        for s_ in srows:
            p, y = float(s_["score"]), int(s_["label"])
            b = min(int(p * 10), 9)
            bins[b][0] += 1
            bins[b][1] += y
            tp_m += p >= 0.5 and y
            fp_m += p >= 0.5 and not y
            fn_m += p < 0.5 and y
        offline = {"note": "OFFLINE reconstruction of the ML model's raw scores (same analyzer features, same model file); "
                           "NOT what TestPilot selected or ran. Excludes build-file and non-compiling scenarios.",
                   "test_rows": len(srows), "scenarios": len({s_["id"] for s_ in srows}),
                   "model_only_precision": ratio(tp_m, tp_m + fp_m), "model_only_recall": ratio(tp_m, tp_m + fn_m),
                   "model_only_missed": fn_m,
                   "calibration": {f"{b / 10:.1f}-{(b + 1) / 10:.1f}": {"tests": n, "impacted": k, "impacted_share": k / n}
                                   for b, (n, k) in sorted(bins.items())}}
    metrics["offline_model_only"] = offline

    (OUT / "metrics.json").write_text(json.dumps(metrics, indent=1, default=str))
    write_tables(metrics)
    charts(metrics, ex, offline)
    o = metrics["overall"]
    print(f"executed {len(ex)}/{len(scenarios)}; micro P={o['micro_precision']:.3f} R={o['micro_recall']:.3f}; "
          f"missed {o['missed_tests']} tests in {o['scenarios_with_missed_tests']} scenarios; "
          f"FULL {o['full_suite_rate']:.1%}; class agreement {o['class_agreement']:.1%}")


def pct(v) -> str:
    return "–" if v is None else f"{100 * v:.1f}%"


def num(v, d=1) -> str:
    return "–" if v is None else f"{v:.{d}f}"


def write_tables(m: dict) -> None:
    head = ("| Group | Scenarios | Precision (micro) | Recall (micro) | Missed tests | Scenarios with a miss | "
            + "Unnecessary tests | Full-suite | Class agreement | Test reduction | Wall time saved | Analysis ms (median) |")
    sep = "|---|" + "---:|" * 11

    def table(title: str, groups: dict) -> list[str]:
        lines = [f"### {title}", "", head, sep]
        for k, s in groups.items():
            lines.append(f"| {k} | {s['scenarios']} | {pct(s['micro_precision'])} | {pct(s['micro_recall'])} | "
                         f"{s['missed_tests']} | {s['scenarios_with_missed_tests']} | {s['unnecessary_tests']} | "
                         f"{pct(s['full_suite_rate'])} | {pct(s['class_agreement'])} | {pct(s['test_reduction'])} | "
                         f"{pct(s['wall_time_saved'])} | {num(s['analysis_ms_median'], 0)} |")
        return lines + [""]

    lines = ["# Tables (generated by analyze.py)", ""]
    lines += table("Overall: tests the Action actually ran (headline)",
                   {"all scenarios": m["overall"], "versions that compile": m["compiling_only"],
                    "deletes (do not compile)": m["non_compiling_deletes"]})
    lines += table("Overall: TestPilot's stored decision, before the Action's empty-selection safety net",
                   {"all scenarios": m["decision_overall"], "versions that compile": m["decision_compiling_only"],
                    "deletes (do not compile)": m["decision_non_compiling_deletes"]})
    lines += ["Decision -> executed mode: " + ", ".join(f"{k}: {v}" for k, v in sorted(m["decision_vs_executed_mode"].items())), ""]
    lines += table("By domain", m["by_domain"])
    lines += table("By project", m["by_project"])
    lines += table("By operation", m["by_operation"])
    lines += table("By change kind", m["by_change_kind"])
    lines += table("By expected impact class", m["by_expected_class"])
    lines += table("By TestPilot decision mode", m["by_mode"])
    lines += table("By executed mode", m["by_executed_mode"])
    lines += table("By operation: TestPilot's stored decision", m["decision_by_operation"])
    classes = ["FULL", "WIDE", "TARGETED", "TEST_ONLY", "NONE"]
    lines += ["### Expected impact class (rows) vs TestPilot's observed class (columns)", "",
              "| Expected \\ Observed | " + " | ".join(classes) + " |", "|---|" + "---:|" * len(classes)]
    for exp in classes:
        row = m["confusion_expected_vs_observed"].get(exp, {})
        lines.append(f"| {exp} | " + " | ".join(str(row.get(c, 0)) for c in classes) + " |")
    lines += ["", "### Full-suite reasons", "", "| Reason | Scenarios |", "|---|---:|"]
    for k, v in sorted(m["fallback_reasons"].items(), key=lambda x: -x[1]):
        lines.append(f"| {k} | {v} |")
    for title, key in (("code changes (model/dependency selections and FULL-mode scores)", "calibration_live"),
                       ("FULL after a pom.xml or resource change (oracle rule C4/C5; the model sees no Java change)",
                        "calibration_live_build_resource_full")):
        lines += ["", f"### Live stored confidence vs measured impact: {title}", "",
                  "| Confidence | Tests | Impacted | Impacted share |", "|---|---:|---:|---:|"]
        for k, v in m[key].items():
            lines.append(f"| {k} | {v['tests']} | {v['impacted']} | {pct(v['impacted_share'])} |")
    off = m.get("offline_model_only") or {}
    if off:
        lines += ["", "### OFFLINE model-only reconstruction (not a live selection)", "", off["note"], "",
                  (f"Rows {off['test_rows']} from {off['scenarios']} scenarios; model-only precision "
                   f"{pct(off['model_only_precision'])}, recall {pct(off['model_only_recall'])}, missed {off['model_only_missed']}."), "",
                  "| Score | Tests | Impacted | Impacted share |", "|---|---:|---:|---:|"]
        for k, v in off["calibration"].items():
            lines.append(f"| {k} | {v['tests']} | {v['impacted']} | {pct(v['impacted_share'])} |")
    (OUT / "tables.md").write_text("\n".join(lines) + "\n")


def charts(m: dict, ex: list[dict], offline: dict) -> None:
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt

    plt.rcParams.update({"font.size": 10, "axes.edgecolor": GRAY, "axes.labelcolor": TEXT, "xtick.color": TEXT,
                         "ytick.color": TEXT, "axes.spines.top": False, "axes.spines.right": False,
                         "axes.grid": True, "grid.color": GRID, "grid.linewidth": 0.8, "axes.axisbelow": True})
    ops = sorted(m["by_operation"], key=lambda k: (m["by_operation"][k]["micro_recall"] is not None,
                                                   m["by_operation"][k]["micro_recall"] or 0,
                                                   m["by_operation"][k]["micro_precision"] or 0))

    # 1. recall and precision by operation (horizontal bars, two series + legend); undefined = "n/a"
    fig, ax = plt.subplots(figsize=(9, 8))
    y = range(len(ops))
    rec = [m["by_operation"][k]["micro_recall"] for k in ops]
    prec = [m["by_operation"][k]["micro_precision"] for k in ops]
    ax.barh([i + 0.2 for i in y], [100 * (v or 0) for v in rec], height=0.38, color=BLUE, label="Recall (impacted tests selected)")
    ax.barh([i - 0.2 for i in y], [100 * (v or 0) for v in prec], height=0.38, color=ORANGE,
            label="Precision (selected tests that were impacted)")
    for i, (r_, p_) in enumerate(zip(rec, prec)):
        ax.text(100 * (r_ or 0) + 1, i + 0.2, "n/a (no impacted test)" if r_ is None else f"{100 * r_:.0f}%",
                va="center", fontsize=8, color=TEXT)
        ax.text(100 * (p_ or 0) + 1, i - 0.2, "n/a (nothing selected)" if p_ is None else f"{100 * p_:.0f}%",
                va="center", fontsize=8, color=TEXT)
    ax.set_yticks(list(y), [k.replace("_", " ") for k in ops])
    ax.set_xlim(0, 118)
    ax.set_xlabel("%  (micro-averaged over the scenarios of each operation)")
    ax.set_title("Selection accuracy by operation (live TestPilot vs measured impact)", loc="left", color=TEXT)
    ax.legend(loc="lower right", frameon=False)
    fig.tight_layout()
    fig.savefig(OUT / "charts" / "accuracy_by_operation.png", dpi=150)
    plt.close(fig)

    # 2. missed impacted tests by operation: stored decision vs what the Action executed (status red = decision)
    dec, exe = m["decision_by_operation"], m["by_operation"]
    order = sorted(dec, key=lambda k: (dec[k]["missed_tests"], k))
    fig, ax = plt.subplots(figsize=(9, 7))
    ax.barh([i + 0.2 for i in range(len(order))], [dec[k]["missed_tests"] for k in order], height=0.38, color=RED,
            label="TestPilot's stored decision")
    ax.barh([i - 0.2 for i in range(len(order))], [exe[k]["missed_tests"] for k in order], height=0.38, color=BLUE,
            label="Tests the Action actually ran")
    for i, k in enumerate(order):
        d = dec[k]["missed_tests"]
        ax.text(d + 0.4, i + 0.2, f"{d} (in {dec[k]['scenarios_with_missed_tests']} scenarios)" if d else "0",
                va="center", fontsize=8, color=TEXT)
        ax.text(exe[k]["missed_tests"] + 0.4, i - 0.2, str(exe[k]["missed_tests"]), va="center", fontsize=8, color=TEXT)
    ax.set_yticks(range(len(order)), [k.replace("_", " ") for k in order])
    ax.set_xlabel("Impacted test classes not selected (false negatives), summed over scenarios")
    ax.set_title("Missed impacted tests: decision vs executed", loc="left", color=TEXT)
    ax.set_xlim(0, max([dec[k]["missed_tests"] for k in order] + [1]) * 1.4 + 1)
    ax.legend(loc="lower right", frameon=False)
    fig.tight_layout()
    fig.savefig(OUT / "charts" / "missed_tests_by_operation.png", dpi=150)
    plt.close(fig)

    # 3. test reduction and wall time saved by change kind
    kinds = sorted(m["by_change_kind"], key=lambda k: m["by_change_kind"][k]["test_reduction"])
    fig, ax = plt.subplots(figsize=(9, 6))
    red = [100 * m["by_change_kind"][k]["test_reduction"] for k in kinds]
    saved = [100 * (m["by_change_kind"][k]["wall_time_saved"] or 0) for k in kinds]
    ax.barh([i + 0.2 for i in range(len(kinds))], red, height=0.38, color=AQUA, label="Test classes not run")
    ax.barh([i - 0.2 for i in range(len(kinds))], saved, height=0.38, color=BLUE, label="Maven wall time saved")
    for i, (a, b) in enumerate(zip(red, saved)):
        ax.text(a + 1, i + 0.2, f"{a:.0f}%", va="center", fontsize=8)
        ax.text(max(b, 0) + 1, i - 0.2, f"{b:.0f}%", va="center", fontsize=8)
    ax.set_yticks(range(len(kinds)), kinds)
    ax.set_xlim(0, 112)
    ax.set_xlabel("% versus running the full suite")
    ax.set_title("Test reduction and time saved by change category", loc="left", color=TEXT)
    ax.legend(loc="lower right", frameon=False)
    fig.tight_layout()
    fig.savefig(OUT / "charts" / "reduction_by_change_kind.png", dpi=150)
    plt.close(fig)

    # 4. analysis latency distribution
    lat = sorted(r["analysis_ms"] for r in ex if r["analysis_ms"] is not None)
    fig, ax = plt.subplots(figsize=(8, 4.5))
    cap = 80
    off = [v for v in lat if v > cap]
    ax.hist([v for v in lat if v <= cap], bins=range(0, cap + 2, 2), color=BLUE, edgecolor="white", linewidth=0.5)
    if off:
        ax.text(cap, ax.get_ylim()[1] * 0.75, f"off scale: {len(off)} scenario(s) at {', '.join(str(v) for v in off)} ms  ",
                ha="right", fontsize=8, color=TEXT)
    med = statistics.median(lat)
    ax.axvline(med, color=TEXT, linewidth=1)
    ax.text(med, ax.get_ylim()[1] * 0.92, f"  median {med:.0f} ms", color=TEXT, fontsize=9)
    ax.set_xlabel("TestPilot analysis + selection time per scenario (ms, backend)")
    ax.set_ylabel("Scenarios")
    ax.set_title("Analysis latency", loc="left", color=TEXT)
    fig.tight_layout()
    fig.savefig(OUT / "charts" / "analysis_latency.png", dpi=150)
    plt.close(fig)

    # 5. by domain: recall, precision, full-suite share
    doms = list(m["by_domain"])
    fig, ax = plt.subplots(figsize=(8, 4.5))
    width = 0.26
    series = [("Recall", "micro_recall", BLUE), ("Precision", "micro_precision", ORANGE), ("Full-suite share", "full_suite_rate", AQUA)]
    for j, (label, key, color) in enumerate(series):
        vals = [100 * (m["by_domain"][d][key] or 0) for d in doms]
        xs = [i + (j - 1) * width for i in range(len(doms))]
        ax.bar(xs, vals, width=width * 0.92, color=color, label=label)
        for x, v in zip(xs, vals):
            ax.text(x, v + 1, f"{v:.0f}", ha="center", fontsize=8)
    ax.set_xticks(range(len(doms)), doms)
    ax.set_ylim(0, 112)
    ax.set_ylabel("%")
    ax.set_title("Results by domain", loc="left", color=TEXT)
    ax.legend(loc="upper center", ncol=3, frameon=False, bbox_to_anchor=(0.5, -0.08))
    fig.tight_layout()
    fig.savefig(OUT / "charts" / "by_domain.png", dpi=150)
    plt.close(fig)

    # 6. confidence calibration (live) + offline model-only, side by side
    fig, axes = plt.subplots(1, 2, figsize=(10, 4.5), sharey=True)
    labels = [f"{b / 10:.1f}-{(b + 1) / 10:.1f}" for b in range(10)]
    for ax, data, title in ((axes[0], m["calibration_live"], "Live: stored confidence, code changes"),
                            (axes[1], offline.get("calibration", {}), "OFFLINE model-only reconstruction (not selections)")):
        shares = [100 * data[k]["impacted_share"] if k in data else 0 for k in labels]
        ax.bar(range(10), shares, color=BLUE if ax is axes[0] else GRAY, width=0.7)
        for i, k in enumerate(labels):
            ax.text(i, shares[i] + 1.5, f"n={data[k]['tests']}" if k in data else "n=0", ha="center", fontsize=7)
        ax.plot([-0.5, 9.5], [0, 100], color=TEXT, linewidth=0.8, linestyle="--")
        ax.set_xticks(range(10), [k.split("-")[0] for k in labels], fontsize=8)
        ax.set_xlabel("Confidence bin (lower edge); dashed = perfect calibration")
        ax.set_title(title, loc="left", fontsize=9, color=TEXT)
    axes[0].set_ylabel("% of tests in the bin that were really impacted")
    axes[0].set_ylim(0, 110)
    fig.tight_layout()
    fig.savefig(OUT / "charts" / "confidence_calibration.png", dpi=150)
    plt.close(fig)

    # 7. expected class vs observed class heatmap (counts)
    classes = ["FULL", "WIDE", "TARGETED", "TEST_ONLY", "NONE"]
    grid = [[m["confusion_expected_vs_observed"].get(e, {}).get(o, 0) for o in classes] for e in classes]
    fig, ax = plt.subplots(figsize=(6.5, 5))
    ax.grid(False)
    im = ax.imshow(grid, cmap="Blues")
    for i in range(5):
        for j in range(5):
            v = grid[i][j]
            ax.text(j, i, str(v), ha="center", va="center", color="white" if v > max(map(max, grid)) * 0.6 else TEXT)
    ax.set_xticks(range(5), classes)
    ax.set_yticks(range(5), classes)
    ax.set_xlabel("TestPilot's observed class")
    ax.set_ylabel("Dataset's expected class")
    ax.set_title("Expected vs observed impact class (scenarios)", loc="left", color=TEXT)
    fig.colorbar(im, ax=ax, shrink=0.8)
    fig.tight_layout()
    fig.savefig(OUT / "charts" / "expected_vs_observed_class.png", dpi=150)
    plt.close(fig)


if __name__ == "__main__":
    main()
