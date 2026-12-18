# Milestone 6: The selection policy, and what the data says about it

**Goal:** build the layered selection policy P (Layers 0–3, docs/01 section 2.4) and the original 80/50 rule (B5). Then test them against the other baselines on real CI failures the models never saw. This milestone answers **RQ3** (does the fallback make selection safer?) and **RQ4** (new code).

**Short version, in plain words**

1. **The fixed 80/50 table (B5) almost always ends up running the full suite.** Real failure probabilities are tiny (about 1 in 2,000 tests fails), so no test ever reaches "50% confident". Depending on the score used, B5 runs the full suite in 85–99.6% of jobs and saves only 0–5% of test time.
2. **The layered policy P does what it was designed to do, but at a high price.** It stays closer to its target than the plain model (93.0% vs 88.8% of failing jobs caught, target 95%). To do that it runs the full suite in 58% of jobs and uses 70% of test time.
3. **At the same test time, P is *not* better than a plain model**, so hypothesis H3 is **not supported** on this data. The best trade-off comes from something much simpler: run tests in order of *failure chance ÷ expected duration* ("cost-aware") and pick a stricter target. That simple policy catches 94.5% of failing jobs using 47% of test time. P catches 93.0% using 70%.
4. **New code is not where the model fails** (H4 not supported). On changes that add classes or methods, the cost-aware model already catches 95.7% of failing jobs at the 95% target. Most misses happen on changes with no new or untested code: chronic or environment-related failures (see docs/05 section 3).

These results change what the paper can honestly claim. **Section 6 asks you to choose how to go on.**

---

## 1. What was built

`research/src/testpilot_research/policy.py` (16 unit tests with hand-worked answers, `tests/test_policy.py`):

| Layer | Rule in the code | Example |
|---|---|---|
| **0: hard rules → FULL** | a build file (`pom.xml`, Gradle files, wrappers) or CI config (`.travis.yml`, …) changed; the analysis was incomplete; the project has fewer than 20 earlier builds | a version bump in `pom.xml` → full suite |
| **1: mandatory** | changed test classes (distance 0) and tests that directly use a changed class (distance 1) | `LoanService` changed → `LoanServiceTest` always runs |
| **2: risk budget** | add tests in order of calibrated failure probability *p* (or *p* ÷ estimated duration, "cost-aware") until the summed *p* of the tests still skipped is ≤ α | p = 0.30, 0.04, 0.01, 0.005 and α = 0.05 → run the first two (what is left sums to 0.015) |
| **3: novelty** | `untested_share` = changed production classes that no test reaches ÷ changed production classes. ≥ a threshold → FULL. New class/method, changed signature, resource file, or any untested class → EXPANDED (also run every statically reachable test). Selection would take > 70% of estimated suite time → FULL | a change adding `CryptoTaxCalculator` that no test reaches → FULL |

**What the policy may look at.** Only things known *before* the tests run: the change analysis, history from earlier builds, the model's probability and the **estimated** duration (mean of earlier runs, checked by a unit test). Real durations and outcomes are used only to score the result.

**α is tuned, not guessed.** For each target (catch 90%, 95% or 99% of failing jobs), α and the novelty threshold (from a fixed set: off, 1.0, 0.5) are the cheapest settings that reach the target on **validation** jobs. We compute the whole α curve and don't assume it is monotone.

### 1.1 How we read the 80/50 table (B5)

The original table:

| Confidence | Action |
|---|---|
| ≥ 80% | select the test |
| 50–80% | expand the selection |
| < 50% | run the full suite |

It applies one number at two levels: per test ("select") and per change ("full suite"). We use the most direct reading that gives each band a job to do:

- a change's confidence = its **highest** test score;
- below 0.5 → FULL;
- otherwise tests ≥ 0.8 are selected; if any test lies in [0.5, 0.8), the job is EXPANDED: those tests, plus dependency-related (statically reachable) and risk-related (failed in the last 10 builds) tests.

"Confidence" is taken from two kinds of score:

- **B5-calibrated:** the calibrated probability. This is what "80%" *should* mean.
- **B5-balanced:** the raw score of a model trained with balanced class weights. This is what a typical first implementation would show as "confidence", because there 0.5 is the decision boundary.

---

## 2. Experiment E3

Code: `research/src/testpilot_research/experiments/e3_policies.py`. Results: `research/results/e3_*.csv` and `e3_summary.json`.

- **Data:** PAIRS from the 12 RTPTorrent projects (docs/05).
- **Two rolling-origin time windows per project, so there are 3× more failing jobs than in M5:**

