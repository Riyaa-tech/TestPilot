# Milestone 3 — Analysis core

**Goal:** given two versions of a Java project, work out *what changed* and *which test classes can be affected*, without compiling or running anything.

This is the "static dependency" part of TestPilot. It gives:
- **Layer 1** of the selection policy (tests that must always run),
- **baseline B2** for the paper (static class-level selection),
- **the static and change features** for the ML model (M4–M6),
- the **"why was this test selected?"** explanations on the dashboard.

---

## 1. Where it lives and why

```
analyzer/          plain Java library, no Spring
  snapshot/        read a project version: Git commit, folder, or in memory
  files/           which files changed, what kind of file, lines added/deleted
  java/            parse Java source into a normalised model (classes, members, references)
  graph/           project class index, name lookup, class dependency graph
  analysis/        compare versions, find tests, compute test impact → ChangeAnalysis
  cli/             command-line tool that prints JSON (for the research pipeline)
```

**Why a separate library?** The live system (backend, M7) and the research experiments (M4–M6) must compute features with **exactly the same code**. If the dataset were built with one implementation and production used another, the paper's results would not describe the real system. This is a common hidden flaw in ML research ("training/serving skew").

- The **backend** will use it as a normal Maven dependency (wired up in M7, when it's needed).
- The **research pipeline** (Python) calls the self-contained jar:

```bash
java -jar analyzer/target/testpilot-analyzer-0.1.0-SNAPSHOT-cli.jar --repo /path/to/clone --base abc123 --head def456 --pretty
```

---

## 2. How it works, step by step

Example change: a developer edits the body of `InterestCalculator.calculate()` in the mini-bank fixture.

### Step 1 — Which files changed? (`files/`)

Compare the two versions using content IDs (for Git: the blob hash), so unchanged files are never even read. Each changed file gets a **category**:

| Example path | Category | What it means for selection |
|---|---|---|
| `src/main/java/.../InterestCalculator.java` | JAVA_MAIN | analysed in detail |
| `src/test/java/.../LoanServiceTest.java` | JAVA_TEST | analysed in detail |
| `pom.xml`, `gradle/libs.versions.toml` | BUILD_FILE | Layer 0 → full suite |
| `.github/workflows/ci.yml` | CI_CONFIG | Layer 0 → full suite |
| `src/main/resources/application.yml` | MAIN_RESOURCE | "unmapped": static analysis can't trace it |
| `README.md` | DOCUMENTATION | can't affect tests |

Lines added/deleted come from Git's own diff algorithm (JGit histogram diff).

### Step 2 — Parse Java (`java/`)

**JavaParser** turns each file into a syntax tree. For each class we store:
- a **header**: annotations, modifiers, `extends`/`implements`, record components;
- **members** with stable keys: `calculate(Account,double)`, `<init>(long,double)`, `balance`, `Level.HIGH`, `Inner.run()`;
- every **name** the code uses that might be a class (`Account`, `com.bank.util.MoneyUtils`, `MoneyUtils` from `MoneyUtils.round(x)`);
- the number of **test methods** (`@Test`, `@ParameterizedTest`, … for JUnit 3/4/5 and TestNG).

All text is printed **without comments and with standard formatting**. So:

```java
int add(int a,int b){return a+b;}                // version 1
/** Adds. */ int add(int a, int b) {             // version 2
    return a + b; // no overflow check
}
```

→ identical models → **COSMETIC_ONLY**, no tests affected.

If parsing with Java 25 rules fails, the parser retries with Java 8 rules, because old projects may use names like `_` that later became reserved.

### Step 3 — Compare the changed classes (`analysis/StructuralDiff`)

For each changed class, member by member:

| Change | Reported as |
|---|---|
| Only the method body changed | `BODY_CHANGED` |
| Return type, modifiers, annotations, `throws`, or a field's type/initial value changed | `DECLARATION_CHANGED` |
| `round(double)` → `round(double,int)` (one removed + one added with the same name) | `SIGNATURE_CHANGED` (with old and new key) |
| New/removed member | `MEMBER_ADDED` / `MEMBER_REMOVED` |
| New/removed class | `TYPE_ADDED` / `TYPE_REMOVED` |
| `extends`/`implements`/annotations of the class changed | `TYPE_HEADER_CHANGED` |
| Fields with starting values or `static { }` blocks **reordered** | `INITIALIZATION_ORDER_CHANGED` |

The last row came from the real-project check (Section 5). Java runs field initialisers **in the order they're written**:

```java
static double base = 0.05;
static double premium = Rates.base * 2;   // 0.10
// swap the two lines → premium is computed first, while base is still 0.0 → premium = 0.0
```

So reordering them is a real behaviour change, even though no line of code was edited. Reordering *methods* is still cosmetic.

**Heuristic tags** (for dataset stratification and the dashboard; not used for safety):
- `API_ENDPOINT`: Spring MVC / JAX-RS annotations (`@GetMapping`, `@Path`, …);
- `DATA_ACCESS`: `@Repository`, `@Entity`, `@Query`, class names ending in `Repository`/`Dao`.

### Step 4 — Dependency graph (`graph/`)

One node per top-level class (nested classes count as part of their file's class, the same granularity Maven Surefire uses to select tests). An edge `A → B` means **"a change in B can affect A"**.

**Name lookup follows Java's own rules**, in order:
1. classes declared in the same file;
2. single-type imports (`import com.bank.model.Account;`);
3. the same package (`InterestCalculator` used inside `com.bank.service`);
4. wildcard imports (`import com.bank.model.*;`).

Names that turn out to be library or JDK classes (`String`, `List`) are ignored: only project classes matter. Static imports (`import static com.bank.util.MoneyUtils.round;`) and fully qualified names in code (`com.bank.util.MoneyUtils.round(x)`) are handled.

**Two edge kinds:**
- `USES`: A's code mentions B.
- `SUBTYPE`: `PaymentService` uses the *interface* `PaymentGateway`, but at runtime it may run `StripeGateway`'s code. The extra edge `PaymentGateway → StripeGateway` makes a change in `StripeGateway` reach `PaymentService`'s tests.

> **A design flaw I caught while writing the fixture.** My first version added `SUBTYPE` edges for *every* `extends`. But `InterestCalculatorTest` and `LoanServiceTest` both extend `AbstractBankTest`, so a change in one test would have made the other look affected, which makes no sense. Now `SUBTYPE` edges are only added when the subclass is **production** code, because only production code is ever run "through" an interface by other code.

### Step 5 — Tests and impact (`analysis/`)

**Test discovery:** a concrete class in a test folder with test methods, **its own or inherited**. Example: `LoanServiceTest` declares no test methods but inherits `setupIsValid()` from `AbstractBankTest`, so it's a runnable test class. Its framework is taken from its base class too.

**Impact:** one breadth-first search backwards from all changed classes at once. Each test gets its **shortest distance** and **one explanation path**:

```
LoanServiceTest  --uses-->  LoanService  --uses-->  InterestCalculator      distance 2
PaymentServiceTest --uses--> PaymentGateway --subtype--> StripeGateway --uses--> MoneyUtils   distance 3
```

- distance 0 = the test itself changed;
- deleted classes are traced in the **old** version of the graph (in the new version they no longer exist).

**Novelty signals for the policy (M6):**
- `unreachedChangedTypes`: changed or new production classes that **no test reaches** (e.g. a brand-new `TaxCalculator`);
- `unmappedFiles`: changed resources the static analysis can't trace;
- `stats.newTypes / newMethods / newFields`;
- `complete = false` if any Java file failed to parse → Layer 0 → full suite.

---

## 3. Example output (abridged)

```json
{
  "analyzerVersion": "0.1.0-SNAPSHOT",
  "analysis": {
    "complete": true,
    "categories": ["METHOD_BODY"],
    "elementChanges": [
      { "typeFqn": "com.bank.service.InterestCalculator", "kind": "BODY_CHANGED",
        "memberKey": "calculate(Account,double)", "beginLine": 9, "endLine": 11 }
    ],
    "impactedTests": [
      { "testFqn": "com.bank.service.InterestCalculatorTest", "distance": 1 },
      { "testFqn": "com.bank.legacy.LegacyInterestTest", "distance": 1 },
      { "testFqn": "com.bank.service.LoanServiceTest", "distance": 2,
        "path": ["com.bank.service.LoanServiceTest", "com.bank.service.LoanService",
                 "com.bank.service.InterestCalculator"],
        "edgeKinds": ["USES", "USES"] }
    ],
    "unreachedChangedTypes": [],
    "stats": { "javaFilesInHead": 17, "newMethods": 0 }
  }
}
```

---

## 4. How it was tested

### 4.1 The mini-bank fixture: answers worked out by hand first

`analyzer/src/test/resources/fixtures/bank-v1/` is a small banking project (9 production classes, 8 test-folder classes). It was designed to include the tricky cases: a static import, a fully qualified name with no import, an interface with an implementation, a test fake implementing that interface, an abstract base test, a test class with only inherited tests, a JUnit 4 test, a test helper that is *not* a test, a REST controller no test touches, and a resource file.

For each scenario, I wrote down the expected affected tests **from reading the fixture code, before running the analyzer**. These are the "known answers".

| Scenario | Expected (hand-derived) | Result |
|---|---|---|
| Body of `InterestCalculator.calculate` changed | InterestCalculatorTest 1, LegacyInterestTest 1, LoanServiceTest 2 | ✅ |
| Comment-only change in `Account` | nothing; COSMETIC_ONLY | ✅ |
| New field + method in `Account` | 5 tests (1 or 2); newFields 1, newMethods 1 | ✅ |
| `round(double)` → `round(double,int)` | one SIGNATURE_CHANGED; 5 tests incl. PaymentServiceTest at 3 via the interface | ✅ after fix (see below) |
| New untested class `TaxCalculator` | no tests; listed as unreached | ✅ |
| `StripeGateway` deleted | PaymentServiceTest at 2, traced in the old version | ✅ after fix |
| Controller endpoint changed | METHOD_BODY + API_ENDPOINT; controller unreached | ✅ |
| Test class itself changed | that test at distance 0; now 2 test methods | ✅ |
| `pom.xml` + `application.properties` + `README.md` | BUILD_FILE, MAIN_RESOURCE, DOCUMENTATION; properties unmapped | ✅ |
| Syntax error | `complete = false` | ✅ |
| Methods reordered vs initialisers reordered | cosmetic vs INITIALIZATION_ORDER_CHANGED | ✅ |
| Test discovery | exactly 6 runnable test classes with correct method counts and frameworks | ✅ after fix |

**Three scenarios failed on the first run, from two causes. In every case the analyzer was wrong and the hand-derived answer was right.** I fixed the analyzer and **did not change any expected value**:
1. **Copying bug.** Copying a nested class with JavaParser's `clone()` silently changed the original syntax tree, so `implements PaymentGateway` inside a nested test fake disappeared from the references. Fix: the parser never copies syntax-tree nodes; it builds the text from the parts instead. A regression test now guards this.
2. **Framework of an inherit-only test.** `LoanServiceTest` imports nothing from JUnit, so its framework showed as NONE. Fix: take it from the base test class.

This is the purpose of hand-derived answers: if I had generated the expected values *from the analyzer's output*, those bugs would have become "correct" (circular validation).

### 4.2 Other tests

| Test class | Tests | What it checks |
|---|---|---|
| `ChangeAnalyzerTest` | 13 | the fixture scenarios above |
| `FileClassifierTest` | 19 | path → category rules, incl. multi-module, Gradle source sets, wrappers |
| `JavaSourceParserTest` | 7 | formatting/comment insensitivity, member keys (constructors, varargs, generics, enums, records, nested, initialisers), references, Java 8 fallback, JUnit 3, syntax errors |
| `NameResolverTest` | 5 | nested imports, wildcard-import edge cases, explicit import beats wildcard, JDK names ignored |
| `GitCommitSnapshotTest` | 1 | analysing two real Git commits gives exactly the same result as in-memory |
| `AnalyzerCliTest` | 3 | JSON output, usage errors (exit 2), bad revisions (exit 1) |
| **Total** | **48** | all pass |

---

## 5. Reality check on a real project: Apache Commons Lang

I ran the CLI on three recent commits of [apache/commons-lang](https://github.com/apache/commons-lang) (664 Java files). This only **reads** the code; nothing was built or run. This was a robustness check, not a research result.

| Commit | What changed | Analyzer result |
|---|---|---|
| `5e08009` | 2 production + 2 test files: method bodies, new helper methods, new tests | METHOD_BODY, METHOD_ADDED, TEST_CODE; 2 tests at distance 0 |
| `3f9fa87` | constructor bodies in 2 classes | METHOD_BODY (correctly keyed `Builder.<init>()` in a nested class) |
| `93e7a57` | "Sort members": ~500 lines moved in 12 files | 11 files cosmetic; 1 test file flagged INITIALIZATION_ORDER_CHANGED, so only that test is selected |

- **0 parse errors** on 664 real files.
- **About 9 s per commit** through the CLI, mostly parsing all 664 files in a fresh JVM. Inside a long-running process the parse cache avoids re-parsing unchanged files; a batch mode for the CLI is a planned M4 improvement.

### An important finding for the research

For an ordinary method change (`5e08009`), the static graph reached **339 of 341 test classes**. By distance:

| distance | 0 | 1 | 2 | 3 | 4 | 5 | 6 |
|---|---|---|---|---|---|---|---|
| tests | 2 | 21 | 35 | 34 | 221 | 24 | 2 |

Commons Lang has "hub" classes (e.g. string and validation utilities) that almost everything depends on, so *transitive* static selection selects almost the whole suite. This is the known weakness of static class-level RTS. It supports the research design:
- **reachability alone is too coarse**; distance is far more informative (only 23 tests are at distance ≤ 1);
- this is why distance, path kinds and fan-in are **features** for the ML model, and why history is needed.

**Open question for M4:** how much of this comes from the conservative `SUBTYPE` edges? We'll measure "uses-only" vs "uses + subtype" reachability across the dataset projects. It's a real design trade-off (safety vs precision) that the paper should report.

---

## 6. Known limitations (to mention in the paper's threats to validity)

| Limitation | Example | Why it's acceptable / mitigation |
|---|---|---|
| Reflection, DI configuration, strings | `Class.forName("com.bank.Plugin")`, Spring XML | Same for all static RTS. Covered by history features and the full-suite fallback |
| Name-based lookup, no full type solving | a project class with the same simple name as a JDK class, used via wildcard import | Java's lookup order is followed; a full symbol solver would need every library jar (i.e. a build) |
| Class-level granularity | a test using only `Account.getId()` is affected by changes to `Account.deposit()` | Matches Surefire/Gradle selection; method-level info is still recorded as features |
| Non-Java files | changed SQL migration, `application.yml` | Reported as `unmappedFiles` → used by the policy (novelty) |
| Duplicate class names across modules | two modules both define `com.x.Util` | First one wins; rare. Will be counted in M4 |
| Renames reported as delete + add | file moved to another package | Both classes are traced, so impact is still found |
| Field-initialiser reordering is detected per class only | order across nested classes | Very rare |

---

## 7. Milestone report

**Completed**
- `analyzer` module (plain Java 21, JavaParser 3.29, JGit 7.8) with snapshot, file, parser, graph and analysis layers
- Change categories, element-level diff, cosmetic detection, initialisation-order detection
- Class dependency graph with Java-style name lookup, static imports, qualified names, production-only subtype edges
- Test discovery (JUnit 3/4/5, TestNG, inherited test methods)
- Static impact with distances and explanation paths; novelty signals
- CLI jar with versioned JSON output
- Root Maven build; CI builds analyzer + backend together

**Tests:** analyzer 48/48, backend 6/6 (unchanged). Real project: 3 Commons Lang commits analysed, 0 parse errors.

**Known issues / next steps**
- The CLI starts a fresh JVM per commit (~9 s on a mid-size project). A batch mode is planned for M4.
- Backend doesn't use the analyzer yet (planned for M7, when webhooks deliver commits).
- `SUBTYPE`-edge precision needs measuring on the dataset (Section 5).

**Overall progress:** ~25% (M1–M3).

**Next milestone — M4: Dataset building.** This is where the research questions start to matter:
1. Download and inspect RTPTorrent and TCP-CI (real CI test histories).
2. Set up Defects4J and check how its real bugs can be turned into "bug-introducing changes".
3. Shortlist 20–30 buildable Java projects across domains.
4. Run the analyzer over their histories, and define the leak-free train/test splits.

M4 needs answers to the earlier questions: **your team size and deadline**, and **whether you have a machine or cloud credits** for running full test suites and mutation testing.
