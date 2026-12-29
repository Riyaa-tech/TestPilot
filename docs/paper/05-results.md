# 5. Results (DRAFT 2, for review)

> **Status:** second draft of the paper's results section (2026-12-28). Draft 2 adds RQ1 and RQ2 from the development set and follows the agreed structure 5.1–5.6.
> **Experimental scope frozen (2026-12-29).** No further experiments will be added to fill gaps in this section. Remaining work is figures, wording and review. Gaps are reported as gaps (RQ1, live trial). It is not final text: wording, figures and section numbers are still open (see "Open points for review" at the end).
> **Sources:** every number comes from a committed result file named next to it. No number was computed for this draft alone.
> **Kinds of evidence:** this section keeps four kinds apart and labels each result:
> - **Development set (exploratory)**: RTPTorrent, the data we used to design the method (RQ1, RQ2). These results *generated* the claims tested later; they are not independent confirmation.
> - **Confirmatory**: pre-registered in docs/07 before the held-out data was touched (M7, TCP-CI).
> - **Exploratory**: pre-registered in docs/16 (E7), but run on test windows we had already seen, or as a stress test.
> - **Descriptive**: measured without a pass/fail rule fixed in advance (E1, post-hoc diagnostics).
>
> **Traceability:** every development-set number in 5.2–5.3 was re-checked against its result file, and the static-reach breakdown was recomputed from the processed data by `research/audit/dev_trace.py` (0 problems). The docs/06 tables were already checked number by number in the research audit (docs/14).
>
> The live CI trial (commons-csv) is **not** reported here: its data repair (M12) isn't closed yet, and it will be a separate section.

---

## 5.0 Overview

| § | Question | Evidence | Short answer |
|---|---|---|---|
| 5.1 | Does the static layer select the tests that reveal real faults? | E1, Defects4J, descriptive | Yes for all 854 bugs, but at a median of 95% of test classes, so it saves almost nothing |
| 5.2 | RQ1: what do static, history and combined signals each contribute? | E2/E3, RTPTorrent, **development set** | **Partially answered; no controlled feature-group ablation was conducted.** Static and history rules catch *different* failures, and the combined model beats either rule, but the contribution of each feature group inside the model is unknown |
| 5.3 | RQ2: how does calibration affect risk estimates and selection? | E2/E3, RTPTorrent, **development set** | **Answered on the development set, with limitations:** calibration helps probabilities but they stay unreliable for rare failures; ranking is good; thresholds drifted on dev (not confirmed held-out, C2); the 80/50 rule collapsed to the full suite |
| 5.4 | RQ3–RQ5: do the claims from the development set hold on held-out data? | M7 C1–C10, TCP-CI, **confirmatory** | 6 of 10 confirmed. The safety layers don't help (C4); the drift seen on dev was small on held-out data (C2, C3 not confirmed); ranking transfers, thresholds don't (C9, C10) |
| 5.5 | Is P safe on unseen projects, and what does it do with no history? | E7a, E7b, **exploratory** | P is **not shown** safe on unseen projects (H1, H2 not supported); with no history it always runs the full suite (H5 degenerate, H6 not supported) |

**The main message, in one sentence:** in our data, safety layers on top of a calibrated failure ranking did not pay for themselves. That held on seen projects (confirmatory) and on unseen ones (exploratory). Without history the policy falls back to running everything.

---

## 5.1 E1: Defects4J static-selection evaluation (descriptive)

**Set-up.** For each of the 854 active Defects4J bugs we re-introduced the bug into the fixed program and ran the analyzer on the change. Ground truth comes from Defects4J itself (its trigger tests really fail), not from our analyzer. A bug is **fully covered** if every trigger test class is selected, and **detected** if at least one is.

**Results** (`research/results/e1_d4j_static.csv`; re-run with the current analyzer in `research/results/e7/e1_rerun/`):

| Metric | Result |
|---|---|
| Bugs fully covered | **854 / 854 (100%)**, exact 95% CI [99.6, 100] |
| Bugs detected | 854 / 854 (100%) |
| Bugs where every dynamically relevant class (Defects4J `relevant_tests`) was selected | 851 / 854 (99.6%) |
| Share of test classes selected, per bug | **median 95.0%**, mean 81.9% |
| Share that is dynamically relevant, per bug | median 35.9% |
| Per project, median selected share | from 5.4% (Lang) to 100% (Jackson, JxPath) |

