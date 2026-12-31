package io.testpilot.analyzer.java;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.type.ClassOrInterfaceType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * All classes of one project version, parsed with JavaParser (the code is read, never run).
 *
 * <p>Example: for {@code OrderService} with a field {@code OrderRepository repository} and a call
 * {@code MoneyMath.applyRate(...)}, {@code references} holds {@code shop.repo.OrderRepository} and
 * {@code shop.util.MoneyMath}, and {@code calledMethods} holds {@code applyRate}.
 */
public final class SourceIndex {

    private static final Set<String> TEST_ANNOTATIONS =
            Set.of("Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate");

    private final Map<String, ClassInfo> classes;
    private final Map<String, String> parseErrors;
    private final Map<String, List<String>> classesByPath;

    private SourceIndex(Map<String, ClassInfo> classes, Map<String, String> parseErrors) {
        this.classes = classes;
        this.parseErrors = parseErrors;
        this.classesByPath = new HashMap<>();
        classes.values().forEach(c -> classesByPath.computeIfAbsent(c.path(), k -> new ArrayList<>()).add(c.name()));
    }

    public static SourceIndex build(Map<String, String> files) {
        JavaParser parser = new JavaParser(new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));
        Map<String, CompilationUnit> units = new LinkedHashMap<>();
        Map<String, String> errors = new LinkedHashMap<>();
        files.entrySet().stream().filter(e -> e.getKey().endsWith(".java")).sorted(Map.Entry.comparingByKey())
                .forEach(e -> {
                    ParseResult<CompilationUnit> result = parser.parse(e.getValue());
                    if (result.isSuccessful() && result.getResult().isPresent()) {
                        units.put(e.getKey(), result.getResult().get());
                    } else {
                        errors.put(e.getKey(), result.getProblems().isEmpty()
                                ? "could not parse" : result.getProblems().get(0).getMessage());
                    }
                });

        // Pass 1: declared types. Nested types map to their top-level class.
        Map<String, String> known = new HashMap<>();          // fully qualified name (also Outer.Inner) -> top-level
        Map<String, List<String>> bySimpleName = new HashMap<>();
        for (CompilationUnit cu : units.values()) {
            String pkg = cu.getPackageDeclaration().map(p -> p.getNameAsString() + ".").orElse("");
            for (TypeDeclaration<?> type : cu.getTypes()) {
                String top = pkg + type.getNameAsString();
                known.put(top, top);
                bySimpleName.computeIfAbsent(type.getNameAsString(), k -> new ArrayList<>()).add(top);
                type.findAll(TypeDeclaration.class).forEach(nested -> {
                    if (nested != type) {
                        known.put(top + "." + nested.getNameAsString(), top);
                    }
                });
            }
        }

