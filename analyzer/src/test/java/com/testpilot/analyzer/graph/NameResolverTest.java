package com.testpilot.analyzer.graph;

import static org.assertj.core.api.Assertions.assertThat;

import com.testpilot.analyzer.java.JavaFileModel;
import com.testpilot.analyzer.java.JavaSourceParser;
import com.testpilot.analyzer.java.SourceSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class NameResolverTest {

    private final JavaSourceParser parser = new JavaSourceParser();

    private JavaFileModel file(String path, String source) {
        return parser.parse(path, source, SourceSet.MAIN).model();
    }

    private final JavaFileModel outer = file("src/main/java/com/bank/Outer.java",
        "package com.bank; public class Outer { public static class Inner { } }");
    private final JavaFileModel list = file("src/main/java/com/bank/model/List.java",
        "package com.bank.model; public class List { }");

    private Optional<String> resolve(String name, String source) {
        JavaFileModel user = file("src/main/java/com/app/User.java", source);
        ProjectIndex index = new ProjectIndex(List.of(outer, list, user));
        return new NameResolver(index).resolve(name, user);
    }

    @Test
    void nestedClassImportResolvesToItsTopLevelClass() {
        String source = "package com.app; import com.bank.Outer.Inner; class User { Inner i; }";
        assertThat(resolve("Inner", source)).contains("com.bank.Outer");
    }

    @Test
    void wildcardImportOfAClassMatchesOnlyItsRealNestedTypes() {
        String source = "package com.app; import com.bank.Outer.*; class User { }";
        assertThat(resolve("Inner", source)).contains("com.bank.Outer");
        assertThat(resolve("Map", source)).isEmpty(); // Outer has no nested Map
    }

    @Test
    void explicitImportWinsOverWildcardImport() {
        // java.util.List is imported explicitly, so the project's com.bank.model.List must not be used.
        String source = "package com.app; import java.util.List; import com.bank.model.*; class User { }";
        assertThat(resolve("List", source)).isEmpty();
    }

    @Test
    void wildcardImportFindsProjectClass() {
        String source = "package com.app; import com.bank.model.*; class User { }";
        assertThat(resolve("List", source)).contains("com.bank.model.List");
    }

    @Test
    void libraryAndJdkNamesAreIgnored() {
        String source = "package com.app; import java.util.Map; class User { }";
        Map.of("Map", "", "String", "", "java.time.Instant", "")
            .keySet().forEach(name -> assertThat(resolve(name, source)).as(name).isEmpty());
    }
}