**Re-run with the current analyzer.** The jar is byte-identical to the one that built the training data. Every number above is unchanged except one: 7 Math bugs select one test class fewer, and the overall mean moves from 81.89% to 81.88%. The cause: a documentation example file in a resources folder is no longer read as code (Deviation 1, docs/07).

**What this means.** Example: for a typical Closure bug, the analyzer selects about 205 of 216 test classes, while only one or two of them fail. Static selection is **safe but nearly as costly as the full suite**. Closing that gap was the job of the risk model.

**SUBTYPE edges (ablation, 166 bugs, fixed sample).** Removing "implementation of" edges cut the median share from 90.8% to 81.0%, and missed 3 bugs (all JxPath, reachable only through an abstract class). The safety difference is **suggestive, not significant** (exact McNemar p = 0.25, 3 vs 0 discordant bugs). The cost effect is very uneven: median per-bug difference 0.6 points, mean 17.3.

**Caveats.**
- E1 also served as the analyzer's test bench. Parser bugs found during E1 (for example, class names starting with `$` in Gson) were fixed, so E1 isn't a fully independent evaluation (audit F5).
- Trigger tests are often written together with the fix.
- Defects4J changes are minimised (median 6 lines). Real commits are bigger, so real selected shares are likely higher, not lower.

---

## 5.2 RQ1: what do static, history and combined signals contribute? (development set, exploratory)

> **Development set.** RTPTorrent was used to design the method. The numbers here shaped the claims that M7 later tested on held-out data. They are reported as **exploratory** and are **not** independent evidence for any claim.

**Data and set-up.**
- PAIRS from 12 RTPTorrent projects not in TCP-CI: 13,328 commits analysed (0 failures), 1,056,591 (job, test) rows, 2,659 failing rows (`pairs_coverage.csv`). deeplearning4j was excluded: none of its CI commits exist in the published repository.
- E3 uses two rolling-origin windows per project: **8,787 test jobs, 330 failing** (A: 223, B: 107). E2 is window B alone (4,247 jobs, 107 failing).
- The model (B4) is gradient-boosted trees on 39 features: static distance and path type, test history, change size, change categories. It is isotonic-calibrated on validation only.

**What RQ1 asked, and what was actually measured.** docs/01 planned to compare *models* trained on static, history, change and combined feature sets. **That per-group comparison was never run.** What exists is:
1. how often each signal *reaches* a real failure;
2. simple single-signal *rules* (B2: run statically reachable tests; B3: run tests that failed in the last 10 builds) against the combined model.

The second comparison mixes two things: which features are used, and whether a model learns from them. So it does **not** tell us how much each feature group adds inside the model.

**RQ1 status: partially answered. No controlled feature-group ablation was conducted.** We deliberately did not run one after the fact on the development set: that data already shaped the method, so a new experiment on it would be post-hoc and could make the results look stronger than they are. A proper ablation needs a separately held-out dataset and a pre-registered protocol (future work, 5.6.4).

**Static and history reach different failures** (docs/05 §3, recomputed by `dev_trace.py`):
- Only **1,502 of 2,659 failing rows (56.5%)** were statically reachable from the change.
- The 1,157 unreached ones:

| Why static analysis didn't reach the failing test | Rows |
|---|---|
| A build/CI file changed, or analysis incomplete (Layer 0 would run everything anyway) | 286 |
| No Java change at all (docs, resources) | 304 |
| Only test code changed | 115 |
| Production Java changed, but the failing test isn't reachable | 452, of which **96.5% had failed before** (median past failure rate 12%) |

Example: in okhttp, 4 networking test classes cause most of the unreached failures. They fail after edits to unrelated files. Static analysis finds failures *caused by the change*; history finds *chronic*, often environment-related failures.

**Rules vs combined model** (E3 pooled, `e3_policies.csv`; 95% job-bootstrap intervals):

