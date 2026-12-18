# Milestone 5 — Training data from real CI, and the first models

**Goal:** turn real CI history into a table the model can learn from (`PAIRS`), and measure the baselines and a first calibrated model on data from the future that they never saw.

Short version of the results:
- On real CI data, **static analysis reaches only 56% of real failures** (Defects4J: 100%). Most of the misses are tests that keep failing again and again, which **history** can see.
- A first ML model that **combines** static and history signals **ranks failing tests well** (ROC-AUC 0.91), and beats static selection at the same detection rate with less test time.
- But **its probabilities and its recall target don't hold up on newer data** (Brier skill +0.08 on validation → −0.03 on test; a 95% target gives 72.5%). That is the measured reason for the novelty-aware fallback in M6.

---

## 1. Analyzer batch mode

M4 ran one Java process per commit (median 13.6 s). Batch mode analyses many commits of one repository in **one process** and reuses parsed files between commits:

```bash
java -jar testpilot-analyzer-cli.jar --repo /path/repo.git --pairs pairs.txt --out out.jsonl
```

- `pairs.txt` has one `id base head` per line; the output has one compact JSON line per pair: categories, change sizes, novelty counts, impacted tests with distance and "path uses a SUBTYPE edge".
- A pair that fails (unknown commit) gives `"ok": false` and the batch continues.
- The parse cache is **bounded**: after each commit, only the files that commit used are kept once the cache grows. Memory stays flat over thousands of commits, and neighbouring commits still hit the cache.

**Speed (real okhttp commits):** 50 commits in 7.8 s in total. The first commit took 2.5 s (full parse) and the median after that was **15 ms**.

---

## 2. From CI runs to `PAIRS`

Code: `research/src/testpilot_research/pairs.py`, command `tp-data pairs`.

### 2.1 What one row is

One row = one test class in one CI job, for jobs that tested exactly one new commit. Example:

| build_id | change_id | test_class | static_distance | path via SUBTYPE | hist_failures | hist_recent_failures | label |
|---|---|---|---|---|---|---|---|
| 139311571 | 5b0f6d9 | okhttp3.CallTest | 2 | no | 14 | 1 | 1 |

- **The change** = the commit compared with its first parent (`a71b^1 → a71b`).
- **Static features** come from the batch analysis: distance (empty = not reachable), and whether the shortest path uses an extends/implements link.
- **History features** come only from **strictly earlier builds** (smaller `build_seq`): earlier runs, earlier failures, failures in the last 10 builds where the test ran, builds since the last failure, and mean duration.
- **Label:** 1 failed, 0 passed. *Empty* if the test was skipped or the row is noise (flaky flip or mass-failure build).

### 2.2 Leakage rules (and why)

- Jobs on the same commit share a `build_seq`, so a job never sees its "sibling" jobs as history.
- History counts failures **as observed**, flaky or not. The flaky flag depends on later rebuilds of the same commit, which a real system wouldn't know yet. Using it in history would leak the future.
- Each rule has a unit test with answers worked out by hand (`tests/test_pairs.py`), e.g. "build 3 sees builds 1–2 only, even though two jobs ran at build 3".

### 2.3 A bug in our flaky rule, found by the first evaluation

The first evaluation on okhttp put **all 369 failures in the training split** and none in validation or test, which would have made every number meaningless. The data wasn't the cause: failing jobs exist in every period. The cause was our rule:

- Later okhttp builds run a **matrix** (the same commit on JDK 7 and JDK 8 in one build).
- If a test failed on JDK 7 but passed on JDK 8, the old rule called it a "same-commit flip" and removed the label. So *every* later failure disappeared.
- A one-JDK failure is often a **real regression** (e.g. using an API that JDK 7 lacks).

**Fix:** a flip counts as flaky only when the pass is in a **different CI build** (a rerun). RTPTorrent has no build ids, so builds are rebuilt from Travis job ids, which are consecutive within a build. On the data, 90% of same-commit job gaps are ≤ 5 and 5.6% are > 1,000, so a gap of ≤ 20 means the same build. Result: RTPTorrent's flaky share drops from 11.7% to **3.9%**, close to TCP-CI's 4.4%, and okhttp's usable failures rise from 369 to 682. docs/04 carries a correction note.

### 2.4 Coverage (`research/results/pairs_coverage.csv`)

The 13 RTPTorrent projects that are **not** in TCP-CI (the 7 shared ones are reserved for TCP-CI, to avoid counting runs twice):

