package com.testpilot.analyzer.analysis;

import static com.testpilot.analyzer.Fixtures.ACCOUNT;
import static com.testpilot.analyzer.Fixtures.ACCOUNT_CONTROLLER;
import static com.testpilot.analyzer.Fixtures.INTEREST_CALCULATOR;
import static com.testpilot.analyzer.Fixtures.LOAN_SERVICE_TEST;
import static com.testpilot.analyzer.Fixtures.MONEY_UTILS;
import static com.testpilot.analyzer.Fixtures.STRIPE_GATEWAY;
import static com.testpilot.analyzer.Fixtures.bankV1;
import static com.testpilot.analyzer.Fixtures.edit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.testpilot.analyzer.files.SourceLayout;
import com.testpilot.analyzer.graph.DependencyGraph.EdgeKind;
import com.testpilot.analyzer.java.JavaFileModel.TestFramework;
import com.testpilot.analyzer.snapshot.InMemorySnapshot;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Scenario tests on the mini-bank fixture. Every expected value below was worked out by hand
 * from the fixture's source code before the analyzer was run (see docs/03-m3-analysis-core.md).
 */
class ChangeAnalyzerTest {

    private final InMemorySnapshot base = bankV1();

    private ChangeAnalysis analyze(InMemorySnapshot head) {
        return new ChangeAnalyzer().analyze(base, head);
    }

    private static Map<String, Integer> distances(ChangeAnalysis analysis) {
        return analysis.impactedTests().stream()
            .collect(Collectors.toMap(i -> simple(i.testFqn()), TestImpact::distance));
    }

    private static String simple(String fqn) {
        return fqn.substring(fqn.lastIndexOf('.') + 1);
    }

    @Test
    void discoversRunnableTestClassesIncludingInheritedTestMethods() {
        ChangeAnalysis analysis = analyze(base.withLabel("v1"));

        assertThat(analysis.testClasses())
            .extracting(t -> simple(t.fqn()), TestClassInfo::framework, TestClassInfo::testMethodCount)
            .containsExactlyInAnyOrder(
                tuple("AccountTest", TestFramework.JUNIT5, 2),
                tuple("MoneyUtilsTest", TestFramework.JUNIT5, 1),
                tuple("InterestCalculatorTest", TestFramework.JUNIT5, 2), // own 1 + inherited 1
                tuple("LoanServiceTest", TestFramework.JUNIT5, 1),        // inherited only
                tuple("PaymentServiceTest", TestFramework.JUNIT5, 1),
                tuple("LegacyInterestTest", TestFramework.JUNIT4, 1));
        // AbstractBankTest (abstract) and TestData (no tests) are not runnable test classes.
    }

    @Test
    void identicalVersionsHaveNoChanges() {
        ChangeAnalysis analysis = analyze(base.withLabel("v1-again"));

        assertThat(analysis.fileChanges()).isEmpty();
        assertThat(analysis.impactedTests()).isEmpty();
        assertThat(analysis.complete()).isTrue();
    }

    @Test
    void methodBodyChangeReachesDirectAndIndirectTests() {
        ChangeAnalysis analysis = analyze(edit(base, INTEREST_CALCULATOR,
            "round(account.getBalance() * rate)", "round(account.getBalance() * rate * 1.01)"));

        assertThat(analysis.elementChanges())
            .extracting(ElementChange::kind, ElementChange::memberKey)
            .containsExactly(tuple(ElementChange.Kind.BODY_CHANGED, "calculate(Account,double)"));
        assertThat(analysis.categories()).containsExactly(ChangeCategory.METHOD_BODY);
        assertThat(distances(analysis)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "InterestCalculatorTest", 1,
            "LegacyInterestTest", 1,
            "LoanServiceTest", 2));

