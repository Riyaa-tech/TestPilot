# Execution summary: TestPilot on the 400 supplied scenarios

**What was run.** All 400 scenarios from the supplied dataset (unchanged; checksums in `../input/SHA256SUMS`),
in sequence order per project, against the TestPilot implementation at commit `ae80ab3` (no change to the
selection algorithm). Each scenario was a real commit in an isolated local git repository (no remote). The
real GitHub Action script sent it to the running TestPilot stack (backend, ML service, PostgreSQL in Docker),
ran the selected tests with Maven, uploaded the JUnit results, and then ran the full suite for comparison.
How the fixtures and the oracle were built: `../README.md`. All numbers below come from
`execution_results.csv` and `metrics.json`, written by `../analyze.py` from the raw logs.

## 1. Did every scenario run?

| | Scenarios |
|---|---:|
| Supplied | 400 |
| Sent to TestPilot and got a stored decision | **400** |
| Harness errors (my replay script failed) | 0 |
| Action fallbacks (TestPilot unreachable, HTTP error) | 0 |
| Selected tests run with Maven (or nothing, for NONE) | 400 |
| Full suite run for comparison | 400 |
| Builds that failed to compile | 19 (all 19 `delete_class_or_method`, by dataset design: the deleted classes are still used) |
| Tests that failed in any run that compiled | 0 |

Nothing was skipped. The 19 non-compiling scenarios are counted as executed. Their CI result is "red"
(compile error), which is the correct outcome for a change that breaks the build. They are never counted as passes.

## 2. Live selection vs "shadow" predictions

The task said TestPilot has a FULL live policy and B2/B3 shadow selectors. **The current code has neither.**
It has one live policy (`TestSelector`). That policy is selective, not always FULL, and the shadow selectors
and B2/B3 were removed in the rebuild. So I report three separate things, and never mix them:

1. **Executed (headline).** The tests the Action really ran.
2. **Decision.** What TestPilot's backend decided and stored. This differs from the executed tests in one
   case. When TestPilot returns SELECTIVE with **zero** tests, the Action does not run zero tests. It
   switches to the full suite as a safety net. This happened in 19 scenarios, all of them deletes.
3. **Offline model-only reconstruction.** The ML model's raw score for every test, recomputed offline.
   It is **not** a selection: nothing was run because of it. It is used only to study confidence.

## 3. Headline numbers (all 400 scenarios)

"Impacted" means the oracle measured that the change affects the test (JaCoCo coverage of the old and new
versions, rules C1–C6). Example: if `CartService.total()` changes and only `CartServiceTest` runs that
code, then `CartServiceTest` is the one impacted test.

| Metric | Executed (what ran) | Decision (what TestPilot stored) |
|---|---:|---:|
| Recall (impacted tests that were selected), micro | **100.0%** | 96.6% |
| Missed impacted tests (false negatives) | **0** | **47, in 19 scenarios (all deletes)** |
| False-negative rate | 0.0% | 3.4% |
| Safe scenarios (no impacted test missed) | 400 / 400 | 381 / 400 |
| Precision (selected tests that were impacted), micro | 52.2% | 55.7% |
| Precision, macro (mean per scenario) | 64.4% | 66.9% |
| False-positive rate (unneeded tests run / non-impacted tests) | 33.3% | 27.9% |
| Exact scenarios (selected = impacted) | 55.5% | 55.5% |
| Mean per-scenario selection accuracy | 76.7% | 79.5% |
| Full-suite runs | 166 (41.5%) | 147 (36.8%) |
| Test classes not run (vs full suite) | 49.0% | 53.9% |
| Surefire test time saved | 36.5% | – (not run) |
| Maven wall time saved (compile + JVM + tests) | **11.7%** | – (not run) |

On the 381 scenarios that compile, both levels have 100% recall and 0 missed tests.

**Latency.** Backend analysis plus selection: mean 23.2 ms, median 22 ms, 95th percentile 37 ms.
The maximum was 332 ms, on the very first request (`TP-ECOM-01-001`, when the Java backend was still cold).
End to end, the Action's `select` step (building the git record, HTTPS round trip, answer) took
mean 0.18 s, median 0.18 s, max 0.52 s. Chart: `charts/analysis_latency.png`.

**Full-suite reasons** (166 runs):

| Reason | Scenarios | Operations |
|---|---:|---|
| `pom.xml` changed | 67 | add/remove dependency (40), change configuration (19), first commit of each project (8) |
| A changed class is reached by no test ("last resort") | 61 | rename (21: untested `ModuleFacade`), add new module (20: new untested controller), extract shared component (20: `SharedPolicyTest` is under `src/main`, so it is plain code) |
| Empty selection, so the Action ran everything | 19 | delete class or method |
| A resource under `src/` changed | 19 | database migration (`.sql`) |

