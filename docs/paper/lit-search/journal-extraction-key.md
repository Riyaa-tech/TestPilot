# Key to the column labels in `journal-extraction.csv`

The definitions are copied **verbatim**, not paraphrased, from their sources:
- RQ1–RQ5: `docs/01-project-evaluation-report.md` §6, lines 374–378. This is the approved RQ table, unchanged since commit 78767de; the paper has no separate RQ-definition section yet.
- LQ1–LQ4: `docs/paper/lit-search/protocol.md` §1, lines 11–14 (frozen, commit 37e6352).

`relevance_RQn` and `relevance_LQn` record how a paper relates to that question, after full-text reading. Leave a cell empty if the paper is not relevant to it.

Headings in the results draft (`docs/paper/05-results.md`) use shorter forms of these questions (e.g. 5.3 "RQ2: how does calibration affect risk estimates and selection?"). Where the two differ, the definitions below govern this sheet.

## Research questions (verbatim)

| RQ | Question | Measure | Hypothesis |
|---|---|---|---|
| **RQ1** (replication) | How do static-dependency, history, change, and combined feature sets compare for predicting test failure? | PR-AUC, recall at fixed selection ratio, on time-ordered and leave-project-out splits | H1: combined ≥ best single group; **gain is largest for changes with little history** |
| **RQ2** (calibration) | Which models give well-calibrated failure probabilities, before and after calibration, within and across projects? | ECE, Brier score, reliability diagrams | H2: tree ensembles + isotonic calibration achieve lowest ECE; calibration degrades on unseen projects |
| **RQ3** (core) | Does the novelty-aware, risk-targeted fallback reduce missed failures compared with (a) no fallback and (b) fixed 80/50 thresholds, at matched test-time savings? | Change-level miss rate, fault-detection recall, % time saved; risk–savings curve | **H3: at equal average time saved, the proposed policy has a significantly lower change-level miss rate** |
| **RQ4** (cold start) | How do policies behave on changes that introduce new classes/methods/modules, and on projects with little history? | Miss rate and savings per change type / history bucket | H4: no-fallback ML misses disproportionately on new-code changes; the novelty trigger removes most of those misses at small cost |
| **RQ5** (generalization) | How well does a model trained on some projects work on unseen projects? | Leave-one-project-out metrics, calibration drift | H5: within-project > cross-project; fallback keeps miss rate near target even when accuracy drops |

## Literature questions (verbatim)

- **LQ1.** Which studies propose or evaluate *predictive* (learned or history-based) regression test selection or prioritisation, especially in continuous integration?
- **LQ2.** Which of these use **safety mechanisms** that decide *how much* to run, and how were those mechanisms evaluated? Examples: confidence or probability thresholds, calibration, uncertainty or conformal methods, risk budgets, rule-based full-suite fallbacks, novelty or cold-start triggers, online recalibration.
- **LQ3.** Which studies evaluate on **RTPTorrent** or **TCP-CI**, or across **held-out / unseen projects**?
- **LQ4.** Did any of them **pre-register** their analysis, or report negative results for such mechanisms?
