# Recommended 15 journal papers for the main literature review (for author approval)

> **Status: RECOMMENDATION, NOT FINAL.** Prepared 2026-12-29. Nothing here is final until the author approves it. `screening.csv` and all audit records are unchanged. `protocol.md` has only the dated Deviation 3 addendum appended (2026-12-29); its frozen text is intact. This document builds on `journal-shortlist.md`; it does not replace it.

## Author decision log

- **2026-12-29:** the author accepted this list **as a recommendation only**. The last slot goes to **#365**, and **#185 stays the first reserve**. The author noted this is not a judgement that #185's journal is weaker: its full text was unavailable and it shows no public-data evidence, which makes it harder to assess.
- **What is complete:** bibliographic verification only (DOI, registered type, journal, year, authors, from Crossref). This does **not** establish research quality, peer-review standards, or whether a paper's methods support the claims summarised below. Those summaries come from abstracts.
- **What is not complete, and blocks "final":**
  1. author verification of each paper's screening decision;
  2. full-text reading of all 15, recorded in `journal-extraction.csv` (column labels in `journal-extraction-key.md`);
  3. ~~Deviation 3 recorded as a separate scope refinement~~ (done 2026-12-29: dated addendum at the end of `protocol.md` §9).

## Conditions this follows (agreed by the author, 2026-12-29)

1. The **main literature-review section** cites exactly 15 journal papers published 2016–2026 inclusive.
2. Datasets, benchmarks, tools, foundational methods and close 2026 work (including conference papers and preprints) are cited **separately** and do not count toward the 15.
3. The frozen systematic-search protocol and screening records stay as they are. The 15-paper selection is recorded as a separate scope refinement (draft below).
4. Every paper's DOI, publication type and year is checked before selection.
5. Title-only evidence cannot support a description of a paper's contribution.
6. Venue credibility is judged separately from relevance; a relevant paper is not rejected for its venue alone.

## What was checked, and how

- **Crossref** (the DOI registry) for all 25 papers below (the recommended 15 plus 10 reserves). For each paper it gave the registered type, journal, volume, issue, pages, dates and authors. These were compared field by field with OpenAlex.
  - All 25 are registered as `journal-article`.
  - Authors match in number and name.
  - Titles match. #356's only difference is HTML markup around "HybridCISave".
- **Year.** For six papers, OpenAlex gives the online-first year but the issue appeared later. Example: #407 went online in Dec 2021 but is in *EMSE* 27(2), March 2022. The **year to cite** below is the volume or issue year, as reference styles normally require. Every recommended paper falls inside 2016–2026 by either date.
- **Abstracts** came from OpenAlex, then arXiv. Publisher pages (Springer, ScienceDirect) were blocked or rendered by script, so they could not be read from here.
- **Full text.** Only #196 was obtained and read in full. The other papers' contributions below come from their **abstracts**. The table marks this, and each paper should still be read in full before related work is drafted.
- **Screening status.** All recommended papers are first-pass includes that the **author has not yet verified**. Before this selection is finalised, the author should confirm their screening decisions.

## Bibliographic verification (Crossref, 2026-12-29)

**Recommended 15:**

