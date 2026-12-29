# TestPilot — Project Evaluation Report (Milestone 1, v1.0)

> **Note added 2026-12-29:** this is the original planning report and is kept as written. The evidence now contradicts hypotheses H3 and H4 below, and several planned contributions were not carried out. See the results-and-claims review: [docs/paper/claims-review.md](paper/claims-review.md).

**Project:** TestPilot — An Intelligent Regression Testing and Test Optimization Platform
**Type:** Final-year B.Tech CSE capstone (software system + research paper)
**Date:** 17 December 2026
**Status:** Evaluation and planning only. No code has been written yet.

> **How to read this report.** Every section ends with a short **"Decision"** box. Those boxes are what I recommend we do. Anything marked **⚠ Needs your agreement** changes the original research direction, so I will not act on it until you say yes.
>
> **Integrity note.** Section 4 lists papers. For each one I say whether I **checked it this session** (searched and confirmed title, authors, venue) or whether it comes **from my own knowledge and must be checked** before it goes into the paper. Never copy a citation into the paper that is still marked "check".

---

## Table of contents

1. [My understanding of TestPilot](#1-my-understanding-of-testpilot)
2. [Critical evaluation of the proposed workflow and the 80/50 policy](#2-critical-evaluation-of-the-proposed-workflow-and-the-8050-confidence-policy)
3. [Comparison with existing products](#3-comparison-with-existing-commercial-and-open-source-tools)
4. [Literature review](#4-literature-review)
5. [Research gap and novelty assessment](#5-research-gap-and-novelty-assessment)
6. [Recommended research questions and hypotheses](#6-recommended-research-questions-and-hypotheses)
7. [Is "≈400 projects / change examples" feasible?](#7-feasibility-of-400-projectschange-examples)
8. [Recommended dataset strategy](#8-recommended-dataset-collection-strategy)
9. [Evaluation of the ML models (incl. CNN and GNN)](#9-evaluation-of-the-proposed-ml-models)
10. [Recommended technology stack](#10-recommended-technology-stack)
11. [Proposed system architecture](#11-proposed-system-architecture)
12. [Major technical risks](#12-major-technical-risks-and-mitigations)
13. [Implementation roadmap](#13-realistic-implementation-roadmap)
14. [Final recommendation](#14-final-recommendation)
15. [References](#15-references)

---

## 1. My understanding of TestPilot

### 1.1 The problem in one example

Imagine a banking project with **2,000 tests** that take **40 minutes** to run. A developer changes one line in `InterestCalculator.java`. Today the CI pipeline runs all 2,000 tests. Probably only 30 of them can actually be affected by that line. The other 1,970 tests waste 39 minutes.

**Regression Test Selection (RTS)** means: *pick only the tests that could be affected by this change, and run those.*

The danger is the opposite mistake: if TestPilot skips a test that *would have failed*, a bug reaches production. In banking, that one missed test can cost far more than 39 minutes of CI time.

So TestPilot is really about a **trade-off**:

| Run more tests | Run fewer tests |
|---|---|
| Safer (fewer missed bugs) | Faster (less CI time, cheaper) |
| Slower, more expensive | Riskier |

### 1.2 What TestPilot does

1. Connects to a GitHub repository.
2. When code is pushed, it finds **what changed** (files, classes, methods).
3. It works out **which tests are related** to the change, using:
   - **Static dependencies:** "test `LoanServiceTest` uses class `InterestCalculator`" (found by reading the code, without running it).
   - **Runtime coverage:** "when `LoanServiceTest` ran last week, it executed lines in `InterestCalculator`" (found by running tests with a coverage tool).
   - **History:** "`LoanServiceTest` failed 4 times in the last 50 builds, often when files in `/interest/` changed".
4. A machine-learning model gives each test a score.
5. A **policy** turns the scores into a decision: run a small set, run a bigger set, or run everything.
6. GitHub Actions runs the chosen tests and sends the results back.
7. TestPilot stores the results, learns from them, and shows everything on a dashboard, including **why** each test was chosen.

### 1.3 The two deliverables

- **Software:** a working platform (GitHub App + backend + ML service + dashboard + reusable GitHub Action).
- **Research paper:** a question, a method, experiments on real data, honest results.

These two pull in different directions. The software wants many features. The paper wants **one clear, measurable idea** tested carefully. Much of this report is about keeping the software in service of the paper, not the other way round.

---

## 2. Critical evaluation of the proposed workflow and the 80/50 confidence policy

### 2.1 What is good about the proposed workflow

- Using **several evidence sources** (static, runtime, history) is the right instinct. Each one alone has known blind spots (Section 4).
- Having a **full-suite fallback** is excellent. Most academic ML papers do not have one; real products do.
- Treating **new code without history** as a special case is correct and important.
- Feeding results back into history ("continuous learning") is how industrial systems work.

### 2.2 Problems with the workflow as written

**Problem A — Push model vs pull model.**
The proposed flow is: GitHub webhook → TestPilot analyses → TestPilot "communicates the selection to GitHub Actions". But GitHub Actions starts by itself when code is pushed. If TestPilot must *start* the workflow, it needs write permission to trigger workflows, and if the webhook is lost or slow, CI breaks.

*Better:* a **pull model**. The repository's own workflow starts as normal on push. Its first step calls TestPilot: "which tests should I run for commit `abc123`?" If TestPilot answers in time, run those. **If TestPilot is down or slow, run the full suite.** The webhook is still used, but only to start analysis early and to feed the dashboard.

Example: TestPilot's server crashes on a Friday evening. With the push model, CI either hangs or runs nothing. With the pull model, CI quietly runs all tests and nobody is hurt.

**Problem B — Selection bias ("the system only learns from what it runs").**
If TestPilot skips `PaymentTest`, then `PaymentTest` never runs, so TestPilot never learns that it *would have failed*. Over time, the history data becomes biased towards the tests the model already likes. This is a well-known trap in learning systems.

*Fix:* periodically run the **full suite** anyway (for example nightly on `main`, plus a small random sample of commits). Develocity's PTS documents a similar "remaining tests" idea, running the skipped tests later ([Develocity PTS manual](https://docs.gradle.com/develocity/predictive-test-selection)). These full runs also give us **clean labels** for research.

**Problem C — Flaky tests.**
A flaky test passes and fails randomly on the same code. If history says "`EmailTest` fails 20% of the time", the model may think it is "risky" when it is actually just broken. Meta's paper and Develocity both explicitly filter flaky outcomes ([Machalica et al.](https://arxiv.org/abs/1810.05286); [Develocity](https://docs.gradle.com/develocity/predictive-test-selection)). TestPilot must detect flakiness (e.g. re-run a failed test once; if it passes on the same commit, mark that failure flaky) and exclude flaky failures from the "real failure" label.

**Problem D — Changes that are not Java code.**
Changing `pom.xml` (a library version), `application.yml`, a SQL migration, or a test resource file can break tests, but no Java dependency graph will show it. Datadog's documentation lists exactly these blind spots (library dependencies, compiler options, data files) for its own product ([Datadog TIA](https://docs.datadoghq.com/tests/test_impact_analysis/how_it_works/)). TestPilot needs **hard rules**: if a build file or CI config changes, run everything.

**Problem E — Running untrusted code.**
Building a Maven project runs plugins, and plugins are arbitrary code. So even *compiling* a user's repository on the TestPilot server is unsafe. The server must only **read** source code (parse it as text). Anything that needs compiling or running happens inside the user's own GitHub Actions runner, which is an isolated, throw-away VM.

**Problem F — Method-level granularity is costly.**
Tracking "which test method touches which method" is precise but expensive and fragile. Research tools such as Ekstazi and STARTS work at **class level** (test class ↔ source class) and found it a good cost/precision balance ([Gligoric et al. 2015](https://doi.org/10.1145/2771783.2771784); [Legunsen et al. 2016](https://doi.org/10.1145/2950290.2950361)). Maven Surefire also selects tests at class level (`-Dtest=LoanServiceTest`). **Recommendation:** select **test classes**, but still record changed **methods** as features and for explanations.

### 2.3 The 80% / 50% confidence policy — is it sound?

**Short answer: the idea is right, but the numbers and the meaning of "confidence" are not yet defined well enough to defend in a paper.**

#### Issue 1 — "Confidence" mixes up three different things

| Name | What it really means | Example |
|---|---|---|
| **Test relevance score** | How likely is *this test* to be affected / to fail on *this change*? (per test) | `LoanServiceTest`: 0.92 |
| **Decision confidence** | How sure are we that the *whole selected set* catches every failure? (per change) | "We estimate a 2% chance this selection misses a failing test" |
| **Knowledge coverage** | How much of the change do we even *understand*? (per change) | "40% of changed lines are in a brand-new class no test touches" |

The proposed table applies thresholds to one number, but the actions ("select a test" vs "run the full suite") belong to *different levels*. "Select this test" is a per-test action. "Run the full suite" is a per-change action. They need separate numbers.

#### Issue 2 — A model score is not a probability unless it is calibrated

A Random Forest might output 0.8 for many tests, but in reality only 55% of those tests fail. That model is **over-confident**. Neural networks are often badly calibrated ([Guo et al. 2017](https://proceedings.mlr.press/v70/guo17a.html)). Before "80%" can mean "80% likely", we must **calibrate** (Platt scaling or isotonic regression) and **measure** calibration (Expected Calibration Error, Brier score, reliability diagrams) on held-out data.

Example of a calibration check: take all test-change pairs the model scored between 0.7 and 0.8. If about 75% of them really failed, the model is well calibrated in that range.

#### Issue 3 — "Relevance" is not the same as "detects a defect"

A test can be highly relevant (it calls the changed method) but still pass, because the change was correct. Failures are rare: in many CI histories only a small percentage of builds fail. So we must decide what the **label** is:

- **Label L1 — "the test failed on this change"** (real, from CI history, flaky failures removed). Most honest, but rare.
- **Label L2 — "the test kills a mutant inserted into the changed code"** (derived, from mutation testing). Common and controllable, but mutants are artificial faults. Research shows mutants are a reasonable but imperfect substitute for real faults: about 73% of real faults were coupled to mutants in one study ([Just et al. 2014](https://doi.org/10.1145/2635868.2635929)).
- **Label L3 — "the test depends on the changed code"** (from static analysis or coverage). **Must not be used as the main label.** If the model's input features include static dependency, and the label is also static dependency, the model just learns to copy its own input. That is **circular validation**, which you asked me to avoid.

#### Issue 4 — Fixed thresholds of 80 and 50 are arbitrary

Why 80 and not 75 or 90? A reviewer will ask. The defensible approach is: **choose a target risk level, and let the data choose the threshold.**

For example: "For a banking project, we accept at most a 1% chance that a change's selection misses a failing test." We then find, on validation data, the score threshold that achieves that. A low-risk internal tool might accept 5%. Different projects get different thresholds, and the threshold is *derived*, not guessed.

#### Issue 5 — New code with no history

If a developer adds a brand-new `CryptoTaxCalculator.java`, there is no history and maybe no test touching it. A pure ML model, which mostly learns from history, will give every test a low score and might select almost nothing. This is the **cold-start** problem. The safe rule is: **"we don't know" must lead to "run more", never to "run less".**

### 2.4 Proposed replacement: a three-layer, risk-targeted policy

Here is a policy that keeps the spirit of your 80/50 idea (select → expand → full suite), but makes every step measurable.

**Layer 0 — Hard safety rules (no ML).** Run the full suite if any of these are true:
- A build or dependency file changed (`pom.xml`, `build.gradle`, `gradle.properties`, lock files).
- CI config, test infrastructure, or shared test resources changed.
- The analysis failed or timed out (e.g. parse error).
- The project has too little history (e.g. fewer than *N* full-suite runs; *N* is tuned, starting around 20).
- The change touches more than *X*% of modules (very large changes).
- The commit message or PR has a "run-all" label (developer override).

**Layer 1 — Mandatory set (no ML, always included).**
- New or modified test classes.
- Tests that statically depend on a changed class (direct dependency).
- Tests marked "always run" by the team (e.g. critical payment tests).

**Layer 2 — Risk-targeted ML selection.**
1. The model gives each remaining test a **calibrated failure probability** `p(t)`.
2. Sort tests by `p(t)` (or by `p(t) ÷ test duration`, to prefer cheap tests: the cost-aware variant).
3. Add tests until the **estimated miss risk** of the change drops below the target **α** (e.g. α = 1% for banking). A simple first estimate is `risk = 1 − Π (1 − p(t))` over the *skipped* tests. That formula assumes failures are independent, which is not true, so the real α-threshold is **tuned on validation data** to achieve the target miss rate empirically (a conformal-style calibration on held-out changes).
4. **Expansion:** if the change is "partially understood", add second-level dependencies (tests of classes that depend on the changed class) and tests that historically fail together with tests already selected.

**Layer 3 — Novelty-aware fallback.** Compute a **novelty score** for the change: the share of changed code that has *no* known test link (no static path, no coverage), plus signals for new modules, new external libraries, new public methods, changed method signatures. If novelty is above a tuned threshold, **or** if reaching α would require more than ~70% of total test time anyway, **run the full suite.** (If you must run 70%, the saving is small and the risk is not worth it.)

#### Worked example

Project: banking app, 400 test classes, full run 30 min, target α = 1%.

| Commit | What changed | What happens |
|---|---|---|
| A | Edits body of `InterestCalculator.calculate()` | Layer 1 picks 6 tests that call it. Layer 2 adds 9 more with high `p(t)` until estimated risk < 1%. **15 tests, ~3 min.** Decision: *Selective*. |
| B | Adds new method `applyPenalty()` used by 2 classes | Layer 1 picks 4. Novelty is moderate (new method, but inside a well-tested class). Expansion adds tests of the 2 calling classes and co-failing tests. **38 tests, ~6 min.** Decision: *Expanded*. |
| C | Adds a new module `crypto-tax/` with no tests touching it | Novelty very high. **Full suite, 30 min.** Decision: *Full (novelty)*. |
| D | Bumps `jackson-databind` version in `pom.xml` | Layer 0 rule. **Full suite.** Decision: *Full (build file)*. |

On the dashboard, you can still show three coloured bands that look like your original idea: **High / Medium / Low decision confidence.** But behind them is a defined number (estimated miss risk and novelty), not a hand-picked percentage.

> **Decision 2.** Use the pull model, class-level selection, flaky-test filtering, periodic full runs, and the three-layer risk-targeted policy above in place of fixed 80/50 thresholds.
> **⚠ Needs your agreement:** this replaces your fixed thresholds with *derived* thresholds. The 80/50 bands can remain as a *display* only.

---

## 3. Comparison with existing commercial and open-source tools

### 3.1 What each tool actually documents

**CloudBees Smart Tests (formerly Launchable).**
CloudBees acquired Launchable in August 2024 ([CloudBees press release](https://www.cloudbees.com/newsroom/cloudbees-acquires-launchable-to-boost-genai-efforts-across-devsecops); [SiliconANGLE](https://siliconangle.com/2024/08/07/cloudbees-acquires-ai-based-software-testing-startup-launchable/)); the product is now "CloudBees Smart Tests" ([product page](https://cloudbees.com/capabilities/cloudbees-smart-tests)). Launchable was originally described as learning from past test results and code changes to pick the tests most likely to fail. The current vendor material says it ranks tests by relevance to changed files using **GenAI-based semantic similarity**, and it offers a **"confidence curve"** showing how much testing is needed to catch failures ([vendor blog](https://www.cloudbees.com/blog/how-cloudbees-smart-tests-works)). These are vendor claims; I found no independent evaluation of the calibration of that curve.
**Important for us:** "confidence-based subsetting" already exists commercially. We cannot claim it as novel.

**Gradle Develocity Predictive Test Selection (PTS).**
Trains an ML model from the project's own Build Scan history (code changes + test outcomes), filters flaky outcomes, offers **Conservative / Standard / Fast** profiles, can run the skipped "remaining tests" later, and has a **simulator** to see predictions before enabling ([Develocity PTS manual](https://docs.gradle.com/develocity/predictive-test-selection)). Works for Gradle and Maven builds inside Develocity (commercial). Model internals are not public.

**Bazel.**
Not ML. Bazel knows the exact build dependency graph, so it can skip any test whose inputs did not change, and it caches test results. The open-source tool **bazel-diff** computes exactly which targets (including test targets) are affected between two commits ([Tinder/bazel-diff](https://pkg.go.dev/github.com/Tinder/bazel-diff)). Very safe and precise, but only for projects that use Bazel, which most Java projects on GitHub do not.

**Meta (Facebook) Predictive Test Selection.**
An internal system. Test selection is treated as learning a classifier that predicts how likely a test is to fail on a code change, trained on historical outcomes. Reported: catches over 95% of individual test failures and over 99.9% of faulty changes while running a fraction of tests; deployed at Facebook ([Machalica et al., arXiv 1810.05286](https://arxiv.org/abs/1810.05286); [Meta engineering blog](https://engineering.fb.com/developer-tools/predictive-test-selection/)). Not available as a product.

**Google TAP.**
Google's continuous testing system uses build-graph dependencies to find affected tests, and Google research studied history-based ("transition") selection at Google scale ([Memon et al. 2017](https://doi.org/10.1109/ICSE-SEIP.2017.16); [Leong et al. 2019](https://2019.icse-conferences.org/details/icse-2019-Software-Engineering-in-Practice/6/Assessing-Transition-based-Test-Selection-Algorithms-at-Google)). Internal only.

**Microsoft — Azure Pipelines Test Impact Analysis (TIA).**
A feature of the Visual Studio Test task. Uses which code each test touches to run only impacted tests. Mainly for managed (.NET) code; the test and the app must run on the same machine ([Microsoft Learn](https://learn.microsoft.com/en-us/vsts/build-release/test/test-impact-analysis)). Not ML-based in the documentation.

**Datadog Test Impact Analysis (formerly Intelligent Test Runner).**
Records **per-test code coverage**, then skips a test if it has passed before on a commit where all the files it covers were the same. Supports "unskippable" tests and a `ITR:NoSkip` override; changes to tracked non-code files trigger a full run. Documents its blind spots: library dependency changes, compiler options, external services, data files ([Datadog docs](https://docs.datadoghq.com/tests/test_impact_analysis/how_it_works/)). Coverage-based, not ML.

**Academic open-source tools.**
- **Ekstazi** — dynamic (runtime) class-level dependencies per test; safe RTS for Java ([Gligoric et al. 2015](https://doi.org/10.1145/2771783.2771784)).
- **STARTS** — static class-level dependencies from bytecode; Maven plugin ([Legunsen et al. 2016](https://doi.org/10.1145/2950290.2950361)).
- **HyRTS** — "hybrid" here means mixing **method and file granularity**, not mixing static + history ([Zhang 2018](https://doi.org/10.1145/3180155.3180198)). Worth knowing so we don't misuse the word "hybrid".
- **RETECS** — reinforcement learning for prioritization/selection in CI using history ([Spieker et al. 2017](https://doi.org/10.1145/3092703.3092709)).

### 3.2 Feature comparison table

Legend: ✅ documented, ⚠ partial / limited, ❌ not offered, ❓ not publicly documented.

| Feature | CloudBees Smart Tests (Launchable) | Develocity PTS | Datadog TIA | Bazel (+bazel-diff) | Meta PTS (paper) | Ekstazi / STARTS | **Proposed TestPilot** |
|---|---|---|---|---|---|---|---|
| GitHub integration | ✅ (CLI in any CI) | ⚠ (via build plugin) | ✅ (CI tracers) | ⚠ (manual) | ❌ internal | ⚠ (Maven plugin) | ✅ GitHub App + Action |
| Static dependency analysis | ❓ | ❓ | ❌ | ✅ (build graph) | ❓ | ✅ STARTS | ✅ |
| Runtime coverage analysis | ❓ | ❓ | ✅ per-test | ❌ | ❓ | ✅ Ekstazi | ⚠ optional (periodic) |
| Historical test analysis | ✅ (original design) | ✅ | ⚠ (pass history only) | ❌ | ✅ | ❌ | ✅ |
| ML-based selection | ✅ (now GenAI similarity) | ✅ | ❌ | ❌ | ✅ | ❌ | ✅ (compared models) |
| Confidence-aware fallback | ✅ confidence curve | ⚠ profiles | ⚠ rules/overrides | n/a (exact) | ❓ | n/a (safe) | ✅ calibrated + novelty-aware |
| Cold-start / new-code handling | ⚠ (claims no history needed) | ❓ | ⚠ needs baseline | ✅ exact | ❓ | ✅ | ✅ explicit novelty score |
| Explanations per test | ❓ | ✅ ("why selected") | ⚠ | ⚠ | ❌ | ❌ | ✅ |
| CI/CD integration | ✅ | ✅ | ✅ | ✅ | ✅ internal | ⚠ | ✅ |
| Project analytics | ✅ | ✅ | ✅ | ❌ | n/a | ❌ | ✅ |
| Open, reproducible evaluation | ❌ (closed) | ❌ (closed) | ❌ | n/a | ⚠ (paper, closed data) | ✅ | ✅ **(our main difference)** |

**What this table tells us honestly:**
- As a *product*, TestPilot is **not novel**. Several mature products already do ML-based or coverage-based test selection with CI integration and dashboards.
- What is **missing** in public knowledge is an **open, reproducible evaluation** of how *calibrated* these confidence/fallback mechanisms are, and how they behave on **new code** and **unseen projects**. The commercial ones are closed; the academic ones are mostly either "safe" (no ML) or "ML without a fallback".

> **Decision 3.** Describe TestPilot in the paper as "an open research platform that implements and evaluates…", never as "the first intelligent test selection platform".

---

## 4. Literature review

### 4.1 Foundations

| # | Paper | Year / Venue | Objective & method | Data | Key result (as reported) | Limitations | Relation to TestPilot | Checked |
|---|---|---|---|---|---|---|---|---|
| F1 | Rothermel & Harrold, *A Safe, Efficient Regression Test Selection Technique* | 1997, ACM TOSEM. [doi:10.1145/248233.248262](https://doi.org/10.1145/248233.248262) | Defines **safe** RTS: select every test that could reach changed code, using control-flow graphs | Small C programs | Safe selection is possible and often cheaper than retest-all | Heavy analysis; pre-CI era | Defines "safe" — the gold standard our fallback protects | Check |
| F2 | Yoo & Harman, *Regression testing minimization, selection and prioritization: a survey* | 2012, STVR. [doi:10.1002/stvr.430](https://doi.org/10.1002/stvr.430) | Survey of minimization, selection, prioritization | Literature | Defines the vocabulary and metrics | Pre-ML-era | Terminology and related-work structure | Check |
| F3 | Gligoric, Eloussi, Marinov, *Practical RTS with Dynamic File Dependencies* (Ekstazi) | 2015, ISSTA. [doi:10.1145/2771783.2771784](https://doi.org/10.1145/2771783.2771784) | Class/file-level dynamic dependencies per test | Many Java projects, real revisions | Large time savings with safety; class level is a good trade-off | Needs instrumented runs | Our runtime-coverage baseline; justifies class granularity | Check |
| F4 | Legunsen et al., *An Extensive Study of Static RTS in Modern Software Evolution* (STARTS) | 2016, FSE. [doi:10.1145/2950290.2950361](https://doi.org/10.1145/2950290.2950361) | Compares static class- vs method-level RTS with dynamic RTS | Open-source Java projects | Static class-level RTS is competitive; method-level static can be unsafe/costly | Reflection breaks static analysis | Our **static baseline** (B2) | Check |
| F5 | Zhang, *Hybrid Regression Test Selection* (HyRTS) | 2018, ICSE. [doi:10.1145/3180155.3180198](https://doi.org/10.1145/3180155.3180198) | Mixes method- and file-level granularity | Java projects | Better precision at low overhead | "Hybrid" = granularity, not data sources | Avoid naming confusion | Check |

### 4.2 CI, history-based and industrial approaches

| # | Paper | Year / Venue | Objective & method | Data | Key result | Limitations | Relation | Checked |
|---|---|---|---|---|---|---|---|---|
| C1 | Elbaum, Rothermel, Penix, *Techniques for Improving Regression Testing in CI Development Environments* | 2014, FSE. [doi:10.1145/2635868.2635910](https://doi.org/10.1145/2635868.2635910) | History windows (recent failures, recent execution) for selection/prioritization | Google dataset (released) | Simple history heuristics are cheap and effective in CI | Heuristic, not learned | Our **history baseline** (B3) idea | Check |
| C2 | Memon et al., *Taming Google-Scale Continuous Testing* | 2017, ICSE-SEIP. [doi:10.1109/ICSE-SEIP.2017.16](https://doi.org/10.1109/ICSE-SEIP.2017.16) | Analyses test transitions in Google TAP; history- and dependency-based skipping | Google internal | Most affected tests rarely change outcome; history is predictive | Internal data | Motivation: most selected tests pass | Check |
| C3 | Spieker et al., *RL for Automatic Test Case Prioritization and Selection in CI* (RETECS) | 2017, ISSTA. [doi:10.1145/3092703.3092709](https://doi.org/10.1145/3092703.3092709) | Reinforcement learning on test history | Industrial datasets (ABB, Paint Control, IOF/ROL) | RL learns useful prioritization from history only | No code/dependency info | ML baseline family | Check |
| C4 | Machalica, Samylkin, Porth, Chandra, *Predictive Test Selection* | 2019, ICSE-SEIP. [arXiv:1810.05286](https://arxiv.org/abs/1810.05286) | Classifier predicts P(test fails \| change), trained on history; handles flakiness | Facebook internal | >95% of individual test failures and >99.9% of faulty changes caught (paper's abstract) | Closed data; uses boosted decision trees (**verify model detail in Sec. 4 of paper**) | **Closest prior work**; our ML-without-fallback baseline (B4) | ✅ title/authors/venue/claims |
| C5 | Leong, Singh, Papadakis, Le Traon, Micco, *Assessing Transition-based Test Selection Algorithms at Google* | 2019, ICSE-SEIP. [link](https://2019.icse-conferences.org/details/icse-2019-Software-Engineering-in-Practice/6/Assessing-Transition-based-Test-Selection-Algorithms-at-Google) | Evaluates history-based selection at Google | Google internal | (read paper for numbers) | Closed | History baselines | ✅ exists |
| C6 | Labuschagne, Inozemtseva, Holmes, *Measuring the cost of regression testing in practice* | 2017, FSE. [doi:10.1145/3106237.3106288](https://doi.org/10.1145/3106237.3106288) | Studies Travis CI test failures in Java projects | Open-source Java + Travis | Many CI failures are not caused by code faults (flaky/env.) | Travis-era | Justifies flaky filtering | Check |
| C7 | Elsner, Hauer, Pretschner, Reimer, *Empirically Evaluating Readily Available Information for Regression Test Optimization in CI* | 2021, ISSTA. [doi:10.1145/3460319.3464834](https://doi.org/10.1145/3460319.3464834) | Compares feature sources (test history, change metadata, etc.) with ML for selection/prioritization | Industrial + open-source | Test-history features tend to outperform change-based features; limiting training data can help | Excludes deep static analysis by design | **Directly overlaps our RQ1** — we must cite and compare | ✅ |
| C8 | Bertolino et al., *Learning-to-rank vs ranking-to-learn* | 2020, ICSE. [doi:10.1145/3377811.3380369](https://doi.org/10.1145/3377811.3380369) | Compares ML (incl. learning-to-rank, RL) for prioritization in CI | Open-source Java projects | Compares many algorithms fairly | Prioritization, not selection | Model-comparison design template | Check |
| C9 | Yaraghi, Bagherzadeh, Kahani, Briand, *Scalable and Accurate Test Case Prioritization in CI Contexts* | 2023, IEEE TSE 49(4). [arXiv:2109.13168](https://arxiv.org/abs/2109.13168) | ML prioritization with features from 5 data sources (build logs, test code, VCS history, …) | **Public:** 25 Java projects, 21.5k builds, 2.5k failed ([Zenodo](https://zenodo.org/record/6415365)) | Rich features improve accuracy; publishes tools | Travis-era, prioritization | **Candidate dataset**; feature ideas | ✅ |
| C10 | Pan, Bagherzadeh, Ghaleb, Briand, *Test case selection and prioritization using ML: a systematic literature review* | 2022, EMSE 27(2). [arXiv:2106.13891](https://arxiv.org/abs/2106.13891) | SLR of 29 primary studies (2006–2020) | Literature | Most techniques use **only history**; reproducibility is weak | Up to 2020 | Shows gap in combined features + reproducibility | ✅ |
| C11 | Mattis, Rein, Dürsch, Hirschfeld, *RTPTorrent: An Open-source Dataset for Evaluating Regression Test Prioritization* | 2020, MSR. [doi:10.1145/3379597.3387458](https://doi.org/10.1145/3379597.3387458) | Public dataset | 20 Java projects, >100k Travis jobs, 9 years ([Zenodo](https://zenodo.org/records/3610999)) | Includes baselines | Travis-era; no coverage | **Candidate dataset** | ✅ |
| C12 | Jungwirth, Nömmer, Stahlbauer, Apel, Fraser, *Predictive Test Optimization Without Historical Failure Data* | 2026 preprint, [arXiv:2611.18574](https://arxiv.org/abs/2611.18574) | Uses **co-evolution labels** (tests and code changing together) instead of failure labels | 3 large projects (industry + OSS) | Near failure-based performance (APFD 0.88); robust to flaky noise | Preprint; 3 projects | **Very relevant to cold start**; alternative labelling | ✅ (preprint, check peer review) |

### 4.3 Datasets, faults and methodology

| # | Paper | Venue | Why it matters | Checked |
|---|---|---|---|---|
| D1 | Just, Jalali, Ernst, *Defects4J* | ISSTA 2014. [doi:10.1145/2610384.2628055](https://doi.org/10.1145/2610384.2628055) | Real Java bugs with **fault-revealing tests**. v2.0: 835 bugs, 17 projects. *Correction (M4): the current framework (commit 8c16da8) lists **854 active** bugs + 10 deprecated; see docs/04* | ✅ counts |
| D2 | Saha et al., *Bugs.jar* | MSR 2018. [doi:10.1145/3196398.3196473](https://doi.org/10.1145/3196398.3196473) | 1,158 bugs from 8 Apache Java projects | ✅ counts |
| D3 | Madeiral et al., *Bears* | SANER 2019 | 251 bugs / 72 projects originally; **only 118 still reproducible (Sep 2023)** because dependencies disappeared ([repo](https://github.com/bears-bugs/bears-benchmark)) — a warning about "dependency rot" | ✅ counts |
| D4 | Karampatsis & Sutton, *ManySStuBs4J* | MSR 2020 | Large set of single-statement bug fixes; **no test execution** → not directly usable for RTS | Check |
| D5 | Just et al., *Are mutants a valid substitute for real faults?* | FSE 2014. [doi:10.1145/2635868.2635929](https://doi.org/10.1145/2635868.2635929) | 73% of 357 real faults coupled to mutants → mutants are a reasonable but imperfect proxy | ✅ |
| D6 | Luo et al., *An empirical analysis of flaky tests* | FSE 2014 | Causes of flakiness | Check |
| D7 | Guo et al., *On Calibration of Modern Neural Networks* | ICML 2017 | Neural nets are often over-confident; temperature scaling | Check |
| D8 | Angelopoulos & Bates, *A Gentle Introduction to Conformal Prediction* | [arXiv:2107.07511](https://arxiv.org/abs/2107.07511) | Distribution-free guarantees from held-out calibration; needs exchangeability (CI history is time-ordered → guarantees are approximate) | ✅ |
| D9 | Arcuri & Briand, *A practical guide for using statistical tests to assess randomized algorithms in SE* | ICSE 2011 | Wilcoxon / Mann-Whitney, Vargha–Delaney A12 effect size | Check |
| D10 | Beller, Gousios, Zaidman, *TravisTorrent* | MSR 2017 | Build-level CI data (not test-level) | Check |
| D11 | Silva, Saavedra, Monperrus, *GitBug-Java* | MSR 2024. [arXiv:2402.02961](https://arxiv.org/abs/2402.02961) | Recent, reproducible Java bugs (newer than Defects4J → less "memorised" by tools) | Exists ✅; **check counts** |

### 4.4 What the literature says, in plain words

1. **Safe RTS (static or dynamic) works and is old.** We will not beat it on safety; we use it as a baseline and as Layer 1.
2. **History is very predictive in CI.** Several studies (C1, C2, C7) find test history beats change features. So RQ1 in its original form ("does combining help?") has been partly answered already, at least for history vs metadata.
3. **ML-based predictive selection is deployed in industry** (C4, Develocity, Launchable).
4. **Most ML studies use only history and have weak reproducibility** (C10).
5. **Cold start / no-failure-history** is a recognised, current problem (C12, 2026).
6. **Calibration and principled fallback** are discussed in ML generally (D7, D8), and commercial tools expose "confidence", but I did **not** find a peer-reviewed study that evaluates calibrated, novelty-aware fallback for RTS on open data. I found one unreviewed thesis-stage GitHub repository exploring conformal prediction for predictive test selection ([NureMartynovBohdan/predictive-test-selection-ci](https://github.com/NureMartynovBohdan/predictive-test-selection-ci)), which shows the idea is "in the air". **This absence must be confirmed by a systematic search in Milestone 1** (IEEE Xplore, ACM DL, Scopus, with a documented search string), not just by my searches.

---

## 5. Research gap and novelty assessment

### 5.1 Is the original research question novel?

> *"Can dependency-aware and history-aware test selection reduce regression testing time while maintaining high fault-detection rates?"*

**Honest verdict: not novel enough on its own.** The answer "yes" is already shown by industrial systems (C2, C4) and by studies comparing information sources (C7). A reviewer would say: "This is known."

| Original RQ | Verdict | Why |
|---|---|---|
| RQ1 static + history vs each alone | ⚠ Partly done (C7, C9) | Still useful as a **replication** on open data, but not the contribution |
| RQ2 time saved at high fault detection | ⚠ Standard outcome metric | Every RTS paper reports this; it is a metric, not a question |
| RQ3 confidence-aware fallback reduces risk | ✅ **Most promising** | Commercial tools have it, but open, calibrated evaluation appears missing |
| RQ4 which ML algorithm is best | ⚠ Done many times (C8, C10) | Useful as a component, not the headline |
| RQ5 cross-domain generalization | ⚠ Interesting but hard to do credibly | Few public projects per domain (e.g. banking) with good tests |

### 5.2 Candidate novelty directions, assessed

| Direction | Already done? | Feasible for students? | Research value | Verdict |
|---|---|---|---|---|
| Confidence-**calibrated** hybrid selection | Calibration rarely reported in RTS papers | Yes | High | ✅ **Core** |
| **Novelty-aware** fallback for new code (cold start at the *code* level) | C12 tackles cold start at the *project* level (no failure history); code-level novelty as a fallback trigger seems unexplored | Yes | High | ✅ **Core** |
| Adaptive expansion (dependency distance 2 + co-failure) | Pieces exist | Yes | Medium | ✅ Part of method |
| Cost-aware selection (`p ÷ time`) | Known in prioritization | Yes | Low–medium | ✅ Small variant |
| Explainable selection decisions | Products show "why"; little evaluation | Yes (engineering) | Medium (but hard to *evaluate* rigorously) | ✅ Implement, don't make it a research claim |
| Cross-project generalization | Partly studied for defect/flaky prediction | Yes, with leave-project-out | Medium | ✅ As RQ, not headline |
| Domain-aware risk (banking vs e-commerce) | Little work | **Weak**: too few comparable projects per domain | Low credibility | ❌ Drop as a research claim; keep "risk target α per project" instead |
| GNN over dependency graph | Some work on graph-based TCP | Risky (small data) | Uncertain | ❌ Not core (see Section 9) |
| LLM/semantic similarity selection | Vendor uses it (Smart Tests); new research appearing | Possible | High but fast-moving | ⏸ Optional baseline only, if time allows |

### 5.3 Recommended gap and contribution

**Strongest defensible research gap (one sentence):**
> ML-based predictive test selection is used in industry with "confidence" settings and full-suite fallbacks, but there is little open, reproducible evidence on **whether the confidence scores are calibrated** and **whether a fallback triggered by code-level novelty and estimated miss-risk actually prevents missed failures**, especially for changes that introduce new code and for projects the model has never seen.

**The specific novelty we implement:**
> **A risk-targeted, novelty-aware selective-prediction policy for regression test selection:** calibrated per-test failure probabilities + a change-level novelty score + a held-out-calibrated risk threshold, which decides between *selective*, *expanded* and *full* execution.

In ML terms, this is **selective prediction / learning to abstain** applied to RTS: the model is allowed to say "I don't trust myself here → run everything". The paper's main figure becomes a **risk–savings curve**: for each policy, how much test time is saved vs how many failing changes slip through.

**Realistic contribution split (as the paper must state):**

| Type | What we claim |
|---|---|
| **Implementation** | An open-source platform (GitHub App + Action + dashboard) that implements the policy end-to-end. Not novel as a product. |
| **Algorithmic** | The novelty-aware, risk-targeted fallback policy and its calibration procedure. Modest but concrete. |
| **Empirical** | (1) A replication of static vs history vs combined features on open Java data with leak-free splits; (2) calibration of 8+ models; (3) evaluation of the fallback on real faults (Defects4J/GitBug-Java) and mutation faults, with cold-start and cross-project analysis; (4) a released dataset + scripts. |

> **⚠ Needs your agreement (Decision 5):** shift the headline from "static + history works" to "calibrated, novelty-aware fallback makes predictive selection safer". Static + history stays as part of the method and as RQ1, but is framed as a replication.

### 5.4 Features to exclude (they add work without strengthening the research)

- **Kubernetes, Helm, Terraform** — no scaling need at capstone size (Section 10).
- **Domain-aware risk model** (banking vs e-commerce learned weights) — not enough data to support claims; replaced by a per-project risk target α.
- **CNN** on code — no justified input representation for our data size (Section 9).
- **GNN as a core model** — optional stretch only.
- **Multi-language support** (Tree-sitter for Python/JS) — Java only for v1.
- **Method-level test selection** — class level is enough (Section 2.2 F).
- **Running tests on TestPilot's own infrastructure** — GitHub Actions runners already isolate this.
- **Recording "developer identity" analytics** — privacy cost, no research value. Store GitHub login only where needed for access control.

---

## 6. Recommended research questions and hypotheses

**Main RQ:** *Can a calibrated, novelty-aware fallback policy make ML-based regression test selection safer — fewer missed failures at the same time saving — than fixed-threshold or no-fallback selection, including for new code and unseen projects?*

| RQ | Question | Measure | Hypothesis |
|---|---|---|---|
| **RQ1** (replication) | How do static-dependency, history, change, and combined feature sets compare for predicting test failure? | PR-AUC, recall at fixed selection ratio, on time-ordered and leave-project-out splits | H1: combined ≥ best single group; **gain is largest for changes with little history** |
| **RQ2** (calibration) | Which models give well-calibrated failure probabilities, before and after calibration, within and across projects? | ECE, Brier score, reliability diagrams | H2: tree ensembles + isotonic calibration achieve lowest ECE; calibration degrades on unseen projects |
| **RQ3** (core) | Does the novelty-aware, risk-targeted fallback reduce missed failures compared with (a) no fallback and (b) fixed 80/50 thresholds, at matched test-time savings? | Change-level miss rate, fault-detection recall, % time saved; risk–savings curve | **H3: at equal average time saved, the proposed policy has a significantly lower change-level miss rate** |
| **RQ4** (cold start) | How do policies behave on changes that introduce new classes/methods/modules, and on projects with little history? | Miss rate and savings per change type / history bucket | H4: no-fallback ML misses disproportionately on new-code changes; the novelty trigger removes most of those misses at small cost |
| **RQ5** (generalization) | How well does a model trained on some projects work on unseen projects? | Leave-one-project-out metrics, calibration drift | H5: within-project > cross-project; fallback keeps miss rate near target even when accuracy drops |

**Statistics:** paired comparisons per change or per project (Wilcoxon signed-rank), effect size (Vargha–Delaney A12 or Cliff's δ), Holm correction for multiple comparisons, means **and** spread (median, IQR, 95% CIs), repeated runs (e.g. 5) for timing.

**Baselines (Phase 7 of your brief):**
B1 full suite · B2 static class-level RTS (STARTS-style) · B3 history heuristic (recent failures/transitions) · B4 ML selection without fallback (Meta-style) · B5 ML + fixed 80/50 thresholds (your original policy — a valuable baseline!) · **P: proposed** · (optional) B6 coverage-based (Ekstazi/Datadog-style) where coverage exists.

---

## 7. Feasibility of ≈400 projects/change examples

### 7.1 "400 projects" vs "400 change examples" — very different things

| Interpretation | Feasible? | Why |
|---|---|---|
| **400 projects**, each built, tested, with coverage + history | ❌ **No** | Old commits often no longer build (dependency rot: Bears lost >50% of its bugs). Each project needs manual build fixing. Typical RTS papers use 10–40 projects. |
| **400 change examples** (commit + full test outcomes + labels) | ✅ **Yes**, comfortably | Defects4J alone has 854 active real bugs (current framework; 835 in the v2.0 release); mined commits can add hundreds more |
| **Training data for ML** | ✅ already much larger | One change × 300 tests = 300 rows. 400 changes ≈ 100k+ (change, test) rows. Public CI datasets add hundreds of thousands more |

Also, per your own rule: **400 near-identical commits from one repository are not 400 independent examples.** We report results **per project**, and count projects as the unit for generalization claims.

### 7.2 Diversity of domains — the honest picture

Public Java projects with good test suites are mostly **libraries and frameworks** (Apache Commons, Jackson, jsoup, Mockito). Real domain applications are rarer. Some candidates I know of (to be checked for license, build-ability, and test quality in Milestone 5):

| Domain | Candidate open-source Java project (to verify) |
|---|---|
| Banking / fintech | Apache Fineract (core banking), Kill Bill (billing & payments) |
| Healthcare | OpenMRS Core |
| E-commerce | Broadleaf Commerce, Shopizer |
| Enterprise / general backend | Spring PetClinic variants, Apache projects, JHipster-generated apps |
| CMS | (to research) |

Expect **5–10 domains with 1–4 projects each**. That is enough to *describe* domain diversity, but **not enough to claim domain-specific effects statistically.** That is why "domain-aware risk" is dropped as a research claim (Section 5.4).

> **Decision 7.** Target: **~20–30 projects** and **≥400 evaluation changes** (≈150–300 real-fault changes from Defects4J/GitBug-Java + ≈200–400 mined commits with mutation faults), plus large public CI histories for training the history component.

---

## 8. Recommended dataset collection strategy

### 8.1 Survey of existing datasets

| Dataset | Source | Projects | Language | Versions / commits | Bugs | Test suites | Coverage | Exec. history | License | Suitability |
|---|---|---|---|---|---|---|---|---|---|---|
| **Defects4J v2** | [github.com/rjust/defects4j](https://github.com/rjust/defects4j) | 17 | Java | buggy/fixed pairs | 854 active (835 in v2.0; corrected in M4) | ✅ runnable, fault-revealing tests marked | can compute | ❌ | MIT (tool); projects' own | ✅ **Real-fault evaluation** (reverse the fix = "bug-introducing change") |
| **GitBug-Java** | [arXiv:2402.02961](https://arxiv.org/abs/2402.02961) | (check) | Java | recent bugs | (check) | ✅ reproducible | can compute | ❌ | check | ✅ Newer real faults |
| **Bugs.jar** | MSR 2018 | 8 | Java | — | 1,158 | ✅ | can compute | ❌ | check | ⚠ Extra real faults; build rot risk |
| **Bears** | [bears-benchmark](https://github.com/bears-bugs/bears-benchmark) | 72 | Java | — | 251 → 118 reproducible | ✅ | — | ⚠ Travis | check | ⚠ Shrinking |
| **ManySStuBs4J** | MSR 2020 | 1000s of repos | Java | bug-fix commits | very many | ❌ not executed | ❌ | ❌ | check | ❌ No test outcomes |
| **RTPTorrent** | [Zenodo](https://zenodo.org/records/3610999) | 20 | Java | >100k Travis jobs, 9 yrs | real CI failures | test-level results | ❌ | ✅ | check Zenodo | ✅ **History features + real failure labels** |
| **TCP-CI (Yaraghi et al.)** | [Zenodo](https://zenodo.org/record/6415365), [GitHub](https://github.com/Ahmadreza-SY/TCP-CI) | 25 | Java | 21.5k builds (2.5k failed) | real CI failures | ✅ + source + build logs | ❌ | ✅ | check | ✅ **Rich features, real failures** |
| **TravisTorrent** | MSR 2017 | ~1,300 | Java/Ruby | builds | — | build-level only | ❌ | ⚠ build-level | check | ⚠ Not test-level |

**Key limitation:** RTPTorrent and TCP-CI come from **Travis CI**, which most open-source projects stopped using around 2021. We can use the recorded data, but we **cannot re-run** those historical builds. That is fine for history features but means static/coverage features for those builds must come from checking out the code at that commit (possible for source analysis; no execution needed).

### 8.2 Our three-part dataset

```
Part A — Public CI history (REAL labels)     → train/evaluate the history + change model
   RTPTorrent + TCP-CI: real test failures per build, flaky noise to be filtered.
   We add static-dependency features by parsing each commit's source (no execution).

Part B — Real-fault evaluation set (REAL faults, reconstructed changes)
   Defects4J (+ GitBug-Java): reverse each fix patch → a change that introduces a known bug.
   Label: the officially "fault-revealing" tests. ~150–300 changes.

Part C — Mined commits + mutation faults (DERIVED labels, kept separate)
   20–30 GitHub Java projects (Maven/Gradle, JUnit, builds on JDK 17/21).
   ~15–20 commits each, stratified by change type (Section 5.2 of your brief).
   Run full suite per commit (in Docker, network off) → real pass/fail + time + per-test-class coverage.
   Inject PIT mutants ONLY into changed methods → "which tests detect this change's mutants".
```

Every record carries a `label_source` field: `real_ci`, `real_fault_reconstructed`, or `mutation_derived`. Results are **reported separately** for each. Nothing synthetic is mixed silently with real data.

### 8.3 Dataset schema (refined)

Three tables rather than one wide table (it avoids huge duplication):

**`changes`** — one row per change
`change_id, project_id, domain, repo_url, language, commit_sha, parent_sha, timestamp, label_source, change_types[] (e.g. METHOD_BODY, NEW_CLASS, SIGNATURE, NEW_DEPENDENCY, CONFIG, REFACTOR, BUGFIX), files_changed, classes_changed, methods_changed, new_classes, new_methods, new_fields, lines_added, lines_deleted, build_file_changed, novelty_score, history_depth`

**`change_test_pairs`** — one row per (change, test class) → the ML table
`change_id, test_id, static_distance (0 = tests changed class, 1, 2, ∞), n_static_paths, covered_changed_lines (if coverage), hist_fail_rate_last_k, hist_transitions, last_failure_age, co_change_count (test file changed together with changed files), test_duration_mean, test_is_new, test_is_flaky_flag, ..., label_fails (0/1), label_kills_mutant (0/1 or null)`

**`test_runs`** — raw observations
`run_id, change_id, test_id, outcome, duration_ms, rerun_outcome, flaky_detected, runner_env`

Plus a **`provenance`** file per project: license, URL, commit range, tool versions, date collected.

### 8.4 Quality and leakage rules

| Concern | Rule |
|---|---|
| Duplicates | Deduplicate identical diffs (cherry-picks, merge commits); drop merge commits by default. |
| Missing data | Coverage missing → feature = "unknown" with an indicator column, never filled with 0 (0 would falsely mean "no link"). |
| Normalization | Fit scalers on **training** folds only. Log-transform durations. |
| Imbalance | Class weights / threshold tuning; report PR-AUC. **No SMOTE before splitting** (it leaks). |
| **Time leakage** | History features computed **only from builds before** the change's timestamp. |
| **Repository leakage** | Two splits: (1) **time-ordered within project** (train on past, test on future); (2) **leave-project-out** (test projects never seen). Never random-shuffle commits. |
| Near-duplicate versions | Defects4J bugs of the same project stay in the same fold. |
| Circularity | Static dependency is a **feature**, never the **label**. Labels come only from execution (real or mutant). |
| Licenses | Only redistribute our **derived features + scripts**, not third-party source code; record each project's license. |
| Provenance | Every row traceable to repo + commit + tool version; dataset card (datasheet) published with the paper. |

---

## 9. Evaluation of the proposed ML models

### 9.1 What is the ML problem exactly?

Input: one **(change, test)** pair described by ~30–60 numeric features (Section 8.3).
Output: probability that this test fails on this change.

This is **tabular, imbalanced, binary classification** whose output is then used for **ranking and thresholding**. On tabular data like this, tree ensembles (Random Forest, Gradient Boosting) usually do best, and Meta's system also used tree-based models (to be confirmed from the paper text).

### 9.2 Model-by-model assessment

| Model | Include? | Why / notes |
|---|---|---|
| Logistic Regression | ✅ | Strong, interpretable baseline; naturally fairly calibrated |
| Decision Tree | ✅ | Interpretable; useful for explanations; usually weaker alone |
| Random Forest | ✅ | Strong on tabular data; needs calibration |
| Gradient Boosting (**LightGBM** or **XGBoost**) | ✅ (pick one primary, other optional) | Likely best accuracy; fast inference |
| SVM (RBF) | ✅ | Gives no probabilities natively → needs Platt scaling; slow on 100k+ rows (subsample or linear SVM) |
| k-Nearest Neighbours | ✅ | Simple baseline; slow inference; sensitive to scaling |
| Naive Bayes | ✅ | Very fast baseline; usually poorly calibrated |
| MLP | ✅ | The justified neural baseline for tabular features |
| **CNN** | ❌ **Not justified** | CNNs need grid/sequence input (images, token sequences). Our input is a feature vector. A CNN over raw code tokens of the diff would need far more labelled data than ~100k mostly-negative pairs, and would not use history at all. Including it "to increase model count" would weaken the paper. |
| **GNN** | ⏸ **Optional stretch** | The dependency graph *is* a graph, so a GNN is not absurd. But (1) we can capture most graph information as tabular features (shortest-path distance, number of paths, PageRank of changed classes) using NetworkX; (2) a GNN needs many graphs and labels to beat that; (3) it multiplies engineering time. Do it only if Milestone 6 finishes early, as an exploratory comparison. |
| Learning-to-rank (LambdaMART) | Optional | Natural for ranking; LightGBM supports it cheaply |

### 9.3 Fair experiment protocol

- Same features, same splits, same folds for every model.
- Hyperparameter tuning **inside** the training folds only (nested or time-respecting validation).
- Calibrate every model (Platt + isotonic), report before and after.
- Record training time, inference time per change (all tests), model size.
- Choose the final model by: recall at the target risk, calibration (ECE), cross-project stability, inference cost — **not accuracy** (with 2% positives, predicting "never fails" gets 98% accuracy).

### 9.4 Ablation (Phase 6.3), mapped to RQ1/RQ3

1. Static only · 2. History only · 3. Change only · 4. Static + History · 5. Static + History + Change · 6. (5) + calibration · 7. (6) + novelty-aware fallback = **proposed**.

---

## 10. Recommended technology stack

| Layer | Choice | Why | Rejected alternatives |
|---|---|---|---|
| Backend | **Java 21 + Spring Boot 3**, Spring Security, Spring Data JPA, **Flyway** migrations | You know Java; strong ecosystem for GitHub (`org.kohsuke:github-api`), JavaParser in-process | Node/Go: no benefit for you |
| Architecture style | **Modular monolith** (clear packages: `github`, `analysis`, `selection`, `history`, `api`) + separate ML service | Independent modules without the cost of many microservices | Full microservices: too much ops for a capstone |
| Code analysis | **JavaParser** (+ symbol solver) for AST and class/method diff; JGit for diffs | Reads source as text — safe, no build needed | Tree-sitter: only needed for multi-language; GumTree: optional for finer AST diff |
| Coverage (optional) | **JaCoCo** with per-test-class sessions, *run inside GitHub Actions* on periodic full runs | Standard for Java; Maven/Gradle plugins | Ekstazi: good, but less maintained |
| ML | **Python 3.12**, scikit-learn, LightGBM/XGBoost, pandas, NumPy, NetworkX; **FastAPI** inference service | Standard, reproducible | PyTorch: only for MLP/GNN (MLP is in scikit-learn); ONNX-in-Java: possible later |
| Experiment tracking | Config files + results in CSV/Parquet + Git; **MLflow** optional | Reproducibility without heavy infra | — |
| Database | **PostgreSQL 16** (JSONB for explanation "reasons") | Relational data, analytics queries | MongoDB: no benefit |
| Queue / cache | **No Redis at first.** Job queue table in Postgres (`SELECT … FOR UPDATE SKIP LOCKED`) | One fewer service; enough for webhook volume of a capstone | Redis/Kafka: add only if measured need |
| Frontend | **React + TypeScript + Vite + Tailwind + Recharts + TanStack Query** | Modern, common in industry (placement value) | — |
| Live updates | **Server-Sent Events** | One-way server→browser status is all we need; simpler than WebSocket | WebSocket: two-way, not needed |
| GitHub | **GitHub App** (not OAuth App, not PAT) | Fine-grained per-repo permissions, short-lived tokens | OAuth App: broad scopes |
| CI | **GitHub Actions**: TestPilot's own CI + a **reusable action** `testpilot/select` for user repos | Required by the project | Jenkins: off-scope |
| Containers | **Docker + Docker Compose** | Reproducible dev/demo; dataset mining in isolated containers | — |
| Monitoring | **Spring Actuator + Micrometer → Prometheus + Grafana** (light) | Gives *selection latency* metrics we need for the "overhead" result | — |
| Kubernetes / Helm | ❌ | One server, a few services, low load. K8s adds weeks of ops with zero research value. Mention as future work. | — |
| Terraform | ❌ | One VM; no infra to provision repeatedly | — |
| Deployment | One cloud VM (or student cloud credits) with Compose + **Caddy** (auto HTTPS); webhooks in dev via a tunnel (e.g. smee.io) | Webhooks need a public HTTPS URL | — |

---

## 11. Proposed system architecture

### 11.1 System overview

```mermaid
flowchart LR
  Dev[Developer] -->|git push| GH[(GitHub repo)]
  GH -->|webhook push / pull_request<br/>HMAC-SHA256 signed| API
  GH -->|triggers| GHA[GitHub Actions runner<br/>isolated VM]

  subgraph TP[TestPilot server - Docker Compose]
    API[Spring Boot backend<br/>modular monolith]
    ML[Python ML service<br/>FastAPI]
    DB[(PostgreSQL)]
    UI[React dashboard]
    API <--> DB
    API -->|features| ML
    ML -->|calibrated scores| API
    UI <-->|REST + SSE| API
  end

  GHA -->|1. POST /selections - OIDC token| API
  API -->|2. selected tests + reasons| GHA
  GHA -->|3. run selected tests<br/>mvn -Dtest=...| GHA
  GHA -->|4. upload JUnit XML results| API
  API -->|5. Check Run summary| GH
```

### 11.2 Components and responsibilities

| Component | Responsibility | Talks to |
|---|---|---|
| **GitHub integration module** | Verify webhook signatures, dedupe deliveries, manage App installation tokens, fetch commits/diffs/files (read-only), post Check Runs | GitHub API, job queue |
| **Analysis module** | Parse old/new versions of changed files with JavaParser; list changed classes/methods/fields; detect change types and novelty; build/update class dependency graph; discover test classes | DB |
| **History module** | Store test runs/results; flaky detection; compute history features (fail rate, transitions, last-failure age, co-change) | DB |
| **Selection engine** | Run Layer 0 rules → Layer 1 mandatory set → request scores from ML service → Layer 2 risk-targeted selection + expansion → Layer 3 fallback; produce **explanations** | ML service, DB |
| **ML service (Python)** | Load versioned model + preprocessing pipeline; return calibrated `p(t)` per test; expose model version | Backend only (internal network) |
| **API + auth** | REST API for Action and dashboard; GitHub login for users; OIDC verification for Actions | All |
| **Dashboard** | Projects, commit log, selection details with reasons, analytics charts | API |
| **Reusable GitHub Action** | Ask for selection (timeout → full suite), run tests with Maven/Gradle filters, upload results; periodic full runs | TestPilot API |
| **Research pipeline (offline, separate repo folder)** | Dataset mining in Docker, feature extraction, training, evaluation, reports | Shares feature code with ML service |

### 11.3 Data flow for one push

```mermaid
sequenceDiagram
  participant GH as GitHub
  participant API as TestPilot backend
  participant Q as Job queue (Postgres)
  participant ML as ML service
  participant A as Actions runner

  GH->>API: webhook push (sha=abc)
  API->>API: verify X-Hub-Signature-256, dedupe X-GitHub-Delivery
  API->>Q: enqueue analysis(repo, abc) -- 202 Accepted
  Q->>API: worker: fetch diff + files, parse, build features
  API->>ML: score(test features)
  ML-->>API: calibrated p(t) + model version
  API->>API: policy (L0..L3) -> selection + reasons, store
  A->>API: POST /selections {repo, sha=abc} (OIDC)
  alt ready within timeout
    API-->>A: SELECTIVE/EXPANDED: [tests], or FULL
  else not ready / error
    A->>A: run FULL suite (safe default)
  end
  A->>A: mvn test -Dtest=...
  A->>API: POST /runs/{id}/results (JUnit XML)
  API->>GH: Check Run "TestPilot: 42/400 tests, risk 0.8%"
```

### 11.4 Database schema (first draft)

```
users(id, github_id, login, created_at)
installations(id, github_installation_id, account_login, created_at)
repositories(id, installation_id, github_repo_id, full_name, default_branch,
             language, risk_target_alpha, enabled, created_at)
user_repo_access(user_id, repository_id, role)

commits(id, repository_id, sha, parent_sha, branch, pr_number, message,
        author_login, committed_at, UNIQUE(repository_id, sha))
webhook_deliveries(delivery_id PK, event, repository_id, received_at, status)
jobs(id, type, payload JSONB, status, attempts, run_after, locked_at)

change_analyses(id, commit_id, status, files_changed, change_types TEXT[],
                novelty_score, build_file_changed, analysis_ms, error)
changed_elements(id, analysis_id, file_path, class_name, method_sig,
                 element_kind, change_kind, is_new, line_start, line_end)

test_cases(id, repository_id, class_name, file_path, first_seen_sha,
           is_flaky, always_run)
dependency_edges(repository_id, snapshot_sha, from_class, to_class, source)  -- static | coverage

selections(id, commit_id, policy_version, model_version, decision,   -- SELECTIVE | EXPANDED | FULL
           fallback_reason, estimated_risk, selected_count, total_count,
           estimated_time_ms, created_at)
selection_items(selection_id, test_case_id, score, origin,         -- RULE | STATIC | ML | EXPANSION | HISTORY
                reasons JSONB)

test_runs(id, selection_id, run_kind, started_at, finished_at, status, runner)  -- SELECTED | FULL_PERIODIC
test_results(test_run_id, test_case_id, outcome, duration_ms, rerun_outcome, flaky)

model_versions(id, name, algorithm, trained_at, metrics JSONB, artifact_uri, active)
```

### 11.5 API design (first draft, `/api/v1`)

| Method | Path | Caller | Purpose |
|---|---|---|---|
| POST | `/github/webhook` | GitHub | Signed webhook receiver |
| POST | `/selections` | Action (OIDC) | Get/compute selection for `{repo, sha, base_sha}` |
| POST | `/runs/{selectionId}/results` | Action (OIDC) | Upload JUnit XML + timing (idempotent) |
| GET | `/projects` · `/projects/{id}` | Dashboard | Project list and stats |
| GET | `/projects/{id}/commits?page=` | Dashboard | Code update history |
| GET | `/commits/{id}/selection` | Dashboard | Selected tests, scores, reasons |
| GET | `/projects/{id}/analytics` | Dashboard | Time saved, miss rate, confidence over time |
| GET | `/events` (SSE) | Dashboard | Live status of analyses/runs |
| PUT | `/projects/{id}/settings` | Dashboard (admin) | α, always-run tests, full-run schedule |

An OpenAPI spec will be generated from the code (springdoc).

### 11.6 Security design

- **GitHub App permissions (minimal):** Contents: read, Metadata: read, Pull requests: read, Checks: write (to post the summary). Events: `push`, `pull_request`, `installation`. No write access to code.
- **Webhooks:** verify `X-Hub-Signature-256` (HMAC-SHA256 with the webhook secret) using a **constant-time** comparison; reject unsigned/invalid; store `X-GitHub-Delivery` to ignore duplicates.
- **Action → TestPilot auth:** GitHub Actions **OIDC tokens** (`id-token: write`), verified against GitHub's public keys and checked for `repository` claim. No long-lived API keys stored in user repos.
- **Tokens:** installation tokens are short-lived and kept in memory; App private key and webhook secret from environment/secret files, never in Git.
- **No execution of user code on the server.** Only parsing. Repository files fetched on demand, not stored permanently (store derived features only).
- **Authorization:** dashboard users see only repositories they can access on GitHub (checked via the App).
- **Dataset mining** (our own experiments): each project runs in a Docker container with CPU/memory/time limits, non-root user, network disabled after dependency download.

### 11.7 Concurrency and failure handling

| Situation | Handling |
|---|---|
| Duplicate webhook delivery | `webhook_deliveries` primary key → ignore duplicates |
| Lost webhook | Pull model: the Action's request triggers analysis on demand |
| New commit while old analysis is running | Analyses keyed by `(repo, sha)`; the workflow uses `concurrency: cancel-in-progress` per branch; stale jobs are dropped |
| TestPilot down / slow | Action times out (e.g. 60 s) → **full suite** |
| ML service down | Backend falls back to Layer 0 + Layer 1 + static expansion, marks decision `FULL` if risk unknown |
| Result upload fails | Action retries with backoff; endpoint is idempotent per run |
| Flaky failure | Re-run failed tests once; mark flaky if outcome changes |

### 11.8 Deployment

```mermaid
flowchart TB
  Internet -->|HTTPS 443| Caddy[Caddy reverse proxy<br/>auto TLS]
  subgraph VM[Single cloud VM - docker compose]
    Caddy --> Backend[backend: Spring Boot]
    Caddy --> Frontend[frontend: static React build]
    Backend --> Postgres[(postgres)]
    Backend --> MLsvc[ml-service: FastAPI<br/>internal only]
    Prom[prometheus] --> Backend
    Graf[grafana] --> Prom
  end
```

---

## 12. Major technical risks and mitigations

| # | Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|---|
| R1 | **Too few real failures** to train/evaluate | High | High | Use public CI datasets (Part A) + Defects4J real faults (Part B) + mutation faults (Part C), reported separately |
| R2 | **Old commits don't build** (dependency rot) | High | High | Prefer recent commits, JDK 17/21 projects; budget time; Docker images per project; drop unbuildable commits and *report* how many |
| R3 | **Flaky tests** pollute labels | High | Medium | Re-run detection; exclude flaky failures from positive labels; report rate |
| R4 | **Data leakage** inflates results | Medium | Very high | Time-ordered + leave-project-out splits; history from the past only; no SMOTE before split; code review of the split code |
| R5 | **Circular validation** | Medium | Very high | Labels only from execution; static links only as features |
| R6 | **Selection-bias feedback loop** in the live system | Medium | Medium | Periodic full runs + random exploration |
| R7 | **Novelty claim overturned** by a paper we missed | Medium | High | Systematic literature search in Milestone 1 with documented strings; frame contribution carefully; replication + open data is still a contribution |
| R8 | **Compute cost** of full suites + mutation testing | Medium | Medium | Mutate only changed methods; cap mutants per change; choose mid-size projects; cloud credits |
| R9 | **Static analysis misses** reflection, Spring DI, config wiring | High | Medium | That's exactly what history + fallback are for; measure where static misses |
| R10 | **Scope creep** (too many dashboard features) | High | High | Freeze features per milestone; research pipeline has priority |
| R11 | **Timing noise** in measured test times | Medium | Low | Repeat runs, report median + IQR, same machine type |
| R12 | GitHub API **rate limits** | Low | Low | Use installation tokens (higher limits), cache, conditional requests |
| R13 | **Security** mistakes (token leaks, unverified webhooks) | Medium | High | Section 11.6 checklist; security review before demo |

---

## 13. Realistic implementation roadmap

I reorganised your milestones so that **the research pipeline starts early**: it is the critical path. The platform is built in parallel and later uses the trained model. Assumed: ~30 weeks, 1–4 students. If you are fewer people or have less time, tell me and I'll cut scope.

| # | Milestone | Weeks | Objective | Key outputs | Acceptance criteria | Tests | Overall % at end |
|---|---|---|---|---|---|---|---|
| **M1** | Research & feasibility | 1–3 | Confirm gap, freeze RQs, pick datasets & projects | This report (done); systematic search log; dataset feasibility notes; 30 candidate projects screened | You agree on RQs; ≥20 buildable projects shortlisted; datasets downloaded | — | 8% |
| **M2** | Foundations | 3–5 | Repo skeleton, Docker Compose, Postgres + Flyway, Spring Boot + React shells, CI for TestPilot itself | Running `docker compose up` stack; health endpoints | CI green; one end-to-end "hello" request | Unit + smoke | 14% |
| **M3** | Analysis core (offline-first) | 5–9 | Change extraction + JavaParser analysis + static dependency graph + test discovery | Library usable both by backend and dataset pipeline | Correct on a hand-made fixture repo with known answers | Unit tests with fixture repos | 25% |
| **M4** | Dataset building | 7–13 | Parts A, B, C; feature extraction; dataset card | Versioned dataset + provenance; leakage-safe splits | ≥400 evaluation changes; documented build failures | Data validation tests (schema, no future data in features) | 42% |
| **M5** | ML experiments | 12–17 | 8 models, calibration, ablation, cross-project | Results tables, saved pipeline, model card | Reproducible from one command; final model chosen with written justification | Reproducibility check (re-run = same numbers) | 55% |
| **M6** | Selection policy & baselines | 16–19 | Layers 0–3, baselines B1–B5, risk–savings evaluation | Policy module + experiment results for RQ3/RQ4 | Policy evaluated on Part B and C | Unit tests per rule; property tests (fallback triggers) | 64% |
| **M7** | GitHub integration | 14–20 | GitHub App, webhooks, OIDC, reusable Action, results upload | Working on a demo Java repo | Push → selection → Actions run → results stored | Integration tests (signed webhook, duplicate, timeout→full) | 76% |
| **M8** | Dashboard & analytics | 19–24 | Project/commit/selection pages, explanations, charts, SSE | Demo-ready UI | All views in Section 3.1 of your brief populated from real runs | Component + API tests | 86% |
| **M9** | End-to-end validation | 23–26 | Live demo scenario, security review, performance (selection overhead) | Demo script + video | Full demo works 3 times in a row; overhead measured | E2E tests | 92% |
| **M10** | Paper | 22–30 | Statistics, threats to validity, writing | Paper draft → final; released artifact | Supervisor review passed; all citations verified | — | 100% |

---

## 14. Final recommendation

| Criterion | Assessment |
|---|---|
| **Technical depth** | ✅ **High.** Static analysis (AST, dependency graphs), ML with calibration, secure GitHub App integration, CI/CD engineering, data engineering with leakage control. More real depth than most capstones. |
| **Research potential** | ✅ **Good, if re-scoped.** The original "static + history works" question is largely answered by prior work. The **calibrated, novelty-aware fallback** with an **open, leak-free evaluation** on real and mutation faults is a defensible, publishable contribution (realistic targets: a good workshop, a student track, or a mid-tier conference/journal; aiming at ICSE main track would be unrealistic). |
| **Placement value** | ✅ **Strong.** It maps directly to real industry products (Develocity, Datadog, CloudBees) and shows Spring Boot, React, Docker, GitHub Apps, CI/CD, and applied ML — exactly what backend/DevOps/ML-platform interviews ask about. Being able to explain *why you didn't use Kubernetes* is itself a strong interview answer. |
| **Biggest danger** | Building a big platform and running out of time for clean experiments. **The research pipeline must not wait for the platform.** |

**My recommendation: go ahead, with these changes:**
1. Re-centre the research on the **calibrated, novelty-aware fallback** (Decision 5).
2. Replace fixed 80/50 thresholds with **risk-targeted, derived thresholds**; keep 80/50 as a **baseline** (Decision 2).
3. Use **~20–30 projects and ≥400 evaluation changes**, not 400 projects (Decision 7).
4. Drop CNN, Kubernetes, Terraform, domain-aware risk modelling; GNN only as a stretch.
5. Use the **pull model**, **GitHub App + OIDC**, **no code execution on the server**.

### Questions I need you to answer before Milestone 2

1. Do you agree with the **re-scoped research focus** (Section 5.3)?
2. Do you agree to replace fixed **80/50** with **derived thresholds** (80/50 kept as a baseline)?
3. **Team size and deadline?** (This changes the roadmap.)
4. Do you have **cloud credits or a machine** for running full test suites + mutation testing (Part C)?
5. Does your university expect a specific **paper format/venue** (IEEE conference template, journal)?

---

## 15. References

**Checked this session** (title/authors/venue confirmed by search):
- Machalica, M., Samylkin, A., Porth, M., Chandra, S. *Predictive Test Selection.* ICSE-SEIP 2019. https://arxiv.org/abs/1810.05286
- Elsner, D., Hauer, F., Pretschner, A., Reimer, S. *Empirically Evaluating Readily Available Information for Regression Test Optimization in Continuous Integration.* ISSTA 2021. https://doi.org/10.1145/3460319.3464834
- Yaraghi, A. S., Bagherzadeh, M., Kahani, N., Briand, L. *Scalable and Accurate Test Case Prioritization in Continuous Integration Contexts.* IEEE TSE 49(4), 2023. https://arxiv.org/abs/2109.13168 · dataset https://zenodo.org/record/6415365
- Pan, R., Bagherzadeh, M., Ghaleb, T. A., Briand, L. *Test case selection and prioritization using machine learning: a systematic literature review.* EMSE 27(2), 2022. https://arxiv.org/abs/2106.13891
- Mattis, T., Rein, P., Dürsch, F., Hirschfeld, R. *RTPTorrent: An Open-source Dataset for Evaluating Regression Test Prioritization.* MSR 2020. https://doi.org/10.1145/3379597.3387458 · https://zenodo.org/records/3610999
- Jungwirth, M., Nömmer, R., Stahlbauer, A., Apel, S., Fraser, G. *Predictive Test Optimization Without Historical Failure Data.* arXiv:2611.18574 (preprint).
- Just, R., Jalali, D., Inozemtseva, L., Ernst, M. D., Holmes, R., Fraser, G. *Are mutants a valid substitute for real faults in software testing?* FSE 2014.
- Leong, C., Singh, A., Papadakis, M., Le Traon, Y., Micco, J. *Assessing Transition-based Test Selection Algorithms at Google.* ICSE-SEIP 2019.
- Defects4J (835 bugs / 17 projects in the v2.0 release; the current framework lists 854 active bugs — corrected in M4 after loading the metadata), Bugs.jar (1,158 bugs / 8 projects), Bears (251 → 118 reproducible) — counts confirmed from the sources linked in Section 4.3.
- Angelopoulos, A. N., Bates, S. *A Gentle Introduction to Conformal Prediction and Distribution-Free Uncertainty Quantification.* arXiv:2107.07511.
- Product documentation: Develocity PTS (https://docs.gradle.com/develocity/predictive-test-selection), Datadog TIA (https://docs.datadoghq.com/tests/test_impact_analysis/how_it_works/), Azure Pipelines TIA (https://learn.microsoft.com/en-us/vsts/build-release/test/test-impact-analysis), CloudBees Smart Tests (https://cloudbees.com/capabilities/cloudbees-smart-tests), bazel-diff (https://pkg.go.dev/github.com/Tinder/bazel-diff).

**From my knowledge — must be checked before use in the paper** (DOIs believed correct but not confirmed this session):
Rothermel & Harrold 1997 (TOSEM); Yoo & Harman 2012 (STVR); Gligoric, Eloussi & Marinov 2015 (ISSTA, Ekstazi); Legunsen et al. 2016 (FSE, STARTS); Zhang 2018 (ICSE, HyRTS); Elbaum, Rothermel & Penix 2014 (FSE); Memon et al. 2017 (ICSE-SEIP); Spieker et al. 2017 (ISSTA, RETECS); Bertolino et al. 2020 (ICSE); Labuschagne, Inozemtseva & Holmes 2017 (FSE); Just, Jalali & Ernst 2014 (ISSTA, Defects4J); Saha et al. 2018 (MSR, Bugs.jar); Madeiral et al. 2019 (SANER, Bears); Karampatsis & Sutton 2020 (MSR, ManySStuBs4J); Luo et al. 2014 (FSE, flaky tests); Guo et al. 2017 (ICML, calibration); Arcuri & Briand 2011 (ICSE, statistics guide); Beller, Gousios & Zaidman 2017 (MSR, TravisTorrent); Silva, Saavedra & Monperrus 2024 (MSR, GitBug-Java — counts to check).

**Unreviewed but relevant (cite only as "related open-source work"):** https://github.com/NureMartynovBohdan/predictive-test-selection-ci (conformal prediction for predictive test selection, thesis-stage).
