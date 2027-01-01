# Recommendations

These come from the evidence in this evaluation (scenario IDs given). **None were applied.** The task
was to set an unbiased baseline first, so the selection algorithm is unchanged. Each fix should be made
separately and then checked by re-running the same 400 scenarios (`replay.py`, then `analyze.py`) and
comparing against this baseline.

Priority order: safety first (false negatives are the serious error), then waste, then reporting.

## P1: safety

1. **Stop ignoring deleted classes** (`TestSelector`, deleted main classes). Treat a deleted class like a
   changed one: select the tests that reached it in the old version. If none are known, run the full
   suite. *Evidence:* 19/19 deletes got "SELECTIVE, 0 tests", missing 47 impacted tests
   (`TP-ECOM-01-018`, `TP-ECOM-01-038`, …). *Check:* the decision-level false negatives go from 47 to 0.
2. **Make the backend never answer "SELECTIVE with 0 tests" for a behavioural change.** Answer FULL
   instead, with a reason. The Action already does this, but other clients (Gradle users, the dashboard,
   the API) see the raw answer. *Check:* the "decision → executed" table shows no `SELECTIVE -> FULL` rows.
3. **Keep the Action's safety net** (an empty or strange answer means the full suite). It prevented every
   false negative in this run. Add a test for the "SELECTIVE with 0 tests" case so it can't be removed by accident.

## P2: waste (full suite where it isn't needed)

4. **Rethink "a changed class reached by no test means full suite".** If no test reaches the class,
   running every test doesn't test it either. *Evidence:* 61 full-suite runs (rename: `ModuleFacade`;
   new module: `OrderController`; extract: `SharedPolicyTest`) with 7–23% precision. A better rule is to
   run what does reach the other changed classes, and report "no test covers X" as a warning in the
   dashboard and Check Run. Keep FULL only if nothing at all can be selected. This is a policy trade-off:
   decide it explicitly, because it removes a safety layer.
5. **Finer rules for non-Java changes.** For example, a migration `.sql` change selects the persistence
   tests (package or name match), and `application.yml` selects tests that load configuration. *Evidence:*
   19 migrations ran the full suite where 1 test was impacted. Keep FULL for `pom.xml` unless only
   test-scope dependencies changed.
6. **Narrow dependency expansion to changed methods where possible.** Only 21% of its 116 picks were
   impacted. Example, `TP-ECOM-01-009`: `PaymentServiceTest` reaches the class, but not the changed method.
   Do this carefully: expansion also found 24 impacted tests the model missed.

## P3: confidence and reporting

7. **Recalibrate the model**, for example with isotonic calibration on held-out data. The 0.8–0.9 band
   had 27% impacted (16 over-confident picks in change-shared-model) and the 0.3–0.4 band 44%.
   Retrain with examples where a test reaches a changed class but not the changed member.
8. **Show the decision and the executed mode in the dashboard** ("TestPilot chose 0 tests; CI ran the
   full suite"). Today the dashboard shows "SELECTIVE, 0 of 13" for runs that executed everything.
9. **Report time with fixed cost separated.** On small projects, wall time saved (11.7%) is much lower than
   test reduction (49%). Show both in the dashboard, so users don't expect too much.
10. **Optional policy for security changes.** TestPilot selected exactly the impacted test in 19/19
    security changes, which is correct by coverage. Teams that want the full suite for any security
    change could mark paths (for example `**/security/**`) as "always full suite". This should be a
    setting, not a default.

## P4: evaluation next steps

11. **Evaluate on real repositories** (Spring, reflection, slower suites). The fixtures here are easier than
    real code (`failure_analysis.md`, limit L1).
12. **Re-run this exact harness after each fix above** and publish the before-and-after tables. The
    scenarios, fixtures, oracle and metrics stay frozen.
