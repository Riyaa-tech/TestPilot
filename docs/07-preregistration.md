# Pre-registration: confirmatory tests on TCP-CI (held-out data)

> **Results:** see [docs/08](08-m7-confirmation-results.md). This file is unchanged apart from this note and the deviations recorded before results.

**Why this file exists.** In M5 and M6 every method was developed and tuned on RTPTorrent. If we kept changing methods until they looked good on the same data, the results would be over-optimistic. So:

1. **Development set:** RTPTorrent (12 projects). Used for everything so far, including method B (E4 dev).
2. **Held-out confirmation set:** TCP-CI (25 projects). No method result has been computed on it.

This file fixes **what we will run, with which settings, and how we will judge it**, before any TCP-CI result exists. Its git commit time is the proof of order. Anything not listed here and done later is reported as *exploratory*.

**What was already seen on TCP-CI** (data preparation only, no method results):
- the dataset summary (`tcpci_summary.csv`, M4);
- whether each recorded commit exists in the cloned repositories;
- the test-name check below;
- the PAIRS coverage table (rows, failing rows, statically reached failing rows per project).

**Decision 6 (agreed with the user, after M6): Option A + B.**
- **A:** the paper reports an honest evaluation of safety mechanisms in predictive test selection, confirmed on held-out data.
- **B:** online recalibration (adaptive conformal inference) is tested as one clearly separate extra experiment.

---

## 1. Data

- **TCP-CI PAIRS**, built with the same pipeline and the same frozen analyzer jar as RTPTorrent (`analyzer-batch.jar`).
  - Builds are TCP-CI's whole CI builds. Flaky = a failure that passes in another build of the same commit. Mass-failure builds are removed. History comes only from earlier builds.
- **Repository notes (fixed before any result):**
  - apache/sling uses `apache/sling-old-svn-mirror`. All 1,310 recorded commits are there with identical commit IDs.
  - About 97–100% of recorded commits exist for the other projects; missing commits are dropped.
- **Test names:** two projects (beast2, JMRI) record path-like names (`src.test.beast.FooTest` for `test.beast.FooTest`). An analyzer name is mapped to the single dataset name that ends with it; ambiguous names stay unmapped (`pairs.align_test_names`, unit-tested).
- **Projects:** every TCP-CI project with at least one labelled failing row in PAIRS. Projects are not removed for any other reason.
- **Memory rule** (decided now, not after results): if a run doesn't fit in the 15 GB machine, training rows with label 0 may be subsampled at a fixed rate (seed 0), with sample weights so the model's class balance is unchanged. Calibration, tuning and evaluation always use **all** rows.

## 2. Confirmatory analyses and pass/fail rules