| # | Authors | Year to cite | Journal, vol(issue), pages/article | DOI | Crossref type | Title matches | Venue credibility (separate from relevance) | Full text |
|---|---|---|---|---|---|---|---|---|
| 407 | Rongqi Pan, Mojtaba Bagherzadeh, Taher A. Ghaleb, Lionel Briand | 2022 (online 2021, issue 2022); OpenAlex says 2021 ✓ | *Empirical Software Engineering* 27(2), 29 | 10.1007/s10664-021-10066-6 | journal-article | yes | Established SE journal | green OA (arXiv 2106.13891) |
| 515 | Tomasz Chojnacki, Lech Madeyski | 2026 ✓ | *Information and Software Technology* 194(–), 108062 | 10.1016/j.infsof.2026.108062 | journal-article | yes | Established SE journal | hybrid OA |
| 502 | Ahmadreza Saboor Yaraghi, Mojtaba Bagherzadeh, Nafiseh Kahani, Lionel C. Briand | 2023; OpenAlex says 2022 ✓ | *IEEE Transactions on Software Engineering* 49(4), 1615-1639 | 10.1109/tse.2022.3184842 | journal-article | yes | Top SE journal | green OA |
| 384 | Alireza Haghighatkhah, Mika Mäntylä, Markku Oivo, Pasi Kuvaja | 2018 ✓ | *Journal of Systems and Software* 146(–), 80-98 | 10.1016/j.jss.2018.08.061 | journal-article | yes | Established SE journal | green OA (arXiv 1809.00143) |
| 423 | Dusica Marijan | 2023 ✓ | *Software Quality Journal* 31(4), 1415-1438 | 10.1007/s11219-023-09646-0 | journal-article | yes | Established SE journal | green OA (arXiv 2204.10899) |
| 443 | Md Asif Khan, Akramul Azim, Ramiro Liscano, Kevin Smith, Yee-Kang Chang, Gkerta Seferi, Qasim Tauseef | 2024 ✓ | *IEEE Access* 12(–), 131556-131575 | 10.1109/access.2024.3459656 | journal-article | yes | Broad mega-journal, major publisher | gold OA |
| 405 | Khaled Walid Al-Sabbagh, Miroslaw Staron, Regina Hebig | 2022; OpenAlex says 2021 ✓ | *Journal of Systems and Software* 183(–), 111093 | 10.1016/j.jss.2021.111093 | journal-article | yes | Established SE journal | hybrid OA |
| 356 | Xianhao Jin, Francisco Servant | 2023 ✓ | *ACM Transactions on Software Engineering and Methodology* 32(4), 1-39 | 10.1145/3576038 | journal-article | yes (markup only) | Top SE journal | bronze (free to read) |
| 373 | Umut Altınışık | 2026 ✓ | *Mathematics* 14(18), 3276 | 10.3390/math14183276 | journal-article | yes | Broad journal (MDPI), not SE-specific | gold OA |
| 305 | Mircea Bădoi, Alexandra Bărcan, Alexandra Vultureanu-Albiși, Nicolae Țăpuș | 2026 ✓ | *Electronics* 15(17), 3854 | 10.3390/electronics15173854 | journal-article | yes | Broad journal (MDPI) | gold OA |
| 460 | Qingran Su, Xingze Li, Yuming Ren, Ruinan Qiu, Chunming Hu, Yongfeng Yin | 2025 ✓ | *Applied Sciences* 15(4), 2243 | 10.3390/app15042243 | journal-article | yes | Broad journal (MDPI) | gold OA |
| 406 | Yang Yang, Zheng Li, Ying Shang, Qianyu Li | 2023 (online 2021, issue 2023); OpenAlex says 2021 ✓ | *Journal of Software: Evolution and Process* 35(6), e2409 | 10.1002/smr.2409 | journal-article | yes | Established SE journal | closed (library) |
| 421 | Jackson Antonio do Prado Lima, Silvia Regina Vergilio | 2023 ✓ | *Journal of Software Engineering Research and Development* None(–), no page/article no. in Crossref | 10.5753/jserd.2023.2142 | journal-article | yes | Society SE journal (Brazilian Computer Society) | gold OA |
| 462 | P. Kalyani, C. Prakasa Rao, Bhargavi Goparaju, Kommu Kishore Babu, Purna Chandra Rao Kandimalla | 2025 ✓ | *Scientific Reports* 16(1), 1539 | 10.1038/s41598-025-31851-z | journal-article | yes | Broad mega-journal, major publisher | gold OA |
| 365 | Srinivasa Rao Kongarana, Ananda Rao A, Radhika Raju P | 2025 ✓ | *International Journal of Intelligent Engineering and Systems* 18(10), 868-887 | 10.22266/ijies2025.1130.55 | journal-article | yes | Less established; indexing not verified | hybrid OA |

