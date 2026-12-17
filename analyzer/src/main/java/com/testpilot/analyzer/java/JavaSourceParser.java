package com.testpilot.analyzer.java;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ParserConfiguration.LanguageLevel;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.AnnotationMemberDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.CompactConstructorDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumConstantDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.InitializerDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithAnnotations;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.printer.DefaultPrettyPrinter;
import com.github.javaparser.printer.configuration.DefaultConfigurationOption;
import com.github.javaparser.printer.configuration.DefaultPrinterConfiguration;
import com.github.javaparser.printer.configuration.DefaultPrinterConfiguration.ConfigOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Turns Java source text into a {@link JavaFileModel}. It only reads the text; it never compiles
 * or runs anything, so it is safe to use on untrusted repositories.
 *
 * <p>Parsing first uses Java 25 rules. If that fails, it retries with Java 8 rules, because older
 * code may use names that later became keywords (for example a variable called {@code record}).
 */
public final class JavaSourceParser {

    /** Test annotations of JUnit 4, JUnit 5 and TestNG, compared by simple name. */
    private static final Set<String> TEST_ANNOTATIONS =
        Set.of("Test", "ParameterizedTest", "RepeatedTest", "TestFactory", "TestTemplate");

    private final JavaParser modernParser =
        new JavaParser(new ParserConfiguration().setLanguageLevel(LanguageLevel.JAVA_25));
    private final JavaParser legacyParser =
        new JavaParser(new ParserConfiguration().setLanguageLevel(LanguageLevel.JAVA_8));
    private final DefaultPrettyPrinter printer;

    public JavaSourceParser() {
        var config = new DefaultPrinterConfiguration();
        config.removeOption(new DefaultConfigurationOption(ConfigOption.PRINT_COMMENTS));
        config.removeOption(new DefaultConfigurationOption(ConfigOption.PRINT_JAVADOC));
        this.printer = new DefaultPrettyPrinter(config);
    }

    public com.testpilot.analyzer.java.ParseResult parse(String path, String source, SourceSet sourceSet) {
        ParseResult<CompilationUnit> result = modernParser.parse(source);
        if (!result.isSuccessful()) {
            ParseResult<CompilationUnit> legacy = legacyParser.parse(source);
            if (legacy.isSuccessful()) {
                result = legacy;
            }
        }
        if (!result.isSuccessful() || result.getResult().isEmpty()) {
            String problem = result.getProblems().stream()
                .limit(3)
                .map(p -> p.getVerboseMessage().lines().findFirst().orElse(""))
                .collect(Collectors.joining("; "));
            return com.testpilot.analyzer.java.ParseResult.failed(path, problem);
        }
        return com.testpilot.analyzer.java.ParseResult.ok(toModel(path, sourceSet, result.getResult().get()));
    }

    private JavaFileModel toModel(String path, SourceSet sourceSet, CompilationUnit unit) {
        String packageName = unit.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
        List<JavaFileModel.ImportModel> imports = unit.getImports().stream()
            .map(i -> new JavaFileModel.ImportModel(i.getNameAsString(), i.isStatic(), i.isAsterisk()))
            .toList();

        List<TypeModel> types = new ArrayList<>();
        for (TypeDeclaration<?> type : unit.getTypes()) {
            types.add(toTypeModel(packageName, type, imports));
        }
        return new JavaFileModel(path, sourceSet, packageName, imports, types, detectFramework(imports));
    }

