# Failure analysis and answers to the evaluation questions

Every example names a scenario ID. You can look it up in `execution_results.csv` (columns
`detected_changes`, `selected_tests`, `confidences`, `oracle_impacted_tests`, `missed_tests`,
`policy_reason`).

## 1. Execution failures (separate from selection quality)

| Kind | Count | Details |
|---|---:|---|
| Harness or replay errors | 0 | – |
| TestPilot errors or Action fallbacks | 0 | Every scenario got an HTTP 200 answer and a stored decision. |
| ML model unavailable | 0 | Model `tp-gbm-1` answered every request. |
| Build failed (compile error) | 19 | All 19 `delete_class_or_method` scenarios. The dataset deletes a service and `ModuleController` while other classes and tests still use them. Example, `TP-ECOM-01-018`: `ProductService.java: package com.example.ecommerce.cart does not exist`. The full suite fails too, so this is the correct "red" result. |
| Test failures in builds that compiled | 0 | In both selected and full runs. |
| Results not stored in TestPilot | 0 | 2,379 test-class results were uploaded and stored. In the 19 non-compiling builds no JUnit report exists, so nothing was uploaded; this is expected. |

## 2. The one serious selection failure: deletes (decision level)

**What happened.** In all 19 deletion scenarios, TestPilot's backend returned
`SELECTIVE, "Selected 0 of N tests"`. Example, `TP-ECOM-01-018`: `CartService` and `ModuleController`
were deleted. The oracle measured that `CartServiceTest`, `ModuleControllerTest` and
`ProductServiceTest` ran the deleted code. TestPilot selected none of them: **47 missed impacted tests
in 19 scenarios.**

**Why.** `TestSelector` skips deleted main classes on purpose. The comment in the code says "tests that
used it had to change too". In these scenarios that assumption is false: the tests were not changed, so
they no longer compile.

**Why CI was still safe.** The Action treats an empty SELECTIVE answer as "run the full suite"
(`outputs_for` in `action/testpilot.py`). So the full suite ran, failed to compile, and CI went red. The
error was caught by the client, not by the selector. TestPilot's dashboard still shows "SELECTIVE, 0
tests" for these updates, which is misleading.

## 3. Answers to the nine questions

### Q1. Which change types does TestPilot handle correctly?

"Correct" here means safe (no missed test) and not wasteful (precision ≥ 90%):

- **Correct and precise:** test-only (19/19 exact), documentation and comment-only (38 NONE, correct),
  security-sensitive change (19, 100% precision), cross-module feature (19, 100%), bug fix with
  regression test (90.5%), change shared model (91.9%). Build-file changes are also correct if you
  accept oracle rule C4 ("a `pom.xml` change can affect every test").
- **Safe but with extra tests:** add new variable (73.8%), modify method (58.3%), expand module (51.3%),
  change signature (50.0%). Usually one extra test, added by dependency expansion.
- **Safe only because of the full suite:** rename (7.7%), add new module (7.5%), extract shared (22.6%),
  migration (7.4%), delete (18.7%, and only thanks to the Action, as shown in section 2).

### Q2. Which dependency relationships are detected, and which are missed?

| Relationship in the fixtures | Detected? | Evidence |
|---|---|---|
| Test → the class it calls directly | Yes | Model picks at 0.92–0.99, for example `TP-ECOM-01-007`. |
| Many services → shared `DomainRecord` and `DomainRecordMapper` | Yes | `TP-ECOM-01-007`: 6 service tests selected, "Reaches DomainRecord, which changed", all impacted. |
| Controller → service (`ModuleController` → `handle`) | Yes | Signature changes: `ModuleControllerTest` selected in all 20. |
| Facade → service (`ModuleFacade` → `label`) | Detected, but unused | No test reaches `ModuleFacade`, so the policy gave up and ran the full suite (21 renames). |
| Security configuration → `TokenService` | Yes | 19/19 exact. |
| Java → resource file (`application.yml`, `db/migration/*.sql`) | **No** | Not analysed. Any resource change means full suite (19 migrations). This is safe but blind. |
| Java → Maven dependency (`@API` from apiguardian) | **No** | Not analysed. Any `pom.xml` change means full suite (67). |
| Deleted class → its users | **No** | Deleted classes are ignored (section 2). |
| Reflection, Spring injection, configuration binding | Not tested | The fixtures contain none of these (limit L1 below). |

### Q3. Indirect and transitive dependencies

These are handled when a call chain exists in the code. Dependency expansion adds every test that
reaches a changed class through any chain. Across 71 EXPANDED scenarios it added 116 tests; 24 of
them were impacted and would otherwise have been missed by the model. In the offline reconstruction,
the model alone missed 16 impacted tests in add-new-variable scenarios; the live policy missed none.
There were no transitive misses: executed recall is 100% on every operation. The cost is precision:
only 21% of expansion picks were impacted. Example, `TP-ECOM-01-009`: `PaymentServiceTest` at
confidence 0.14 reaches `PaymentService`, but the changed method is not on its path.

### Q4. Semantic vs cosmetic changes

The two were separated correctly in every case. All 19 comment/format and 19 documentation
scenarios got **NONE**: 0 tests run, and the oracle agrees (0 impacted). Every other scenario changed
behaviour and was not marked NONE. TestPilot compares parsed Java without comments or formatting, and
treats non-Java files outside `src/` (such as `README.md`) as non-code.

### Q5. New projects and cold start

- **First commit of each project** (8 scenarios, `pom.xml` + `Application` + smoke test): full suite
  because `pom.xml` changed. The suite is one test, which is impacted. Correct.
