# Systematic literature search: protocol

Status: **FROZEN before any record was retrieved** (commit recorded in the search log). Changes after freezing are listed only as dated deviations in §9.

Purpose:
- find the prior work the paper must discuss (related work);
- decide which "first" or "novel" statements, if any, the paper may make (claims-review gap G1).

## 1. Review questions

- **LQ1.** Which studies propose or evaluate *predictive* (learned or history-based) regression test selection or prioritisation, especially in continuous integration?
- **LQ2.** Which of these use **safety mechanisms** that decide *how much* to run, and how were those mechanisms evaluated? Examples: confidence or probability thresholds, calibration, uncertainty or conformal methods, risk budgets, rule-based full-suite fallbacks, novelty or cold-start triggers, online recalibration.
- **LQ3.** Which studies evaluate on **RTPTorrent** or **TCP-CI**, or across **held-out / unseen projects**?
- **LQ4.** Did any of them **pre-register** their analysis, or report negative results for such mechanisms?

## 2. Sources

| Source | Access from this environment | Role |
|---|---|---|
| **OpenAlex** (api.openalex.org) | yes | **primary database**: indexes Crossref DOIs, so ACM, IEEE, Springer and Elsevier venues, plus arXiv |
| DBLP (dblp.org) | yes | completeness check for SE venues (titles only) |
| arXiv (export.arxiv.org) | yes | preprints |
| Semantic Scholar | rate-limited (HTTP 429) | optional; used only if it answers |
| **IEEE Xplore, ACM Digital Library, Scopus** | **no** (HTTP 401/403: need an institutional login or API key) | planned in docs/01, but not reachable from here. See §9, deviation 1 |

## 3. Search strings (piloted 2026-12-29 on OpenAlex: counts only, no records read)

Shared block **A** (topic):
`("test selection" OR "test case selection" OR "regression test selection" OR "test prioritization" OR "test case prioritization" OR "test prioritisation" OR "test case prioritisation")`

| ID | String (matched against title and abstract) | Pilot count |
|---|---|---|
| **S1** safety mechanisms | A AND `("machine learning" OR "predictive" OR "prediction" OR "learning-based" OR "reinforcement learning" OR "history-based" OR "continuous integration")` AND `("calibration" OR "calibrated" OR "confidence" OR "uncertainty" OR "conformal" OR "fallback" OR "safe" OR "safety" OR "risk" OR "threshold")` | 384 |
| **S2** predictive selection in CI | A AND `("machine learning" OR "predictive" OR "prediction" OR "learning-based" OR "reinforcement learning" OR "deep learning")` AND `("continuous integration" OR "CI pipeline" OR "CI build" OR "CI environment")` | 158 |
| **S3** datasets | `("RTPTorrent" OR "TCP-CI")` | 15 |
| S1 ∪ S2 | | 515 |

- No year limit; everything indexed up to the search date.
- All document types are retrieved; the type is used during screening.
- Other strings piloted and rejected: block A alone (6,632 hits, many outside software, e.g. medical test selection); A AND C without a prediction term (1,484, dominated by non-predictive RTS).

**Snowballing (one level, backward and forward)** from the included **seed set**: the included studies that (a) evaluate a safety mechanism (LQ2), or (b) introduce RTPTorrent or TCP-CI. A snowballed record enters screening only if its title or abstract matches block A.

The same strings are written out for IEEE Xplore, ACM DL and Scopus syntax in `strings-for-databases.md`, so they can be run with institutional access (§9).

## 4. Inclusion and exclusion criteria

**Include** a record if all hold:
- **I1** it is about software regression testing: selecting, prioritising or skipping tests of a program after a change;
- **I2** it proposes, evaluates or surveys a *predictive* method (learned, statistical or history-based), **or** a mechanism that decides how much of a test suite to run;
- **I3** it is a journal article, conference or workshop paper, or preprint, written in English.

**Exclude** with one reason code:

| Code | Reason |
|---|---|
| X1 | not software testing (medicine, statistics, psychology, hardware manufacturing test…) |
| X2 | software testing, but not regression selection or prioritisation (e.g. test generation, fault localisation, flaky-test detection only, test smells) |
| X3 | regression selection or prioritisation that is purely static, dynamic or coverage-based, with no prediction and no "how much to run" mechanism |
| X4 | not a study: editorial, proceedings front matter, abstract only, thesis (kept only if no paper version exists) |
| X5 | duplicate (same study; keep the most complete version) |
| X6 | not English |

When unsure, the record is marked **U** (uncertain) and goes to the human check.

## 5. Screening procedure

1. Records from S1–S3 are merged and de-duplicated by DOI, then by normalised title.
2. **First-pass screening by Claude (AI-assisted)**, on title and abstract. Each record gets include, exclude with a code, or U, plus a one-line reason. The decisions file records that the screener was an AI assistant.
3. **Human verification by the author:**
   - every include and every U;
   - a **random 10% sample of excludes** (seed 0), to estimate the false-exclusion rate.

   If the sample finds any wrongly excluded relevant study, **all** excludes with that code are re-checked.
4. Snowballing runs on the verified seed set and is screened the same way.
5. Full texts of included studies are read for data extraction. Where Claude can't access a full text, extraction is marked "abstract only", and the author completes it.

The paper reports screening counts per stage (PRISMA-style flow) and states that first-pass screening was AI-assisted and human-verified.

## 6. Data extraction (included studies)

