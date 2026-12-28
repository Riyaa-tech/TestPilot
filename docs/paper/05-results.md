# 5. Results (DRAFT 1, for review)

> **Status:** first draft of the paper's results section, written 2026-12-28 after E7. It is not final text: wording, figures and section numbers are still open (see "Open points for review" at the end).
> **Sources:** every number comes from a committed result file named next to it. No number was computed for this draft alone.
> **Kinds of evidence:** this section keeps three kinds apart and labels each result:
> - **Confirmatory**: pre-registered in docs/07 before the held-out data was touched (M7, TCP-CI).
> - **Exploratory**: pre-registered in docs/16 (E7), but run on test windows we had already seen, or as a stress test.
> - **Descriptive**: measured without a pass/fail rule fixed in advance (E1, post-hoc diagnostics).
>
> The live CI trial (commons-csv) is **not** reported here: its data repair (M12) isn't closed yet, and it will be a separate section.

---

## 5.0 Overview

| # | Question | Evidence | Short answer |
|---|---|---|---|
| RQ-S | Does the static layer select the tests that reveal real faults? | E1, Defects4J, descriptive | Yes for all 854 bugs, but it selects a median of 95% of test classes, so it saves almost nothing |
| RQ3 | Do P's safety layers improve on plain calibrated ranking? | M7 C1–C8, TCP-CI, confirmatory | No. P is not safer and costs more time (C3 not confirmed, C4 confirmed) |
| RQ5 | Does selection transfer to projects the model never saw? | M7 C9–C10, confirmatory; E7a, exploratory | The ranking transfers fairly well; the threshold doesn't; P is **not shown** safe on unseen projects (H1, H2 not supported) |
| RQ4 (history part) | What does P do with no history at all? | E7a-cold and E7b, exploratory stress test | It runs the full suite every time: safe, but no saving and no improvement over static selection (H6 not supported) |

**The main message, in one sentence:** in our data, safety layers on top of a calibrated failure ranking did not pay for themselves. That held on seen projects (confirmatory) and on unseen ones (exploratory). Without history the policy falls back to running everything.

---

## 5.1 RQ-S: the static layer on real faults (E1, descriptive)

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

## 5.2 RQ3: do the safety layers help? (M7, confirmatory)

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

**Wording note for C4 (audit F2).** P@0.95's own point (93.7%) uses α tuned per window, so it lies slightly off P's single-α curve (92.8%). The verdict holds either way: 98.1% is far above both.

**Exploratory, same runs:** cost-aware ranking at target 0.95 caught 94.4% with **29.6%** of the time, the best tuned point in the table.

---

## 5.3 RQ5: projects the model never saw

### 5.3.1 Confirmatory (M7, E5: cost-aware ranking only)

- **Ranking transfers (C9, confirmed narrowly):** pooled PR-AUC 0.272 when the project was seen vs 0.239 when held out; the seen model ranked better on only 10 of 19 projects, the smallest margin that passes.
- **The threshold does not (C10, confirmed):** both reach 93.7% catch, but the held-out model needs **47.1%** of the time instead of 22.4%.

E5 evaluated cost-aware ranking, **not** P. That was the gap E7a was designed to fill.

### 5.3.2 Exploratory: P on unseen projects (E7a)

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

**Reading.**
- P's pooled catch lands just above 0.93, but the interval reaches down to 0.86. **P is not shown to be safe on unseen projects.**
- On sling and sonarqube, P-seen is just as low (0.579 and 0.500). So their misses are not caused by being unseen: P misses failures on these two projects either way.
- Of P-LOPO's decisions, 60% were FULL, 15% EXPANDED and 25% SELECTIVE. Most of its safety comes from running everything, which explains the time.
- H4 repeats C4 on unseen projects: same catch as plain cost-aware ranking at about 39 more points of test time.

**Consistency check.** P-seen re-uses the frozen M7 model on the same rows. It reproduces M7's fold-B P results exactly: 335 failing jobs; catch 0.9194 / 0.9403 / 0.9761 at the three targets (independent audit, `research/audit/e7_check.py`).

**Not directly comparable with C10.** C10 pooled both windows over 25 projects and used cost-aware ranking with a different training sample. E7a uses window B only, 21 eligible projects, and α tuned on the other projects. The 47.1% (C10) and 36.5% (E7a cost-aware) times should not be compared as if from one experiment.

---

## 5.4 RQ4 (history part): no history at all (exploratory stress test)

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

## 5.5 Summary of evidence

| Finding | Kind | Strength |
|---|---|---|
| Static impact covers every real Defects4J fault at a median of 95% of test classes | Descriptive | Strong (854 bugs), but E1 was also the analyzer's test bench |
| Safety layers do not improve on calibrated cost-aware ranking (C4) | Confirmatory | Strong (733 failing jobs; held on dev and held-out) |
| Drift that would need the layers was small on held-out data (C2, C3 not confirmed) | Confirmatory | Moderate (two windows) |
| Online recalibration doesn't help (C7, C8) | Confirmatory | Strong |
| Ranking transfers to unseen projects (C9) | Confirmatory | Weak (10 of 19 projects) |
| Thresholds don't transfer (C10) | Confirmatory | Moderate |
| P is not shown safe on unseen projects (H1, H2 not supported) | Exploratory | Moderate (335 failing jobs, 21 clusters) |
| On unseen projects P matches cost-aware catch at much more time (H4) | Exploratory | Moderate |
| Without history P always runs the full suite; no improvement over static (H5 degenerate, H6 not supported) | Exploratory stress test | Describes behaviour, not generalisation (0.05% training exposure) |

**What we do not claim:**
- that P is safe, or validated, on unseen or new projects;
- that P is better than cost-aware ranking;
- that selective testing is safe in general;
- anything about P generalising to projects without history.

---

## Open points for review

1. **RQ numbering.** This draft uses the RQs from docs/01 (RQ3, RQ4, RQ5) and adds "RQ-S" for E1, which docs/01 didn't list as an RQ. RQ1 (feature groups) and RQ2 (calibration) were answered on the RTPTorrent dev set (docs/05) and aren't drafted here yet. Should they go in this section, or be cut and renumbered?
2. **Figures.** Planned, not made yet: (a) catch vs time curves on TCP-CI (`e3_curves_tcpci.csv`); (b) E7a per-project catch with intervals; (c) the E6 "ceiling" distribution.
3. **The live trial.** It will be a separate section once M12 is closed. Until then the paper has no live-CI evidence.
4. **Title.** docs/08 suggested *"Do safety mechanisms help predictive test selection? A pre-registered evaluation on two CI datasets."* E7 supports keeping that negative framing.