| Method | Failing jobs caught | Test time |
|---|---|---|
| B2 static rule | 57.9% (52.0–63.3) | 47.5% |
| B3 history rule | 66.4% (61.3–71.4) | **5.7%** |
| B4 combined model, rank by *p*, target 0.95 | 88.8% (85.4–92.1) | 43.5% |
| B4 combined model, cost-aware (*p* ÷ duration), target 0.95 | 87.3% (83.5–90.9) | **17.3%** |

**Reading.**
- Each single signal misses a large share: static about 42%, history about 34%.
- The combined model catches more than either rule. At target 0.95, cost-aware ranking does it with about a third of static's time.
- But the cost-aware gain comes mostly from *how tests are ordered* (cheap risky tests first), not from a feature group. So we can't credit it to static or history features.
- The original RQ1 hypothesis, that the gain is largest for changes with little history, was **not tested**.

**On held-out data (descriptive only, not pre-registered):** TCP-CI shows the same pattern (B2 32.6% catch at 28.2% time; B3 72.0% at 4.1%; 733 failing jobs, `e3_policies_tcpci.csv`). In E7a (unseen projects, window B, 335 failing jobs), the union of both rules (B2+B3) caught 86.9% vs 38.5% (B2) and 72.8% (B3), so the two signals overlap only partly. The union was never run on the development set. This is consistency, not a test of RQ1.

---

## 5.3 RQ2: calibration, risk estimates and selection (development set, exploratory)

> **Development set**, as in 5.2. Two of the findings here (threshold drift and the 80/50 collapse) became claims C2 and C1. On held-out data C2 was **not confirmed** and C1 only partly held (5.4). The development-set findings must be read with that in mind.

**Ranking vs probabilities** (E2, window B, `e2_summary_r95.json`):

| | Validation (where calibrated) | Test (newer builds) |
|---|---|---|
| ROC-AUC | | 0.908 |
| PR-AUC (random = 0.0005) | | 0.0107 (about 22× random) |
| Brier skill score, raw model | | −0.158 |
| Brier skill score, after isotonic calibration | **+0.079** | **−0.030** |
| Recall of failing tests at the 0.95 threshold | 95.3% | **72.5%** |

- **Brier skill** compares the model with "always predict the average failure rate". Above 0 means better than that constant.
- Calibration improves the probabilities on newer builds (−0.158 → −0.030), but they still end up slightly worse than the constant.
- The model **orders** tests well, but its probabilities, and thresholds tuned on them, carried over poorly to newer builds in this window.
- ECE is reported in the files but isn't informative: with a failure rate of about 0.05%, almost all predictions fall into the lowest bin, so ECE is tiny for any model.

**Effect on selection: thresholds tuned on the past** (E3, target 0.95, catch of failing jobs):

| | Window A | Window B | Pooled |
|---|---|---|---|
| B4 (rank by *p*) | 93.3% | **79.4%** | 88.8% |
| B4 cost-aware | 87.0% | 87.9% | 87.3% |

On the development set, B4 missed its target clearly in window B, where conditions changed most. Note: E2 reports 74.8% for the same window. E2 tunes the threshold on recall of failing *tests*, E3 on failing *jobs* caught, so the two aren't the same measurement.

**Effect on selection: fixed probability bands (the 80/50 rule, B5)** (`e3_policies.csv`):

| Score read as "confidence" | Jobs run in full | Test time | Failing jobs caught |
|---|---|---|---|
| Calibrated probability | 99.6% | 99.9% | 100% |
| Raw score of a class-balanced model | 85.2% | 94.8% | 97.9% |

With calibrated probabilities, "80% likely to fail" would mean 4 in 5 such tests really fail. With a base rate around 0.05%, almost no test gets near that, so the rule runs nearly everything. A fixed threshold on a failure probability is the wrong tool for such rare events. Risk has to be turned into a **budget** (as P and the cost-aware ranking do), not compared with fixed bands.

**RQ2 status: answered on the development set, with limitations.** The findings come from one model family (gradient-boosted trees with isotonic calibration), one dataset and two windows. The drift part did not hold on held-out data (C2).

**What RQ2 does not cover.** Calibration across projects (part of the original RQ2) was not studied on the development set. On held-out data, E5 reports per-project Brier skill for seen and held-out models (`e5_cross_project.csv`), but no claim was pre-registered on it, so it isn't used here.

---

## 5.4 M7: confirmatory evaluation on held-out TCP-CI (RQ3–RQ5)

