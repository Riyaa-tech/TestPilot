# Research audit (after M12): docs/04–08, Defects4J, ablation, pre-registration

**Goal:** before building on the offline results (M13 live selector, fault evaluation, paper), check that they are correct, reproducible from the stored files, and described honestly.

**Short answer:** the results hold up. The pre-registration was followed, and every checked number matches its result file. I found **one real error**: the docs say "5 of 10 claims confirmed", but the correct count is **6 of 10**. I also found several points the paper must word carefully, and one experiment (E1) that should be re-run with the current analyzer.

---

## 1. What was checked, and how

| Area | Method |
|---|---|
| Pre-registration order | git history of docs/07, `e4_frozen.json`, the scorer, all code, and the TCP-CI result files |
| Code changes after pre-registration | full diff of research and analyzer code from the pre-registration commit (`6403da7`) to the results commit (`31df8af`), each change matched to a recorded deviation |
| Claims C1–C10 | recomputed from the stored result files with **new code written for this audit** (not `claims.py`), using the pass/fail rules exactly as written in docs/07 §2 |
| docs/05, 06, 08 numbers | automatic comparison of the tables with the result files (docs/06: 83 numbers; docs/05: main and calibration tables; docs/08: whole scorecard) |
| Defects4J (E1) | code review of `d4j_static.py` and `d4j_summary.py`; summary recomputed from the per-bug file |
| SUBTYPE ablation | recomputed from both runs; paired exact McNemar test; paired differences |

**Not possible here:** re-running E2–E6 from raw data. RTPTorrent, TCP-CI and the Defects4J repositories aren't in this container (only `research/data/processed/defects4j` metadata is). So the audit checks *the stored results and the code*, not a fresh execution.

---

## 2. Verified correct

1. **Pre-registration came first.**
   - docs/07, the frozen method-B settings (`e4_frozen.json`) and the E5/E6 scripts were committed on 18 Dec at 04:57.
   - The scorer `claims.py` was committed at 08:15, and the TCP-CI results at 10:26.
2. **The pre-registration wasn't edited.** Since `6403da7`, docs/07 has only gained lines (48 added, 0 removed): three deviations, each committed before any result, plus a link to the results.
3. **`e4_frozen.json` is byte-identical** to the pre-registered version.
4. **Every code change between pre-registration and the results matches a recorded deviation:**
   - Deviation 1: file classifier;
   - Deviation 2: changed-file parse problems;
   - Deviation 3: memory engineering;
   - plus a faster, equivalent test-name mapping.
5. **The dev rerun required by Deviation 2 is identical to M6:** `e3_policies.csv` and `e3_policies_dev_v3.csv` hold the same rows.
6. **All ten verdicts reproduce** from the result files with independent code (table in §4).
7. **The docs' tables match their result files:**
   - docs/05: E2 baselines, calibration and ranking numbers;
   - docs/06: all 83 numbers of the main E3 table, intervals included;
   - docs/08: the scorecard;
   - docs/04: the E1 summary and the ablation table.
8. **E1 has no leakage.** The static analysis learns nothing. Defects4J's trigger tests are used only as the answer key. "Caught" is strict: *every* trigger class must be selected.

---

## 3. Findings

| # | Kind | Finding | Action |
|---|---|---|---|
| F1 | **Error** | docs/08 says "**5** of 10 confirmed". Its own scorecard, `claims_tcpci.csv`, and the audit's recomputation all give **6 of 10** (confirmed: C4, C6, C7, C8, C9, C10; not confirmed: C1, C2, C3, C5). The miscount was repeated in docs/08's milestone report, the README, the M7 commit message and later conversations. | Corrected in docs/08 and the README with a visible note. The commit message can't be changed; this file records the correction. |
| F2 | Wording | For C4, "P's curve" uses one α for both test windows, while the P@0.95 point used α tuned per window. So the point isn't on the curve: the curve's best at that time is 92.8%, the point itself is 93.7%. | The verdict doesn't depend on it: against the actual point, the cost-aware ranking (98.1%) still wins by far more than the 1-point margin. Say this in the paper. |
| F3 | Documentation gap | Commit `f2263ca` (feature table built in one array) isn't listed under Deviation 3. | Checked by reading the code: same formulas, including the zero-runs case. It's also covered by the byte-identical E3 check recorded in Deviation 3. Noted here. |
| F4 | Interpretation | **The SUBTYPE ablation's safety gain is not statistically significant.** USES-only misses 3 of 166 bugs (all JxPath), and there are no misses the other way. Exact McNemar test: p = 0.25. The cost effect is very uneven: the median per-bug difference is 0.6 points, the mean is 17.3, and 57 of 166 bugs differ by more than 10 points. The sample is fixed (the first 10 bugs per project), not random. | Paper: "SUBTYPE edges prevented 3 real misses (all in one project) and cost a lot for some projects. The safety difference is suggestive, not significant." Report the paired numbers, not only the two medians. |
| F5 | Validity | **E1 also served as the analyzer's test bench.** For example, the Gson `$`-name bug was found and fixed during E1 (docs/04 §6). So E1 is not a fully independent evaluation of the analyzer. | Threats to validity: "the fixes were general parser and resolution bugs, not tuning". The Csv/Cli/Codec fault study (roadmap item 4) should report the analyzer version it uses. |
| F6 | Reproducibility | **E1 ran before the analyzer changes of Deviations 1–2.** The current analyzer differs only in how it classifies `.java` files in resource or test-data folders, plus one extra reported field. The effect on Defects4J is probably small, but it hasn't been measured. | Re-run E1 with the current analyzer jar as the first step of roadmap item 4, and report any differences. |
| F7 | Interpretation | **100% caught, but at a median of 95% of test classes** (Csv: 72.7%). docs/04 says this clearly ("Safe, but almost no saving"). | In the paper, always give the selected share next to the catch rate. |
| F8 | Sample size | Failing jobs: RTPTorrent E2 test set **107**; E3 dev **330**; TCP-CI **733**. C9 passed by the smallest possible margin (10 of 19 projects; more than half was required). | State these sizes and intervals next to every result; call C9 "narrowly confirmed". |
| F9 | Corrections to my own summaries | I told you "5 of 10" (F1) and described the ablation as "91% vs 81% selected" (F4). | Corrected here. |

