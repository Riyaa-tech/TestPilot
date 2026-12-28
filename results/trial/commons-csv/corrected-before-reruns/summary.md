# Trial summary (corrected)

**Data:** DERIVED from REAL data: live GitHub Actions runs of Riyaa-tech/commons-csv-trial, exported from TestPilot's database, then filtered by trial/correct.py (rules R1–R6; every excluded row is in exclusions.csv). Code changes are real upstream history, replayed with compressed timing.

## Runs

- Workflow runs seen: 27; with uploaded results: 27; full runs with results (the ones that can be scored): 27
- Full runs with at least one failing test class: 0 (0 failing classes in total)
- Test time of full runs (s): median 8.3, p90 12.0, max 13.6
- Re-executed runs (a later GitHub re-run or manual run of the commit): 2

## Change analysis

- Status: DONE 27
- Analysed changes where only the full suite is safe (Layer 0): 2 of 27 (build file changed 2)
- Analysis time (ms): median 412.0, p90 606.0, max 2102.0
- From selection to analysis ready (s): median 29.3, p90 53.9, max 750.4
- Analyses that needed a retry: 2

## Shadow selectors (scored on full runs only)

| Selector | Scored runs | Needed all tests | Runs with failures | Runs with a miss (95% CI) | Failing classes caught | Test time share |
|---|---:|---:|---:|---|---:|---:|
| B2 + B3 history | 27 | 2 | 0 | no failing runs yet | – | 47.8% |
| B2 static | 27 | 2 | 0 | no failing runs yet | – | 47.8% |

Test time share = time of the classes a selector would have run ÷ time of the full run, summed over scored runs. A run with a miss = at least one failing class not picked.

**Caution:** no full run had a failing test class, so misses can't be measured here. Report this trial as a feasibility and cost result only.

## Correction

- Raw selections: 30; kept: 27; excluded: 3 (see exclusions.csv)
- Valid replayed changes on GitHub: 38; with a scored run: 27
- R1: 1 excluded
- R2: 2 excluded
