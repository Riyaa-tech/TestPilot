# M7: confirmation on held-out data (TCP-CI)

This file reports the confirmatory run promised in [docs/07](07-preregistration.md). All rules, grids and settings were fixed and committed **before** any TCP-CI result existed. The verdicts come from a script that was also committed before the run (`experiments/claims.py`, commit `167bf30`). Nothing in this file changes a rule after the fact.

**In one sentence:** on new projects, a plain calibrated ranking met its targets by itself. The safety layers (P) and online recalibration (method B) added cost without adding safety.

**Data.** TCP-CI: 25 Java projects, 14,526 commits, 12.2M (job, test) rows. Two rolling-origin test windows (A and B), pooled: **6,944 test jobs, 733 of them failing.** That is more than twice the 330 failing jobs of the RTPTorrent dev set.

**Deviations** (all recorded in docs/07 section 5 before results): 1 and 2 (analyzer fixes) and 3 (memory engineering plus the pre-registered memory rule). Training used all failing rows and 20% of passing rows, re-weighted ×5 (E5: 10%, ×10). Validation, tuning and scoring used all rows.

---

## 1. Scorecard

"Catch" = share of failing jobs where at least one failing test was selected. "Time" = share of the full suite's run time.

| ID | Claim (from RTPTorrent) | Result on TCP-CI | Verdict |
|---|---|---|---|
| C1 | The 80/50 table collapses to the full suite | calibrated: FULL in 97.3% of jobs; **balanced: only 41.4%** | **Not confirmed** |
| C2 | Targets tuned on the past are missed later | B4 catches 89.6% at 0.90 (just under), **95.2% at 0.95** (met) | **Not confirmed** |
| C3 | P stays closer to its target than B4, but costs more | P catches **less** than B4 at both targets (88.1% vs 89.6%; 93.7% vs 95.2%) | **Not confirmed** |
| C4 | The layers don't improve the trade-off | at P@0.95's time (60.4%): cost-aware ranking catches 98.1%, P 92.8% | **Confirmed** |
| C5 | A cheap ranking with a stricter target is as safe and cheaper | B4-cost@0.99 catches more (99.1% vs 93.7%) but costs **more** time (82.9% vs 60.4%) | **Not confirmed** |
| C6 | New code is not the weak spot | new code 91.8% (182 jobs) vs other 95.4% (543); gap 3.6 points < 5 | **Confirmed** |
| C7 | Method B doesn't beat random full-suite builds alone | cost@0.95: B 92.7% / 62.0% vs fixed+full 95.6% / 43.6% (p@0.95 the same) | **Confirmed** |
| C8 | Method B misses its target even with perfect feedback | oracle B: 93.2% < 95% | **Confirmed** |
| C9 | A model that has seen the project ranks better | PR-AUC 0.272 vs 0.239; better on 10 of 19 projects | **Confirmed (narrowly)** |
| C10 | Thresholds transfer worse to unseen projects | same catch (93.7%), but unseen needs **47.1%** time vs 22.4% | **Confirmed** |

**6 of 10 confirmed** (C4, C6, C7, C8, C9, C10). Our advance expectation (docs/07 section 3) was 10 of 10. The rest of this file explains what the 4 failures mean.

> **Correction (research audit, docs/14, finding F1):** this sentence first said "5 of 10" and "the 5 failures". That was a counting slip. The verdicts in the table above, in `research/results/claims_tcpci.csv`, and in an independent recomputation (`research/audit/claims_check.py`) have always been 6 confirmed and 4 not confirmed. No result changed. Short version: they fail **in the direction of the simple method**. The plain calibrated model did better on held-out data than on dev, so the problems the layers were meant to fix were smaller there, and the layers still cost time.

---

## 2. What each result means

### 2.1 The plain model kept its promises (C2 and C3 not confirmed)

On RTPTorrent, the B4 threshold tuned on older builds missed its target later (88.8% at 0.95). That was the main argument for safety layers. On TCP-CI it **did not** miss in a meaningful way:

| Target | B4 catch (pooled) | window A | window B |
|---|---|---|---|
| 0.90 | 89.6% | 87.4% | 92.2% |
| 0.95 | 95.2% | 94.7% | 95.8% |
| 0.99 | 99.3% | 99.8% | 98.8% |

Example: at the 0.95 target, out of 733 failing jobs, B4 caught 698 and missed 35. P caught 687 and missed 46. P also wasn't cheaper (time difference P − B4 = +0.3 points, 95% CI −0.9 to +1.6).

