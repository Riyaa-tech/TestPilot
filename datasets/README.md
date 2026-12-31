# Dataset: 408 synthetic code update records

**Synthetic.** Every record has `"synthetic": true`. The projects, authors (`@example.com`) and
the GitHub owner name (`testpilot-synthetic`) are made up. No real repository or person is involved.

| | |
|---|---|
| Projects | 12: shopwave, cartify (e-commerce); ledgerly, loanbridge (finance); medtrack, clinicflow (healthcare); stockpile, warehousepro (inventory); routeline, fleetops (logistics); campusdesk, gradebook (education) |
| Updates | 408 (34 per project); 15% of pushes have 2 commits |
| Format | `data/<project>.jsonl.gz`, one JSON object per line |
| Size | about 2 MB |

## One record

```json
{
  "id": "shopwave-001",
  "synthetic": true,
  "domain": "ecommerce",
  "project": "shopwave",
  "changeType": "DEPENDENT_MODULE",
  "description": "Validation.requireNonBlank changed",
  "commits": 1,
  "record": { "schema": "testpilot.update/v1", "repository": "testpilot-synthetic/shopwave",
              "before": "…", "after": "…", "event": { … }, "git": { "log": "…", "nameStatus": "…",
              "diff": "…", "blame": { … } }, "files": { … }, "buildTool": "maven" },
  "groundTruth": { "compiled": true, "allTests": [ … ], "failingTests": [ … ],
                   "fullSuiteRequired": false, "affectedTests": [ … ], "reason": "…" }
}
```

`record` has exactly the format the GitHub Action sends (it is made with the same code,
`action/testpilot.py`), so the backend can read dataset records and live updates the same way.

## Change types

`MODIFY_METHOD`, `EXPAND_MODULE`, `NEW_UNRELATED_CODE`, `NEW_CODE_WIRED`, `DEPENDENT_MODULE`,
`MODIFY_MODEL`, `SIGNATURE_CHANGE`, `TEST_ONLY`, `BUILD_CHANGE`, `DOCS_ONLY`, `MULTI_MODULE`,
`REFACTOR`. Counts are in [docs/evaluation.md](../docs/evaluation.md).

## How the ground truth is measured

`label.py` (with the Java tool in `labeler/`) compiles every version of every project and runs each
test class under the JaCoCo agent. A test class is **affected** by an update if it executes a line
the update added or changed (coverage of the new version) or removed or changed (coverage of the old
version), or if its own file changed. A change with no executable line (a field, a signature)
counts for every test that executes that file, unless it is only comments, imports or blank lines.
A build-file change requires the full suite.

## Rebuild

```bash
python datasets/generate.py                       # real git repos in datasets/work/ (ignored)
mvn -q -f datasets/labeler/pom.xml package
python datasets/label.py
```
