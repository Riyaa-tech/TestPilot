package io.testpilot.analyzer;

import io.testpilot.analyzer.change.ChangedClass;
import io.testpilot.analyzer.features.TestFeatures;
import io.testpilot.analyzer.select.Scorer;
import io.testpilot.analyzer.select.SelectedTest;
import io.testpilot.analyzer.select.Selection;
import io.testpilot.analyzer.select.TestSelector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Real git history of a tiny shop project, analysed and run through the selection policy. */
class AnalysisAndSelectionTest {

    @TempDir
    Path dir;

    GitFixture git;
    String base;

    @BeforeEach
    void setUp() throws Exception {
        git = GitFixture.shop(dir);
        base = git.commit("initial");
    }

    /** A model that trusts the static evidence: 0.9 for tests calling a changed method's caller. */
    static final Scorer CONFIDENT = new Scorer() {
        @Override
        public Map<String, Double> score(Collection<TestFeatures> tests) {
            Map<String, Double> out = new HashMap<>();
            tests.forEach(t -> out.put(t.testClass(), t.get("reaches_changed_method_caller") > 0 ? 0.9 : 0.01));
            return out;
        }

        @Override
        public String version() {
            return "test";
        }
    };

    /** A model that is unsure about everything. */
    static final Scorer UNSURE = new Scorer() {
        @Override
        public Map<String, Double> score(Collection<TestFeatures> tests) {
            Map<String, Double> out = new HashMap<>();
            tests.forEach(t -> out.put(t.testClass(), 0.2));
            return out;
        }

        @Override
        public String version() {
            return "test";
        }
    };

    static final Scorer BROKEN = new Scorer() {
        @Override
        public Map<String, Double> score(Collection<TestFeatures> tests) throws Exception {
            throw new java.io.IOException("connection refused");
        }

        @Override
        public String version() {
            return "test";
        }
    };

    Selection select(Scorer scorer) throws Exception {
        String head = git.commit("change");
        UpdateAnalysis a = UpdateAnalyzer.analyze(git.record(base, head));
        return new TestSelector().select(a, scorer);
    }

    @Test
    void mapsChangedLinesToClassAndMethod() throws Exception {
        git.write("src/main/java/shop/MoneyMath.java", """
                package shop;

                public final class MoneyMath {
                    public static long withTax(long amount) {
                        return amount + amount / 5;
                    }
                }
                """);
        String head = git.commit("tax 20%");
        UpdateAnalysis a = UpdateAnalyzer.analyze(git.record(base, head));
        ChangedClass c = a.changes().classes().get("shop.MoneyMath");
        assertThat(c.methods()).containsExactly("withTax");
        assertThat(c.behavioural()).isTrue();
        assertThat(a.graph().uses("shop.OrderService")).contains("shop.Order", "shop.MoneyMath");
        TestFeatures order = a.features().get("shop.OrderServiceTest");
        assertThat(order.reached()).containsEntry("shop.MoneyMath", 2);
        assertThat(order.get("reaches_changed_method_caller")).isEqualTo(1.0);
        assertThat(a.features().get("shop.PaymentServiceTest").get("reachable")).isZero();
        assertThat(a.commits()).hasSize(1);
    }

    @Test
    void confidentModelSelectsOnlyTheAffectedTest() throws Exception {
        git.write("src/main/java/shop/MoneyMath.java", """
                package shop;

                public final class MoneyMath {
                    public static long withTax(long amount) {
                        return amount + amount / 5;
                    }
                }
                """);
        Selection s = select(CONFIDENT);
        assertThat(s.mode()).isEqualTo(Selection.Mode.SELECTIVE);
        assertThat(s.tests()).extracting(SelectedTest::testClass).containsExactly("shop.OrderServiceTest");
        assertThat(s.totalTests()).isEqualTo(2);
        assertThat(s.tests().get(0).confidence()).isEqualTo(0.9);
        assertThat(s.tests().get(0).reason()).contains("MoneyMath");
    }