**Reserves and replaced candidates (also verified):**

| # | Authors | Year to cite | Journal, vol(issue), pages/article | DOI | Crossref type | Title matches | Venue credibility (separate from relevance) | Full text |
|---|---|---|---|---|---|---|---|---|
| 185 | Husakovskyi Anatolii | 2025 ✓ | *Asian Journal of Research in Computer Science* 18(4), 410-415 | 10.9734/ajrcos/2025/v18i4628 | journal-article | yes | Less established; indexing not verified | diamond OA per OpenAlex, but journal site 403 and HAL has no file: not obtained |
| 469 | Nahlah A. Alrakban, Mubarak Alrashoud, M. Abdullah-Al-Wadud | 2025 ✓ | *IEEE Access* 13(–), 172435-172455 | 10.1109/access.2025.3617387 | journal-article | yes | Broad mega-journal, major publisher | gold OA |
| 401 | Yang Yang, Chaoyue Pan, Zheng Li, Ruilian Zhao | 2021 ✓ | *IEEE Access* 9(–), 36674-36688 | 10.1109/access.2021.3063232 | journal-article | yes | Broad mega-journal, major publisher | gold OA |
| 410 | Jackson A. Prado Lima, Willian D. F. Mendonça, Silvia R. Vergilio, Wesley K. G. Assunção | 2022 ✓ | *Empirical Software Engineering* 27(6), 133 | 10.1007/s10664-021-10093-3 | journal-article | yes | Established SE journal | closed |
| 444 | Enrique A. da Roza, Jackson A. do Prado Lima, Silvia R. Vergilio | 2024 ✓ | *Information and Software Technology* 171(–), 107444 | 10.1016/j.infsof.2024.107444 | journal-article | yes | Established SE journal | closed |
| 389 | Yang Yang, Zheng Li, Liuliu He, Ruilian Zhao | 2020 ✓ | *Journal of Systems and Software* 170(–), 110787 | 10.1016/j.jss.2020.110787 | journal-article | yes | Established SE journal | closed |
| 446 | Zhongsheng Qian, Qingyuan Yu, Hui Zhu, Jinping Liu, Tingfeng Fu | 2025; OpenAlex says 2024 ✓ | *Information and Software Technology* 179(–), 107654 | 10.1016/j.infsof.2024.107654 | journal-article | yes | Established SE journal | closed |
| 409 | Lukas Rosenbauer, David Pätzel, Anthony Stein, Jörg Hähner | 2022 ✓ | *SN Computer Science* 3(5), 373 | 10.1007/s42979-022-01255-1 | journal-article | yes | Broad CS journal (Springer) | closed (Augsburg repository copy unreachable) |
| 241 | Qiyuan Zhang, Lianke Zhou, Bo Sun, Nianbin Wang | 2027; OpenAlex says 2026 ✗ OUT OF RANGE | *Expert Systems with Applications* 333(–), 134273 | 10.1016/j.eswa.2026.134273 | journal-article | yes | Established applied-AI journal | closed |
| 196 | Karthik Paramasivam | 2025 ✓ | *International Journal of Computational and Experimental Science and Engineering* 11(2), no page/article no. in Crossref | 10.22399/ijcesen.5521 | journal-article | yes | Less established; indexing not verified | diamond OA: full text obtained and read |

**#241 date issue:** *Expert Systems with Applications* registers it in volume 333, issue dated **January 2027**. That is outside 2016–2026 by issue date, and it is title-only besides, so it is not recommended.

## The recommended 15, with evidence and reasons

Coverage key, from the protocol's literature questions:
- **LQ1** predictive or history-based test selection and prioritisation in CI.
- **LQ2** safety mechanisms that decide how much to run (thresholds, calibration, budgets, fallbacks).
- **LQ3** held-out or cross-project evaluation.

Links to our paper's RQs:
- **RQ1** what feature groups contribute.
- **RQ2** calibration.
- **RQ3–RQ5** whether safety layers help, and transfer to held-out data.

