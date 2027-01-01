# 400-scenario evaluation of TestPilot

Input: `input/` holds the supplied dataset unchanged (checksums in `input/SHA256SUMS`). 400 synthetic
scenarios, 8 repository archetypes × 50, 4 domains. The scenarios are not real commits: they name
files and an operation, and their commit ids are placeholders. Nothing here is pushed anywhere.

## Pipeline

| Step | Script | What it does |
|---|---|---|
| 1 | `materialize.py` | Builds 8 isolated local git repositories (no remote) and turns every scenario into one real commit that touches exactly the scenario's `changed_files`, with the push event's added / modified / removed actions. Fixed rules per operation (in the script). Needed files that don't exist yet are created in separate **prep commits** before the scenario commit (123 scenarios need one; reasons in `work/manifest.json`). |
| 2 | `oracle.py` | Measures which test classes each scenario really impacts: JaCoCo line coverage of old and new version (rules C1-C6). Reviewed by hand before the replay: `oracle_review.md`. |
| 3 | `replay.py` | Sends every scenario to the running TestPilot with the real GitHub Action script (`action/testpilot.py select`), in sequence order per project. Then, like the Action, runs the selected tests with Maven and reports the JUnit results (`testpilot.py report`). Also runs the full suite, for comparison. |
| 3b | `offline_scores.py` | OFFLINE model-score reconstruction for every test (calibration only; never a selection). |
| 4 | `analyze.py` | Metrics, `results/execution_results.csv`, `results/metrics.json`, `results/tables.md`, `results/charts/`. |

Steps 1-2 and the metric definitions below were committed before step 3 ran.

### Adapter decisions (documented, not hidden)

- **Fixture code is generated.** The scenarios carry no code, so the Java code is written by fixed rules per operation. The fixtures are plain Java 21 + JUnit 5, without Spring: Spring's component scanning, AOP, configuration binding and reflection are not modelled. Real Spring projects would be harder for static analysis than these fixtures.
- **Prep commits are not scenarios.** They are not sent to TestPilot and not scored. TestPilot keeps no state between updates (each record holds the git output and all Java sources), so skipping them doesn't change its answers.
- **Real SHAs replace the placeholder ids** in the push event the Action reads; the placeholders are kept in the results.
- **Project name in TestPilot**: `local-eval/<repository name>`, not the upstream name.
- **Dataset properties kept as given**: files listed as `added` that already exist are committed as a new version; `SharedPolicyTest.java` is under `src/main/java` (so it is plain code, not a test); the 19 delete scenarios remove classes whose tests remain, so those versions don't compile.

## Live selection vs shadow selectors

The current TestPilot has **one live selection policy** (`TestSelector`: full-suite rules → no tests for non-behavioural changes → changed tests → ML model ≥ 0.5 → dependency expansion → full suite as last resort). It has **no shadow selectors and no B2/B3** (those belonged to an earlier design that was removed). So "selected" in the results always means what the live policy returned and the Action ran. A separate, clearly labelled offline analysis reconstructs the ML model's raw score for every test (not only selected ones) from the same records, to check confidence calibration; it is never counted as a selection.

## Metric definitions (fixed before the replay)

Per scenario: S = test classes TestPilot selected (all tests for FULL, none for NONE), O = oracle-impacted test classes, A = all test classes.

- **Precision** = |S∩O| / |S| (undefined when S is empty); **recall** = |S∩O| / |O| (undefined when O is empty).
- **Micro** precision/recall: sums over all scenarios. **Macro**: mean over scenarios where defined.
- **Missed impacted tests (false negatives)** = O \ S. **Unnecessary tests (false positives)** = S \ O.
- **False-negative rate** = Σ|O\S| / Σ|O|. **False-positive rate** = Σ|S\O| / Σ|A\O|.
- **Safe scenario**: O ⊆ S (no missed test). **Exact**: S = O.
- **Test-selection accuracy** (per scenario) = share of test classes classified correctly (selected and impacted, or not selected and not impacted); reported as mean.
- **Time saved** = 1 − (wall time of the selected run) / (wall time of the full run), both Maven runs from a clean checkout (see deviation 1); also with surefire test time only. NONE = 0 s selected run.
- **Latency**: backend analysis + selection time (`selections.duration_ms`) and end-to-end Action `select` time.
- **Full-suite fallback frequency** = scenarios with mode FULL / all executed scenarios, broken down by reason.
- **Agreement with the expected impact class**: TestPilot's observed class = NONE (no tests), FULL (mode FULL or all tests), TEST_ONLY (only test classes whose own file changed), WIDE (selected tests from more than one package), TARGETED (otherwise). Reported as a confusion matrix; the expected class is a broad label, not a test list.
- Execution failures (TestPilot error, Action fallback, build failure) are counted separately from selections and never as passes.
- Scenarios whose new version doesn't compile (the 19 deletes) are scored against oracle rule C6 and reported separately too.

### Deviations from the plan above (made during the replay, stated here)

1. **Maven command.** `mvn clean test` could not run offline (the clean plugin's dependencies were not in the
   local Maven cache), so every run deletes `target/` and then runs `mvn -o -B -q test`. Same effect: every
   run compiles from scratch.
2. **Two levels of "selected".** The trial run on the first scenarios showed that for an empty selection
   (SELECTIVE with 0 tests, as in the delete scenarios) the Action does not run zero tests: it switches to
   the full suite (`outputs_for` in `action/testpilot.py`). So the pre-registered S ("tests TestPilot
   selected") and "what the Action ran" differ in those cases. Both are reported:
   - **executed** (headline): the tests the Action actually ran in the replay;
   - **decision**: what TestPilot's backend decided and stored (the pre-registered S).
   No metric definition changed; each is computed once per level. Measured times exist only for the
   executed level.

`work/` (git repos, coverage, raw results) is not committed; it is rebuilt by the scripts.

## Results (replay of all 400 scenarios)

| File | Contents |
|---|---|
| `results/execution_summary.md` | Headline numbers, live vs decision vs offline, verdict |
| `results/domain_analysis.md` | By domain and project |
| `results/failure_analysis.md` | Execution failures, the delete problem, answers to the 9 questions, limits |
| `results/recommendations.md` | Fixes, in priority order (none applied) |
| `results/execution_results.csv` | One row per scenario (all 400), every recorded field |
| `results/tables.md`, `results/metrics.json` | All aggregate tables |
| `results/charts/` | Accuracy, missed tests, latency, reduction, domain, calibration, class agreement |
| `results/raw/` | Raw replay log, oracle labels, offline model scores (gzip), run environment (image ids, commit) |