So "the model's promise drifts, P protects you" (C3) does not hold on new data. There, P was slightly less safe and no cheaper. One reason: P's tuned risk budget and its fixed rules (Layer 0, the 70% rule) push some jobs to FULL. Those jobs aren't where the misses are.

### 2.2 The layers still don't pay for themselves (C4 confirmed)

C4 is the claim most important for the paper, and it held again, with a wider margin than on dev:

- At the time P@0.95 uses (60.4%), the best point of the cost-aware ranking curve catches **98.1%** of failing jobs. P's own curve reaches **92.8%** there.
- Removing Layer 3 (`P_no_layer3`) or Layer 0 (`P_no_layer0`) changes catch by at most 1 point, in either direction.

Where P's time goes on TCP-CI (target 0.95, share of all test jobs):

| Decision | Reason | Jobs |
|---|---|---|
| FULL | build or CI file changed (Layer 0) | 20.7% |
| FULL | selection would exceed 70% of time | 28.0% |
| EXPANDED | new or untested code | 21.4% |
| SELECTIVE | risk budget | 29.9% |

Half the jobs run the whole suite. That is where the cost comes from.

### 2.3 "Stricter target is cheaper" did not transfer (C5 not confirmed)

C5 compared B4-cost@0.99 with P@0.95. On TCP-CI the 0.99 target is **safer** (99.1% vs 93.7%) but **more expensive** (82.9% vs 60.4% time). So C5's rule fails. Section 3 below (*exploratory*) gives a probable reason: on TCP-CI, the hardest failing jobs need almost the whole suite under the cost-aware score. That makes the last few percent of catch very expensive.

### 2.4 The 80/50 table (C1 not confirmed, partly)

- With **calibrated probabilities**, the table again sends 97.3% of jobs to the full suite. The M6 conclusion "a fixed probability threshold is the wrong tool for rare failures" stands for that version.
- With a **balanced model's raw score**, only 41.4% go FULL. It catches 94.1% of failing jobs using 61.7% of the time.

C1 required both versions to collapse, so it is not confirmed. As a practical rule, the balanced version still costs about twice the time of cost-aware ranking at the same safety (*exploratory*, section 3).

### 2.5 New code (C6 confirmed)

At the 0.95 target, cost-aware ranking caught 91.8% of failing jobs whose change adds new code, and 95.4% of jobs with no new or untested code. The new-code group is a bit weaker here (on dev it was stronger), but the gap of 3.6 points stays inside the pre-registered 5-point margin. New code is not a special blind spot that would justify a dedicated layer.

### 2.6 Method B: online recalibration (C7 and C8 confirmed)

| Config (mean of 5 seeds) | fixed threshold | fixed + 20% random full runs | B (ACI) | B with perfect feedback |
|---|---|---|---|---|
| cost@0.95: catch / time | 94.4% / 29.6% | 95.6% / 43.6% | 92.7% / 62.0% | 93.2% / 37.0% |
| p@0.95: catch / time | 95.2% / 60.0% | 96.3% / 67.8% | 95.5% / 76.4% | 95.1% / 53.8% |

Method B costs more time than the simpler options **and** catches no more. Even with perfect feedback it stays under its target for the cost-aware score. This is a clean negative result on held-out data, matching dev. Part of the reason is 2.1: when the fixed threshold already holds its target, there is little drift to correct. Recalibration then only adds noise from the small feedback window.

### 2.7 Unseen projects (C9 and C10 confirmed)

Leave-one-project-out (LOPO) test: the model never saw the test project's data.

- **Ranking (C9):** pooled PR-AUC 0.272 (seen) vs 0.239 (unseen). Per project, seen wins only **10 of 19** projects with at least 5 failing jobs. That passes the pre-registered rule, but only just. The ranking itself transfers fairly well.
- **Threshold (C10):** both reach 93.7% catch, but the unseen model needs **47.1%** of the time instead of 22.4%. Example: on `b2ihealthcare/snow-owl` the unseen model runs 99.4% of the time, the seen one 42.9%.

Plain message for a team adopting such a tool: on a new project, the ranking is usable from day one, but the threshold is not. Run the full suite (or a generous threshold) until there is enough local history to tune it.

---

## 3. Exploratory observations (not pre-registered)

These numbers come from the same runs but answer questions that weren't fixed in advance. Treat them as hints for future work, not as findings.

