# Results-and-claims review (before drafting the rest of the paper)

Date: 2026-12-29. Scope: every research question, hypothesis and contribution the project has stated (docs/01, docs/07, docs/16, the README and the results draft), checked against committed result files. No new experiment was run for this review.

**Verdict, in short:**
- A **strong, defensible paper is possible**, but only as an **empirical, pre-registered evaluation with mostly negative results**. It can't be the paper docs/01 planned ("a calibrated, novelty-aware fallback makes predictive selection safer"). The evidence contradicts that headline.
- Three things must happen before drafting:
  1. agree on the reframed contribution (Decision 7, §6);
  2. do the systematic literature search that docs/01 planned but never carried out (§5, G1);
  3. correct one overclaim in the README (§4, done in this commit).

Labels used below:
- **Supported**: evidence agrees with the claim.
- **Not supported**: the rule fixed in advance failed.
- **Contradicted**: held-out evidence points the other way.
- **Not tested**: no experiment addressed it.
- **Partial**: only part of the claim was tested.

---

## 1. Your five summary statements, checked

| # | Your statement | Check | Precise wording for the paper |
|---|---|---|---|
| 1 | Cost-aware ranking performs better than P on held-out TCP-CI | **Supported, with one wording fix.** The *pre-registered* claim is C4: "the layers do not improve the trade-off". It was confirmed by comparing catch-vs-time curves swept over the test windows. The like-for-like comparison of tuned points (§5.1) is held-out but exploratory. "Better" also needs a target: at 0.99, cost-aware ranking was safer but *more* expensive than P@0.95 (C5 not confirmed). | "On held-out data, P's safety layers did not improve on plain cost-aware ranking (C4, confirmed). Tuned at the same target, the layers added about 24 points of test time without catching more failing jobs (exploratory)." |
| 2 | P's safety layers have a cost: larger selections, sometimes full-suite runs | **Supported.** At target 0.95 on TCP-CI, 48.7% of P's jobs ran the full suite: 20.7% for a build-file change, 28.0% for the 70% rule. | as written, with the numbers |
| 3 | Unseen-project reliability is not established (H1, H2 not supported) | **Supported** (E7a, exploratory) | "not shown to be safe on unseen projects", never "unsafe": the pooled catch was 0.931, the interval reaches 0.861 |
| 4 | Cold-start: P selected the full suite for all 854 bugs | **Supported**, for both P-cold (70% rule) and P-frozen (minimum-history rule) | add the cause: with no history the model rates every test as risky (post-hoc diagnostic) |
| 5 | RQ1 partial; RQ2 dev-set evidence with limits | **Supported**, as now written in the results draft | as in §5.2 and §5.3 of the draft |

---

## 2. Research questions and hypotheses from docs/01 §6

The planned main RQ was: *"Can a calibrated, novelty-aware fallback policy make ML-based regression test selection safer (fewer missed failures at the same time saving) than fixed-threshold or no-fallback selection, including for new code and unseen projects?"*

**Answer from the evidence: no.** This held on the development set and on held-out data, and for unseen projects P was not shown safe either.

| Hypothesis (docs/01) | Evidence | Verdict |
|---|---|---|
| **H1** combined features ≥ best single group; gain largest for little history | dev only; rules vs model, no per-group model (results §5.2) | **Partial / not tested**: first half only indirectly; second half not tested |
| **H2** tree ensembles + isotonic give the lowest ECE; calibration degrades on unseen projects | one model family only; ECE uninformative at a 0.05% base rate; cross-project calibration not analysed | **Not tested** (only "calibration helps Brier skill" on dev) |
| **H3** at equal time saved, P has a significantly lower miss rate | dev: not supported (docs/06 §3.2); held-out: C4 confirmed that layers *don't* improve the trade-off | **Contradicted** |
| **H4** no-fallback ML misses disproportionately on new code; the novelty trigger removes those misses at small cost | dev: not supported (docs/06 §3.4); held-out: C6 confirmed new code is *not* the weak spot | **Contradicted** |
| **H5** within-project > cross-project; fallback keeps miss rate near target when accuracy drops | first half: C9, narrowly (10 of 19); second half: E7a H1/H2 not supported | **Partial**: ranking yes (narrowly), fallback safety not shown |

