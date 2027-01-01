# TestPilot 400-scenario evaluation dataset

## Contents
- `testpilot_400_scenarios.jsonl`: 400 structured scenarios. Each line contains a scenario specification and a GitHub push-event-shaped payload.
- `testpilot_400_scenarios.csv`: spreadsheet-friendly index of the same 400 scenarios.

## Coverage
- 8 GitHub repository references across e-commerce, finance, healthcare and inventory.
- 50 successive scenario records per repository (400 total).
- 20 change-operation classes, including onboarding, new modules, module expansion, method changes, new variables, refactors, shared model changes, signature changes, dependency changes, config changes, test-only changes, docs-only changes, bug fixes, cross-module changes, deletions, migrations and security-sensitive changes.
- Expected impact labels: FULL, WIDE, TARGETED, TEST_ONLY, NONE.

## Important provenance and execution note
These are **synthetic replay scenarios inspired by the public repository domains and architectures**, not 400 real commits copied from those repositories. The repository links identify the project archetypes. The commit IDs in the event-shaped payloads are deterministic placeholders and are not valid GitHub commit objects. The paths are canonical fixture paths; an execution harness must map them to actual files in a checked-out repository or create isolated fixture repositories before running TestPilot's real GitHub integration.

Do not claim these are real upstream commit histories. Do not push changes to original upstream repositories. Use isolated forks or local fixture clones.

## Suggested evaluation
1. Verify that all 400 scenarios parse and have unique IDs.
2. For each project, process scenarios in sequence order so dependency/history state can accumulate.
3. Record TestPilot's selected test IDs, confidence scores, policy decision, fallback reason, analysis latency and errors.
4. Compare selections with the expected impact class and a manually reviewed test-impact oracle. The impact class is a broad expectation, not a guaranteed exact list of test names.
5. Report false negatives separately from over-selection. A missed impacted test is more serious than selecting extra tests.
6. Separate live selection behavior from shadow-selector predictions. If live policy is configured to FULL, do not report shadow predictions as tests actually selected.

## Repository references
- E-commerce: https://github.com/Manogna-Maggidi/ecommerce-multivendor
- E-commerce: https://github.com/viveknred/ecommerce-inventory
- Finance: https://github.com/nikhil-aum/BankingApplication
- Finance: https://github.com/lcsalvess/banking-system
- Healthcare: https://github.com/hkarya625/patient-management
- Healthcare: https://github.com/GarzaDiana/careconnect-api
- Inventory: https://github.com/RaviTejaDudipalli/IMS
- Inventory: https://github.com/jakeclara/inventory-tracker