**Set-up.** TCP-CI, 25 Java projects, two rolling-origin test windows: **6,944 test jobs, 733 failing**. Ten claims (C1–C10), each with a pass/fail rule, were derived from the RTPTorrent dev set and pre-registered (docs/07) before any TCP-CI result existed. Verdicts were produced by a scorer committed before the run, and recomputed independently in the research audit (docs/14). "Catch" is the share of failing jobs in which at least one failing test was selected. "Time" is the share of the full suite's run time.

**Scorecard** (`research/results/claims_tcpci.csv`): **6 of 10 confirmed** (C4, C6, C7, C8, C9, C10); not confirmed: C1, C2, C3, C5. We had expected 10 of 10.

| Claim | Result | Verdict |
|---|---|---|
| C2: thresholds tuned on the past miss their target later | plain calibrated ranking (B4) caught 89.6% at target 0.90 and **95.2% at 0.95** | Not confirmed |
| C3: P stays closer to its target than B4 | P caught **less**: 88.1% vs 89.6% at 0.90; 93.7% vs 95.2% at 0.95 (P−B4 time +0.3 points, CI [−0.9, +1.6]) | Not confirmed |
| **C4: the layers don't improve the trade-off** | at P@0.95's time (60.4%), cost-aware ranking catches **98.1%**, P's curve 92.8% | **Confirmed** |
| C5: a stricter cheap target is as safe and cheaper | B4-cost@0.99: 99.1% catch but 82.9% time (P@0.95: 93.7% / 60.4%) | Not confirmed |
| C6: new code is not the weak spot | 91.8% (182 jobs) vs 95.4% (543); gap 3.6 points < 5 | Confirmed |
| C7, C8: online recalibration (method B) doesn't help | B: 92.7% / 62.0% vs fixed + 20% random full runs 95.6% / 43.6%; oracle B 93.2% < 95% | Confirmed |
| C1: the 80/50 table collapses to the full suite | calibrated: FULL in 97.3% of jobs; balanced: only 41.4% | Not confirmed |

**Reading.** The four failures all go **in the direction of the simpler method**. On held-out data the plain calibrated ranking kept its target (C2 failed), so there was little drift for the layers to fix. The layers still cost time (C4). The time goes mostly into rule-triggered full runs: at target 0.95, 20.7% of jobs ran FULL because a build file changed, and 28.0% because selection would exceed 70% of the time. Removing Layer 0 or Layer 3 changed catch by at most 1 point.

![Figure 1](figures/fig1_tradeoff_tcpci.png)

**Figure 1. Catch vs test time on held-out TCP-CI (M7; 733 failing jobs, windows A and B pooled).** Lines are sweeps of each method's knob over the test windows, so they show the best possible trade-off (descriptive, not tuned). Dots are the operating points tuned on validation at target 0.95 (confirmatory). Grey squares are the single-signal rules. P cannot go below about 36% of the time, because its rule-triggered full runs (build files, the 70% rule) happen at any risk budget. Source: `e3_curves_tcpci.csv`, `e3_matched_time_tcpci.csv`.

**Wording note for C4 (audit F2).** P@0.95's own point (93.7%) uses α tuned per window, so it lies slightly off P's single-α curve (92.8%). The verdict holds either way: 98.1% is far above both.

**Why the last few percent are expensive (E6, descriptive, Figure 2).** For each failing job: the share of tests ranked at or above its best failing test. Most failing jobs need a tiny share (median 1.4% by *p*, 3.9% cost-aware), but some need almost everything (2.6% and 19.2% of jobs need more than half the suite). No threshold catches those cheaply.

![Figure 2](figures/fig2_ceiling_tcpci.png)

**Figure 2. How much of the suite must run to catch each failing job (TCP-CI, 733 failing jobs; cumulative, log scale; descriptive).** Source: `e6_ceiling_tcpci.csv`.

**Exploratory, same runs:** cost-aware ranking at target 0.95 caught 94.4% with **29.6%** of the time, the best tuned point in the table.

### 5.4.1 Unseen projects (RQ5: C9 and C10; E5, cost-aware ranking only)

