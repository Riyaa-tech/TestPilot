# E1 re-run with the current analyzer (E7 pre-step, docs/16 §3.2)

- Analyzer: built from the current commit; **byte-identical to `analyzer-v3.jar`** (SHA-256
  `a5a30520fa5ae82745c5a0d99c06742e815aa53619689f64c215ca5806415e52`), the jar that built the
  training data. Same script (`d4j_static.py`), same options, same 854 active bugs, 3 workers;
  47 min.
- Each bug's full analyzer output was kept for E7b (`--save-analysis`): 854 files, 80 MB, not
  committed; SHA-256 of all files concatenated in name order:
  `abc5d77e687a9e922c8016d0a537f29e39c74a564be10f82e1c6975f4e151875`.
- The original E1 files (`research/results/e1_d4j_static.csv`, `e1_d4j_summary.csv`) are unchanged.

## Differences (`e1_rerun_diff.csv`, `e1_rerun_totals.csv`)

| | Original | Re-run |
|---|---|---|
| bugs analysed ok | 854 | 854 |
| fully covered (every trigger class selected; E1's `caught`) | 854 | 854 |
| detected (≥ 1 trigger class selected) | 854 | 854 |
| incomplete analyses | 23 | 23 |
| share of test classes selected: median / mean | 95.0% / 81.89% | 95.0% / 81.88% |

**7 bugs changed**, all in Math (92, 93, 94, 96, 98, 99, 100). Each selects **one test class fewer**, and no fully-covered or detected value changed. Cause, checked on Math-100: the old analyzer reached `WeightedMeasurementTest` through `TrajectoryDeterminationProblem`, which is defined in `src/site/resources/userguide/TrajectoryDeterminationProblem.java`, a documentation example. Deviation 1 (docs/07) classifies `.java` files in resource folders as resources, so this false dependency is gone. That is the intended effect.

In the per-project summary, the only changed value is Math's mean share selected: 59.3% → 59.2% (`e1_d4j_summary.csv` here vs the original). No number printed in the docs changes.