All numbers are pooled over the two rolling-origin test windows (A: 60–80%, B: newest 20% of each project's builds), exactly as in E3/E4. "Catch" = share of failing jobs where at least one failing test was selected. Intervals are 95% bootstrap over jobs (1,000 draws, seed 0).

### Part A: replication of the M6 findings (E3 code, unchanged; knobs tuned on each window's validation part)

| ID | Claim (from RTPTorrent) | Confirmed on TCP-CI if |
|---|---|---|
| C1 | The fixed 80/50 table collapses to the full suite | B5-calibrated **and** B5-balanced run FULL in ≥ 80% of test jobs |
| C2 | Targets tuned on the past are missed later | B4 catch < target at 0.90 **and** at 0.95 (point estimates) |
| C3 | P stays closer to its target than B4, but costs more | at 0.90 and 0.95: (target − P catch) < (target − B4 catch), **and** the paired time difference P − B4 has a 95% CI above 0 |
| C4 | Layers do not improve the trade-off (H3 negative) | at P@0.95's time share, best catch on the B4-cost-aware curve ≥ best catch on P's curve − 0.01 |
| C5 | A cheap ranking with a stricter target is as safe and cheaper | B4-cost-aware@0.99 catch ≥ P@0.95 catch − 0.02 **and** its time share is lower |
| C6 | New code is not the weak spot (H4 negative) | B4-cost-aware@0.95 catch on "new code" failing jobs ≥ its catch on "no new or untested code" failing jobs − 0.05 |

### Part B: method B (E4 `--mode confirm` with `research/results/e4_frozen.json`, unchanged)

The configurations frozen by the dev rule ("cheapest config with mean dev catch ≥ target − 0.01; if none, the highest catch") are in `e4_frozen.json`. On dev, **no** configuration reached the rule, so the highest-catch ones were frozen. All use 20% random full-suite builds.

| ID | Claim | Confirmed if |
|---|---|---|
| C7 | B does not beat random full-suite builds alone (dev result) | for cost@0.95 (primary) and p@0.95: B's mean catch over 5 seeds ≤ fixed+full's mean catch + 0.01, **and** B's time > fixed+full's time |
| C8 | B misses its target even with perfect feedback | B_oracle catch < target for cost@0.95 |

If C7 fails (B clearly better on TCP-CI), we report that as a positive held-out result for B, together with its failure on dev.

### Part C: generalisation to unseen projects (RQ5; `experiments/e5_cross_project.py`)

- **Data:** PAIRS of both datasets. Each project is split by time 60/20/20.
- **Seen model:** trained on the oldest 60% of *every* project, calibrated on every project's 60–80% part. It has seen each test project's own early history.
- **Leave-one-project-out model for TCP-CI project *q*:** the same recipe without any data of *q*.
- **Test:** both models on *q*'s newest 20% (the same rows).
- **Threshold:** cost-aware score, tuned on the calibration part for 0.95 of failing jobs caught.
- **Run-time rule, fixed now:** both models train on all failing rows plus 10% of passing rows, re-weighted ×10. Calibration, tuning and testing use all rows.

| ID | Claim (H5) | Confirmed if |
|---|---|---|
| C9 | A model that has seen the project ranks better | pooled PR-AUC seen > LOPO, **and** seen > LOPO for more than half of the projects with ≥ 5 failing test jobs |
| C10 | Thresholds transfer worse to unseen projects | pooled \|catch − 0.95\| of LOPO > that of seen, **or** (LOPO catch ≥ seen catch − 0.01 **and** LOPO time > seen time + 0.05) |

### Descriptive (no pass/fail): the "ceiling"

For each failing test job, the share of the job's tests ranked at or above its best failing test, by score. This shows how much of the suite *any* ranking needs to run to catch that job. It is reported on both datasets to explain the levelling off seen in M6 and E4 (`experiments/e6_ceiling.py`, same two windows and model as E4, cost-aware score and *p*).

## 3. Expected results, stated in advance

Based on dev, we expect:
- C1, C2, C3, C4, C5, C6, C7 and C8 to be **confirmed**;
- C9 and C10 to be confirmed, though they were never tested on dev.

A claim that is not confirmed is reported as such. We won't change the rules afterwards.

## 4. What is frozen

- Code: the commit that adds this file (`research/src/testpilot_research/`).
- Grids: E3 (`ALPHA_GRID`, novelty choices {off, 1.0, 0.5}, 70% time rule, 20 builds of history for Layer 0) and E4 (`e4_frozen.json`).
- Model: `HistGradientBoostingClassifier(max_iter=300, learning_rate=0.05, max_leaf_nodes=31, l2_regularization=1.0, random_state=0)` with isotonic calibration on validation.
- Seeds: model 0; full-run sampling seeds 0–4; bootstrap seed 0.

---

## 5. Deviations (recorded before any confirmatory result)

### Deviation 1: `.java` files used as data no longer make an analysis "incomplete"

- **Found:** while checking TCP-CI PAIRS coverage, *after* the pre-registration commit and *before* any confirmatory analysis.
- **What:** every commit of sonarqube, sling, steady and buck (and 118 of yamcs) was marked "analysis incomplete". The cause is `.java` files that are never compiled: deliberately broken test inputs (`buck/.../testdata/Broken.java`), test resources (`steady/src/test/resources/...java`) and code templates (`sling/src/main/resources/archetype-resources/...java`). Layer 0 sends incomplete analyses to the full suite, so P would have run everything on these 4 projects for a reason that has nothing to do with the code change.
- **Fix:** the analyzer classifies such files as resources:
  - files inside a source set's `resources` folder;
  - outside standard `src/<set>/java` roots, files inside a folder named `testdata`, `test-data` or `archetype-resources`.

  Inside `src/<set>/java`, every `.java` file stays code, whatever its package is called. 6 new unit tests; analyzer 60/60.
- **Consistency:** applied to **both** datasets. The new jar is `analyzer-v2.jar`. RTPTorrent PAIRS, the E3 and E4 dev runs and `e4_frozen.json` are rebuilt with it **before** the confirmatory run, using the same frozen selection rule. Any change in dev numbers is reported in docs/07 (results).
- **Outcome on dev (checked before confirmation):** the new analyzer gives byte-identical results (ignoring timings) for all 13,328 RTPTorrent commits. So RTPTorrent PAIRS, the E3/E4 dev results and `e4_frozen.json` are unchanged, and no dev rerun was needed. (jOOQ's 226 incomplete analyses have a different cause: one real source file per commit that the parser cannot read. They stay incomplete.)
- **Everything else stays as pre-registered:** claims, pass/fail rules, grids and seeds.

### Deviation 2: Layer 0 "analysis failed" means a *changed* Java file could not be read

- **Found:** after Deviation 1, still before any confirmatory result. All commits of sonarqube and sling, and 118 of yamcs, stayed "incomplete":
  - sonarqube: one sample file of an integration-test project (`it/it-projects/.../module_b/src/IgnoredFile.java`);
  - sling: template files under `.../src/main/resources/archetype-resources/src/main/java/...`;
  - yamcs: one real source file the parser cannot read.

  Together, sonarqube and sling hold about a third of TCP-CI's failing jobs, so this rule alone would decide most of P's cost on TCP-CI.
- **Why the old rule is wrong:** a file that fails to parse in *every* commit is a fixed blind spot of the analysis. It says nothing about the risk of a particular change. One broken sample file would switch off selection for a whole project forever. The risk Layer 0 should catch is that **this change** touched code we could not read.
- **Change:**
  - the analyzer also reports `changedParseProblems` (parse problems in files the change added or modified; unit test `ChangedParseProblemsTest`);
  - CHANGES gets `changed_parse_problems`;
  - Layer 0 sends a job to the full suite when that count is > 0 (`policy.change_facts`, unit test).

  `analysis_complete` (any parse problem) is still stored and reported.
- **Consistency:** jar `analyzer-v3.jar`. Both datasets' PAIRS are rebuilt with it. **The E3 dev run on RTPTorrent is redone** (Layer 0 affects P), and its numbers are reported next to the M6 ones. E4 (method B) doesn't use Layer 0, so `e4_frozen.json` is unchanged.
- **Outcome on dev (checked before confirmation):** with analyzer v3 and the new rule, the E3 dev rerun on RTPTorrent gives **identical** pooled results for every method and target (largest change 0.0; `research/results/e3_policies_dev_v3.csv`). The M6 numbers in docs/06 stand unchanged.

### Deviation 3: memory engineering, plus the pre-registered memory rule

- **Found:** the first confirmatory launch on TCP-CI (12.2M PAIRS rows, about 12× RTPTorrent) was killed by the operating system for lack of memory within ~30 s, **while loading the data**, before any model was trained or any number was produced. No confirmatory result exists from that attempt.
- **Engineering change (no change in any value):**
  - `e2_baselines.load` reads one project at a time and stores text columns as compact Arrow strings;
  - `evaluate.features` computes the change-level features (`chg_*`, `cat_*`) once per change (about 14.5k rows) and joins them to the rows, instead of splitting the category text on every row.
  - training picks the kept rows (memory rule) *before* copying them, instead of copying the whole training slice first (`evaluate.train_rows`, `evaluate.fit_rows`). Added after a second launch was also killed for lack of memory, in E3's second window, again before any output file was written.
- **Check:** E3 run by the old and new code on four RTPTorrent projects with the 20% rule gives byte-identical output files (all 7). On RTPTorrent, the old and new code give identical rows (all 1,010,827, every column) and an identical feature matrix (`numpy.testing.assert_array_equal`). Research tests 76/76.
- **Memory rule applied (section 1, decided in advance):** E3, E4 and E6 on TCP-CI keep 20% of label-0 *training* rows (seed 0, weight 5); E5 already used 10%. Calibration, tuning and evaluation use all rows. The rate is fixed before any result and is not tuned.
- **Everything else stays as pre-registered.**