- **Ranking transfers (C9, confirmed narrowly):** pooled PR-AUC 0.272 when the project was seen vs 0.239 when held out; the seen model ranked better on only 10 of 19 projects, the smallest margin that passes.
- **The threshold does not (C10, confirmed):** both reach 93.7% catch, but the held-out model needs **47.1%** of the time instead of 22.4%.

E5 evaluated cost-aware ranking, **not** P. That was the gap E7a was designed to fill.

---

## 5.5 E7: unseen-project and cold-start evaluation (exploratory)

### 5.5.1 P on unseen projects (E7a)

**Set-up** (docs/16, frozen at 5f39a69 before any E7 result).
- 21 TCP-CI projects with at least one failing job in the window-B test period: 3,469 test jobs, **335 failing**.
- For each project, P's model was retrained from scratch without any of that project's rows. α was tuned on the other projects' validation data.
- Unit of resampling: the project (cluster bootstrap, 2,000 draws).
- The test windows had been seen in M7, so this is exploratory, not confirmatory.

**Primary results** (`research/results/e7/e7a/`):

| Method (target 0.95) | Catch [95% cluster CI] | Time [95% CI] |
|---|---|---|
| Full suite | 1.000 | 1.000 |
| Static (B2) | 0.385 [0.264, 0.508] | 0.327 [0.218, 0.401] |
| History (B3) | 0.728 [0.584, 0.826] | 0.062 [0.026, 0.117] |
| Static + history | 0.869 [0.761, 0.934] | 0.370 [0.265, 0.446] |
| Cost-aware ranking, held out | 0.928 [0.875, 0.965] | **0.365** [0.240, 0.539] |
| **P, held out (P-LOPO)** | **0.931** [0.861, 0.977] | **0.754** [0.629, 0.874] |
| P, frozen model that saw the project (P-seen) | 0.940 [0.875, 0.985] | 0.725 [0.582, 0.887] |

| Hypothesis | Rule (fixed in advance) | Result | Verdict |
|---|---|---|---|
| H1 | pooled catch ≥ 0.93 **and** CI low ≥ 0.90 | 0.931, CI low 0.861 | **Not supported** |
| H2 | every project with ≥ 10 failing jobs has catch ≥ 0.80 | 10 of 12 pass; apache/sling 0.526 [0.29, 0.76], SonarSource/sonarqube 0.500 [0.19, 0.81] | **Not supported** |
| H3 (descriptive) | P-LOPO − P-seen | catch −0.009 [−0.024, +0.003]; time +0.029 [−0.101, +0.155] | about the same |
| H4 (descriptive) | P-LOPO − cost-aware, held out | catch +0.003 [−0.028, +0.034]; time **+0.389** [+0.281, +0.487]; 17 vs 16 discordant failing jobs | same catch, much more time |

![Figure 3](figures/fig3_e7a_per_project.png)

**Figure 3. E7a, P per unseen project at target 0.95 (exploratory).** Blue: model retrained without the project (P-LOPO), with exact 95% interval. Orange: the frozen model that saw the project's earlier builds (P-seen). Number of failing jobs in brackets; \* = fewer than 10 failing jobs, not judged alone under H2. Sling and sonarqube fall below the 0.80 floor seen or unseen. Source: `e7a_per_project.csv`.

**Reading.**
- P's pooled catch lands just above 0.93, but the interval reaches down to 0.86. **P is not shown to be safe on unseen projects.**
- On sling and sonarqube, P-seen is just as low (0.579 and 0.500). So their misses are not caused by being unseen: P misses failures on these two projects either way.
- Of P-LOPO's decisions, 60% were FULL, 15% EXPANDED and 25% SELECTIVE. Most of its safety comes from running everything, which explains the time.
- H4 repeats C4 on unseen projects: same catch as plain cost-aware ranking at about 39 more points of test time.

**Consistency check.** P-seen re-uses the frozen M7 model on the same rows. It reproduces M7's fold-B P results exactly: 335 failing jobs; catch 0.9194 / 0.9403 / 0.9761 at the three targets (independent audit, `research/audit/e7_check.py`).

**Not directly comparable with C10.** C10 pooled both windows over 25 projects and used cost-aware ranking with a different training sample. E7a uses window B only, 21 eligible projects, and α tuned on the other projects. The 47.1% (C10) and 36.5% (E7a cost-aware) times should not be compared as if from one experiment.