| # | Paper | Evidence for the contribution | Why it belongs | Covers |
|---|---|---|---|---|
| 407 | Pan, Bagherzadeh, Ghaleb, Briand. *Test case selection and prioritization using machine learning: a systematic literature review.* EMSE 2022 | Abstract (arXiv) | The reference map of ML-based selection and prioritisation (307 citations). It frames the whole field. | LQ1 |
| 515 | Chojnacki, Madeyski. *Test case prioritization: A systematic review using snowballing and TCPFramework…* IST 2026 | Abstract | The most recent systematic review. It adds an evaluation framework and new metrics (rAPFDc, ATR), relevant to how we measure. | LQ1, metrics |
| 502 | Yaraghi, Bagherzadeh, Kahani, Briand. *Scalable and Accurate Test Case Prioritization in CI Contexts.* TSE 2023 | Abstract | A major empirical ML study of TCP on 25 systems: comprehensive features, feature impact, model decay over time. **Dual role:** also the source of our held-out TCP-CI data (`tcpci.py` cites it). | LQ1, LQ3; RQ1, data |
| 384 | Haghighatkhah, Mäntylä, Oivo, Kuvaja. *Test prioritization in CI environments.* JSS 2018 | Abstract (arXiv) | Foundational evidence (6 projects) that failure history is a strong predictor. Supports TestPilot's history rule. | LQ1; RQ1 |
| 423 | Marijan. *Comparative study of ML test case prioritization for CI testing.* SQJ 2023 | Abstract (arXiv) | Compares ML predictors head to head for CI regression testing. Context for our model choice. | LQ1 |
| 443 | Khan et al. *Effectiveness of feature selection techniques… ML-based regression test prioritization.* IEEE Access 2024 | Abstract | 15 large projects. A third of the features matches or beats the full set. External evidence for RQ1, where we ran no feature ablation. | LQ1; RQ1 |
| 405 | Al-Sabbagh, Staron, Hebig. *Improving test case selection by handling class and attribute noise.* JSS 2022 | Abstract | Label and feature noise in learned test selection. A validity threat for any model trained on CI history, including ours. | LQ1; threats |
| 356 | Jin, Servant. *HybridCISave: A combined build and test selection approach in CI.* TOSEM 2023 | Abstract | Predicts and skips builds and tests, and combines several predictors **to be safer before skipping**. 100 projects. The closest journal work to our cost-versus-safety question. | LQ1, **LQ2** |
| 373 | Altınışık. *Context-aware sequential ranking for dynamic TCP in CI.* Mathematics 2026 | Abstract | Leakage-safe history, **conformal calibration** that changes how many tests are candidates, held-out evaluation on 4 Java projects, and a reported null result after Holm correction. The closest journal match to our design; it limits what we may call new. | LQ1, **LQ2**, LQ3; RQ2 |
| 305 | Bădoi, Bărcan, Vultureanu-Albiși, Țăpuș. *Multi-objective explainable AI for risk-aware test selection in multi-layer CI.* Electronics 2026 | Abstract | Risk-aware selection under a **configurable impact budget** (a how-much-to-run mechanism), replayed on public ABB data. Self-described as preliminary; change events are inferred from failures. | **LQ2** |
| 460 | Su, Li, Ren, Qiu, Hu, Yin. *Attention transfer RL for TCP in CI.* Applied Sciences 2025 | Abstract | Recent, well-cited RL method that adapts to dataset characteristics; 4 industrial datasets. Represents the RL line. | LQ1 |
| 406 | Yang, Li, Shang, Li. *Sparse reward for RL-based CI testing.* JSEP 2023 | Abstract | Addresses **low failure rates** in CI, which our data shares; 14 industrial datasets. Chosen as the one paper from this group's reward series (#389, #401, #406). | LQ1 |
| 421 | Prado Lima, Vergilio. *Evaluation of ranking-to-learn approaches for TCP in CI.* JSERD 2023 | Abstract | Compares RETECS and COLEMAN against an optimal ordering: 12 systems, 3 test budgets. Budgeted evaluation, like ours. Chosen as the one paper from this group (#410, #421, #444). | LQ1, LQ2 (budgets) |
| 462 | Kalyani et al. *BugPrioritizeAI for multimodal TCP.* Scientific Reports 2025 (vol. 16) | Abstract | Combines code changes, bug reports and test metadata, and targets **cross-project generalisation**. Relates to our E7 cold-start question. | LQ1, LQ3 |
| 365 | Kongarana, Rao, Raju. *DynaPrior: meta-learning… for data-constrained CI/CD TCP.* IJIES 2025 | Abstract | **Scarce history and cross-project adaptation**, plus rule-based "risk-aware promotion of critical tests" (a safety-style override). Evaluated on Apache Commons, Mozilla and an industrial suite. Chosen as the one paper from this group (#183, #365, #371). | LQ2, LQ3 |

Recency: 2018 ×1; 2022 ×2; 2023 ×5; 2024 ×1; 2025 ×3; 2026 ×3. **14 of 15 are from 2021–2026.** #384 is kept as a foundational 2018 paper.

Venue mix: 8 in established or top SE journals (TSE, TOSEM, EMSE, JSS ×2, IST, SQJ, JSEP); 1 in a society SE journal (JSERD); 5 in broad journals (IEEE Access, Scientific Reports, Applied Sciences, Electronics, Mathematics) and 1 in a less established journal (IJIES). #365's venue is less established. It is kept because its topic is relevant, not because of its venue.

## Changes from the provisional 15, and why

| Change | Reason |
|---|---|
| **Out: #444** (da Roza et al., IST 2024) → **in: #421** | #444 is title-only: no abstract in OpenAlex, Crossref or arXiv, and it is closed access. #421 is from the same group, has a verifiable abstract, is open access, and evaluates under test budgets. |
| **Out: #410** (Prado Lima et al., EMSE 2022) → **in: #305** | #410 is title-only and closed. Keeping one paper per group (#421) avoids overweighting one group. #305 fills a gap: the provisional 15 had only two how-much-to-run papers (#356, #373). |
| **Out: #389** (Yang et al., JSS 2020) → **in: #406** | #389 is title-only and closed. #406 is the same group's later paper with an abstract, and its sparse-reward focus matches our low failure rates. |
| **Out: #185** (Husakovskyi, AJRCOS 2025) → **in: #365** | This is not a venue judgement (condition 6). The full text of #185 could not be obtained (the journal site refused access; HAL holds metadata only). Its abstract describes module-level defect prediction compared against a manually maintained QA suite, with no public data. #365 covers two of our gaps, cold start and rule-based safety overrides, with evaluation on named public projects. **#185 is the first reserve.** If the author prefers a live-CI deployment study, swap #185 for #365. |
| Kept: #407, #515, #502, #384, #423, #443, #405, #356, #373, #460, #462 | All have verified abstracts and directly relevant contributions. |

## Reserves (ranked), and papers not recommended

| Rank | # | Paper | Status |
|---|---|---|---|
| 1 | 185 | Husakovskyi, AJRCOS 2025 | Author-included. Abstract available, full text not obtained. Swap for #365 if a live-CI study is preferred |
| 2 | 469 | AlRakban et al., IEEE Access 2025 (meta-DRL) | Abstract; would duplicate the RL line (#460, #406) |
| 3 | 401 | Yang et al., IEEE Access 2021 | Abstract; same series as #406 |
| — | 410, 444, 389, 446, 409 | Title-only and closed | **Need full-text verification** before any use (library access) |
| — | 241 | Expert Systems with Applications | Issue dated January 2027 (outside range), title-only |
| — | 196 | Paramasivam, IJCESEN 2025 | **Full text read** (14 pages). The author's own limitations section says: "The results are not a controlled field test, and this paper presents a model and validation framework." No empirical results; SAP-specific. **Recommendation: not in the 15.** The author's screening include (I1/I2 relevance) is unaffected. |

## Cited separately (outside the 15)

These come from `records.csv` or are already cited in the repository (`docs/01`, `rtptorrent.py`, `tcpci.py`). Nothing was added from memory.

**A. Datasets and benchmarks**
- RTPTorrent: Mattis, Rein, Dürsch, Hirschfeld. MSR 2020. doi:10.1145/3379597.3387458 (Crossref: proceedings-article). Dataset: Zenodo 10.5281/zenodo.3610998 (#506).
- Defects4J: Just, Jalali, Ernst. ISSTA 2014. doi:10.1145/2610384.2628055 (Crossref: proceedings-article).
- TCP-CI: cited through #502 (TSE 2023). If the author prefers #502 to count **only** as the dataset citation, the first reserve fills its slot.

**B. Foundational methods (conference papers; ineligible for the 15 by type)**
- #353 RETECS: RL for test prioritisation and selection in CI. ISSTA 2017, 10.1145/3092703.3092709.
- #386 Predictive Test Selection. ICSE-SEIP 2019, 10.1109/icse-seip.2019.00018.
- #105 Readily available information for regression test optimisation in CI. ISSTA 2021, 10.1145/3460319.3464834.
- #381 Learning for test prioritisation: an industrial case study. FSE 2016, 10.1145/2950290.2983954.
- Methodology references (calibration, conformal prediction, pre-registration) are not in the search records. They should be added from verified sources when the method section is written.

**C. Close 2026 related work (separate category; limits novelty claims)**
- #487 Direct transfer learning for cross-project TCP under cold start. IEEE AITest 2026 (conference), 10.1109/aitest70988.2026.00037.
- #213 Leakage-safe, cost-aware regression testing methodology. arXiv preprint, 10.48550/arxiv.2609.35834.
- #508 Auditing green builds (Figshare, 10.6084/m9.figshare.34103805); #239 auditable evaluation protocol for budgeted CI test selection (Zenodo, 10.5281/zenodo.23792429); #321 evaluation bias under partial feedback (Zenodo, 10.5281/zenodo.25620790); #514 (Zenodo, 10.5281/zenodo.23806928); #513 (Zenodo, 10.5281/zenodo.24429461); #497 reproducing learning-based TCP benchmarks (Zenodo, 10.5281/zenodo.23559702); #380 CIOM-CI benchmark (Zenodo, 10.5281/zenodo.23478323; OpenAlex gives year 2016, which looks wrong, so check it).
- Most of category C are **replication packages**, not papers. Before citing one, look for the paper it belongs to (planned in the snowballing step) and cite that paper if it exists. Otherwise cite the package as software or data.

## Draft scope-refinement record (to add to protocol §9 only after approval)

> **Deviation 3 (scope refinement for the paper's literature review, 2026-12-29).** The systematic search and screening described in §1–§8 were carried out as planned and are reported in full: records, screening decisions and verification. For space and focus, the paper's main literature-review section discusses a **purposive subset of 15 journal articles** (2016–2026). They were chosen from the screened includes by relevance to LQ1–LQ3, an implemented and empirically evaluated method, recency, and coverage of the paper's research questions. Venue credibility was assessed separately. The selection criteria and candidate list are in `journal-shortlist.md` and `journal-selection.md`. Datasets, foundational conference papers and close 2026 work are cited separately. This subset is a selection, **not** a systematic review of all evidence, and the paper says so.

This draft was superseded on 2026-12-29 by the dated addendum at the end of `protocol.md` §9, which is the version of record.

## Before the author finalises

1. ~~Decide between #365 and #185~~ (decided 2026-12-29: #365). Still open: whether #502 counts in the 15 or only as the dataset citation.
2. Verify the screening decision for each chosen paper (they are first-pass includes).
3. Read the full text of the 15 and fill in `journal-extraction.csv`. Library access is needed for #406.
4. ~~Add Deviation 3 to `protocol.md` §9~~ (done 2026-12-29). Mark this selection final only after steps 2 and 3.