**Pre-registered claims (docs/07):** 6 of 10 confirmed (C4, C6, C7, C8, C9, C10). All four failures go in the direction of the simpler method. **E7 (docs/16):** H1, H2, H6 not supported; H5 supported but degenerate. Both sets were re-checked by independent audit scripts (docs/14, `research/audit/e7_check.py`).

---

## 3. Contributions promised in docs/01 §5.3

| Contribution (docs/01) | What exists | Verdict for the paper |
|---|---|---|
| **Implementation:** open-source platform implementing the policy end to end | GitHub App + Action + dashboard + shadow mode built and tested. But the live policy is **always FULL** (`SelectionPolicy` version `m8-full-1`). P and the ML model are **not** wired into the backend (docs/09, docs/10 §5). | **Partial.** Claim "a platform that runs safely in shadow mode and records what a selector would have done". Do **not** claim selective execution. |
| **Algorithmic:** the novelty-aware, risk-targeted fallback and its calibration procedure | P implemented, tuned, frozen, evaluated | **Can be described as the method evaluated, not as a contribution that helps.** Layer 3 (novelty) changed catch by ≤ 0.4 points on held-out data (P vs P-without-Layer-3 at 0.95: +0.1, CI [−1.3, +1.5]) |
| **Empirical 1:** replication of static vs history vs combined features | rules vs combined model on dev; static-reach breakdown | **Partial** (RQ1) |
| **Empirical 2:** calibration of 8+ models | one model family (HistGradientBoosting + isotonic) | **Not done**. Drop from the paper |
| **Empirical 3:** fallback evaluated on real faults (Defects4J/GitBug-Java) and mutation faults, with cold-start and cross-project analysis | Defects4J: static layer (E1) and P cold-start (E7b, degenerate); GitBug-Java and mutation not done; cross-project: C9, C10, E7a | **Partial**. Drop GitBug-Java and mutation; report what exists |
| **Empirical 4:** released dataset + scripts | all code, result summaries, a frozen model artifact and checksums are in the repository; processed PAIRS (from CC-BY datasets) are not published | **Partial.** Scripts and summaries yes. Publishing the derived tables is possible under CC-BY with attribution, but it's a decision and a size question (§6) |

---

## 4. Statements in the project text that overclaim

| Where | Text | Problem | Action |
|---|---|---|---|
| README, first line | "…tells GitHub Actions to run only those, falling back to the full test suite whenever it isn't confident enough." | The live system never skips a test; it always answers FULL (learning, then shadow mode) | **Corrected in this commit** to describe what it does today |
| README, "Current stage" | "Milestone 12 in progress… Next: research audit, then the live selector (M13)" | out of date | **Corrected in this commit** |
| docs/01 §5.3 and §6 | headline, contributions and hypotheses as planned | a planning document; the evidence now contradicts H3 and H4 | Left unchanged (a historical record). A pointer note to this review was added at the top |
| Results draft (docs/paper/05-results.md) | no overclaims found | each statement re-read against §1–§3 | none |

---

## 5. Gaps a reviewer will raise (and how to handle each)

| # | Gap | Severity | Handling |
|---|---|---|---|
| **G1** | **No systematic literature search.** docs/01 planned one (IEEE Xplore, ACM DL, Scopus, documented search string); it was never done. Related work and any "first to" statement depend on it. | **Blocker** for related work and novelty wording | Do it before writing related work; log the search string, dates, counts and the inclusion rules. Until then, make **no** "first" or "novel" claim. |
| G2 | One ecosystem: open-source Java, Maven/Gradle, Travis CI | Major | State it as a threat to validity; don't generalise beyond it |
| G3 | **No correction for multiple comparisons.** docs/01 planned Holm correction; docs/07 pre-registered 10 separate pass/fail rules without one | Moderate | Report the verdicts as pre-registered decision rules, not significance tests. Say plainly that no family-wise correction was applied. With one, C9 (narrowest) would be the most fragile |
| G4 | C4 uses curves swept over the test windows (best possible trade-off for each method) | Moderate | Both methods get the same treatment, so the comparison is fair. Back it with the tuned like-for-like comparison (§5.1), labelled exploratory |
| G5 | Development set shaped the method; two windows per dataset | Moderate | Already separated in the draft (§5.6.2 there) |
| G6 | E7 re-uses a test window already seen in M7 | Moderate | Already labelled exploratory |
| G7 | No live-CI evidence | Moderate | Either finish the commons-csv trial (M12) or say the paper has none |
| G8 | E1 doubled as the analyzer's test bench | Minor | Already a threat in the draft |
| G9 | Platform evaluation: no user study, no measured overhead | Minor for an empirical paper | Describe the platform as the instrument, not as a contribution being evaluated |