| | Value |
|---|---|
| commits analysed | **13,328** (0 analyzer failures) |
| (job, test) rows | **1,056,591** |
| failing rows / failing jobs (after noise rules) | 2,659 / 1,854 |
| analyses marked incomplete | 230 (226 in jOOQ: one file per commit our parser can't read; Layer 0 sends these to the full suite) |
| merge commits | e.g. okhttp 1,106 of 2,198 (compared with their first parent, they bring in a whole branch) |

**Excluded: deeplearning4j.** None of its 814 CI commits exist in the bundled repository; its history was evidently rewritten after the dataset was collected. Matching commits by message or date would be guesswork, so it isn't used. **12 projects remain.**

---

## 3. How often does static analysis reach real CI failures?

On Defects4J, static selection caught the failing tests of 854/854 bugs (docs/04). On real CI, **1,502 of 2,659 failing rows (56.5%)** are statically reachable from the change. The 1,157 misses:

| Group | Rows | Meaning |
|---|---|---|
| A build/CI file changed, or analysis incomplete | 286 | the policy's **Layer 0** runs the full suite anyway |
| No Java change at all (docs, resources) | 304 | flaky, or a dependency on a resource file that the class graph can't see |
| Only test code changed | 115 | mostly chronic network tests (see okhttp below) |
| Production Java changed, test not reachable | 452 | **96.5% of these tests had failed before** (median past failure rate 12%) |

Example: in okhttp, 4 networking test classes account for 83 of its 88 misses in the first run. They fail after edits to unrelated files.

**Why this matters:** static analysis and history miss *different* failures. Static finds failures caused by the change. History finds chronic, often environment-related failures. This is the case for combining them (RQ1), now measured on 12 projects instead of assumed.

---

## 4. Experiment E2 — baselines and the first model

Code: `research/src/testpilot_research/evaluate.py`, `experiments/e2_baselines.py`. Results: `research/results/e2_baselines_r{90,95,99}.csv`, `e2_summary_r*.json`.

### 4.1 Set-up

- **Split:** per project by `build_seq`: oldest 60% train, 20% validation, newest 20% test. The leakage check passes. Rows: 487,776 / 255,019 / 268,032. Failing rows: 2,186 / 342 / **131** (failures get rarer over time, as M4 already saw).
- **B4 model:** gradient-boosted trees (scikit-learn `HistGradientBoostingClassifier`) on 39 features: static, history, change size and change categories. **Isotonic calibration and the threshold are fitted on validation only.** The threshold is the highest one that reaches the target recall of failing tests on validation.
- **Test split is used once**, at the end. Unit of evaluation: a CI job.
- **Uncertainty:** 95% bootstrap intervals, resampling **jobs** (1,000 draws), because tests of one job share a change.

### 4.2 Results on the test split (4,247 jobs, 107 with a real failure)

| Method | Failing jobs caught (95% CI) | Failing tests caught | Tests run | **Test time run** (95% CI) |
|---|---|---|---|---|
| B1 full suite | 100% | 100% | 100% | 100% |
| B2 static | 69.2% (59.8–77.7) | 72.5% | 30.5% | 45.7% (42.5–48.9) |
| B3 history (failed in last 10 builds) | 46.7% (37.3–56.2) | 48.9% | 1.8% | 5.3% (4.7–5.9) |
| B4 ML, target 90% | 71.0% (62.3–79.8) | 68.7% | 7.1% | 28.9% (27.0–30.8) |
| B4 ML, target 95% | 74.8% (66.4–83.0) | 72.5% | 9.7% | 36.8% (34.9–38.8) |
| B4 ML, target 99% | **97.2% (93.3–100)** | 94.7% | 26.2% | 77.2% (75.8–78.5) |

How to read it:
- **B4 vs B2:** about the same failing jobs caught (71% vs 69%) for **much less test time** (29% vs 46%).
- **B3** is very cheap but misses half the failures. **B2** misses about a third, as section 3 predicts.
- **Failing tests are often slow tests.** At the 99% target the model runs 26% of the tests but 77% of the time. Saving time while staying safe is harder than "share of tests" suggests, so M6 should compare a **cost-aware** threshold.

### 4.3 Ranking good, probabilities don't carry over (RQ2)

| | Validation (where calibrated) | Test (newer builds) |
|---|---|---|
| recall of failing tests at the 95% threshold | 95.3% | **72.5%** |
| recall at the 99% threshold | 100% | 94.7% |
| Brier skill score (calibrated) | **+0.079** | **−0.030** |
| ROC-AUC | | 0.908 |
| PR-AUC (random = 0.0005) | | 0.0107 (≈ 22× random) |

- **Brier skill** compares the model with "always predict the average failure rate". Above 0 means better. On validation the calibrated probabilities are better than that constant. On newer builds they're slightly **worse**.
- So the model is good at **ordering** tests (who is most likely to fail), but its **probabilities** and any threshold tuned on the past are not reliable on the future.
- ECE is reported in the JSON but isn't meaningful here: with a 0.05% failure rate, almost every prediction falls in the lowest bin, so ECE is tiny for any model.

**This is the core motivation for the paper's contribution**, now measured rather than assumed: a fixed threshold (or a fixed 80/50 rule) tuned on the past silently loses recall when the project changes. M6 tests whether a **novelty-aware fallback** (e.g. full suite when the change touches code no test reaches, or when the model is outside what it has seen) gets the safety back at a lower cost than the 99% threshold.

### 4.4 Per project (caution: tiny samples)

The test split has between 0 and 38 failing jobs per project. Per-project numbers are in the CSVs, but **they shouldn't be used to pick winners**. For example, DSpace has 2 failing jobs, so a single job moves its rate by 50 points. The paper should report pooled results with intervals and treat per-project results as descriptive.

---

## 5. Limitations (for the paper)

- **One dataset family so far.** E2 uses 12 RTPTorrent projects (Travis CI, roughly 2013–2017). TCP-CI projects need their repositories cloned. They are the next data source, and they also enable leave-one-project-out (RQ5).
- **Commit vs first parent.** For merge commits this is the whole branch. Correct for "what changed since the last build on this branch", but coarser than per-commit analysis.
- **Class-level, Java-only static analysis.** Resource files (configs, test data) aren't in the graph (section 3, 304 rows).
- **Noise rules are heuristics** (build reconstruction from job ids, the mass-failure threshold of 50%). Their effect is measured and reported, not hidden.
- **Single model run** (fixed seed, no hyper-parameter search). It is a first baseline, not a tuned model.

---

## 6. Milestone report

**Completed**
- Analyzer batch mode (JSONL, bounded cache): 15 ms median per neighbouring commit; tests 54/54
- `CHANGES` and `PAIRS` from 13,328 real CI commits of 12 projects (1.06 M rows), with strictly-past history and noise-aware labels
- Flaky rule corrected (matrix jobs vs. rebuilds), docs/04 corrected
- Static reach of real CI failures measured and explained (56.5%; misses analysed by group)
- E2: baselines B1–B3 and the first calibrated model B4 at three recall targets, with bootstrap intervals, ranking and calibration metrics

**Tests:** analyzer 54/54, research 47/47 (ruff clean). Backend, ML service and frontend are unchanged since M4.

**Key results**
1. Static reach on real CI: 56.5% (Defects4J: 100%). Misses are mostly chronic failures that history sees.
2. B4 catches as many failing jobs as static selection for ~37% less test time (29% vs 46%).
3. Ranking is good (ROC-AUC 0.91, PR-AUC 22× random), but **calibration and recall targets don't transfer forward in time**. This is the motivation for M6.

**Known issues / not done**
- TCP-CI projects not yet in `PAIRS` (needs repository clones); RQ5 (cross-project) waits for that.
- deeplearning4j excluded (rewritten history).
- B5 (fixed 80/50 thresholds) and P (novelty-aware fallback) not yet implemented; they belong to M6 by plan.
- The ML service doesn't serve the model yet (M7).

**Overall progress:** ~45% (M1–M5).

**Next milestone — M6: The selection policy (the paper's core).**
1. Implement B5 (fixed 80/50) and P (Layer 0 rules + mandatory tests + calibrated risk + novelty-aware fallback) as policies over `PAIRS`.
2. Compare B1–B5 and P on detection, time and **how often each silently misses** a failing job; add a cost-aware threshold.
3. Add TCP-CI projects (clone repositories, same pipeline) and run leave-one-project-out (RQ5) and cold start (RQ4).
4. Check that P's safety holds across projects and time, not only on average.

**Still open (affects M6–M8 scope):** team size, deadline, compute (a machine or cloud credits for running real test suites and mutation testing), and the paper venue/format.
