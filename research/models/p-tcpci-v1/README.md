# p-tcpci-v1: the model behind policy P (retrained, M13 step 1)

Retrained on 2026-12-28 with `experiments/train_p_model.py` (commit a537b61), from the M7 TCP-CI
tables, using **train and validation windows only** (fold B's test rows were never loaded).
All 36 tuned settings recorded by the M7 confirmatory run (`results/e3_summary_tcpci.json`)
came out identical. Details and the comparison: docs/15 §7.

| File | What it is |
|---|---|
| `model_foldB.joblib` | **Live candidate.** Trained on each project's oldest 60% of builds, calibrated on 60–80%. With P at target 0.95: α = 0.050119, novelty rule off |
| `model_foldA.joblib` | Trained on 0–40%, calibrated on 40–60%. Kept only to reproduce the M7 results |
| `manifest.json` | Input SHA-256s, git commit, versions, seed, neg_rate, feature names in order, all tuned settings, SHA-256 of each model file |

Each `.joblib` holds `{"classifier": HistGradientBoostingClassifier, "calibrator": IsotonicRegression}`;
calibrated probability = `calibrator.predict(classifier.predict_proba(X)[:, 1])`, with `X` built by
`evaluate.features` (39 columns, in the manifest's order).

**Safety:** a joblib file can run code when loaded. Load one only after its SHA-256 matches
`manifest.json`, and only with the library versions in `research/requirements-lock.txt`.

**What this model is not:** evidence that P beats cost-aware ranking (C4 says otherwise), or
that P works on projects it hasn't seen (not yet evaluated; see docs/16).
