# Search log

Protocol frozen at commit 37e6352 before any record was retrieved.

## Retrieval 2026-12-29 13:16 UTC (OpenAlex)

- S1: 384 records; query `("test selection" OR "test case selection" OR "regression test selection" OR "test prioritization" OR "test case prioritization" OR "test prioritisation" OR "test case prioritisation") AND ("machine learning" OR "predictive" OR "prediction" OR "learning-based" OR "reinforcement learning" OR "history-based" OR "continuous integration") AND ("calibration" OR "calibrated" OR "confidence" OR "uncertainty" OR "conformal" OR "fallback" OR "safe" OR "safety" OR "risk" OR "threshold")`
- S2: 158 records; query `("test selection" OR "test case selection" OR "regression test selection" OR "test prioritization" OR "test case prioritization" OR "test prioritisation" OR "test case prioritisation") AND ("machine learning" OR "predictive" OR "prediction" OR "learning-based" OR "reinforcement learning" OR "deep learning") AND ("continuous integration" OR "CI pipeline" OR "CI build" OR "CI environment")`
- S3: 15 records; query `("RTPTorrent" OR "TCP-CI")`
- merged and de-duplicated: **516** studies (74 without an abstract in OpenAlex)

Paging: page-number paging (cursor paging needs an API key; protocol §9, deviation 2). Each string's unique records equal OpenAlex's reported count.

## First-pass screening 2026-12-29 (AI-assisted, not yet verified)

Screener: Claude, on title, type, venue and abstract (74 records have no abstract; these were judged on title and venue, and are marked U when unclear). Decisions: `screening.csv`; written by `research/litsearch/screen.py`.

| Stage | Count |
|---|---|
| Records screened | 516 |
| Include (first pass) | 124 |
| Uncertain (U) | 67 |
| Exclude | 325: X1 162, X2 129, X3 10, X4 23, X5 1, X6 0 |
| For human check (`verification.md`) | 224 = 124 includes + 67 U + 33 sampled excludes (10%, seed 0) |

Notes for the author's check:
- Rule applied consistently: data, software and replication-package records are **X4** (not a paper), and theses are **U** until we know whether a paper version exists (protocol X4). The X4 records that point to a relevant paper are marked "find the paper" for snowballing.
- **Records close to our own work (important for the novelty wording).** These must be followed to their papers and read in full before related work is drafted:
  - 508 Yavas, *Auditing Green Builds* (2026, figshare package): selective test-selection replay, completion-audit confidence bounds and release gates on **25 TCP-CI project histories**;
  - 239 and 321 Wang (2026, Zenodo packages): a frozen, auditable evaluation protocol for budgeted CI test selection with a pre-outcome-locked holdout; evaluation bias under partial feedback;
  - 213 Nasir (2026, arXiv): leakage-safe, cost-aware RTS with a pre-registered, budget-binding evaluation;
  - 373 Altınışık (2026, *Mathematics*): leakage-safe CI prioritisation with class-conditional conformal calibration;
  - 514 Özyaşlıol (2026, Zenodo) and 513 El-Ouridi (2026, Zenodo): frozen-protocol and leakage-controlled TCP studies (513 uses TCP-CI);
  - 487 Johnson (2026, AITest): cross-project cold-start TCP;
  - 497 Huang (2026, Zenodo): reproduction of learning-based CI TCP benchmarks;
  - 380 Ndlovu (Zenodo): leakage-audited CI TCP benchmark (OpenAlex year 2016 is wrong).
- Consequence, before any check: the paper must **not** claim to be the first pre-registered, leakage-controlled or safety-gated evaluation of predictive test selection, or the first to use TCP-CI for this. The claim has to be what these do not do, decided after reading them.

## Status and coverage limitation (2026-12-29)

