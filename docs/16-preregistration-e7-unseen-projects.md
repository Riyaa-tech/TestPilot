# Pre-registration E7 (exploratory): policy P on projects its model has never seen

Status: **DRAFT for review. No E7 analysis has been run.** This file is committed before any E7 code computes a result. Any later change is added as a dated deviation below, never by editing the plan.

## 0. Why this is exploratory, not confirmatory

- E5 (docs/08) tested only the cost-aware threshold (B4_cost_aware) on unseen projects, **never policy P** (docs/15, G4).
- E7a re-uses the TCP-CI test windows. **We have already seen results on those windows** (E3, E5). The analysis rules below are fixed before E7 runs, but the data isn't new to us, so E7a is **exploratory**: it can support or weaken a claim, not confirm one.
- E7b (Defects4J) uses data P's model has never seen. But Defects4J has no CI history, so it tests a **cold-start version** of P (§3.2), not P as frozen.
- **Kept separate in every table and in the paper:**
  1. M7 confirmatory TCP-CI evidence (docs/07–08, unchanged);
  2. E7 exploratory unseen-project results (this file, new folder `research/results/e7/`);
  3. live CI operational results (the trial repositories, `results/trial/`).
- **Not claimed, whatever E7 shows:** that P is better than cost-aware ranking (C4 found the opposite on TCP-CI). E7 asks whether P stays *safe* on unseen projects and what it costs there.

## 1. Questions and hypotheses

| ID | Question | Hypothesis (direction fixed now) | Result counts as "supported" if |
|---|---|---|---|
| H1 (safety, main) | Does P keep its safety target on a TCP-CI project its model never saw? | P-LOPO at target 0.95 still catches most failing jobs | pooled failing-jobs-caught ≥ **0.93**, and the lower end of its 95% bootstrap interval ≥ **0.90** |
| H2 (per-project floor) | Is any single unseen project left badly exposed? | No project falls far below target | every project with ≥ 10 failing test-window jobs has catch ≥ **0.80** |
| H3 (cost) | What does not having seen the project cost? | P-LOPO needs more test time than P-seen | reported as the paired difference with 95% CI; no pass/fail. Expectation from E5: higher. |
| H4 (P vs cost-aware, descriptive) | How does P-LOPO compare with B4_cost_aware-LOPO? | No direction claimed (C4) | descriptive only: paired catch and time differences with 95% CIs. "Comparable" only if \|catch diff\| ≤ 0.02 **and** \|time diff\| ≤ 0.05 |
| H5 (Defects4J safety) | Does cold-start P select a test that reveals each real bug? | Most bugs are caught | share of bugs with ≥ 1 trigger test class selected ≥ **0.95** (exact 95% CI reported) |
| H6 (Defects4J cost) | How much of the test suite does cold-start P run? | Less than the full suite | median share of test classes selected < **0.90**; compared with static selection (B2) by paired Wilcoxon test |

Thresholds 0.93, 0.90 and 0.80 are set now. They're slightly below the 0.95 target to allow for the expected transfer loss: E5's B4_cost_aware LOPO caught 0.937.

## 2. E7a: leave-one-project-out on TCP-CI

**Data:** the same TCP-CI tables as M7 (SHA-256 in docs/15 §2). RTPTorrent isn't used, so the procedure matches p-tcpci-v1. Projects: every TCP-CI project with ≥ 1 failing job in its test window. Expected 23, the E5 list; counted and reported before any metric.