---

## 4. Independent recomputation of C1–C10 (TCP-CI, 733 failing jobs)

| ID | Rule (docs/07) | Recomputed values | Verdict | Stored |
|---|---|---|---|---|
| C1 | B5-calibrated **and** B5-balanced FULL ≥ 80% | 97.25% and 41.45% | not confirmed | same |
| C2 | B4 catch < target at 0.90 **and** 0.95 | 89.63% (< 90), 95.23% (≥ 95) | not confirmed | same |
| C3 | P closer to target than B4, **and** time CI above 0, at both targets | P's gap is larger at both targets | not confirmed | same |
| C4 | best cost-aware catch ≥ best P catch − 0.01 at P@0.95's time (60.37%) | 98.09% vs 92.77% | confirmed | same |
| C5 | B4-cost@0.99 catch ≥ P@0.95 − 0.02 **and** less time | 99.05% / 82.87% vs 93.72% / 60.37% | not confirmed (more time) | same |
| C6 | new-code catch ≥ other catch − 0.05 | 91.76% vs 95.40% | confirmed | same |
| C7 | B ≤ fixed+full + 0.01 **and** B slower, for cost@0.95 and p@0.95 (5 seeds) | 92.69% / 62.02% vs 95.58% / 43.58%; 95.53% / 76.39% vs 96.26% / 67.83% | confirmed | same |
| C8 | B_oracle catch < 0.95 | 93.18% | confirmed | same |
| C9 | pooled PR-AUC seen > LOPO, **and** seen wins in more than half of projects with ≥ 5 failing jobs | 0.2718 vs 0.2385; 10 of 19 | confirmed (narrowly) | same |
| C10 | LOPO further from target, **or** same catch at > 5 points more time | 93.73% both; time 47.05% vs 22.43% | confirmed | same |

**6 of 10 confirmed.** The script doesn't use `claims.py`; it reads the committed result files (§6).

---

## 5. What this means for the next milestones

**M13 (live selector): there is no single frozen threshold for P.**
- `e4_frozen.json` holds the settings of **method B** (online recalibration). C7 and C8 found that method B doesn't help.
- P's knob α was **tuned per project and test window** on that window's validation builds. At the 95% target: α = 0.079 in window A, 0.050 in window B on TCP-CI.
- What was frozen and tested is **P's procedure**:
  - fixed rules for Layers 0, 1 and 3;
  - α chosen on the project's own recent builds so the validation catch rate meets the target.
- So the honest port is that procedure, not a number copied from a table.

**Two more facts for M13:**
- **No trained model is saved.** The ML service only answers health checks, and the datasets aren't in this container. A live P needs the calibrated model trained again with the frozen code, seeds and settings on RTPTorrent + TCP-CI. That is training on data already used for evaluation, so it adds no new result and needs no new tuning. It is still a re-run that has to be logged.
- **A new repository has no history of its own.** For a brand-new repository like the trial, the tested setting is the *unseen-project* (LOPO) one from E5. There, the ranking transferred but the threshold didn't: it needed 47% of test time to keep its catch rate. So a live P on a new repository should start conservatively. The paper should present it as the E5 setting, not as the in-project results of E3.

**What the held-out evidence says about P itself:** C4 is confirmed. At the same test time, the plain cost-aware ranking caught more failing jobs than P with its layers. Putting P in the live system is fine as an engineering choice: its Layer 0 rules give safety guarantees that are easy to explain. But **the paper must not claim that P beats the cost-aware ranking**; the evidence says the opposite.

---

## 6. Reproducing this audit

The recomputation script used for §4 is `research/audit/claims_check.py`:

```bash
python3 research/audit/claims_check.py research/results
```

It prints one line per claim with the recomputed values and whether they match `claims_tcpci.csv`.
