# Evaluation

## The data is synthetic

All results below come from **408 synthetic code updates** made by `datasets/generate.py`: 12
small Java projects (2 each for e-commerce, finance, healthcare, inventory, logistics and
education), 34 pushes each, in real git repositories. The "which tests does this change really
affect" labels are **measured**, not guessed: `datasets/label.py` compiles every version and runs
every test class under JaCoCo, then marks a test as affected if it executes a changed line.

Synthetic projects are simpler and more regular than real ones. **These numbers say the method
works on this kind of code, not that it is safe on real projects.**

| Change type | Updates | | Change type | Updates |
|---|---:|---|---|---:|
| Modify a method | 70 | | Signature change | 29 |
| Expand a module | 52 | | Multiple modules | 26 |
| New unrelated code | 39 | | Test only | 23 |
| Change affecting dependent modules | 38 | | Build file | 23 |
| New code wired in | 33 | | Refactor | 12 |
| Docs only | 32 | | Modify a data model | 31 |

## Model (ml/reports/model_evaluation.json)

Leave-one-domain-out: the scores for e-commerce come from a model trained only on the other five
domains, and so on. 6,032 (update, test class) pairs, 616 of them affected.

| Model | ROC AUC | Average precision | Precision at 0.5 | Recall at 0.5 |
|---|---:|---:|---:|---:|
| Gradient-boosted trees (used) | 0.996 | 0.967 | 0.89 | 0.89 |
| Logistic regression (baseline) | 0.995 | 0.960 | 0.84 | 0.92 |

The most important feature by far is `reaches_changed_method_caller` (0.82 of the importance).

## Selection policy (ml/reports/policy_evaluation.json)

The whole policy, run in Java (`PolicyEvaluation`) with the out-of-fold model scores. "Safe" means
every affected test was selected. "Selected" is the share of test classes that ran.

| Approach | Safe updates | Affected tests found | Tests run | Full-suite runs |
|---|---:|---:|---:|---:|
| **TestPilot policy** | **99.3%** (405/408) | **99.5%** (971/976) | **24.4%** | 11.8% |
| Model only (score ≥ 0.5) | 86.3% | 56.3% | 9.7% | 0% |
| Dependency analysis only | 95.1% | 97.0% | 25.0% | 11.8% |
| Full suite every time | 100% | 100% | 100% | 100% |

The policy missed 5 affected tests in 3 updates: 3 in one signature change, 1 in a data-model change
and 1 in a multi-module change. "Model only" looks so weak mainly because it doesn't run the full
suite for build-file changes (360 affected tests).

Modes chosen: 219 `SELECTIVE`, 106 `EXPANDED`, 48 `FULL`, 35 `NONE`.

## Caveats (please read)

1. **Synthetic data**: see above.
2. **The 0.05 expansion floor was chosen after looking at these results.** Before adding it, the
   policy was safe for 92.9% of updates (60.5% for "dependent module" changes). Because it was tuned
   on the same data it is evaluated on, 99.3% is optimistic. A fair test needs new data that was not
   used for any decision.
3. Selection is per test class. A selected class runs all its methods.
4. Static analysis can't see reflection, frameworks wiring classes by name, or configuration files.

## Rebuilding the numbers

```bash
python datasets/generate.py && mvn -q -f datasets/labeler/pom.xml package && python datasets/label.py
mvn -q package -DskipTests -pl analyzer && cd analyzer && \
  java -cp target/classes:$(cat target/classpath.txt) io.testpilot.analyzer.tools.FeatureExport ../datasets/data ../ml/data/features.csv
cd .. && python ml/train.py
cd analyzer && java -cp target/classes:$(cat target/classpath.txt) io.testpilot.analyzer.tools.PolicyEvaluation \
  ../datasets/data ../ml/reports/predictions.csv ../ml/reports/policy_evaluation.json
```
