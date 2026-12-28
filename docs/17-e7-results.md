# E7 results (exploratory): policy P on projects its model has never seen

Pre-registration: docs/16, frozen at commit **5f39a69** before any E7 result. Deviations: docs/16 §9 (none changes a hypothesis, threshold, metric or rule).
All numbers come from `research/results/e7/`.

> **Correction (2026-12-28, after review):** the first version of this report wrote H6's result as *"H6: no meaningful improvement over static selection"*, which could be read as if that were the hypothesis. H6 was the **improvement** hypothesis, and it was **not supported**. The wording in §1 and §3 now says so. No number or verdict changed. In `e7b_hypotheses.json`, the field `wording` is the pre-registered description of the outcome, and `supported: false` is the verdict. They were recomputed independently by `research/audit/e7_check.py` (0 problems).

> **What kind of evidence this is.** E7 is **exploratory**. E7a re-uses TCP-CI test windows we had already seen; E7b is an **exploratory stress test** on data the model never saw, using a cold-start encoding that made up only 0.05% of its training rows. It is kept separate from the M7 confirmatory evidence (docs/07–08) and from the live CI trial (`results/trial/`).

## 1. Summary

| Hypothesis | Rule (fixed in advance) | Result | Verdict |
|---|---|---|---|
| **H1** E7a safety | pooled catch ≥ 0.93 **and** cluster-CI low ≥ 0.90 | catch **0.931**, 95% CI [0.861, 0.977] | **Not supported** (interval too wide/low) |
| **H2** E7a per-project floor | every project with ≥ 10 failing jobs ≥ 0.80 | 10 of 12 pass; **sling 0.526, sonarqube 0.500** | **Not supported** |
| H3 E7a cost of not seeing the project | descriptive | catch −0.009 [−0.024, +0.003]; time +0.029 [−0.101, +0.155] | P-LOPO ≈ P-seen |
| H4 E7a vs cost-aware ranking | descriptive; "comparable" if \|Δcatch\| ≤ 0.02 and \|Δtime\| ≤ 0.05 | Δcatch +0.003, **Δtime +0.389** | Not comparable: same catch, **P uses far more test time** |
| **H5** E7b safety | fully covered ≥ 0.95 **and** exact CI low ≥ 0.90 | 854 / 854, CI [0.996, 1.000] | **Formally supported, but degenerate**: P-cold ran the full suite for every bug (§3) |
| **H6** E7b: cold-start P is a meaningful improvement over static selection | cost: median Δshare ≤ −0.10 (CI < 0, Wilcoxon p < 0.05) **and** safety: no loss of fully covered bugs | Δshare median **+0.050** (P-cold selects *more*): cost condition **fails**; safety condition holds | **Not supported** |

**In one sentence:** P is **not shown to be safe on unseen projects**. Where it stayed safe, it saved little time; with no history at all, it fell back to running every test.

Following docs/16 §6, the live default stays **full suite or shadow mode**. P is not described as validated on unseen projects, and not as better than cost-aware ranking.

## 2. E7a: leave-one-project-out on TCP-CI