    @Test
    void lowConfidenceExpandsWithDependencyAnalysis() throws Exception {
        git.write("src/main/java/shop/Order.java", """
                package shop;

                public class Order {
                    private final long amount;

                    public Order(long amount) {
                        this.amount = Math.max(amount, 0);
                    }

                    public long amount() {
                        return amount;
                    }
                }
                """);
        Selection s = select(UNSURE);
        assertThat(s.mode()).isEqualTo(Selection.Mode.EXPANDED);
        assertThat(s.tests()).extracting(SelectedTest::testClass).containsExactly("shop.OrderServiceTest");
        assertThat(s.tests().get(0).source()).isEqualTo(SelectedTest.Source.DEPENDENCY);
        assertThat(s.tests().get(0).reason()).contains("Model confidence low (0.20)");
    }

    @Test
    void modelUnavailableFallsBackToDependencyAnalysis() throws Exception {
        git.write("src/main/java/shop/PaymentService.java", """
                package shop;

                public class PaymentService {
                    public boolean settle(long amount) {
                        return amount >= 0;
                    }
                }
                """);
        Selection s = select(BROKEN);
        assertThat(s.mode()).isEqualTo(Selection.Mode.EXPANDED);
        assertThat(s.reason()).contains("ML model unavailable").contains("connection refused");
        assertThat(s.tests()).extracting(SelectedTest::testClass).containsExactly("shop.PaymentServiceTest");
    }

    @Test
    void buildFileChangeRunsTheFullSuite() throws Exception {
        git.write("pom.xml", "<project><version>2</version></project>\n");
        Selection s = select(CONFIDENT);
        assertThat(s.mode()).isEqualTo(Selection.Mode.FULL);
        assertThat(s.reason()).contains("pom.xml");
        assertThat(s.tests()).hasSize(2).allMatch(t -> t.source() == SelectedTest.Source.FULL_SUITE);
    }

    @Test
    void newCodeNoTestReachesRunsTheFullSuiteAsLastResort() throws Exception {
        git.write("src/main/java/shop/Exporter.java", """
                package shop;

                public class Exporter {
                    private int rows = 10;

                    public int rows() {
                        return rows;
                    }
                }
                """);
        Selection s = select(CONFIDENT);
        assertThat(s.mode()).isEqualTo(Selection.Mode.FULL);
        assertThat(s.reason()).contains("Exporter").contains("no test reaches it");
    }

    @Test
    void newCodeWithItsOwnTestRunsJustThatTest() throws Exception {
        git.write("src/main/java/shop/Exporter.java", """
                package shop;

                public class Exporter {
                    public int rows() {
                        return 10;
                    }
                }
                """);
        git.write("src/test/java/shop/ExporterTest.java", """
                package shop;

                import org.junit.jupiter.api.Test;
                import static org.junit.jupiter.api.Assertions.assertEquals;

                class ExporterTest {
                    @Test
                    void rows() {
                        assertEquals(10, new Exporter().rows());
                    }
                }
                """);
        Selection s = select(CONFIDENT);
        assertThat(s.mode()).isEqualTo(Selection.Mode.SELECTIVE);
        assertThat(s.tests()).extracting(SelectedTest::testClass).containsExactly("shop.ExporterTest");
        assertThat(s.tests().get(0).source()).isEqualTo(SelectedTest.Source.CHANGED_TEST);
        assertThat(s.totalTests()).isEqualTo(3);
    }

    @Test
    void commentsAndDocsOnlyRunNoTests() throws Exception {
        git.write("README.md", "# shop\n\nNow documented.\n");
        git.write("src/main/java/shop/OrderService.java", git.git("show", "HEAD:src/main/java/shop/OrderService.java")
                .replace("/** Order totals. */", "/** Order totals, with tax. */"));
        Selection s = select(CONFIDENT);
        assertThat(s.mode()).isEqualTo(Selection.Mode.NONE);
        assertThat(s.tests()).isEmpty();
    }

    @Test
    void unparseableChangedFileRunsTheFullSuite() throws Exception {
        git.write("src/main/java/shop/PaymentService.java", "package shop; public class PaymentService { oops");
        Selection s = select(CONFIDENT);
        assertThat(s.mode()).isEqualTo(Selection.Mode.FULL);
        assertThat(s.reason()).contains("Could not parse");
    }

    @Test
    void resourceChangeRunsTheFullSuite() throws Exception {
        git.write("src/main/resources/app.properties", "tax=0.2\n");
        Selection s = select(CONFIDENT);
        assertThat(s.mode()).isEqualTo(Selection.Mode.FULL);
        assertThat(s.reason()).contains("app.properties");
    }
}