- **Later "new_project_initialization" scenarios** (19, at sequence 21 and 41): the dataset changes one
  service method that no test covers. TestPilot ran 1 test by dependency expansion; the oracle found 0
  impacted. That is safe, with one extra test. The dataset expects FULL here.
- **Cold start in the ML sense:** TestPilot keeps **no history**. Each update is scored only from the
  code, so a brand-new project is treated the same as an old one; there is no warm-up period. The only
  cold-start effect measured was the JVM: 332 ms for the first request, against a median of 22 ms.
- **New untested code** (add new module): a new controller with no test triggers the full suite every
  time (20/20), even when its own test is in the same commit. Example, `TP-ECOM-01-002`: `OrderServiceTest`
  was new and impacted, but `OrderController` had no test, so all 4 tests ran.

### Q6. Does confidence match correctness?

For code changes, the live stored confidence versus the share of tests really impacted was:

| Confidence | Tests | Really impacted |
|---|---:|---:|
| 0.9–1.0 | 272 | 96.3% |
| 0.8–0.9 | 30 | 26.7% |
| 0.3–0.5 | 20 | 40.0% |
| 0.0–0.1 | 705 | 1.1% |

- **High confidence is mostly trustworthy** (96% above 0.9), and very low confidence is too (1% below 0.1).
- **The 0.8–0.9 band is over-confident.** 16 tests in change-shared-model scenarios scored 0.8–0.9 and
  none were impacted: they reach `DomainRecord`, but not the changed mapper attribute.
- **The 0.3–0.4 band is under-confident:** 44% were impacted. Dependency expansion covers this band,
  which is why it found those tests.
- The offline reconstruction (all 4,126 test rows, not only selected ones) shows the same pattern:
  98% impacted above 0.9 and 0.2% below 0.1.
- **For FULL runs after a `pom.xml` or resource change, confidence means nothing.** 989 tests scored
  below 0.1, yet 76% were "impacted" by rule C4. The model cannot see non-Java changes; the rule layer
  handles them.

Chart: `charts/confidence_calibration.png` (left: live; right: offline reconstruction, in gray, never a selection).

### Q7. Too few or too many tests?

- **Too few:** never in what was executed. In the backend decision, too few in the 19 deletes (47 tests).
- **Too many:** often. In total 1,258 test runs were not needed (false-positive rate 33%), from two sources:
  - full-suite runs: 1,146 unneeded runs, mostly from rename (251), add new module (247),
    migration (238), extract shared (206) and delete (204);
  - extra tests in selective runs: about 1 per scenario (112 in total), from dependency expansion and
    the over-confident 0.8–0.9 band.

### Q8. Domain differences

None that matter. See `domain_analysis.md`: all domains have 100% recall, 49–55% precision and a
41–43% full-suite share. The fixtures share one structure, so the domain only changes names.

### Q9. What causes full-suite fallbacks and failures?

| Cause | Scenarios | Avoidable? |
|---|---:|---|
| `pom.xml` changed | 67 | By design. A finer rule (for example "only a test-scope dependency changed") could avoid some. |
| A changed class is reached by no test | 61 | Yes, in most of these. The untested class (`ModuleFacade`, a new controller, or `SharedPolicyTest` in `src/main`) is not used by any test, so running every test cannot test it either. The full suite here only adds time. |
| Empty selection, so the Action ran the full suite | 19 | No. This is the safety net hiding the delete bug (section 2). |
| A resource changed (`.sql`) | 19 | Partly. A migration can affect every database test, so this is defensible. Here only 1 test per scenario was impacted. |

## 4. Timing: why "49% fewer tests" saved only 11.7% of wall time

Example, `TP-ECOM-01-007`: 7 of 9 test classes ran in 3.47 s, while the full suite took 3.14 s. The
selected run was even slower, which shows that the difference is run-to-run noise. Every Maven run pays a
fixed cost for JVM start, plugin loading and compiling the whole project: the fastest selective run took
2.68 s, and the average full suite 3.14 s. The tests themselves took only 0.16 s on average for a full
suite. Counting surefire
test time alone, 36.5% was saved. Only NONE (38 scenarios) saved 100% of wall time, because nothing ran.
TestPilot's own cost per update (0.18 s for the Action step, 22 ms in the backend) is small next to this.

## 5. Limits of this evaluation (read before quoting any number)

- **L1: the code is generated fixtures, not the upstream projects.** The scenarios contain no code. I
  wrote the code with fixed rules before the replay (`../materialize.py`, committed first). There is no
  Spring, reflection or configuration binding, all of which are harder for static analysis. Real
  projects would probably give lower recall before the safety rules act.
- **L2: prep commits.** 123 scenarios needed extra setup commits (missing files, call sites). These were
  not scored and are listed in `work/manifest.json`.
- **L3: the oracle is coverage-based.** Rule C4 (`pom.xml` means every test) and rule C6 (deletes use
  old coverage) are rules, not measurements. Rule C5 (resources) found no extra tests in any scenario.
  Coverage cannot see effects through data. For example, a migration that changes a column used by a
  database test only through SQL.
- **L4: small, fast suites** (14–16 classes, under 0.2 s of tests). Time savings are not representative
  of slow suites.
- **L5: dataset anomalies kept as given.** `SharedPolicyTest.java` is under `src/main`, files are listed
  as "added" when they already exist, and deletes break the build. These make TestPilot's job different
  from a real repository, in both directions.
- **L6: I built TestPilot and this harness.** To limit bias, the fixtures, oracle and metric definitions
  were committed before the replay (`ae80ab3`). The two later changes are stated in `../README.md`
  ("Deviations"). No scenario was changed, dropped or re-run selectively.