---

### 5.5.2 No history at all: E7a-cold and E7b (exploratory stress test)

**Why a stress test.** P's model saw almost no rows without history: in its training data, only **0.05%** of rows (3,556 of 6.9 million, 45 failing) were tests that had never run before. No TCP-CI test job had fewer than 20 earlier builds. So any result here describes behaviour far outside the training data. It is **not evidence of cold-start generalisation**.

**Two settings.**
- **E7a-cold:** the held-out TCP-CI projects again, with every history feature replaced by the "never run" encoding.
- **E7b:** all 854 Defects4J bugs, each treated as a separate project with no history. "P-cold" switches off only the minimum-history rule; every other rule stays on. Defects4J projects don't overlap with any training project.

**Results.**

| Setting | Method | Fully covered / catch | Classes or time selected | Decisions |
|---|---|---|---|---|
| E7a-cold (21 projects) | P-LOPO-cold @0.95 | catch 1.000 | time 1.000 | 100% FULL |
| E7b (854 bugs) | Full suite | 854 (100%) | median 100% | |
| | **Static (B2)** | **854 (100%)**, CI [99.6, 100] | **median 95.0%** [IQR 81.2, 99.2], mean 81.9% | |
| | P-cold | 854 (100%), CI [99.6, 100] | median 100%, mean 100% | 100% FULL ("selection too expensive") |
| | P-frozen (reference) | 854 (100%) | 100% | 100% FULL ("little history") |

Detected bugs: 854 (100%) for every method.

| Hypothesis | Rule (fixed in advance) | Result | Verdict |
|---|---|---|---|
| H5: cold-start P is safe | fully covered ≥ 0.95 and exact CI low ≥ 0.90 | 854/854, CI low 0.996 | **Supported, but degenerate**: reached only by running every test |
| H6: cold-start P is a meaningful improvement over static selection | cost: median Δshare ≤ −0.10, CI high < 0, Wilcoxon p < 0.05; **and** safety: no loss of fully covered bugs | median Δshare **+0.050** [+0.050, +0.051] (P-cold selects *more*); 0 discordant bugs | **Not supported** (cost condition fails, safety holds) |

**Reading.** H6, the improvement hypothesis, is not supported. Under the pre-registered outcome wording, this is "no meaningful improvement over static selection". H5 passes, but only shows that the safety fallbacks work, not that P selects well without history.

**Why P runs everything (post-hoc diagnostic, not pre-registered; docs/17 §4).**
- With the never-run encoding, the model gives each Defects4J test class a median failure probability of 0.030, about 30 times TCP-CI's base rate of about 0.001.
- Summed over a bug's classes, that's a median of 4.1, against a risk budget α = 0.05. So almost every class stays selected (median 99%), and the 70% rule switches to the full suite.
- In training, never-run tests really did fail more often (1.27% vs 0.095%). The model learned "no history means risky". That's a sensible lesson from CI data, but it means P has no selection power without history.

---

## 5.6 Overall findings and limitations

### 5.6.1 Summary of evidence

| Finding | Kind | Strength |
|---|---|---|
| Static impact covers every real Defects4J fault, at a median of 95% of test classes | Descriptive | Strong (854 bugs), but E1 was also the analyzer's test bench |
| Static and history signals reach different failures; the combined model beats either rule (RQ1) | **Development set** | Suggestive only: no per-feature-group model; same data that shaped the method |
| Calibration helps probabilities but they stay unreliable for rare failures; fixed bands collapse to the full suite (RQ2) | **Development set** | Suggestive only; the drift part was not confirmed on held-out data (C2) |
| Safety layers do not improve on calibrated cost-aware ranking (C4) | Confirmatory | Strong (733 failing jobs, held-out) |
| Drift that would need the layers was small on held-out data (C2, C3 not confirmed) | Confirmatory | Moderate (two windows) |
| New code is not a special blind spot (C6) | Confirmatory | Moderate (3.6-point gap, 5-point margin) |
| Online recalibration doesn't help (C7, C8) | Confirmatory | Strong |
| Ranking transfers to unseen projects (C9) | Confirmatory | Weak (10 of 19 projects) |
| Thresholds don't transfer (C10) | Confirmatory | Moderate |
| P is not shown safe on unseen projects (H1, H2 not supported) | Exploratory | Moderate (335 failing jobs, 21 clusters) |
| On unseen projects P matches cost-aware catch at much more time (H4) | Exploratory | Moderate |
| Without history P always runs the full suite; no improvement over static (H5 degenerate, H6 not supported) | Exploratory stress test | Describes behaviour, not generalisation (0.05% training exposure) |