- **Cost-aware ranking at 0.95** caught 94.4% of failing jobs with **29.6%** of the time (P@0.95: 93.7% with 60.4%). On TCP-CI this is the best tuned operating point in the table.
- **The "ceiling" (E6, descriptive):** for each failing job, the share of its tests ranked at or above its best failing test.

  | | RTPTorrent (dev) | TCP-CI |
  |---|---|---|
  | jobs | 330 | 733 |
  | probability score: median / 95th percentile | 4.8% / 58.8% | 1.4% / 41.2% |
  | probability score: jobs needing > 50% of suite | 6.7% | 2.6% |
  | cost-aware score: median / 95th percentile | 17.6% / 76.8% | 3.9% / 92.7% |
  | cost-aware score: jobs needing > 50% | 22.7% | 19.2% |

  Most failures are found by running a tiny share of the tests. A few percent need almost everything. No threshold can catch those cheaply. That explains both the levelling off of every curve and why the 0.99 target costs so much (2.3).
- **Layer 0 on TCP-CI** sends 20.7% of jobs to FULL because a build file changed. On these projects that is a big fixed cost, and removing it didn't lower catch.

---

## 4. Threats to validity

- **Memory rule:** training kept 20% of passing rows (re-weighted). This was decided in advance, but it is not the exact model used on dev. Evaluation used all rows.
- **Two windows only.** Drift may be stronger on other time ranges; C2's failure could partly be luck of these windows (window A at 0.90 did miss: 87.4%).
- **One dataset family.** TCP-CI and RTPTorrent are both Java + Maven/Gradle open-source projects on Travis CI. Results may not hold for other languages or for industrial CI.
- **C9 is narrow** (10 of 19). With slightly different projects it could flip.
- **"Failing job" is the unit.** A job where any failing test was caught counts as caught. Catching every failing test is harder, and is reported separately in the tables (`failing_tests_caught`).

---

## 5. What this means for the paper (Decision 6, option A + B)

The held-out data gives the paper a sharper and more honest message than we expected:

1. **Safety layers on top of a calibrated ranking did not help** on either dataset (C4 confirmed twice). Their cost is mostly FULL runs triggered by rules (build files, the 70% rule) that don't line up with where failures are missed.
2. **The drift problem the layers target was real on dev but small on held-out data** (C2, C3 not confirmed). That is an important caution for papers that tune and test on one dataset.
3. **Online recalibration did not help either** (C7, C8), on dev or held-out.
4. **Across projects, the ranking transfers, the threshold doesn't** (C9 narrowly, C10 clearly).

Suggested title, matching Decision 6: *"Do safety mechanisms help predictive test selection? A pre-registered evaluation on two CI datasets."* Confirmed and not-confirmed claims are reported side by side, as docs/07 promised.

---

## 6. Milestone report (M7)

**Completed**
- Method B (online recalibration, ACI) built, tuned on dev, frozen (`recalibrate.py`, 7 tests).
- Pre-registration (docs/07) with 10 claims and pass/fail rules, committed before any held-out result. Three deviations recorded *before* results, each checked to leave dev results unchanged.
- TCP-CI processed end to end: 25 projects, 14,526 commits, 0 analysis failures, 12.2M rows.
- Analyzer v3: data `.java` files classified correctly; per-change parse problems (61 tests).
- Memory engineering so 12M rows fit on a 15 GB machine, verified identical on dev.
- Confirmatory runs E3–E6 and the mechanical scorer: **6 of 10 claims confirmed** (first written as 5; corrected in the research audit, docs/14), all reported.

**Tests:** research 76/76 (ruff clean); analyzer 61/61.

**Known issues / not done**
- The scorer (`claims.py`) is checked by running it on dev results, not by its own unit test.
- No figures yet (data in `e3_curves_tcpci.csv`, `e6_ceiling_tcpci.csv`); planned for the paper milestone.
- Part B (Defects4J faults) for the final policy, and Part C (mutation), are still not done.
- Run time: about 1 h 40 min for the whole TCP-CI chain on this machine.

**Overall progress: ~65%.** The research side is now mostly complete: the main experiments are done on dev and held-out data. What remains is mostly the platform side (GitHub integration, sandboxed test runs, dashboard) and writing the paper.

**Next milestone (M8): GitHub integration.** A GitHub App with minimal permissions, verified webhook signatures, and test runs in an isolated sandbox (never in the backend process). The selection logic it uses should follow these results: cost-aware ranking with a tuned threshold, full suite for new projects until enough history exists.
