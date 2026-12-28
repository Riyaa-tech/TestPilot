# Trial summary

**Data:** REAL. Live GitHub Actions runs of Riyaa-tech/commons-csv-trial, exported from TestPilot's database. If the commits were replayed (trial/replay.py), the code changes are real upstream history but their timing is compressed.

## Runs

- Workflow runs seen: 30; with uploaded results: 28; full runs with results (the ones that can be scored): 28
- Full runs with at least one failing test class: 0 (0 failing classes in total)
- Test time of full runs (s): median 8.4, p90 12.0, max 13.6

## Change analysis

- Status: DONE 30
- Analysed changes where only the full suite is safe (Layer 0): 3 of 30 (build file changed 3)
- Analysis time (ms): median 417.0, p90 606.0, max 2102.0
- From selection to analysis ready (s): median 29.5, p90 123.9, max 750.4
- Analyses that needed a retry: 4

## Shadow selectors (scored on full runs only)

| Selector | Scored runs | Needed all tests | Runs with failures | Runs with a miss (95% CI) | Failing classes caught | Test time share |
|---|---:|---:|---:|---|---:|---:|
| B2 + B3 history | 28 | 3 | 0 | no failing runs yet | – | 49.7% |
| B2 static | 28 | 3 | 0 | no failing runs yet | – | 49.7% |

Test time share = time of the classes a selector would have run ÷ time of the full run, summed over scored runs. A run with a miss = at least one failing class not picked.

**Caution:** only 0 full runs had failures. Miss rates from so few runs are very uncertain (see the intervals); report them as a feasibility result, not as a safety estimate.