    private TypeModel toTypeModel(String packageName, TypeDeclaration<?> type,
                                  List<JavaFileModel.ImportModel> imports) {
        String name = type.getNameAsString();
        String fqn = packageName.isEmpty() ? name : packageName + "." + name;
        Set<String> references = referencedNames(type);

        Map<String, MemberModel> members = new LinkedHashMap<>();
        collectMembers(type, "", members);

        List<String> supertypes = new ArrayList<>();
        type.walk(TypeDeclaration.class, t -> supertypes.addAll(supertypeNames(t)));

        boolean junit3 = supertypes.stream().anyMatch(s -> s.equals("TestCase") || s.endsWith(".TestCase"));
        int testMethods = (int) type.findAll(MethodDeclaration.class).stream()
            .filter(m -> isTestMethod(m, junit3))
            .count();
        int junit3Style = (int) type.findAll(MethodDeclaration.class).stream()
            .filter(m -> !isTestMethod(m, false) && isTestMethod(m, true))
            .count();

        boolean isAbstract = type instanceof ClassOrInterfaceDeclaration c && c.isAbstract();

        return new TypeModel(
            fqn, name, kindOf(type), isAbstract, annotationNames(type), header(type),
            members, List.copyOf(supertypes), references, testMethods, junit3Style,
            type.getBegin().map(p -> p.line).orElse(0),
            type.getEnd().map(p -> p.line).orElse(0));
    }

    // ---------------------------------------------------------------- members

    private void collectMembers(TypeDeclaration<?> type, String prefix, Map<String, MemberModel> out) {
        int initializerIndex = 0;
        if (type instanceof EnumDeclaration enumDecl) {
            for (EnumConstantDeclaration constant : enumDecl.getEntries()) {
                put(out, MemberModel.Kind.ENUM_CONSTANT, prefix + constant.getNameAsString(),
                    constant.getNameAsString(), print(constant), "", constant);
            }
        }
        for (BodyDeclaration<?> member : type.getMembers()) {
            switch (member) {
                case MethodDeclaration m -> {
                    String declaration = join(annotationsText(m), modifiersText(m.getModifiers()),
                        printAll(m.getTypeParameters(), ", ", "<", ">"), print(m.getType()), m.getNameAsString(),
                        printAll(m.getParameters(), ", ", "(", ")"), printAll(m.getThrownExceptions(), ", ", "throws ", ""));
                    put(out, MemberModel.Kind.METHOD, prefix + m.getNameAsString() + params(m.getParameters()),
                        m.getNameAsString(), declaration, m.getBody().map(this::print).orElse(""), m);
                }
                case ConstructorDeclaration c -> {
                    String declaration = join(annotationsText(c), modifiersText(c.getModifiers()),
                        printAll(c.getTypeParameters(), ", ", "<", ">"), c.getNameAsString(),
                        printAll(c.getParameters(), ", ", "(", ")"), printAll(c.getThrownExceptions(), ", ", "throws ", ""));
                    put(out, MemberModel.Kind.CONSTRUCTOR, prefix + "<init>" + params(c.getParameters()),
                        "<init>", declaration, print(c.getBody()), c);
                }
                case CompactConstructorDeclaration c -> {
                    String declaration = join(annotationsText(c), modifiersText(c.getModifiers()), c.getNameAsString());
                    put(out, MemberModel.Kind.CONSTRUCTOR, prefix + "<init>(compact)",
                        "<init>", declaration, print(c.getBody()), c);
                }
                case FieldDeclaration f -> {
                    for (VariableDeclarator variable : f.getVariables()) {
                        // One declaration may hold several variables (int a, b;): each is a member.
                        String declaration = join(annotationsText(f), modifiersText(f.getModifiers()),
                            print(variable.getType()), print(variable));
                        put(out, MemberModel.Kind.FIELD, prefix + variable.getNameAsString(),
                            variable.getNameAsString(), declaration, "", variable.getInitializer().isPresent(), f);
                    }
                }
                case InitializerDeclaration i -> {
                    String key = prefix + (i.isStatic() ? "<clinit>#" : "<init-block>#") + initializerIndex++;
                    put(out, MemberModel.Kind.INITIALIZER, key, key, i.isStatic() ? "static" : "",
                        print(i.getBody()), true, i);
                }
                case AnnotationMemberDeclaration a ->
                    put(out, MemberModel.Kind.METHOD, prefix + a.getNameAsString() + "()",
                        a.getNameAsString(), print(a), "", a);
                case TypeDeclaration<?> nested -> {
                    String nestedPrefix = prefix + nested.getNameAsString() + ".";
                    put(out, MemberModel.Kind.NESTED_TYPE, prefix + nested.getNameAsString() + "{}",
                        nested.getNameAsString(), header(nested), "", nested);
                    collectMembers(nested, nestedPrefix, out);
                }
                default -> {
                    // Other body declarations (e.g. stray semicolons) carry no behaviour.
                }
            }
        }
    }