        TestImpact loanTest = analysis.impactedTests().stream()
            .filter(i -> i.testFqn().endsWith("LoanServiceTest")).findFirst().orElseThrow();
        assertThat(loanTest.path()).containsExactly(
            "com.bank.service.LoanServiceTest", "com.bank.service.LoanService", "com.bank.service.InterestCalculator");
        assertThat(analysis.unreachedChangedTypes()).isEmpty();
    }

    @Test
    void commentOnlyChangeIsCosmeticAndAffectsNoTests() {
        ChangeAnalysis analysis = analyze(edit(base, ACCOUNT,
            "// Negative deposits are rejected.", "// Zero and negative deposits are rejected (see ticket BANK-12)."));

        assertThat(analysis.fileChanges()).hasSize(1);
        assertThat(analysis.elementChanges()).isEmpty();
        assertThat(analysis.changedTypes()).extracting(ChangedType::status)
            .containsExactly(ChangedType.Status.COSMETIC_ONLY);
        assertThat(analysis.categories()).containsExactly(ChangeCategory.COSMETIC_ONLY);
        assertThat(analysis.impactedTests()).isEmpty();
    }

    @Test
    void newFieldAndMethodAreCountedAndReachEveryUserOfTheClass() {
        ChangeAnalysis analysis = analyze(edit(base, ACCOUNT,
            "    private double balance;\n",
            "    private double balance;\n    private String currency = \"INR\";\n\n"
                + "    public double convert(double rate) {\n        return balance * rate;\n    }\n"));

        assertThat(analysis.categories())
            .containsExactlyInAnyOrder(ChangeCategory.FIELD_ADDED, ChangeCategory.METHOD_ADDED);
        assertThat(analysis.stats().newFields()).isEqualTo(1);
        assertThat(analysis.stats().newMethods()).isEqualTo(1);
        assertThat(distances(analysis)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "AccountTest", 1,
            "LegacyInterestTest", 1,
            "PaymentServiceTest", 1,
            "InterestCalculatorTest", 2,
            "LoanServiceTest", 2));
    }

    @Test
    void signatureChangeIsPairedAndFollowsStaticImportsQualifiedNamesAndInterfaces() {
        ChangeAnalysis analysis = analyze(edit(base, MONEY_UTILS,
            "public static double round(double value) {\n        return Math.round(value * 100.0) / 100.0;",
            "public static double round(double value, int places) {\n"
                + "        double factor = Math.pow(10, places);\n        return Math.round(value * factor) / factor;"));

        assertThat(analysis.elementChanges())
            .extracting(ElementChange::kind, ElementChange::memberKey, ElementChange::oldMemberKey)
            .containsExactly(tuple(ElementChange.Kind.SIGNATURE_CHANGED, "round(double,int)", "round(double)"));
        assertThat(analysis.categories()).containsExactly(ChangeCategory.METHOD_SIGNATURE);
        assertThat(distances(analysis)).containsExactlyInAnyOrderEntriesOf(Map.of(
            "MoneyUtilsTest", 1,         // static import
            "InterestCalculatorTest", 2, // via InterestCalculator's static import
            "LegacyInterestTest", 2,
            "LoanServiceTest", 3,
            "PaymentServiceTest", 3));   // via interface PaymentGateway -> StripeGateway (qualified name)

        TestImpact payment = analysis.impactedTests().stream()
            .filter(i -> i.testFqn().endsWith("PaymentServiceTest")).findFirst().orElseThrow();
        assertThat(payment.path()).containsExactly("com.bank.payment.PaymentServiceTest",
            "com.bank.payment.PaymentGateway", "com.bank.payment.StripeGateway", "com.bank.util.MoneyUtils");
        assertThat(payment.edgeKinds()).containsExactly(EdgeKind.USES, EdgeKind.SUBTYPE, EdgeKind.USES);

        assertThat(analysis.changedTypes()).singleElement()
            .satisfies(t -> assertThat(t.dependentCount()).isEqualTo(3)); // InterestCalculator, StripeGateway, MoneyUtilsTest
    }

    @Test
    void withoutSubtypeEdgesTheInterfaceOnlyPathIsLost() {
        // Ablation switch: PaymentServiceTest only reaches MoneyUtils through
        // PaymentGateway -> StripeGateway (a SUBTYPE edge), so a USES-only graph misses it.
        var head = edit(base, MONEY_UTILS, "return Math.round(value * 100.0) / 100.0;",
            "return Math.round(value * 1000.0) / 1000.0;");
        ChangeAnalysis usesOnly = new ChangeAnalyzer(SourceLayout.CONVENTIONAL, false).analyze(base, head);

        assertThat(distances(usesOnly)).doesNotContainKey("PaymentServiceTest")
            .containsKeys("MoneyUtilsTest", "LoanServiceTest");
        assertThat(distances(analyze(head))).containsKey("PaymentServiceTest");
    }

    @Test
    void newUntestedClassIsFlaggedAsUnreached() {
        ChangeAnalysis analysis = analyze(base.with("src/main/java/com/bank/tax/TaxCalculator.java", """
            package com.bank.tax;

            import com.bank.model.Account;

            public class TaxCalculator {
                private static final double RATE = 0.18;

                public double tax(Account account) {
                    return account.getBalance() * RATE;
                }
            }
            """).withLabel("v2"));

        assertThat(analysis.categories()).containsExactly(ChangeCategory.CLASS_ADDED);
        assertThat(analysis.unreachedChangedTypes()).containsExactly("com.bank.tax.TaxCalculator");
        assertThat(analysis.impactedTests()).isEmpty();
        assertThat(analysis.stats().newTypes()).isEqualTo(1);
        assertThat(analysis.stats().newMethods()).isEqualTo(1);
        assertThat(analysis.stats().newFields()).isEqualTo(1);
    }

    @Test
    void deletedClassIsTracedInTheOldVersion() {
        ChangeAnalysis analysis = analyze(base.without(STRIPE_GATEWAY).withLabel("v2"));

        assertThat(analysis.categories()).containsExactly(ChangeCategory.CLASS_REMOVED);
        assertThat(analysis.impactedTests()).singleElement().satisfies(impact -> {
            assertThat(impact.testFqn()).isEqualTo("com.bank.payment.PaymentServiceTest");
            assertThat(impact.distance()).isEqualTo(2);
            assertThat(impact.fromOldVersion()).isTrue();
        });
    }

    @Test
    void endpointChangeIsTaggedAndUntestedControllerIsUnreached() {
        ChangeAnalysis analysis = analyze(edit(base, ACCOUNT_CONTROLLER, "0.05);", "0.06);"));

        assertThat(analysis.categories())
            .containsExactlyInAnyOrder(ChangeCategory.METHOD_BODY, ChangeCategory.API_ENDPOINT);
        assertThat(analysis.unreachedChangedTypes()).containsExactly("com.bank.api.AccountController");
        assertThat(analysis.impactedTests()).isEmpty();
    }

    @Test
    void changedTestClassHasDistanceZero() {
        ChangeAnalysis analysis = analyze(edit(base, LOAN_SERVICE_TEST,
            "    private final LoanService service = new LoanService();\n",
            "    private final LoanService service = new LoanService();\n\n"
                + "    @org.junit.jupiter.api.Test\n    void zeroBalanceGivesZeroInterest() {\n"
                + "        org.junit.jupiter.api.Assertions.assertEquals(0.0, service.monthlyInterest(newAccount(0), 0.1));\n"
                + "    }\n"));

        assertThat(analysis.categories()).containsExactly(ChangeCategory.TEST_CODE);
        assertThat(distances(analysis)).containsExactlyEntriesOf(Map.of("LoanServiceTest", 0));
        assertThat(analysis.testClasses()).filteredOn(t -> t.fqn().endsWith("LoanServiceTest"))
            .singleElement().extracting(TestClassInfo::testMethodCount).isEqualTo(2);
    }

    @Test
    void buildFileResourceAndDocumentationChangesAreCategorised() {
        InMemorySnapshot head = edit(base, "pom.xml", "<version>1.0.0</version>", "<version>1.0.1</version>");
        head = edit(head, "src/main/resources/application.properties", "0.05", "0.06");
        head = edit(head, "README.md", "tiny", "small");

        ChangeAnalysis analysis = analyze(head);

        assertThat(analysis.categories()).containsExactlyInAnyOrder(
            ChangeCategory.BUILD_FILE, ChangeCategory.MAIN_RESOURCE, ChangeCategory.DOCUMENTATION);
        assertThat(analysis.unmappedFiles()).containsExactly("src/main/resources/application.properties");
        assertThat(analysis.impactedTests()).isEmpty();
        assertThat(analysis.fileChanges()).allSatisfy(change -> {
            assertThat(change.linesAdded()).isEqualTo(1);
            assertThat(change.linesDeleted()).isEqualTo(1);
        });
    }

    @Test
    void reorderingMethodsIsCosmeticButReorderingInitializersIsNot() {
        InMemorySnapshot withInit = base.with("src/main/java/com/bank/util/Rates.java", """
            package com.bank.util;
            public class Rates {
                static double base = 0.05;
                static double premium = Rates.base * 2;
                static double low() { return base; }
                static double high() { return premium; }
            }
            """);
        InMemorySnapshot methodsSwapped = withInit.with("src/main/java/com/bank/util/Rates.java", """
            package com.bank.util;
            public class Rates {
                static double base = 0.05;
                static double premium = Rates.base * 2;
                static double high() { return premium; }
                static double low() { return base; }
            }
            """);
        InMemorySnapshot fieldsSwapped = withInit.with("src/main/java/com/bank/util/Rates.java", """
            package com.bank.util;
            public class Rates {
                static double premium = Rates.base * 2;
                static double base = 0.05;
                static double low() { return base; }
                static double high() { return premium; }
            }
            """);

        ChangeAnalysis methods = new ChangeAnalyzer().analyze(withInit, methodsSwapped);
        ChangeAnalysis fields = new ChangeAnalyzer().analyze(withInit, fieldsSwapped);

        assertThat(methods.categories()).containsExactly(ChangeCategory.COSMETIC_ONLY);
        // premium is now computed before base is set, so premium becomes 0.0: a real behaviour change
        // (legal Java, because Rates.base is a qualified reference).
        assertThat(fields.elementChanges()).extracting(ElementChange::kind)
            .containsExactly(ElementChange.Kind.INITIALIZATION_ORDER_CHANGED);
        assertThat(fields.categories()).containsExactly(ChangeCategory.CLASS_HEADER);
    }

    @Test
    void unparseableFileMakesTheAnalysisIncomplete() {
        ChangeAnalysis analysis = analyze(edit(base, ACCOUNT, "public double getBalance() {", "public double getBalance( {"));

        assertThat(analysis.complete()).isFalse();
        assertThat(analysis.parseProblems()).singleElement()
            .satisfies(p -> assertThat(p.path()).isEqualTo(ACCOUNT));
    }

    @Test
    void junit3TestsThatExtendTestCaseThroughABaseClassAreFound() {
        // Closure Compiler pattern: AliasTest extends CompilerTestCase extends junit.framework.TestCase,
        // and AliasTest itself has unannotated public void testXxx() methods.
        var v1 = InMemorySnapshot.of("v1", java.util.Map.of(
            "src/main/java/c/Alias.java", "package c; public class Alias { int run() { return 1; } }",
            "src/test/java/c/CompilerTestCase.java", """
                package c;
                import junit.framework.TestCase;
                public abstract class CompilerTestCase extends TestCase { protected void check() { } }
                """,
            "src/test/java/c/AliasTest.java", """
                package c;
                public class AliasTest extends CompilerTestCase {
                    public void testRun() { new Alias().run(); }
                    public void helper() { }
                }
                """));
        var v2 = v1.with("src/main/java/c/Alias.java", "package c; public class Alias { int run() { return 2; } }");

        ChangeAnalysis analysis = new ChangeAnalyzer().analyze(v1, v2);

        assertThat(analysis.testClasses()).singleElement().satisfies(test -> {
            assertThat(test.fqn()).isEqualTo("c.AliasTest");
            assertThat(test.testMethodCount()).isEqualTo(1);
        });
        assertThat(analysis.impactedTests()).extracting(TestImpact::testFqn).containsExactly("c.AliasTest");
    }
}
