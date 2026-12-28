# M13 step 0: reproducibility check before retraining P's model

Status: **retraining approved and done (§7): both reproduction checks passed.** No original result and no live policy has changed.

This note answers five questions before we retrain anything:

1. What exactly is the training pipeline behind policy P?
2. Are the original data and settings still available?
3. How is P's risk budget α chosen, and what does the "unseen project" setting (E5) mean for a new repository?
4. Can we retrain without using held-out TCP-CI test data?
5. Which original results should a retrain reproduce, and how do we compare?

Two reminders that shape everything below:

- **`e4_frozen.json` is not policy P.** It holds the settings of method B (recalibration, E4), which C7 and C8 showed doesn't help. P's settings come from E3 (`e3_summary_tcpci.json`).
- **C4 still stands.** Plain cost-aware ranking (B4_cost_aware) beat P's layers on the time/catch trade-off. Retraining P's model is about having a working, explainable live policy, not about P being the better selector.

## 1. The training pipeline

| Step | File | What it does |
|---|---|---|
| Raw CI histories | `sources/tcpci.py`, `sources/rtptorrent.py` | Real test results → `test_runs.parquet` |
| Change analysis | `pairs.py` + `analyzer-v3.jar` | Each CI job's commit → `changes.parquet`; each (job, test class) → `pairs.parquet` |
| Labels | `flaky.py` | A test "fails because of this change" unless it is flaky (passes in another build of the same commit) or a mass failure |
| Features | `evaluate.features` | **39 features**: 9 per (job, test) row (static reach, distance, SUBTYPE edge, 6 history numbers), 12 per change (size, new types/methods, untested classes, impacted share), 18 change categories |
| Model | `evaluate.train_rows` | `HistGradientBoostingClassifier(max_iter=300, learning_rate=0.05, max_leaf_nodes=31, l2_regularization=1.0, early_stopping=False, random_state=0)`; then isotonic calibration fitted on the **validation** window |
| Memory rule (TCP-CI only) | `evaluate.negative_sample` | Keep every failing training row and 20% of passing ones (`neg_rate=0.2`, seed 0), weighted ×5. Calibration and tuning use **all** rows (docs/07 §1) |
| Policy P | `policy.proposed` | Layer 0 (build/CI file, unparsable changed file, < 20 earlier builds → FULL), Layer 1 (tests at distance ≤ 1 always run), Layer 2 (risk budget α), Layer 3 (novelty; > 70% of estimated time → FULL) |
| Tuning and folds | `experiments/e3_policies.py` | Below |

**Splits** (`splits.time_split`): inside each project, distinct build times are put in order, and equal times are never split apart. `check_time_split` makes the run fail if a build lands in two windows, or a window isn't strictly later than the one before.

- **Fold A:** train = oldest 40% of builds, validation = 40–60%, test = 60–80%.
- **Fold B:** train = oldest 60%, validation = 60–80%, test = newest 20%.

**Seeds:** one seed, 0. It is used for the trees, the negative sample and the bootstrap.

**Run that produced the confirmatory P results:** `e3_policies --data <processed/tcpci> --neg-rate 0.2 --tag _tcpci` (recorded in `e3_summary_tcpci.json`: `seed 0`, `neg_rate 0.2`).

## 2. What is still available

All the inputs below are still in this session's temporary workspace, and each was checked against an independent record:

| Item | Check | Result |
|---|---|---|
| TCP-CI raw archive (Zenodo 6415365) | md5 vs docs/04 | `728804085c757ff5357aa165b4b6384f`: **matches** |
| RTPTorrent raw archive (Zenodo 3610999) | md5 vs docs/04 | `977d338cf061f0a79801f0c9bf942555`: **matches** |
| Processed tables (PAIRS, CHANGES, TEST_RUNS) for both datasets | Rows, labelled rows and failing rows per project vs `pairs_coverage*.csv` | **All 38 projects match exactly** (TCP-CI 25 projects, 12,203,021 rows, 9,185 failing; RTPTorrent 13 projects, 1,056,591 rows, 2,659 failing) |
| Their file times | vs the commit times | Built after `analyzer-v3.jar` (12-18 06:37) and before the results commit (10:26); not changed since |
| `analyzer-v3.jar` (and v1, v2) | Present | Yes (SHA-256 below) |
| Research code | `git diff 31df8af HEAD -- research/src` | **No change** since the confirmatory results |
| Libraries | Install times in `.venv` | Installed before the results and not changed since: Python 3.13.18, numpy 2.5.5, pandas 3.1.2, pyarrow 26.0.1, scikit-learn 1.10.0, scipy 1.18.1 |
| Overlap rule (7 projects in both datasets count only as TCP-CI) | Project lists in the results | No overlapping project appears in any RTPTorrent result |
| Machine | | 4 CPUs, 15 GB RAM: the same size as the original run (docs/07 memory rule) |

Fingerprints (SHA-256), so a later run can show it used the same inputs:

```
tcpci/changes.parquet       64e68cfb8a98d7f805b083817dc5ef7488c4275fcd38e5d46c0bb5f94ad4a304
tcpci/test_runs.parquet     d848550d9c247c7f2687e02e3a31603d26e6af6c64a01a32039b33c009fb8307
tcpci/pairs.parquet/*       974cf51e19893979949b2b430e1434e480e0765441e6965776fd896276cbacc1  (parts concatenated in name order)
rtptorrent/changes.parquet  42fe3dd330a6bbc6e3185e5809d8f639dc150fc884ef46d4080ec67abc11f5ff
rtptorrent/test_runs.parquet 3dacebd2beacd1dc8f12ed433b6350aaf381cd0d80bf84892163e6b2c6a13083
rtptorrent/pairs.parquet/*  18ab88fbcf28ab2915ab092de3b1d7d76391ebf543a70fc9e86de03f4565de1d
analyzer-v3.jar             a5a30520fa5ae82745c5a0d99c06742e815aa53619689f64c215ca5806415e52
```

**Gaps, none of which blocks a faithful retrain today:**

- **G1. The data lives only in a temporary workspace.** If the container is reclaimed, the processed tables and the jar are lost. The raw archives can be downloaded again and checked by md5, but rebuilding PAIRS takes hours. The fingerprints above let us prove a rebuild is identical.
- **G2. No lock file.** `pyproject.toml` gives minimum versions only. The exact versions above should be pinned for the retrain.
- **G3. Some fingerprints were taken now, not at the time of the original run.** The row counts per project match the records made then, and the file times are earlier than the results, but there are no SHA-256 values from that day to compare with.

## 3. How α is chosen, and what E5 means for a new repository

**Correction to my earlier wording.** I said α was "tuned per project window". That's wrong. α is tuned **once per fold and target, on the pooled validation window of all projects in the dataset**. It's one number shared by every project in that fold, not one per project.

How it works (`e3_policies.tune_p`, validation window only):

1. Score every validation (job, test) row with the calibrated model.
2. For each novelty setting in {off, 1.0, 0.5} and each α in a fixed grid of 47 values (0, then 46 log-spaced values from 0.0001 to about 3.16), run P on all validation jobs. Record the share of failing jobs caught and the share of real test time run.
3. Keep the setting with the **lowest time share** among those that catch at least the target share (0.90, 0.95 or 0.99). If none reaches it, use α = 0, which means run everything.

Example: P at 0.95 in fold B. On validation, α = 0.050119 with novelty off was the cheapest setting that still caught at least 95% of the 398 failing validation jobs.

Recorded values for P (from `e3_summary_tcpci.json`):

| Target | Fold A (val = 40–60%) | Fold B (val = 60–80%) |
|---|---|---|
| 0.90 | α 0.158489, novelty off | α 0.079433, novelty off |
| 0.95 | α 0.079433, novelty off | α 0.050119, novelty off |
| 0.99 | α 0.012589, novelty off | α 0.005012, novelty off |

**The unseen-project setting (E5).** E5 trained a model with all of one TCP-CI project's data removed, tuned it on the other projects, and tested it on that project's newest 20%. **E5 tested only the cost-aware threshold (B4_cost_aware at 0.95, `neg_rate 0.1`, both datasets), not policy P.** So:

- **G4 (important). P has never been evaluated on a project its model didn't see.** A new repository such as commons-csv is exactly that case. No tested configuration of P exists for it. The closest evidence is E5 for B4_cost_aware: the catch rate held (93.7%), but the time share roughly doubled (22% → 47%).
- commons-csv is in neither training dataset. So using it later, whether live or through its 16 Defects4J bugs, can't leak training data.

Possible ways to close G4 (for you to choose; none has been started):

- **(a)** Use the fold B model and α as they are, but run P in **shadow mode first** (decisions logged, full suite still runs), and report it as an untested transfer.
- **(b)** Pre-register a new "P under leave-one-project-out" experiment before running it. Because we've already seen the TCP-CI test windows, it would have to be labelled exploratory, not confirmatory.
- **(c)** Treat the live trial (roadmap item 5) and the Defects4J evaluation (item 4) as the unseen-project evaluation, with rules fixed in advance.

## 4. No held-out test data in training or tuning

- In the confirmatory design, **"held out" means the TCP-CI test windows** (fold A 60–80%, fold B 80–100%). The model was trained on TCP-CI's *earlier* builds and tuned on the window just before the test window. That was pre-registered (docs/07) and is not leakage: every training and tuning row is from builds strictly earlier than every test build (`check_time_split`).
- The retrain proposed below calls the same functions on **train and validation rows only**. Test rows aren't loaded into training or tuning, and the script will assert that.
- Nothing is chosen from test results. The test windows would be read only in the optional comparison run (§5, level 2). That run re-computes the original evaluation and changes no setting, writing to a new folder.

## 5. What a retrain should reproduce, and how we compare