        // Pass 2: each top-level class, its methods, references and calls.
        Map<String, ClassInfo> classes = new LinkedHashMap<>();
        for (Map.Entry<String, CompilationUnit> e : units.entrySet()) {
            CompilationUnit cu = e.getValue();
            String pkg = cu.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
            Resolver resolver = new Resolver(pkg, cu.getImports(), known, bySimpleName);
            for (TypeDeclaration<?> type : cu.getTypes()) {
                String name = (pkg.isEmpty() ? "" : pkg + ".") + type.getNameAsString();
                Set<String> refs = new TreeSet<>();
                type.findAll(ClassOrInterfaceType.class).forEach(t -> resolver.resolve(qualified(t)).ifPresent(refs::add));
                type.findAll(NameExpr.class).forEach(n -> resolver.resolve(n.getNameAsString()).ifPresent(refs::add));
                type.findAll(FieldAccessExpr.class).forEach(f -> resolver.resolve(f.toString()).ifPresent(refs::add));
                type.findAll(AnnotationExpr.class).forEach(a -> resolver.resolve(a.getNameAsString()).ifPresent(refs::add));
                cu.getImports().forEach(i -> {
                    if (!i.isAsterisk()) {
                        String imported = i.isStatic() ? parentOf(i.getNameAsString()) : i.getNameAsString();
                        if (known.containsKey(imported)) {
                            refs.add(known.get(imported));
                        }
                    }
                });
                refs.remove(name);
                Set<String> calls = new TreeSet<>();
                type.findAll(MethodCallExpr.class).forEach(m -> calls.add(m.getNameAsString()));
                type.findAll(MethodReferenceExpr.class).forEach(m -> calls.add(m.getIdentifier()));
                List<ClassInfo.MethodRange> methods = new ArrayList<>();
                for (CallableDeclaration<?> c : type.findAll(CallableDeclaration.class)) {
                    String methodName = c instanceof ConstructorDeclaration ? "<init>" : c.getNameAsString();
                    methods.add(new ClassInfo.MethodRange(methodName, begin(c), end(c)));
                }
                boolean test = isTest(e.getKey(), type);
                classes.put(name, new ClassInfo(name, type.getNameAsString(), e.getKey(), test, begin(type), end(type),
                        List.copyOf(methods), Set.copyOf(refs), Set.copyOf(calls)));
            }
        }
        return new SourceIndex(classes, errors);
    }

    public Collection<ClassInfo> classes() {
        return classes.values();
    }

    public ClassInfo get(String name) {
        return classes.get(name);
    }

    public List<ClassInfo> tests() {
        return classes.values().stream().filter(ClassInfo::test).toList();
    }

    /** Top-level classes declared in a file (usually one). */
    public List<String> classesIn(String path) {
        return classesByPath.getOrDefault(path, List.of());
    }

    /** The top-level class of a file containing a line. */
    public ClassInfo classAt(String path, int line) {
        ClassInfo first = null;
        for (String name : classesIn(path)) {
            ClassInfo c = classes.get(name);
            first = first == null ? c : first;
            if (line >= c.beginLine() && line <= c.endLine()) {
                return c;
            }
        }
        return first;
    }

    public Map<String, String> parseErrors() {
        return parseErrors;
    }

    /** Whether a path holds test code: Maven/Gradle test folders. */
    public static boolean isTestPath(String path) {
        return path.startsWith("src/test/") || path.contains("/src/test/");
    }

    private static boolean isTest(String path, TypeDeclaration<?> type) {
        if (!isTestPath(path)) {
            return false;
        }
        if (type instanceof ClassOrInterfaceDeclaration c && (c.isInterface() || c.hasModifier(Modifier.Keyword.ABSTRACT))) {
            return false;
        }
        boolean annotated = type.findAll(MethodDeclaration.class).stream()
                .anyMatch(m -> m.getAnnotations().stream().anyMatch(a -> TEST_ANNOTATIONS.contains(simple(a.getNameAsString()))));
        String n = type.getNameAsString();
        return annotated || n.endsWith("Test") || n.endsWith("Tests") || n.endsWith("IT");
    }

    private static String qualified(ClassOrInterfaceType t) {
        return t.getScope().map(s -> qualified(s) + ".").orElse("") + t.getNameAsString();
    }

    private static String simple(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private static String parentOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }

    private static int begin(Node n) {
        return n.getBegin().map(p -> p.line).orElse(0);
    }

    private static int end(Node n) {
        return n.getEnd().map(p -> p.line).orElse(0);
    }

    /** Resolves a type name used in one file to a project class, the way the compiler would. */
    private record Resolver(String pkg, List<ImportDeclaration> imports, Map<String, String> known,
                            Map<String, List<String>> bySimpleName) {

        Resolver(String pkg, Collection<ImportDeclaration> imports, Map<String, String> known,
                 Map<String, List<String>> bySimpleName) {
            this(pkg, List.copyOf(imports), known, bySimpleName);
        }

        java.util.Optional<String> resolve(String name) {
            if (name == null || name.isEmpty()) {
                return java.util.Optional.empty();
            }
            if (known.containsKey(name)) {
                return java.util.Optional.of(known.get(name));
            }
            String first = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
            String rest = name.contains(".") ? name.substring(name.indexOf('.')) : "";
            for (ImportDeclaration i : imports) {
                String imported = i.getNameAsString();
                if (!i.isAsterisk() && !i.isStatic() && imported.endsWith("." + first)) {
                    return lookup(imported + rest);
                }
            }
            java.util.Optional<String> local = lookup((pkg.isEmpty() ? "" : pkg + ".") + first + rest);
            if (local.isPresent()) {
                return local;
            }
            for (ImportDeclaration i : imports) {
                if (i.isAsterisk() && !i.isStatic()) {
                    java.util.Optional<String> viaStar = lookup(i.getNameAsString() + "." + first + rest);
                    if (viaStar.isPresent()) {
                        return viaStar;
                    }
                }
            }
            return java.util.Optional.empty();
        }

        private java.util.Optional<String> lookup(String candidate) {
            String c = candidate;
            while (true) {
                if (known.containsKey(c)) {
                    return java.util.Optional.of(known.get(c));
                }
                int dot = c.lastIndexOf('.');
                if (dot < 0) {
                    return java.util.Optional.empty();
                }
                c = c.substring(0, dot);   // a.b.Outer.Inner.CONSTANT -> a.b.Outer.Inner -> a.b.Outer
            }
        }
    }
}