| Window | Train | Validation | Test | Test jobs | Failing test jobs |
|---|---|---|---|---|---|
| A | oldest 40% | 40–60% | 60–80% | 4,540 | 223 |
| B | oldest 60% | 60–80% | newest 20% (same as E2) | 4,247 | 107 |
| **pooled** | | | | **8,787** | **330** |

  The test windows don't overlap, and both always come after their training data (unit test `tests/test_e3.py`).
- **Per window:** fit the model on train, calibrate it and tune every knob on validation, then evaluate **once** on test.
- **Metrics:**
  - *failing jobs caught*: a job with a real failure counts as caught if at least one failing test was run, so the developer gets a red build;
  - *test time*: share of the real test time that was run.

  95% intervals come from bootstrap over jobs. Paired comparisons use the same resampled jobs for both methods.

---

## 3. Results

### 3.1 All methods (pooled, 330 failing jobs)

| Method | Target | Failing jobs caught (95% CI) | Test time | Jobs run in full |
|---|---|---|---|---|
| B1 full suite | | 100% | 100% | 100% |
| B2 static | | 57.9% (52.0–63.3) | 47.5% | |
| B3 history | | 66.4% (61.3–71.4) | **5.7%** | |
| B5 80/50, calibrated score | | 100% | 99.9% | 99.6% |
| B5 80/50, balanced score | | 97.9% (96.2–99.2) | 94.8% | 85.2% |
| B4 ML (rank by *p*) | 0.90 | 80.0% (75.6–84.1) | 22.9% | |
| | 0.95 | 88.8% (85.4–92.1) | 43.5% | |
| | 0.99 | 98.8% (97.4–100) | 82.9% | |
| **B4 cost-aware** (rank by *p* ÷ duration) | 0.90 | 73.3% (68.4–78.2) | **9.5%** | |
| | 0.95 | 87.3% (83.5–90.9) | **17.3%** | |
| | 0.99 | 94.5% (91.9–96.9) | **47.2%** | |
| **P** (Layers 0–3) | 0.90 | 85.2% (81.1–88.9) | 59.8% | 47.3% |
| | 0.95 | 93.0% (90.2–95.4) | 70.3% | 57.9% |
| | 0.99 | 96.7% (94.6–98.4) | 86.2% | 71.2% |
| P cost-aware | 0.90 | 87.3% (83.5–90.6) | 57.4% | 44.9% |
| | 0.95 | 92.1% (89.1–94.8) | 60.6% | 46.2% |
| | 0.99 | 96.4% (94.3–98.2) | 78.6% | 58.9% |
| P without Layer 3 | 0.95 | 90.6% (87.2–93.6) | 60.7% | 16.9% |
| P without Layer 0 | 0.95 | 92.4% (89.4–95.2) | 69.3% | 51.3% |

How to read it, with examples:

- **B3** is the cheapest useful signal: rerunning only recently failing tests catches two-thirds of failing jobs with 6% of the time. Chronic failures are common in CI.
- **B2 static** costs nearly half the time and still misses 42% of failing jobs. Static reach alone is a poor guide on real CI (docs/05).
- **Cost-aware ranking changes everything.** At the 95% target it catches about as many failing jobs as B4 (87.3% vs 88.8%) using **17% instead of 44%** of the time. The reason: many failing tests are cheap, and a few slow tests take most of the suite time. Run the cheap risky tests first and you get most of the red builds at a fraction of the cost.

### 3.2 RQ3: is P safer at the *same* test time? (H3)

To compare at equal cost, each knob was also swept directly on the test windows (`e3_curves.csv`, `e3_matched_time.csv`). This is **descriptive** only: it shows each method's best possible trade-off, not a result you'd get in practice.

