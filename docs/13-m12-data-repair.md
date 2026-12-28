# M12: Repairing the first trial's data (commons-csv)

**Goal:** make the live trial dataset trustworthy. Every GitHub run must be accounted for, invalid rows excluded by written rules, and lost results recovered only by *really running the tests again*. No value is typed in or changed by hand.

**The originals are kept as they are.** `results/trial/commons-csv/trial_runs.csv`, `trial_shadow.csv` and `summary.md` are exactly the files of commit `2a5f419` (checked by SHA-256). Corrected data goes into new folders.

---

## 1. What happened in the first trial

The trial repository `Riyaa-tech/commons-csv-trial` has 43 workflow runs (44 run attempts). `trial/reconcile.py` matched each one to TestPilot's records using GitHub's run list, the Action's log lines, and the git history. The output is `results/trial/commons-csv/corrected-before-reruns/github_runs.csv`.

| Plan | Attempts | Meaning |
|---|---:|---|
| scored | 27 | recorded by TestPilot, results uploaded, valid change |
| rerun | 11 | valid change, but TestPilot has no results for it |
| covered by another attempt | 2 | another run of the same commit is scored |
| exclude | 1 | recorded, but the change is not real history (below) |
| no rerun (invalid change) | 1 | the trial repository's first commit: there's nothing before it to compare with |
| not a trial run | 2 | Dependabot runs started by GitHub |

**Why results were missing:** the quick tunnel failed. The Action logged "TestPilot unavailable (URLError)" or "TestPilot answered 530" (Cloudflare couldn't reach the computer), ran the full suite, and the run passed. In two runs the selection worked but the upload got HTTP 530. **Fallback worked in all 14 affected runs: no run failed or skipped tests because TestPilot was unreachable.**

### 1.1 The replay bug (selection 2)

A 3-commit test replay (the 3 newest upstream commits, numbers 38–40) was run first. The 40-commit replay then reused its state file. The old `replay.py` treated the 3 as already done and built commit 1/40 on top of commit 40. So the "change" of commit 1/40 (selection 2) went backwards: from the newest code to code 39 commits older (28 files, classes removed). That is not real history. Commits 2/40–37/40 were built correctly, each on the one before.

Fixed in M12.1: a resume is allowed only when the replayed commits are the first entries of the current list, in order, and the target branch is exactly at the last replayed commit. A test reproduces this case; it fails on the old code.

**Valid replayed changes:** 38 (upstream 2–37, 39, 40). For each one, `reconcile.py` checked that its files equal the upstream commit's files and that its trial parent copies the upstream parent. Two upstream changes can't be in the dataset: 1 (replay bug) and 38 (it became the repository's first commit).

---

## 2. Correction rules (`trial/correct.py`)

| Rule | What it does |
|---|---|
| R1 | Keep only valid replayed changes |
| R2 | A selection without uploaded results can't be scored (it stays in the raw export) |
| R3 | One scored run per commit: the earliest |
| R4 | Re-executed runs (attempt > 1, or started by hand) are kept and marked `re_executed=true` |
| R5 | Leakage guard: a re-executed run happened after later commits' results existed, so its history selector could have seen "future" failures. Its B2_B3_history row is kept only if it equals the B2_static row |
| R6 | Selections that can't be matched to a trial run on GitHub are excluded |

Every excluded row is listed in `exclusions.csv` with its rule and reason. Values are never changed; rows are only kept or left out.

---

## 3. Corrected dataset, before re-runs

`results/trial/commons-csv/corrected-before-reruns/` (DERIVED from REAL data):

| | Original | Corrected |
|---|---:|---:|
| Selections | 30 | 27 kept (3 excluded: selection 2 by R1; selections 12 and 26 by R2) |
| Scored full runs | 28 | 27 |
| Layer 0 (full suite needed) | 3 | 2 (selection 2 was one of them) |
| Test-time share, both selectors | 49.7% | 47.8% |
| Failing runs | 0 | 0 |
| Re-executed runs kept | – | 2 (selections 1 and 30; both pass R5) |

The time share fell because selection 2, a run where the full suite was needed, is no longer counted. The two selectors are still identical, because no test ever failed, so history adds nothing.

---

## 4. Recovering the 11 missing runs (on your computer)

Results can't be rebuilt from the old runs: the workflow didn't keep the JUnit files. The legitimate way is to run the same commits again (GitHub "re-run", attempt 2). That gives new, real results, marked as re-executed.

With TestPilot and the tunnel running:

```bash
python3 trial/preflight.py --url <tunnel address> --env .env
```

```bash
python3 trial/rerun.py --github-repo Riyaa-tech/commons-csv-trial --runs results/trial/commons-csv/corrected-before-reruns/github_runs.csv --dry-run
```

The dry run should list exactly 11 runs (Replay 2/3, 8/40, 12/40, 26/40, 30/40–36/40). Then run the same command without `--dry-run`. It takes about 15–20 minutes, one run at a time, and writes `rerun_log.csv`. Then export to a new folder:

```bash
trial/export.sh results/trial/commons-csv/reexport-2026-12-29
```

Commit and push `results/` (including `rerun_log.csv`). The final reconcile and correction (into `results/trial/commons-csv/corrected/`) are then run against the new export.

If a re-run fails to record again, it stays missing and is listed; it isn't retried more than once.

## 5. For future trials

The trial workflow now also keeps the raw JUnit reports as a run artifact for 30 days, and uses `setup-java@v5`. A re-run uses the workflow stored in its commit, so this only helps new trials.

---

## 6. Milestone report (M12, in progress)

**Done**
- `replay.py` resume bug fixed; 4 new tests.
- `reconcile.py`: every run accounted for automatically (5 tests). It confirms the hand-made table from the audit exactly.
- `rerun.py`: sequential, logged, resumable re-runs (4 tests, fake GitHub).
- `correct.py`: rule-based correction, never writes into the raw export (3 tests).
- `summarize.py`: shows re-executed runs and handles the zero-failure case.
- Corrected dataset of the original export, with the full exclusion list.

**Tests:** trial kit 27/27 (was 11).

**Waiting for you:** the 11 re-runs and the new export (section 4). Then the final corrected dataset and the close of M12.

**Not changed:** backend, database, Action, the original export.
