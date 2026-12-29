# Paper plan and decision record

## Decision 7 (approved by the user, 2026-12-29)

**Title:** *Do Safety Mechanisms Help Predictive Test Selection? A Pre-registered Evaluation on Two CI Datasets*

**Replaces** the headline of Decision 5 (docs/01: "a calibrated, novelty-aware fallback makes predictive selection safer"). The evidence contradicts that headline (docs/paper/claims-review.md §2).

**Contributions:** as listed in docs/paper/claims-review.md §6:
1. a pre-registered held-out evaluation;
2. a negative result with a mechanism;
3. an exploratory cross-project and cold-start stress test;
4. supporting evidence on the static layer;
5. artifacts.

**Not claimed:** a new or better selection method; novelty of the platform; safety of selective testing; feature-group contributions (RQ1); calibration across many models; mutation or GitBug-Java results.

### Conditions attached to the approval

1. **The scope of the pre-registration must be stated in the abstract and the methodology.** It covers **only** the confirmatory TCP-CI evaluation (M7: claims C1–C10, docs/07, frozen before any held-out result). It does **not** cover every experiment in the paper. Each result keeps its own label:

   | Experiment | Label in the paper |
   |---|---|
   | E1 (Defects4J, static layer) | descriptive |
   | RQ1, RQ2 (RTPTorrent development set) | development set, exploratory |
   | M7 (TCP-CI, C1–C10) | **confirmatory, pre-registered** |
   | E7a, E7b (docs/16) | exploratory; pre-registered as an exploratory protocol, but not confirmatory (E7a re-uses a seen window; E7b is a stress test) |
   | Post-hoc diagnostics (e.g. docs/17 §4) | post-hoc, descriptive |

   Draft wording for the abstract (to be refined): *"Ten claims derived from a development dataset were pre-registered before a held-out dataset was analysed; six were confirmed. Further exploratory analyses…"*. Never write "a pre-registered study" without saying which part.
2. **No frozen experiment is changed**, and **no experiment is added** to strengthen the headline.

## Order of work

1. Systematic literature search (protocol: docs/paper/lit-search/protocol.md), before related work is drafted. **Status:** first pass done (516 records); author verification of 224 records pending; snowballing waits for the frozen verified set. Limitation to report: OpenAlex was the only database searched (IEEE Xplore, ACM DL and Scopus unreachable; see lit-search/search-log.md).
2. Finalise the results section (like-for-like table as exploratory; multiplicity statement).
3. Methodology, with the pre-registration scope statement above.
4. Introduction and related work.
5. Discussion and threats to validity.
6. Fix the flaky backend test before the final live trial.

Still open (not blocking the search): whether to publish the derived data tables, and whether the paper waits for live-trial evidence.