## 4. Results by change category (operation)

Chart: `charts/accuracy_by_operation.png`. Full table: `tables.md`.

| Group | Operations | What TestPilot did |
|---|---|---|
| **Precise and safe** (precision ≥ 90%, recall 100%) | test-only, security-sensitive change, cross-module feature, bug fix, change shared model | Ran exactly the impacted tests or nearly so. Example: `TP-ECOM-01-020` changed `SecurityConfiguration` and `TokenService`, and TestPilot ran 1 of 14 tests (`SecurityConfigurationTest`), the only impacted one. |
| **Safe, some extra tests** (precision 50–74%) | add new variable, modify method, expand module, change signature | Ran the right tests plus about one extra per scenario. Example: `TP-ECOM-01-009` (signature change) ran `ModuleControllerTest` (impacted) and `PaymentServiceTest` (0.14 confidence, added by dependency expansion, not impacted). |
| **Correctly nothing** | documentation only, comment/format only | NONE in all 38 scenarios: 0 tests run, 100% time saved, no impacted test existed. |
| **Safe but full suite** (precision 7–23%) | rename, add new module, extract shared, migration, delete | Ran everything. For example, about 12 of 13 tests ran without need in each rename scenario. |
| **Full suite, where the oracle rule also says "everything"** | add/remove dependency, change configuration | Ran everything; oracle rule C4 marks every test impacted when `pom.xml` changes, so precision is 100% by definition. |

## 5. Agreement with the dataset's expected impact class

The dataset gives each scenario a broad class (FULL / WIDE / TARGETED / TEST_ONLY / NONE), not a list of
tests. TestPilot's observed class matched it in **105 of 400 scenarios (26.2%)**. Chart:
`charts/expected_vs_observed_class.png`.

This low number mostly shows that the expected classes and the measured impact disagree. It is not a list of
TestPilot errors. Examples:

- **Security changes are expected to be FULL.** The measured impact was one test, and TestPilot ran exactly
  that test. This is correct by measurement, but it is a **policy question**: many teams want the full
  suite for every security change, whatever the coverage says (see `recommendations.md`).
- **Renames are expected to be TARGETED.** TestPilot ran the full suite, because the rename touches
  `ModuleFacade`, which no test reaches. This is safe but wasteful.
- **Cross-module features are expected to be WIDE.** The dataset changes every affected test too, so
  TestPilot ran exactly those (observed TEST_ONLY), and the oracle agrees.

## 6. Where the safety came from

Of the impacted tests in the 215 selective or expanded scenarios:

- 234 were found because **the test file itself changed**. The dataset usually changes code and its test
  in the same commit. In 133 of the 215 scenarios, every impacted test was a changed test.
- 169 were found by the **ML model** (≥ 0.5 confidence). Of all its picks, 89% were impacted.
- 24 were found by **dependency expansion** (low-confidence tests that reach a changed class). Only 21%
  of its picks were impacted, but it caught tests the model alone would have missed.
- 47 were **missed by the decision**: the 19 deletes. The Action's safety net ran the full suite there.

The offline reconstruction shows the model **alone** (threshold 0.5) would have missed 43 impacted
tests: 19 in migrations, 16 in add-new-variable, 8 in modify-method. The live policy missed none of
these. The resource rule and dependency expansion caught them. So the safety comes from the **rule
layers around the model**, not from the model alone.

## 7. Verdict

**TestPilot ran all 400 scenarios end to end with no crash, no timeout and no lost result. In what the
Action actually ran, it never missed a test that the change affects (0 false negatives in 400 scenarios).**

That safety has three clear limits. All of them are supported by the runs above:

1. **The backend's own decision is not always safe.** For all 19 class or method deletions, TestPilot
   decided "SELECTIVE, 0 tests", because it ignores deleted classes on purpose. That missed 47
   impacted tests. Only the Action's "empty selection means full suite" rule saved those runs. A client
   that takes the backend's answer literally would run nothing on a build-breaking change.
2. **Much of the safety comes from the full suite.** 41.5% of scenarios ran everything. 61 of those were
   avoidable by measurement: rename, new module, extract shared. So precision is only 52%.
3. **The real time saved is small on these projects.** Half the test classes were skipped, but Maven's
   fixed cost (startup and compiling) dominates projects with 14–16 tiny test classes. So wall time fell
   only 11.7% (3.14 s to 2.77 s on average). Savings would be larger where tests are slow, but this
   dataset does not show that.

**Overall reliability rating on this dataset: safe in execution (400/400), selective in 234/400
scenarios, efficient in about half.** The evidence is generated fixtures without Spring, and the oracle
is coverage-based. It supports a claim about these 400 scenarios, not about real production projects.
Limits: `failure_analysis.md`, section 5.