| Test time allowed | B4 (rank by *p*) | **B4 cost-aware** | P | P cost-aware |
|---|---|---|---|---|
| 47.5% (B2's time) | 87.3% | **95.5%** | | |
| 60.6% | 88.5% | **96.1%** | 87.9% | 92.7% |
| 70.3% | 93.0% | **96.1%** | 92.4% | 95.5% |
| 86.2% | 98.8% | 98.2% | 96.7% | 96.7% |

**At every matched time, P is not better than the plain model.** The cost-aware model with no layers is best everywhere except at the very top. **H3 is not supported.**

The tuned policies, as you'd actually run them, tell the same story. **B4 cost-aware at the 99% target (94.5% caught, 47.2% time) is at least as safe as P at the 95% target (93.0%, 70.3%)**, while using 23 percentage points less time. Picking a stricter target for a cheap ranking beats adding fallback layers.

### 3.3 What the layers *do* buy: staying near the target when things change

Thresholds tuned on validation don't transfer forward in time (docs/05 section 4.3). Here is how far each method lands from its target on test:

| Target | B4 | B4 cost-aware | P | P cost-aware |
|---|---|---|---|---|
| 0.90 | 0.800 (−10.0) | 0.733 (−16.7) | 0.852 (−4.9) | 0.873 (−2.7) |
| 0.95 | 0.888 (−6.2) | 0.873 (−7.7) | 0.930 (−2.0) | 0.921 (−2.9) |
| 0.99 | 0.988 (−0.2) | 0.945 (−4.5) | 0.967 (−2.3) | 0.964 (−2.6) |

The paired bootstrap of P minus B4 (same jobs, `e3_paired.csv`):

- **0.90:** +5.2 points caught (CI +0.3 to +9.9) for +37.0 points of time.
- **0.95:** +4.2 points caught (CI +1.1 to +7.9) for +26.8 points of time.
- **0.99:** −2.1 points caught (CI −4.1 to −0.3) for +3.3 points of time.

So P is **closer to its promise** at 90% and 95%. The effect is driven by window B, where conditions changed most: at the 95% target, B4 caught 79.4% there and P caught 92.5%. In window A both caught 93.3%. P gets this safety because its FULL decisions don't depend on the probabilities. **But it is bought with time, and section 3.2 shows the same safety is cheaper to get another way.**

**Why P costs so much** (P at 0.95, `e3_decisions.csv`):

| Decision | Share of jobs | Reason |
|---|---|---|
| FULL | 32.8% | selection would exceed 70% of estimated time |
| FULL | 16.9% | build/CI file changed (Layer 0) |
| FULL | 8.2% | novelty: every changed class is untested |
| EXPANDED | 17.3% | new or untested code |
| SELECTIVE | 24.9% | risk budget |

- **Layer 0 fires on 17% of jobs.** Multi-module Maven projects change every `pom.xml` at each release.
- **EXPANDED adds all statically reachable tests.** On new-code changes that is already 91% of the time (B2's cost on those jobs), so the 70% rule then turns them into FULL.

The ablations agree:

- **Without Layer 3:** 2.4 points fewer catches (CI −0.6 to +5.5, not significant) for 9.6 points less time.
- **Without Layer 0:** practically the same catch rate.

### 3.4 RQ4: new code (H4)

Failing jobs grouped by the kind of change (`e3_novelty.csv`; a job can be in the first two groups at once):

| Change group | Failing jobs | B4 @0.95 | B4 cost-aware @0.95 | P @0.95 | Time of P on these jobs |
|---|---|---|---|---|---|
| adds new code (class, method, signature) | 117 | 88.9% | **95.7%** | 99.1% | 96.0% |
| changes a class no test reaches | 52 | 92.3% | 84.6% | 98.1% | 57.8% |
| no new or untested code | 189 | 87.8% | 84.1% | 88.9% | 59.5% |

- The plain model does **not** miss more often on new code. Its misses are spread evenly (B4), or are even lower on new code (B4 cost-aware). New code tends to sit close to tests that use it, so static and history signals already see it. **H4 is not supported.**
- P's novelty layer does remove almost all new-code misses, but only by running about the full suite on those changes (96% of their time). That is not the "small cost" H4 expected.
- The largest group of misses has **no new or untested code**. These are the chronic, flaky or environment-related failures from docs/05 section 3, which no code-based fallback can foresee.

### 3.5 The 80/50 rule (B5)

| Score read as "confidence" | Jobs run in full | Time saved | Failing jobs caught |
|---|---|---|---|
| calibrated probability | 99.6% | 0.1% | 100% |
| raw score of a balanced model | 85.2% | 5.2% | 97.9% |

Even the balanced model, whose scores are inflated so that 0.5 is the decision boundary, rarely gives any test a score of 0.5 or more. With calibrated probabilities, "80%" would mean 4 out of 5 such tests really fail. In CI that almost never happens (base rate about 0.05%). **A fixed threshold on a failure probability is the wrong tool for such rare events.** This confirms docs/01 section 2.3 (Issues 2–4) with data. The bands can still work as a *display* of a derived risk, as agreed in Decision 2.

---

## 4. Threats to validity

- **One dataset family.** These are 12 RTPTorrent projects, built on Travis CI around 2013–2017. **TCP-CI has not been touched yet, so it can serve as a clean, held-out confirmation set** (section 6).
- **The test-swept curves (section 3.2) are optimistic for every method in the same way.** The conclusion (P is not above the frontier of a plain cost-aware ranking) is a comparison of frontiers, so it doesn't depend on that optimism. The tuned results in 3.1 and 3.3 are the realistic numbers.
- **Design choices in P were fixed before E3** (docs/01): distance ≤ 1 as mandatory, the 70% rule, EXPANDED = all static tests. Other choices might do better. Tuning them *on these results* and reporting the best one would overfit, so any redesign must be confirmed on new data.
- **The "caught" metric counts a job as safe if any failing test runs.** That matches "the developer sees a red build". Per-test recall is in the CSVs.
- **Single model and seed.** The model comparison (M5 plan: 8 models) is still to do. The main contrast here (cost-aware ranking vs. layers) is about the policy, not the model.
- **Time is the sum of test-class durations.** Real CI also has fixed costs (checkout, build) that selection can't save, so the real saving per job is smaller than the share shown.

---

## 5. Milestone report

**Completed**
- Policy module: Layers 0–3 of P, cost-aware variant, the 80/50 baseline, job-level tuning on validation (16 unit tests).
- Experiment E3 on 2 rolling-origin windows (8,787 test jobs, 330 failing), with intervals, paired bootstrap, ablations, novelty groups, decision reasons and trade-off curves.
- A new baseline that turned out to matter: **cost-aware ML ranking**.

**Tests:** research 65/65 (ruff clean); analyzer 54/54 (unchanged).

**Key results**
1. 80/50 → the full suite in 85–99.6% of jobs.
2. P stays closer to its target under drift, but at the same time cost it is not safer (H3 not supported).
3. Cost-aware ranking plus a strict target gives the best trade-off (94.5% caught with 47% of the time).
4. New code is not the weak spot (H4 not supported). Chronic and environment failures are.

**Known issues / not done**
- Policy not yet evaluated on Defects4J faults (Part B) or on TCP-CI. Part C (mutation) isn't built.
- No cross-project (RQ5) results yet.
- No figure yet for the trade-off curve (data is in `e3_curves.csv`; the figure is planned for the paper milestone).

**Overall progress: ~55%.** The roadmap planned 64% at the end of M6. RQ5, the model comparison and Part B/C evaluation are behind, because M5–M6 went into fixing the data (the flaky-rule bug) and understanding the results.

---

## 6. Decision needed: what the paper claims

The agreed main claim (docs/01, Decision 5) was:

> "a calibrated, novelty-aware fallback makes predictive selection safer at matched savings"

On this data that claim is **not supported**, so per the working rules the scope does not change without your agreement. Options:

| Option | What the paper says | Work needed | Risk |
|---|---|---|---|
| **A. Honest evaluation (recommended)** | "Safety mechanisms in predictive test selection: what actually helps." Findings: fixed 80/50 rules collapse to the full suite; targets tuned on the past are missed after drift; fallback layers buy target adherence at high cost; a cost-aware ranking with a stricter target dominates; misses come from chronic failures, not new code. **Confirm all of it on TCP-CI as a held-out dataset, with the configuration frozen before looking.** | TCP-CI repositories + PAIRS; LOPO (RQ5); figure; model comparison | Negative results are harder to publish at top venues, but well suited to workshops and student tracks. Fully honest. |
| B. Re-centre on adherence under drift | Main method: re-calibrate the threshold on the most recent builds before each window (a rolling or conformal update), with cost-aware ranking. Fallback becomes an ablation. | New method + evaluation on RTPTorrent, confirmation on TCP-CI | A new idea not yet tested; it may also fail. |
| C. Redesign the fallback | Cheaper responses (e.g. expand only to distance-2 tests; no 70% rule), then re-test. | Small code change, but must be confirmed on TCP-CI | High risk of tuning to these results. |

**My recommendation: A, with B as one extra, clearly separated experiment.** A is fully supported by data we have. B directly targets the weakness E3 found (targets drift), and TCP-CI keeps the final test honest for both.

**Next milestone (M7), whichever option:**
1. Clone the TCP-CI project repositories and build their PAIRS with the same pipeline (the held-out set).
2. Freeze the policy configurations and run E3 on TCP-CI.
3. Run leave-one-project-out (RQ5).
4. Then, as planned, the GitHub integration (pull model, reusable Action), using the cost-aware policy as the default.