    private void put(Map<String, MemberModel> out, MemberModel.Kind kind, String key, String name,
                     String declaration, String body, Node node) {
        put(out, kind, key, name, declaration, body, false, node);
    }

    private void put(Map<String, MemberModel> out, MemberModel.Kind kind, String key, String name,
                     String declaration, String body, boolean runsAtInit, Node node) {
        Set<String> annotations = node instanceof NodeWithAnnotations<?> withAnnotations
            ? annotationNames(withAnnotations) : Set.of();
        // Overloads with identical parameter text cannot compile, so duplicates are unexpected;
        // keep the first rather than failing on unusual code.
        out.putIfAbsent(key, new MemberModel(kind, key, name, declaration, body, annotations, runsAtInit,
            node.getBegin().map(p -> p.line).orElse(0), node.getEnd().map(p -> p.line).orElse(0)));
    }

    private String params(NodeList<Parameter> parameters) {
        return parameters.stream()
            .map(p -> print(p.getType()) + (p.isVarArgs() ? "..." : ""))
            .collect(Collectors.joining(",", "(", ")"));
    }

    // ---------------------------------------------------------------- header, names, tests

    /**
     * The type declaration without its members: annotations, modifiers, kind, name, type
     * parameters, record components, extends/implements/permits. Built from the parts instead of
     * from a modified copy of the syntax tree: copying nested declarations with JavaParser changed
     * the original tree (found by the fixture tests), so this parser never copies nodes.
     */
    private String header(TypeDeclaration<?> type) {
        String parts = switch (type) {
            case ClassOrInterfaceDeclaration c -> join(c.isInterface() ? "interface" : "class", c.getNameAsString(),
                printAll(c.getTypeParameters(), ", ", "<", ">"),
                printAll(c.getExtendedTypes(), ", ", "extends ", ""),
                printAll(c.getImplementedTypes(), ", ", "implements ", ""),
                printAll(c.getPermittedTypes(), ", ", "permits ", ""));
            case RecordDeclaration r -> join("record", r.getNameAsString(),
                printAll(r.getTypeParameters(), ", ", "<", ">"), printAll(r.getParameters(), ", ", "(", ")"),
                printAll(r.getImplementedTypes(), ", ", "implements ", ""));
            case EnumDeclaration e -> join("enum", e.getNameAsString(),
                printAll(e.getImplementedTypes(), ", ", "implements ", ""));
            default -> join("@interface", type.getNameAsString());
        };
        return join(annotationsText(type), modifiersText(type.getModifiers()), parts);
    }

    private String printAll(NodeList<? extends Node> nodes, String separator, String prefix, String suffix) {
        if (nodes.isEmpty()) {
            return "";
        }
        return nodes.stream().map(this::print).collect(Collectors.joining(separator, prefix, suffix));
    }

    private String modifiersText(NodeList<Modifier> modifiers) {
        return modifiers.stream().map(this::print).collect(Collectors.joining(" "));
    }

    /** Joins non-empty parts with single spaces. */
    private static String join(String... parts) {
        return java.util.Arrays.stream(parts).filter(p -> !p.isBlank()).collect(Collectors.joining(" "));
    }

    private List<String> supertypeNames(TypeDeclaration<?> type) {
        NodeList<ClassOrInterfaceType> types = new NodeList<>();
        switch (type) {
            case ClassOrInterfaceDeclaration c -> {
                types.addAll(c.getExtendedTypes());
                types.addAll(c.getImplementedTypes());
            }
            case EnumDeclaration e -> types.addAll(e.getImplementedTypes());
            case RecordDeclaration r -> types.addAll(r.getImplementedTypes());
            default -> {
            }
        }
        return types.stream().map(ClassOrInterfaceType::getNameWithScope).toList();
    }