### 5.6.2 How the development-set findings fared on held-out data

The development set generated the claims; only the held-out results count as tests of them.

| Development-set finding (5.2, 5.3; docs/06) | Held-out outcome (5.4) |
|---|---|
| Thresholds tuned on the past miss their target (B4 window B: 79.4% at 0.95) | **Not confirmed** (C2): 95.2% at 0.95 |
| P stays closer to its target than B4 | **Not confirmed** (C3): P caught less |
| The layers don't improve the trade-off | **Confirmed** (C4) |
| A cheap ranking with a stricter target is as safe and cheaper than P | **Not confirmed** (C5): safer but more expensive |
| The 80/50 rule collapses to the full suite | **Partly**: calibrated yes (97.3% FULL), balanced no (41.4%); C1 not confirmed |
| New code is not where the misses are | **Confirmed** (C6) |
| Static and history are complementary (RQ1) | No claim was pre-registered; TCP-CI shows the same pattern descriptively |

So the development set was a good guide to *what doesn't help* (C4, C6, C7, C8). It overstated *the problem* the layers were built for (C2, C3). That's why the RQ1/RQ2 findings are not used to support any claim beyond what the held-out results show.

### 5.6.3 Limitations

- **One ecosystem.** All CI data is open-source Java with Maven or Gradle on Travis CI (RTPTorrent and TCP-CI). Defects4J is also Java. Results may not hold for other languages or for industrial CI.
- **Development-set results (RQ1, RQ2) are not independent.** They were used to design the method, and RQ1 lacks a per-feature-group model.
- **Few time windows.** Two rolling-origin windows per dataset; drift may look different over other periods.
- **E7 reuses seen test windows.** E7a re-uses the TCP-CI window B already reported in M7, so it is exploratory. Its interval comes from only 21 projects.
- **Cold start is outside the training data.** Only 0.05% of training rows had no history, so E7b describes behaviour far from what the model learned.
- **E1 is not a fully independent test of the analyzer.** It also served as its test bench, Defects4J changes are minimised, and trigger tests are often written together with the fix.
- **Unit of success.** A failing job counts as caught if any failing test is selected; catching every failing test is harder (reported separately in the result files).
- **No live-CI evidence yet.** The commons-csv trial is not reported until its data repair (M12) is closed.

**What we do not claim:**
- that P is safe, or validated, on unseen or new projects;
- that P is better than cost-aware ranking;
- that selective testing is safe in general;
- anything about P generalising to projects without history;
- that the development-set results (RQ1, RQ2) confirm anything by themselves;
- anything about the individual contribution of static, history or change features inside the model.

### 5.6.4 Future work arising from these results

- **Feature-group ablation (RQ1):** train the model with static-only, history-only, change-only and combined features on a **separately held-out dataset**, under a **pre-registered protocol**.
- **A history-free cold-start method**, evaluated under its own pre-registration (E7b showed P has no selection power without history).
- **Why some projects are hard** (apache/sling and SonarSource/sonarqube stayed near 50% catch, seen or unseen).
- **Live-CI evidence** from the commons-csv trial, once its data repair is closed.

---

## Open points for review

1. **Figures 1–3 done** (`docs/paper/figures/`, PDF for the paper, PNG for review; regenerate with `python -m testpilot_research.figures --results research/results --out docs/paper/figures`). Numbered in order of first mention.
2. **The live trial.** It will be a separate section once M12 is closed. Until then the paper has no live-CI evidence.
3. **Title.** docs/08 suggested *"Do safety mechanisms help predictive test selection? A pre-registered evaluation on two CI datasets."* E7 supports keeping that negative framing.
4. **RQ numbering.** The section follows the agreed structure 5.1–5.6. E1 is not one of docs/01's RQs; the paper's introduction should list it as an evaluation of the static layer.
