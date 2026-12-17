package com.testpilot.analyzer.java;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JavaSourceParserTest {

    private final JavaSourceParser parser = new JavaSourceParser();

    private TypeModel parseSingleType(String source) {
        ParseResult result = parser.parse("src/main/java/X.java", source, SourceSet.MAIN);
        assertThat(result.isOk()).as("parse problem: %s", result.problem()).isTrue();
        return result.model().types().get(0);
    }

    @Test
    void commentsAndFormattingDoNotChangeTheModel() {
        TypeModel compact = parseSingleType("""
            package p;
            class Calc { int add(int a,int b){return a+b;} }
            """);
        TypeModel spaced = parseSingleType("""
            package p;

            /** Adds numbers. */
            class Calc {
                // simple addition
                int add(int a, int b) {
                    return a + b; // no overflow check
                }
            }
            """);

        assertThat(spaced.header()).isEqualTo(compact.header());
        assertThat(spaced.members().get("add(int,int)").declaration())
            .isEqualTo(compact.members().get("add(int,int)").declaration());
        assertThat(spaced.members().get("add(int,int)").body())
            .isEqualTo(compact.members().get("add(int,int)").body());
    }

    @Test
    void memberKeysCoverConstructorsFieldsNestedTypesEnumsAndInitializers() {
        TypeModel type = parseSingleType("""
            package p;
            import java.util.List;
            public class Bank {
                static final int LIMIT = 10, MAX = 20;
                static { System.out.println("loaded"); }
                public Bank(String name) { }
                <T> List<T> all(List<T> items, String... tags) { return items; }
                enum Level { LOW, HIGH; int weight() { return 1; } }
                record Entry(long id) { }
            }
            """);

        assertThat(type.members().keySet()).containsExactlyInAnyOrder(
            "LIMIT", "MAX", "<clinit>#0", "<init>(String)", "all(List<T>,String...)",
            "Level{}", "Level.LOW", "Level.HIGH", "Level.weight()", "Entry{}");
        assertThat(type.members().get("Level{}").kind()).isEqualTo(MemberModel.Kind.NESTED_TYPE);
    }

    @Test
    void nestedTypeSupertypesAreAlsoReferences() {
        // Regression test: copying nested declarations once removed these names from the tree.
        TypeModel type = parseSingleType("""
            package p;
            class OuterTest {
                static class Fake implements Gateway, Auditable { }
                interface Local extends Marker { }
            }
            """);

        assertThat(type.referencedNames()).contains("Gateway", "Auditable", "Marker");
        assertThat(type.supertypeNames()).containsExactlyInAnyOrder("Gateway", "Auditable", "Marker");
        assertThat(type.members()).containsKeys("Fake{}", "Local{}");
    }

    @Test
    void referencesIncludeQualifiedNamesStaticCallsAndAnnotations() {
        TypeModel type = parseSingleType("""
            package p;
            @Audited
            class Report {
                String run() {
                    double d = com.bank.util.MoneyUtils.round(1.0);
                    return Formatter.format(d) + Map.Entry.class;
                }
            }
            """);

        assertThat(type.referencedNames())
            .contains("Audited", "com.bank.util.MoneyUtils", "Formatter", "Map.Entry");
    }

    @Test
    void oldCodeThatIsInvalidInNewJavaIsParsedWithJava8Rules() {
        // "_" as a variable name was legal in Java 8 and is not in modern Java.
        ParseResult result = parser.parse("src/main/java/Old.java", """
            class Old {
                void run() { int _ = 1; System.out.println(_); }
            }
            """, SourceSet.MAIN);

        assertThat(result.isOk()).isTrue();
    }

    @Test
    void recordsAndJunit3TestsAreUnderstood() {
        TypeModel record = parseSingleType("package p; public record Money(long cents, String currency) { }");
        assertThat(record.kind()).isEqualTo(TypeModel.Kind.RECORD);
        assertThat(record.header()).contains("long cents", "String currency");

        ParseResult junit3 = parser.parse("src/test/java/p/OldTest.java", """
            package p;
            import junit.framework.TestCase;
            public class OldTest extends TestCase {
                public void testAddition() { assertEquals(2, 1 + 1); }
                public void helper() { }
            }
            """, SourceSet.TEST);
        assertThat(junit3.model().testFramework()).isEqualTo(JavaFileModel.TestFramework.JUNIT3);
        assertThat(junit3.model().types().get(0).testMethodCount()).isEqualTo(1);
    }

    @Test
    void typeNamesStartingWithDollarAreReferences() {
        // Real case (Defects4J Gson-14/16/18): $Gson$Types is only used through static calls.
        TypeModel type = parseSingleType("""
            package p;
            class Reflect { Object f(Object t) { int local = 1; return $Gson$Types.canonicalize(t); } }
            """);
        assertThat(type.referencedNames()).contains("$Gson$Types").doesNotContain("local");
    }

    @Test
    void syntaxErrorsAreReportedNotThrown() {
        ParseResult result = parser.parse("src/main/java/Broken.java", "class Broken { void x( { } }", SourceSet.MAIN);

        assertThat(result.isOk()).isFalse();
        assertThat(result.problem()).isNotBlank();
    }
}