21 eligible projects (≥ 1 failing job in the fold B test window), 3,469 test jobs, 335 of them failing. The list was written before any metric (`e7a_projects.csv`; the count differs from the draft's "23", see docs/16 §9.1).

### 2.1 Pooled results (all 21 projects; 95% project-cluster bootstrap intervals)

| Method | Catch | Test time share | Macro catch / time |
|---|---|---|---|
| B1 full suite | 1.000 | 1.000 | 1.000 / 1.000 |
| B2 static | 0.385 [0.264, 0.508] | 0.327 [0.218, 0.401] | 0.420 / 0.298 |
| B3 history | 0.728 [0.584, 0.826] | 0.062 [0.026, 0.117] | 0.621 / 0.098 |
| B2+B3 | 0.869 [0.761, 0.934] | 0.370 [0.265, 0.446] | 0.829 / 0.368 |
| B4_cost_aware-LOPO @0.95 | 0.928 [0.875, 0.965] | **0.365** [0.240, 0.539] | 0.899 / 0.508 |
| **P-LOPO @0.95** | **0.931** [0.861, 0.977] | **0.754** [0.629, 0.874] | 0.915 / 0.803 |
| P-seen @0.95 (frozen p-tcpci-v1) | 0.940 [0.875, 0.985] | 0.725 [0.582, 0.887] | 0.931 / 0.810 |
| P-LOPO-cold @0.95 (§2.4) | 1.000 | 1.000 | 1.000 / 1.000 |
| B4_cost_aware-LOPO @0.90 / @0.99 | 0.842 / 0.982 | 0.217 / 0.642 | |
| P-LOPO @0.90 / @0.99 | 0.922 / 0.970 | 0.652 / 0.971 | |

P-LOPO's decisions at 0.95: 60% FULL, 15% EXPANDED, 25% SELECTIVE. So most of its safety comes from running the full suite.

### 2.2 Per project (P-LOPO @0.95; exact 95% intervals on catch)

| Project | Failing jobs | P-LOPO catch | Time | P-seen catch | Cost-aware-LOPO catch / time |
|---|---|---|---|---|---|
| CompEvol/beast2 | 48 | 1.000 [0.93, 1.00] | 0.99 | 1.000 | 1.000 / 0.92 |
| zolyfarkas/spf4j | 41 | 0.951 [0.83, 0.99] | 0.85 | 0.951 | 0.927 / 0.47 |
| eclipse/jetty.project | 31 | 1.000 [0.89, 1.00] | 0.57 | 1.000 | 1.000 / 0.66 |
| apache/logging-log4j2 | 28 | 1.000 [0.88, 1.00] | 1.00 | 1.000 | 1.000 / 0.76 |
| EMResearch/EvoMaster | 25 | 0.960 [0.80, 1.00] | 0.90 | 0.960 | 0.960 / 0.80 |
| Angel-ML/angel | 24 | 0.958 [0.79, 1.00] | 0.53 | 1.000 | 0.958 / 0.33 |
| **apache/sling** | 19 | **0.526** [0.29, 0.76] | 0.56 | **0.579** | 0.684 / 0.21 |
| camunda/camunda-bpm-platform | 18 | 0.944 [0.73, 1.00] | 0.97 | 0.944 | 0.944 / 0.75 |
| JMRI/JMRI | 16 | 0.938 [0.70, 1.00] | 0.78 | 0.875 | 0.875 / 0.14 |
| spring-cloud/spring-cloud-dataflow | 16 | 1.000 [0.79, 1.00] | 0.88 | 1.000 | 0.938 / 0.51 |
| **SonarSource/sonarqube** | 10 | **0.500** [0.19, 0.81] | 0.35 | **0.500** | 0.700 / 0.09 |
| eclipse/steady | 10 | 1.000 [0.69, 1.00] | 0.84 | 1.000 | 1.000 / 0.50 |
| *9 projects with < 10 failing jobs (not judged alone)* | 49 in total | 0.939 combined | | | |

Small projects (catch, with exact interval): shardingsphere 0.889 [0.52, 1.00]; snow-owl, rocketmq, ojAlgo, cantaloupe, buck and airavata 1.000; titan 0.800 [0.28, 0.99]; Yamcs 0.750 [0.19, 0.99].

**What H2's failure means.** Sling and sonarqube also fall below 0.80 with **P-seen**, the model that had seen their early builds. So their misses aren't caused by being unseen. On these two projects, P misses failures whether or not it has seen them.

### 2.3 Paired comparisons (P-LOPO @0.95 minus the other method; same jobs)

| Other method | Δ catch [95% CI] | Δ time [95% CI] | Failing jobs only P caught / only other caught | McNemar p (descriptive) |
|---|---|---|---|---|
| B4_cost_aware-LOPO @0.95 | +0.003 [−0.028, +0.034] | **+0.389** [+0.281, +0.487] | 17 / 16 | 1.0 |
| P-seen @0.95 | −0.009 [−0.024, +0.003] | +0.029 [−0.101, +0.155] | 1 / 4 | 0.38 |
| B2 static | +0.546 [+0.417, +0.669] | +0.427 [+0.309, +0.560] | 188 / 5 | < 0.001 |
| B3 history | +0.203 [+0.132, +0.303] | +0.692 [+0.574, +0.795] | 72 / 4 | < 0.001 |
| B2+B3 | +0.063 [+0.027, +0.111] | +0.384 [+0.274, +0.497] | 29 / 8 | < 0.001 |
| P-LOPO-cold @0.95 | −0.069 [−0.139, −0.023] | −0.246 [−0.371, −0.126] | 0 / 23 | < 0.001 |

H4, in plain words: on unseen projects, P and plain cost-aware ranking catch the same share of failing jobs, but **P uses about 39 points more test time**. This agrees with C4 from the confirmatory study.

### 2.4 Sensitivity: removing the project's own history (P-LOPO-cold)

With every history feature replaced by the never-run encoding, P-LOPO chose the **full suite for 100% of jobs**. Its catch is 1.000 only because it ran everything. The same thing happens in E7b (§3).

## 3. E7b: Defects4J (exploratory stress test)

854 bugs: every bug analysed in the E1 re-run, none excluded. Same bugs for every approach.

| Approach | Fully covered (every trigger class selected) | Detected (≥ 1 trigger class) | Share of test classes selected: median [IQR], mean |
|---|---|---|---|
| B1 full suite | 854 (100%) [99.6, 100] | 854 (100%) | 1.00 [1.00, 1.00], 1.000 |
| B2 static | 854 (100%) [99.6, 100] | 854 (100%) | **0.95** [0.81, 0.99], **0.819** |
| P-cold | 854 (100%) [99.6, 100] | 854 (100%) | 1.00 [1.00, 1.00], 1.000 |
| P-frozen | 854 (100%) [99.6, 100] | 854 (100%) | 1.00 [1.00, 1.00], 1.000 |

- **Every** P-cold decision was FULL, for the reason "selection too expensive" (the 70% rule). Every P-frozen decision was FULL for "little history", as expected (docs/16 §3.3).
- P-cold vs B2, paired by bug:
  - median class-share difference **+0.050** [+0.050, +0.051], mean +0.181; Wilcoxon p < 0.001 (P-cold selects *more*);
  - discordant bugs: 0 / 0 for fully covered and for detected.
- **H5 is formally supported but uninformative.** Cold-start P reached 100% only by running every test. It shows that the safety fallbacks work, not that P selects well without history.
- **H6 is not supported.** H6 stated that cold-start P is a meaningful improvement over static selection. Its cost condition failed: P-cold selected *more* classes, not at least 10 points fewer. Its safety condition held (no fully covered bug lost). Under §3.5's fixed wording, this outcome is described as "no meaningful improvement over static selection". That phrase describes the outcome; it is not the hypothesis. Static selection already fully covered every bug with a median of 95% of classes.

## 4. Why cold-start P runs everything (post-hoc diagnostic, not pre-registered)

Measured after seeing the result (docs/16 §9.6):
- With the never-run encoding, the model gives each Defects4J test class a median failure probability of **0.030**. TCP-CI's base failure rate is about 0.001.
- Summed over a bug's test classes, that's a median of **4.1** (10th percentile 0.72), far above the budget α = 0.050. No bug was below it.
- So Layer 2 keeps 80–100% of classes (median 99%), and the 70% rule then chooses the full suite.

The model learned "no history means risky": in training, never-run tests failed about 13 times more often than average (45 of 3,556, i.e. 1.27%, vs 0.095% overall). That's a reasonable lesson from CI data, but it makes P useless as a selector without history. This is the 0.05%-exposure limitation (docs/16 §0) showing up in practice.

## 5. What we can and cannot say

**Can say (exploratory):**
- On unseen TCP-CI projects, P-LOPO caught 93.1% of failing jobs, but the interval reaches down to 86%, and two of 12 projects fell to about 50%. P is **not shown** to be safe on unseen projects.
- Not having seen a project changed P's results very little (H3). Its problems on sling and sonarqube occur either way.
- At the same catch rate, plain cost-aware ranking needed much less test time than P (H4, consistent with C4).
- Without any history, P falls back to the full suite. That's safe, but it saves nothing, and on Defects4J it was no better than static selection (H5, H6).

**Cannot say:**
- that P is validated, or safe, on unseen projects;
- that P is better than cost-aware ranking;
- anything about P generalising to cold-start projects. E7b is a stress test, and P didn't select in it.

## 6. Consequences for the platform and the paper

- **Live default:** keep the full suite and shadow mode. A new repository like commons-csv starts with no history, so P would currently choose the full suite anyway.
- **Paper:** report E7 as exploratory, next to (not merged with) the M7 results. Include the negative H1/H2 and the degenerate H5.
- **Possible future work (not started, would need a new pre-registration):**
  - a cold-start component that doesn't depend on history (for example, static distance alone with a calibrated budget);
  - looking into why sling and sonarqube are hard;
  - evaluating cost-aware ranking with P's safety layers.

## 7. Reproducing

```bash
python -m testpilot_research.experiments.e7a_lopo run --data <processed/tcpci> --model research/models/p-tcpci-v1 --out research/results/e7/e7a
python -m testpilot_research.experiments.e7a_lopo analyze --out research/results/e7/e7a
python -m testpilot_research.experiments.e7b_defects4j --e1 research/results/e7/e1_rerun/e1_d4j_static.csv --analyses <saved analyzer outputs> --framework <defects4j/framework> --model research/models/p-tcpci-v1 --out research/results/e7/e7b
python research/audit/e7_check.py research/results
```

Run records (`e7a_run.json`, `e7b_run.json`) hold the git commit, input SHA-256s and seeds.