### 5.1 The like-for-like comparison of tuned policies on held-out data

From `e3_paired_tcpci.csv` (TCP-CI, 733 failing jobs, paired job bootstrap). Each pair adds P's layers to the same ranker; both are tuned on validation:

| Pair (layers added − without) | Δ catch [95% CI] | Δ time [95% CI] |
|---|---|---|
| P-cost-aware − cost-aware, target 0.90 | −1.5 [−4.1, +0.9] | **+28.9** [+27.5, +30.4] |
| P-cost-aware − cost-aware, target 0.95 | −2.0 [−4.2, 0.0] | **+24.2** [+22.9, +25.5] |
| P-cost-aware − cost-aware, target 0.99 | −0.1 [−1.0, +0.7] | +7.2 [+6.4, +7.9] |
| P − ranking by *p*, target 0.95 | −1.5 [−3.2, +0.3] | +0.3 [−0.9, +1.6] |
| P − P without Layer 3, target 0.95 | +0.1 [−1.3, +1.5] | −3.8 [−4.7, −3.0] |

In plain words: on the same ranker, the layers never caught more, and they cost up to 29 points of test time. This is computed from the confirmatory run, but it wasn't a pre-registered claim, so the paper must call it **exploratory**.

---

## 6. What the paper can defensibly claim (proposal: Decision 7, needs your agreement)

The planned headline from docs/01 (Decision 5) was "calibrated, novelty-aware fallback makes predictive selection safer". It is contradicted. The defensible headline, consistent with Decision 6 (docs/07) and the title suggested in docs/08:

> **"Do safety mechanisms help predictive test selection? A pre-registered evaluation on two CI datasets"**

**Proposed contributions (all supported by §1–§3):**
1. **A pre-registered, held-out evaluation** of safety mechanisms for predictive test selection: a calibrated risk budget, rule-based full-suite fallbacks, a code-novelty trigger and online recalibration. 10 claims fixed in advance, 6 confirmed, all reported, with independent re-computation.
2. **A negative result with a mechanism:** the layers' cost comes from rule-triggered full runs (build files, the 70% rule), which don't line up with where failures are missed. Missed failures are concentrated in a few jobs that need almost the whole suite (Figure 2).
3. **A cross-project and cold-start stress test (exploratory):** ranking transfers, thresholds don't. P is not shown safe on unseen projects, and without history it degenerates to the full suite.
4. **Supporting evidence on the static layer:** class-level static impact fully covers 854/854 Defects4J faults, but selects a median of 95% of test classes.
5. **Artifacts:** analysis, experiment and audit code; result files; a frozen model with checksums; a platform that runs in shadow mode.

**Not claimed:** a new selection method that works better; novelty of the platform; safety of selective testing; anything from RQ1 about feature contributions; calibration across 8+ models; mutation or GitBug-Java results.

**Is this strong enough?** Yes, as an *empirical* paper. Its value rests on the things reviewers often find missing:
- pre-registration before the held-out data was touched;
- negative results reported in full;
- independent re-computation of the verdicts;
- like-for-like ablations.

It is weaker as an *algorithmic* paper, and shouldn't be pitched as one. Venue choice should favour calls that explicitly welcome empirical and negative results. Each venue's current call should be checked before choosing; this review doesn't assume any venue's policy.

**Decisions needed from you:**
1. **Decision 7:** adopt the reframed headline and contribution list above (it replaces Decision 5's headline).
2. Whether to publish the derived data tables (CC-BY sources allow it with attribution; size and hosting to be decided) or only the scripts that regenerate them.
3. Whether the paper waits for live-trial evidence (M12 close plus the flaky-test fix) or goes without it.

---

## 7. Order of work after your decisions

1. Systematic literature search (G1), logged as its own document.
2. Finalise the results section: add the like-for-like table (§5.1) as exploratory; add the multiplicity statement (G3).
3. Methodology section (data, splits, policies, pre-registration, audit).
4. Introduction and related work, written around the verified contributions.
5. Discussion and threats to validity, from §5 here and §5.6.3 of the draft.
6. Fix the flaky backend test (`ShadowModeIntegrationTest` deadlock) before the final live trial.