Per study:
- citation (from the record, never typed from memory) and DOI;
- year, venue type;
- RTS or TCP; prediction method;
- safety mechanism type: none, fixed threshold, confidence or calibration, uncertainty or conformal, risk budget, full-suite rule, novelty or cold-start trigger, online recalibration;
- whether that mechanism was *evaluated separately* (ablation or comparison);
- datasets; held-out or cross-project evaluation (yes/no);
- pre-registration (yes/no);
- main finding about the mechanism (one sentence, from the paper);
- evidence level (full text / abstract only).

## 7. How results are used in the paper

- Related work cites only **included** studies, plus foundational references the author chooses and checks by hand.
- A "first" or "novel" statement is allowed only if the extraction table shows no included study doing the same thing. The wording then also says "to our knowledge, in the sources searched (OpenAlex, DBLP, arXiv[, IEEE Xplore, ACM DL, Scopus]) up to <date>".
- No citation is ever written from memory. Every reference in the paper must trace to a record in `records.csv` or to a hand-checked foundational reference.

## 8. Files

All in `docs/paper/lit-search/`:
- `protocol.md`: this file;
- `strings-for-databases.md`: the strings in IEEE, ACM and Scopus syntax;
- `search-log.md`: dates, exact queries, counts;
- `records.csv`: metadata only (id, DOI, title, venue, year, type, source string);
- `screening.csv`: decision, code, reason, screener, verified-by;
- `extraction.csv`.

Abstracts are kept out of git (publisher text); they stay in the session scratchpad and can be fetched again from OpenAlex by id.

Code: `research/litsearch/search.py`. It only fetches and merges records; it makes no decisions.

## 9. Deviations

1. **IEEE Xplore, ACM DL and Scopus are not reachable from this environment** (planned in docs/01). OpenAlex is the primary source instead. It covers the same publishers' DOIs, but its abstract coverage is incomplete and its search is not identical to theirs. **Mitigation:** the author can run the same strings (`strings-for-databases.md`) through institutional access and export the results. The exports are then merged and screened under this same protocol. The paper must name the sources actually searched.
2. **Paging method (2026-12-29, during retrieval).** OpenAlex now requires an API key for *cursor* paging; it offered to register one with the user's email, which we did not do without the user's consent. Retrieval uses OpenAlex's documented *page-number* paging instead, sorted by publication date, and checks that the unique records equal the reported count (S1 384, S2 158, S3 15: all complete). Strings, sources and criteria are unchanged.

### Clarifications made during verification (2026-12-29, by the author, after first-pass screening)

These sharpen I1 for borderline groups. They were decided after reading first-pass results, so the paper reports them as post-hoc clarifications of the scope, not as part of the frozen protocol.

- **C1. Neural-network test-input prioritisation or selection is excluded (X2).** Such studies choose data inputs to label or to evaluate a model, not regression tests of a program after a code change.
- **C2. Simulation-scenario selection (e.g. self-driving cars) is included only when** scenarios are selected or prioritised for regression testing across software versions or code changes. General scenario selection is excluded (X2), even when it uses machine learning. Applies to records #114, #131, #294, #327 (a data package, therefore X4, and its paper is traced separately) and #331.
- **Recheck rule triggered.** Sampled exclude #492 (first pass X2) was judged relevant by the author, so all 129 X2 excludes are checked by the author (protocol §5 step 3). No X2 exclusion stands on the first pass alone.

### Addendum (2026-12-29, by the author, after screening): Deviation 3, literature-review scope refinement

This addendum was written **after** retrieval and first-pass screening. It is **not** part of the frozen protocol (commit `37e6352`) and does not change §1–§8, the search strings, sources, criteria, screening procedure or any screening decision. It refines only how the paper's main literature-review section uses the screened studies.

1. **What changes.** The **main literature-review section** of the paper discusses a purposive subset of **exactly 15 journal articles** published **2016–2026 inclusive**. They are chosen from the screened includes by: direct relevance to LQ1–LQ3; an implemented method with empirical evaluation; recency (2021–2026 preferred, foundational 2016–2020 papers allowed); and coverage of the paper's research questions. Venue credibility is assessed separately from relevance, and a relevant paper is not rejected for its venue alone.
2. **What it is not.** The subset is a selection, **not** a systematic review of all evidence, and the paper says so. The systematic search and screening (§1–§8, Deviations 1–2, Clarifications C1–C2) are still carried out and reported in full.
3. **The cap applies only to the main literature-review section.** Dataset and benchmark papers (e.g. TCP-CI, RTPTorrent, Defects4J), foundational conference papers, tool references, methodology references, and relevant recent work (including 2026 conference papers, preprints and replication packages) may still be cited separately and do not count toward the 15. §7's citation rules still apply to every reference.
4. **Status: recommendation, not a final selection.** The recommended list is in `journal-selection.md` and the candidate pool in `journal-shortlist.md`. Bibliographic details (DOI, registered type, journal, year, authors) were checked against Crossref. This does not establish research quality, peer-review standards, or whether a paper's methods support its claims. Before the selection is final, two steps remain: (a) the author verifies each chosen paper's screening decision, since first-pass includes are not author decisions; (b) the author reads all 15 in full and records them in `journal-extraction.csv`.
5. **Recorded author decision (2026-12-29).** The last slot goes to **#365**, with **#185 as the first reserve**. This is **not** a judgement that #185's journal is weaker. #185's full text could not be obtained and it shows no public-data evidence, which makes it harder to assess.