- **Screening is not verified yet.** Snowballing, extraction and related-work drafting wait until the author has checked all 224 records in `verification.md`, resolved every U, applied the recheck rule, and frozen the result with `verify.py --freeze` (protocol §5 steps 3–4). Columns `author_decision`, `author_code` and `author_note` were added to `screening.csv` for this, so the first-pass decisions stay unchanged and agreement can be reported.
- **Coverage limitation: the search covers OpenAlex only.** IEEE Xplore, ACM Digital Library and Scopus were planned but are not reachable from this environment (Deviation 1). OpenAlex indexes most IEEE and ACM DOIs, but its search engine and abstract coverage differ (74 of 516 records have no abstract), so relevant studies may be missing. The paper must name OpenAlex as the only database searched, state this as a threat to validity, and must not describe the review as covering IEEE Xplore, ACM DL or Scopus. If the author exports results for the strings in `strings-for-databases.md` from those databases, the exports are merged and screened under the same protocol, and this note is updated.

## Author verification, batch 1 (2026-12-29)

- Decisions recorded by the author: #492 include (first pass X2 was wrong); #137, #152, #261, #336 exclude X2 (clarification C1); #327 exclude X4 (clarification C2; trace its paper).
- 6 verified so far; agreement 5 of 6; 1 wrongly excluded in the sample (#492, code X2).
- **Recheck rule applied** (`verify.py --expand`): the check list grew from 224 to **335** records (all 129 X2 excludes). First-pass columns are unchanged (checked against the previous commit).
- Clarifications C1 and C2 are recorded in protocol §9.
- Batch 1b: author excluded #114, #131, #294 (first pass: include) as X2 under clarification C2: simulation-scenario selection without evidence of regression testing across versions or code changes. Verified 9 of 335; first-pass false includes so far: 3.

## Evidence gathered for the rest of batch 1 (2026-12-29; no author decisions recorded)

- **#331** (SSRN preprint, no abstract in OpenAlex): SSRN refuses automated access (HTTP 403). The **abstract was retrieved from Crossref** (`api.crossref.org/works/10.2139/ssrn.7493624`). It describes CNN-based selection of failure-prone *generated* SDC simulation test cases (about 16,000 tests; compared with ITS4SDC, RoadGeom, DRVN), with no mention of software versions or code changes. The full text was not read.
- **#424** (Zenodo dataset, enhanced Westermo): a transformed copy of the Westermo nightly-test results data for test selection and prioritisation research. Underlying records found on OpenAlex: *The Westermo test results data set* (arXiv 10.48550/arxiv.2211.13622) and a related *The Westermo test system performance data set* (arXiv 10.48550/arxiv.2311.14510). Neither is in `records.csv`. A candidate for snowballing: *Dynamic Test Case Prioritization in Industrial Test Result Datasets* (10.1145/3644032.3644452). These are **snowballing candidates only**, screened later under the protocol, not added now.

## Note on reporting agreement

The agreement figures printed by `verify.py` are **interim**. They must not be reported as screening reliability until verification is complete. The final report states the procedure: a 10% random sample of excludes (seed 0); after a wrong exclusion was found in it (#492, X2), the check expanded to all X2 excludes; and every include and U was checked by the author. Agreement for the sampled excludes and for the expanded set are reported separately, because the expanded set was not a random sample.

## Author verification, batch 1c (2026-12-29)

- Author decisions recorded for 19 records: #1, #12, #54, #55, #74, #76, #100, #106, #194, #207, #300, #306, #315 exclude X1; #424 exclude X4 (dataset; Westermo papers are snowballing candidates only); #151, #230, #491 exclude X2; **#189 include** (first pass X2; methodological relevance to be assessed at full-text extraction); #331 exclude X2 (Crossref abstract only; full text unavailable).
- Second wrong exclusion in the random sample: #189 (X2). The recheck rule is already applied to X2.
- **Tool fix:** `verify.py` had counted every checked first-pass exclude as "sampled", which mixed the random sample with the expansion. It now rebuilds the seed-0 sample (the same draw as `screen.py`, confirmed identical to the original 33) and reports the random sample and the expansion separately. No decision was changed by the fix.
- Status: 28 of 335 verified; random sample 24 of 33; expansion 1 of 111; includes and U 3 of 191.

## Evidence for the last 9 random-sample excludes (2026-12-29; no author decisions recorded)

All nine have an OpenAlex abstract. Five of them (#75, #150, #214, #357, #369) name test prioritisation or risk-based test selection as one component of a broader framework. That is the same boundary the author drew between #189 (include: predictive test selection explicitly part of the architecture) and #491 (exclude: a minor part of a conceptual framework), so these should be decided on that same line. #219's title does not match its abstract (an OpenAlex/publisher metadata error); the abstract is about flaky-test prediction.

## Random sample complete (2026-12-29)

- Author decisions recorded for #75, #150, #214, #219, #291, #340, #357, #369 (exclude X2) and #329 (exclude X1). Only these nine rows changed; first-pass columns, `in_check` and earlier author decisions are unchanged (checked against the previous commit).
- **Random 10% sample of first-pass excludes (seed 0): 33 / 33 verified.** The author agreed with 31 exclusions and found 2 wrongly excluded studies (#189 and #492, both first-pass X2). By first-pass code the sample held X1 14, X2 18, X4 1; both errors are X2 (2 of 18). One further sampled record (#327) stayed excluded but its code changed from X2 to X4. This is the only random, unbiased estimate of first-pass false exclusions; it is small (n = 33) and is reported as such.
- The X2 expansion (111 records, not a random sample) is reported separately; 1 of 111 verified so far.

## X2 expansion, batch A (2026-12-29; evidence only, no author decisions recorded)

110 X2 excludes remain, outside the random sample, taken in records.csv order in batches of about 25. Batch A = #16, 25, 31, 32, 45, 52, 61, 62, 95, 102, 115, 124, 128, 129, 130, 142, 143, 148, 155, 156, 157, 158, 161, 162, 163. Records #62, #155 and #158 have no abstract in OpenAlex; Crossref (by DOI) and the arXiv API (by title) also returned none. They are flagged for the author to judge on title and venue or to investigate further.
- Batch A author decisions recorded (2026-12-29): all 25 exclude X2 (11 under C1; #62, #155, #158 on title and venue only, abstract unavailable). Only these 25 rows changed; integrity checks passed. Expansion: 26 / 111 verified, 26 agreements, 0 wrong exclusions so far. Random sample unchanged at 33 / 33 (31 agree, 2 wrongly excluded).

## X2 expansion, batch B (2026-12-29; evidence only, no author decisions recorded)

Batch B = #164, 165, 169, 170, 172, 177, 179, 181, 185, 186, 187, 188, 190, 191, 193, 196, 197, 203, 204, 209, 221, 222, 224, 226, 228. #197 and #203 have no abstract in OpenAlex or Crossref. Flagged for the author: #185 (abstract describes ML defect prediction driving test prioritisation in a Jenkins CI pipeline, evaluated over 12 releases: a probable wrong exclusion); #196 (change-level risk score driving test scope, no reported results); possible overlap of theses #162 (Y. Li) with #157, #177 and of #191 (X. Dang) with #163 (same authors, same topic).
- Batch B author decisions recorded (2026-12-29): **#185 and #196 include** (first pass X2); #188 and #179 exclude **X3**; the other 21 exclude X2 (#164, #177, #186, #191, #204 and #203 under C1; #197 and #203 on title and venue only, abstract unavailable). Only these 25 rows changed; integrity checks passed.
- Status: random sample unchanged at 33 / 33 (31 agree, 2 wrongly excluded: #189, #492). **Targeted expansion: 51 / 111 verified, 49 confirmed, 2 wrongly excluded (#185, #196).** These two are reported under the expansion, not the random audit.

### Possible related or duplicate publications (for later deduplication assessment)

Not removed from any count. The relationship is to be established (e.g. from the theses' publication lists) before PRISMA counts are finalised.

| Group | Records | Basis |
|---|---|---|
| D1 | #191 (thesis, X. Dang) and #163 (TSE 2024, X. Dang) | same author, same topic (test-input prioritisation for ML classifiers) |
| D2 | #162 (thesis, Y. Li) with #157 (EMSE 2024) and #177 (PACMSE 2025) | same author, same line of work (DNN test-input prioritisation) |