**Windows:** fold B (train = each project's oldest 60% of builds, validation = 60–80%, test = newest 20%). The test rows are the same as E3 fold B and E5.

**For each held-out project q:**

1. Model: `ev.train_rows` with the frozen settings (seed 0, `neg_rate 0.2`), trained on the train windows of **all projects except q**, calibrated on their validation windows. No data of q is used for training, calibration or tuning.
2. Tuning: `e3_policies.tune_p` on the other projects' pooled validation windows, at targets 0.90, 0.95 and 0.99 (same α grid, same novelty choices {off, 1.0, 0.5}). B4_cost_aware's threshold: `tune_threshold` on the same rows.
3. Evaluate once on q's test window.

**Methods compared on q's test window (same rows):**

- B1 full suite;
- B2 static, B3 history (last 10 builds), B2+B3 (static ∪ history);
- B4_cost_aware-LOPO;
- **P-LOPO** (main);
- P-seen = the p-tcpci-v1 fold B model and its tuned α. It saw q's early builds, so it is the reference for H3.

**Metrics** (`ev.selection_metrics`, unchanged): failing jobs caught, failing tests caught, test-time share, test-count share, and FULL / EXPANDED / SELECTIVE shares. Pooled over projects (all test jobs together) and per project.

**Statistics:** 95% intervals by job-level bootstrap, 1,000 resamples, seed 0 (`ev.bootstrap`). Paired differences by the same bootstrap on shared jobs.

## 3. E7b: Defects4J (real bugs, projects never seen)

### 3.1 Data and leakage

- **Data:** Defects4J at the recorded framework commit (`8c16da8…`), all active bugs. 854 analysed in E1.
- **Ground truth:** Defects4J's trigger tests. A bug is caught if ≥ 1 trigger test class is selected.
- **Leakage:** no Defects4J project is in TCP-CI or RTPTorrent (checked by name: none of the 17 repositories in `d4j_static.REPO_NAMES` appears in either project list). The model and α are p-tcpci-v1 fold B at 0.95 (α 0.050119, novelty off). **Nothing is tuned on Defects4J.**
- **Pre-step:** E1 is re-run first with the current analyzer, `analyzer-v3.jar` (same SHA-256 as training), because E1 predates Deviations 1–2 (docs/14, F6). The re-run goes to `research/results/e7/e1_rerun/`; the original E1 files are kept.

### 3.2 What changes for P, and why (fixed now)

Defects4J bugs have no CI history and no recorded test durations. As frozen, P would mark every bug "little history" (< 20 earlier builds) and run the full suite: catch 1.0, cost 1.0, nothing learned. So E7b runs two versions, both reported:

- **P-frozen:** P exactly as frozen. Reported, but expected to be trivially FULL.
- **P-cold (main for H5/H6):** the same model and α, with only these changes:
  1. the "little history" rule is off (the build-file and unparsable-file rules stay);
  2. all history features are missing (NaN), as the model already handles for new tests;
  3. estimated durations are unknown, so each test class counts 1 and "time share" becomes test-class share; the "> 70% of time → FULL" rule uses that share.

**Baselines on Defects4J:** B1 full; B2 static (the E1 re-run). History-only and history+static selectors **can't be evaluated on Defects4J**, because there is no history. That limit is stated in the paper; it isn't filled with invented history.

### 3.3 Metrics and statistics

- Catch share with an exact (Clopper–Pearson) 95% interval.
- Share of test classes selected per bug: median, IQR and mean.
- P-cold vs B2: McNemar exact test on catch (paired by bug); Wilcoxon signed-rank on class share.
- Results per project and pooled. Projects with < 5 bugs are reported but not tested separately.

## 4. Things fixed now that could otherwise drift

- Seeds: 0 everywhere. Bootstrap: 1,000 resamples.
- No method, target, threshold or project is added or dropped after results are seen. Any change is a dated deviation in §6.
- Every number in the write-up comes from files in `research/results/e7/`, which also records input SHA-256s, git commit and library versions (`requirements-lock.txt`).
- If a run fails for memory, the docs/07 memory rule applies (fixed `neg_rate`, seed 0). Nothing else is changed.

## 5. How results will be described

- "P stayed within its safety target on unseen TCP-CI projects (exploratory)" only if H1 **and** H2 are supported.
- Otherwise, the paper says P is **not** shown to be safe on unseen projects, and the live default stays full suite or shadow mode.
- H4 is never worded as P being better than cost-aware ranking.
- E7b speaks only for cold-start P on minimized, single-bug Defects4J changes, not for P with history.

## 6. Deviations

None yet.