    /**
     * Every name in the code that may refer to a type, exactly as written. Examples:
     * {@code Account}, {@code Map.Entry}, {@code com.bank.util.MoneyUtils}, and {@code MoneyUtils}
     * from a call like {@code MoneyUtils.round(x)}. Names that are not project classes are
     * discarded later, during resolution.
     *
     * <p>Plain names starting with a lowercase letter are skipped (they are variables). Anything
     * else is kept: type names may start with {@code $} or {@code _}, e.g. Gson's
     * {@code $Gson$Types.canonicalize(t)} (a "starts with a capital" rule missed it).
     */
    private Set<String> referencedNames(TypeDeclaration<?> type) {
        Set<String> names = new TreeSet<>();
        type.findAll(ClassOrInterfaceType.class).forEach(t -> names.add(t.getNameWithScope()));
        type.findAll(AnnotationExpr.class).forEach(a -> names.add(a.getNameAsString()));
        type.findAll(NameExpr.class).stream()
            .map(NameExpr::getNameAsString)
            .filter(n -> !Character.isLowerCase(n.charAt(0)))
            .forEach(names::add);
        type.findAll(FieldAccessExpr.class).stream()
            .filter(JavaSourceParser::isPlainNameChain)
            .forEach(f -> names.add(f.toString()));
        return names;
    }

    /** True for chains like {@code com.bank.util.MoneyUtils} (names only, no calls or literals). */
    private static boolean isPlainNameChain(FieldAccessExpr expr) {
        Node scope = expr.getScope();
        while (scope instanceof FieldAccessExpr inner) {
            scope = inner.getScope();
        }
        return scope instanceof NameExpr;
    }

    private static boolean isTestMethod(MethodDeclaration method, boolean junit3Class) {
        boolean annotated = method.getAnnotations().stream()
            .map(a -> simpleName(a.getNameAsString()))
            .anyMatch(TEST_ANNOTATIONS::contains);
        if (annotated) {
            return true;
        }
        // JUnit 3: public void testXxx() in a class that extends TestCase.
        return junit3Class && method.isPublic() && method.getType().isVoidType()
            && method.getNameAsString().startsWith("test") && method.getParameters().isEmpty();
    }

    private static JavaFileModel.TestFramework detectFramework(List<JavaFileModel.ImportModel> imports) {
        Set<String> names = imports.stream().map(JavaFileModel.ImportModel::name).collect(Collectors.toSet());
        if (names.stream().anyMatch(n -> n.startsWith("org.junit.jupiter"))) {
            return JavaFileModel.TestFramework.JUNIT5;
        }
        if (names.stream().anyMatch(n -> n.startsWith("org.testng"))) {
            return JavaFileModel.TestFramework.TESTNG;
        }
        if (names.stream().anyMatch(n -> n.startsWith("org.junit"))) {
            return JavaFileModel.TestFramework.JUNIT4;
        }
        if (names.stream().anyMatch(n -> n.startsWith("junit.framework"))) {
            return JavaFileModel.TestFramework.JUNIT3;
        }
        return JavaFileModel.TestFramework.NONE;
    }

    private static TypeModel.Kind kindOf(TypeDeclaration<?> type) {
        return switch (type) {
            case ClassOrInterfaceDeclaration c when c.isInterface() -> TypeModel.Kind.INTERFACE;
            case EnumDeclaration e -> TypeModel.Kind.ENUM;
            case RecordDeclaration r -> TypeModel.Kind.RECORD;
            case com.github.javaparser.ast.body.AnnotationDeclaration a -> TypeModel.Kind.ANNOTATION;
            default -> TypeModel.Kind.CLASS;
        };
    }

    private static Set<String> annotationNames(NodeWithAnnotations<?> node) {
        Set<String> names = new LinkedHashSet<>();
        node.getAnnotations().forEach(a -> names.add(simpleName(a.getNameAsString())));
        return names;
    }

    private String annotationsText(NodeWithAnnotations<?> node) {
        return node.getAnnotations().stream().map(this::print).collect(Collectors.joining(" "));
    }

    static String simpleName(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private String print(Node node) {
        return printer.print(node);
    }

    private String print(Modifier modifier) {
        return modifier.getKeyword().asString();
    }
}
