package com.testpilot.analyzer.graph;

import com.testpilot.analyzer.java.JavaFileModel;
import com.testpilot.analyzer.java.JavaFileModel.ImportModel;
import com.testpilot.analyzer.java.TypeModel;
import java.util.Optional;

/**
 * Finds which project class a name in the code refers to, following Java's own lookup order.
 *
 * <p>Only project classes matter: a name that resolves to a library or JDK class (such as
 * {@code String} or {@code List}) returns empty and is ignored.
 *
 * <p>Example. In {@code com.bank.service.LoanService}:
 * <pre>
 *   import com.bank.model.Account;   // "Account"  -> com.bank.model.Account   (single import)
 *   InterestCalculator calc;          // "InterestCalculator" -> com.bank.service.InterestCalculator (same package)
 *   List&lt;Account&gt; list;           // "List" -> empty (not a project class)
 * </pre>
 *
 * <p>Limitation (shared by all static analysis): classes used only through reflection,
 * dependency-injection configuration or strings are not found. History, coverage and the
 * full-suite fallback exist to cover exactly these cases.
 */
public final class NameResolver {

    private final ProjectIndex index;

    public NameResolver(ProjectIndex index) {
        this.index = index;
    }

    public Optional<String> resolve(String name, JavaFileModel file) {
        if (name.contains(".")) {
            return resolveQualified(name, file);
        }
        return resolveSimple(name, file);
    }

    /** Resolves the owner class of a static import, e.g. {@code com.bank.util.MoneyUtils.round}. */
    public Optional<String> resolveStaticImport(ImportModel staticImport) {
        return longestKnownPrefix(staticImport.name());
    }

    private Optional<String> resolveQualified(String name, JavaFileModel file) {
        // "com.bank.util.MoneyUtils" or "com.bank.Outer.Inner": a fully qualified name.
        Optional<String> asWritten = longestKnownPrefix(name);
        if (asWritten.isPresent()) {
            return asWritten;
        }
        // "Outer.Inner" or "MoneyUtils.CONSTANT": resolve the first part as a simple name.
        String first = name.substring(0, name.indexOf('.'));
        return resolveSimple(first, file);
    }

    private Optional<String> resolveSimple(String name, JavaFileModel file) {
        // 1. Types declared in the same file.
        for (TypeModel type : file.types()) {
            if (type.simpleName().equals(name)) {
                return Optional.of(type.fqn());
            }
        }
        // 2. Single-type imports: import com.bank.model.Account;
        for (ImportModel imp : file.imports()) {
            if (!imp.isStatic() && !imp.isAsterisk() && lastSegment(imp.name()).equals(name)) {
                // The import may name a nested class (com.bank.Outer.Inner): use its top-level class.
                return longestKnownPrefix(imp.name());
            }
        }
        // 3. Same package.
        String samePackage = file.packageName().isEmpty() ? name : file.packageName() + "." + name;
        if (index.contains(samePackage)) {
            return Optional.of(samePackage);
        }
        // 4. On-demand imports: import com.bank.model.*;  or  import com.bank.Outer.*;
        for (ImportModel imp : file.imports()) {
            if (imp.isStatic() || !imp.isAsterisk()) {
                continue;
            }
            String candidate = imp.name() + "." + name;
            if (index.contains(candidate)) {
                return Optional.of(candidate);
            }
            if (index.hasNestedType(imp.name(), name)) {
                return Optional.of(imp.name());
            }
        }
        return Optional.empty();
    }

    /**
     * Returns the longest prefix of a dotted name that is a known top-level type. For
     * {@code com.bank.Outer.Inner} that is {@code com.bank.Outer}.
     */
    private Optional<String> longestKnownPrefix(String dottedName) {
        String candidate = dottedName;
        while (true) {
            if (index.contains(candidate)) {
                return Optional.of(candidate);
            }
            int lastDot = candidate.lastIndexOf('.');
            if (lastDot < 0) {
                return Optional.empty();
            }
            candidate = candidate.substring(0, lastDot);
        }
    }

    private static String lastSegment(String dottedName) {
        return dottedName.substring(dottedName.lastIndexOf('.') + 1);
    }
}