| Level | Compare | Uses test windows? | Pass rule |
|---|---|---|---|
| 1 | Tuned values per fold and target: P's α and novelty for P and its 3 variants, B4 and B4_cost_aware thresholds (36 tuned settings, 18 per fold, `e3_summary_tcpci.json`), plus validation failing-job counts (460 / 398) | **No** | α and novelty identical; thresholds equal to within 1e-12 |
| 2 | Re-run `e3_policies` on TCP-CI into a **new** folder; compare with `e3_policies_tcpci.csv` and run `research/audit/claims_check.py` on it | Read only, as in the original | Every number equal to 4 decimals; claims verdicts still 6 of 10 |
| 3 (optional) | Same for the RTPTorrent dev run (`e3_policies.csv`) | Read only | Same |

Earlier evidence that this can match: the RTPTorrent dev run was repeated during M7 and gave identical results (docs/14). The trees have a fixed seed and no early stopping.

If level 1 or 2 doesn't match, I stop and report the difference. I won't adjust anything to make it match.

## 6. Proposed training procedure (needs your approval)

1. Pin the exact library versions (G2) in `research/requirements-lock.txt`.
2. New script `research/src/testpilot_research/experiments/train_p_model.py`. It reuses `ev.features`, `ev.train_rows` and `e3_policies.tune_p` unchanged, and has a unit test on a tiny dataset. It loads TCP-CI with `neg_rate 0.2` and seed 0, and builds fold A and fold B **without the test rows**.
3. For each fold, train and calibrate, tune all targets, then check level 1. On any mismatch it stops.
4. Save a **new, versioned** artifact, `research/models/p-tcpci-v1/`:
   - `model_foldA.joblib`, `model_foldB.joblib` (classifier + calibrator);
   - `manifest.json`: input SHA-256s, git commit, library versions, seed, neg_rate, windows, feature names in order, the tuned α/novelty/thresholds, and each model file's SHA-256.

   The **live candidate is fold B at target 0.95** (α 0.050119, novelty off), the most recent window. Fold A is kept only for the reproduction check. A model file is loaded only after its SHA-256 matches the manifest (joblib files can run code when loaded).
5. Run the level 2 comparison into `research/results/repro-2026-12/`. The original result files are not touched.
6. Write up the outcome in this document.

Estimated time: about 1–2 hours of compute (loading 12.2 M rows, 2 folds × training + 3 novelty settings × 47 α values on validation), plus a similar time for level 2.

**Not part of this step:** changing the live `SelectionPolicy`, M13 implementation, and computing the 39 features inside the platform (a later M13 risk: the live features must match `evaluate.features` exactly).

## 7. Outcome (2026-12-28)

Approved by you on 2026-12-28, with option (b) for G4: a new exploratory pre-registration, drafted in docs/16.

| Step | What was done | Result |
|---|---|---|
| 1. Versions | `research/requirements-lock.txt` from the `.venv` that produced M7. Every package's install time is before the results commit | Pinned (closes G2) |
| 2. Script | `experiments/train_p_model.py` + 6 tests (commit a537b61). The original functions are reused unchanged. On synthetic data its tuned settings are identical to `e3_policies.run_fold` | Tests pass |
| 3. Training | TCP-CI, seed 0, `neg_rate 0.2`. Fold B's test rows were dropped per project before labels, features or durations were read. Fold A: 4,409,988 train / 2,480,251 validation rows; fold B: 6,890,872 / 2,606,691. 47.6 min | Done |
| 4. Artifact | `research/models/p-tcpci-v1/`: `model_foldA.joblib`, `model_foldB.joblib` (classifier + isotonic calibrator), `manifest.json` (input SHA-256s, equal to §2; commit, versions, seed, windows, 39 feature names, all tuned settings, model-file SHA-256s), `README.md` | Saved; new folder, nothing overwritten |
| 5. Level 1 | 36 tuned settings (60 numbers: α and novelty for P and its 3 variants, and the B4 and B4_cost_aware thresholds, per fold and target) and the validation failing-job counts (460 / 398), against `e3_summary_tcpci.json` | **All 60 numbers equal with no tolerance; counts equal** |
| 6. Level 2 | `e3_policies` re-run on TCP-CI into `research/results/repro-2026-12/` (70.8 min), compared with `audit/compare_results.py` | **All 7 files byte-for-byte identical** (3,268 CSV cells); claims recomputed from the re-run E3 files plus the unchanged E4/E5/E1 files: **6 of 10, every verdict as stored** |

Live candidate: `model_foldB.joblib` with P at target 0.95, α = 0.050119, novelty rule off.

**Deviations from §6:**

- The first training start failed at once because `/usr/bin/time` isn't installed (exit 127, nothing ran). It was restarted without it, with otherwise identical arguments.
- Level 3 (the RTPTorrent dev re-run) was optional and wasn't run. E4 and E5 weren't re-run either: they don't use P's model.
- The fold windows are placed using every build's order number, including test-window builds, exactly as the original did. Nothing else from those rows (labels, features, durations) was read.

**Still true after this step:** the retrain reproduces the M7 evidence and adds no new evidence. P is still not shown to be better than cost-aware ranking (C4), and still not evaluated on unseen projects (docs/16, not started). The live `SelectionPolicy` is unchanged and selective execution is still off.
