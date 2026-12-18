package com.testpilot.analyzer.analysis;

import com.testpilot.analyzer.analysis.StructuralDiff.Located;
import com.testpilot.analyzer.files.FileCategory;
import com.testpilot.analyzer.files.FileChange;
import com.testpilot.analyzer.files.FileClassifier;
import com.testpilot.analyzer.files.FileDiffer;
import com.testpilot.analyzer.files.SourceLayout;
import com.testpilot.analyzer.graph.DependencyGraph;
import com.testpilot.analyzer.graph.DependencyGraphBuilder;
import com.testpilot.analyzer.graph.ProjectIndex;
import com.testpilot.analyzer.java.JavaFileModel;
import com.testpilot.analyzer.java.JavaSourceParser;
import com.testpilot.analyzer.java.MemberModel;
import com.testpilot.analyzer.java.ParseResult;
import com.testpilot.analyzer.java.SourceSet;
import com.testpilot.analyzer.java.TypeModel;
import com.testpilot.analyzer.snapshot.ProjectSnapshot;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Analyses one change, from a base version to a head version of a project.
 *
 * <pre>
 *   ChangeAnalysis result = new ChangeAnalyzer().analyze(baseSnapshot, headSnapshot);
 * </pre>
 *
 * Steps: (1) find changed files; (2) parse Java files; (3) compare changed classes member by
 * member; (4) build the class dependency graph and find test classes; (5) find which tests can
 * reach the changed classes; (6) summarise. Nothing in the project is compiled or executed.
 *
 * <p>An analyzer instance caches parsed files by path and content, so analysing many commits of
 * the same repository (research pipeline) does not re-parse unchanged files. Not thread-safe:
 * use one instance per thread.
 */
public final class ChangeAnalyzer {

    private final JavaSourceParser parser = new JavaSourceParser();
    private final Map<String, ParseResult> parseCache = new HashMap<>();
    /** Cache keys used by the current/last {@link #analyze} call; used to bound the cache. */
    private final java.util.Set<String> usedKeys = new java.util.HashSet<>();
    private final SourceLayout layout;
    private final boolean subtypeEdges;

    public ChangeAnalyzer() {
        this(SourceLayout.CONVENTIONAL);
    }

    public ChangeAnalyzer(SourceLayout layout) {
        this(layout, true);
    }

    /** @param subtypeEdges false only for the research ablation (USES-only dependency graph) */
    public ChangeAnalyzer(SourceLayout layout, boolean subtypeEdges) {
        this.layout = layout;
        this.subtypeEdges = subtypeEdges;
    }

    public ChangeAnalysis analyze(ProjectSnapshot base, ProjectSnapshot head) {
        usedKeys.clear();
        try {
            return analyzeUncached(base, head);
        } finally {
            // Batch mode analyses thousands of commits in one process. Consecutive commits share
            // almost all files, so keeping only what the last commit used bounds memory while
            // keeping nearly every cache hit.
            if (parseCache.size() > 2 * usedKeys.size() + 1000) {
                parseCache.keySet().retainAll(usedKeys);
            }
        }
    }

    /** Number of parsed files currently cached (for tests and diagnostics). */
    public int cachedFiles() {
        return parseCache.size();
    }

    private ChangeAnalysis analyzeUncached(ProjectSnapshot base, ProjectSnapshot head) {
        long started = System.nanoTime();
        List<ParseProblem> problems = new ArrayList<>();

        // 1. Changed files.
        List<FileChange> fileChanges = FileDiffer.diff(base, head, layout);

        // 2. Parse every Java file of the head version (needed for the dependency graph).
        Map<String, JavaFileModel> headFiles = parseAll(head, problems);

        // 3. Compare the classes in the changed Java files.
        Map<String, Located> oldTypes = new TreeMap<>();
        Map<String, Located> newTypes = new TreeMap<>();
        for (FileChange change : fileChanges) {
            if (!isJava(change.category())) {
                continue;
            }
            if (change.kind() != FileChange.Kind.ADDED) {
                parseOne(base, change.path(), problems).ifPresent(file -> addTypes(file, oldTypes));
            }
            if (change.kind() != FileChange.Kind.DELETED && headFiles.containsKey(change.path())) {
                addTypes(headFiles.get(change.path()), newTypes);
            }
        }
        List<ElementChange> elementChanges = StructuralDiff.diff(oldTypes, newTypes);
        Set<String> semanticallyChanged = elementChanges.stream()
            .map(ElementChange::typeFqn).collect(Collectors.toSet());

        // 4. Graph and tests of the head version.
        ProjectIndex headIndex = new ProjectIndex(headFiles.values());
        DependencyGraph headGraph = DependencyGraphBuilder.build(headIndex, subtypeEdges);
        List<TestClassInfo> testClasses = TestDiscovery.discover(headIndex);
        List<String> testFqns = testClasses.stream().map(TestClassInfo::fqn).toList();

        // 5. Impact. Added/modified classes are traced in the head version; deleted classes in
        //    the base version (in the head version they no longer exist).
        Map<String, ChangedType.Status> statuses = statuses(oldTypes, newTypes, semanticallyChanged);
        List<String> changedInHead = statuses.entrySet().stream()
            .filter(e -> e.getValue() == ChangedType.Status.ADDED || e.getValue() == ChangedType.Status.MODIFIED)
            .map(Map.Entry::getKey).toList();
        List<String> deleted = statuses.entrySet().stream()
            .filter(e -> e.getValue() == ChangedType.Status.DELETED).map(Map.Entry::getKey).toList();

        Map<String, TestImpact> impacts = new LinkedHashMap<>();
        ImpactAnalyzer.impactedTests(headGraph, changedInHead, testFqns, false)
            .forEach(i -> impacts.put(i.testFqn(), i));
        DependencyGraph baseGraph = null;
        if (!deleted.isEmpty()) {
            baseGraph = DependencyGraphBuilder.build(new ProjectIndex(parseAll(base, problems).values()), subtypeEdges);
            for (TestImpact impact : ImpactAnalyzer.impactedTests(baseGraph, deleted, testFqns, true)) {
                impacts.merge(impact.testFqn(), impact, (a, b) -> a.distance() <= b.distance() ? a : b);
            }
        }

        // 6. Summaries.
        var reachable = ImpactAnalyzer.reachableFromTests(headGraph, testFqns);
        List<ChangedType> changedTypes = new ArrayList<>();
        for (var entry : statuses.entrySet()) {
            String fqn = entry.getKey();
            ChangedType.Status status = entry.getValue();
            Located located = newTypes.containsKey(fqn) ? newTypes.get(fqn) : oldTypes.get(fqn);
            DependencyGraph graph = status == ChangedType.Status.DELETED ? baseGraph : headGraph;
            int dependents = graph == null ? 0 : graph.dependentsOf(fqn).size();
            changedTypes.add(new ChangedType(fqn, located.file().path(), located.file().sourceSet(), status,
                dependents, status != ChangedType.Status.DELETED && reachable.contains(fqn)));
        }
        List<String> unreached = changedTypes.stream()
            .filter(t -> t.sourceSet() == SourceSet.MAIN && !t.reachedByTests()
                && (t.status() == ChangedType.Status.ADDED || t.status() == ChangedType.Status.MODIFIED))
            .map(ChangedType::fqn).toList();
        List<String> unmapped = fileChanges.stream()
            .filter(c -> c.category() == FileCategory.MAIN_RESOURCE || c.category() == FileCategory.TEST_RESOURCE
                || c.category() == FileCategory.OTHER)
            .map(FileChange::path).toList();

        List<TestImpact> impactList = impacts.values().stream()
            .sorted(Comparator.comparingInt(TestImpact::distance).thenComparing(TestImpact::testFqn))
            .toList();
        problems.sort(Comparator.comparing(ParseProblem::path).thenComparing(ParseProblem::version));

        var stats = new ChangeAnalysis.Stats(
            headFiles.size(), headIndex.all().size(), headGraph.edgeCount(),
            (int) elementChanges.stream().filter(c -> isMain(c) && c.kind() == ElementChange.Kind.TYPE_ADDED).count(),
            countNewMembers(elementChanges, newTypes, true),
            countNewMembers(elementChanges, newTypes, false),
            (System.nanoTime() - started) / 1_000_000);

        return new ChangeAnalysis(base.label(), head.label(), problems.isEmpty(), fileChanges, elementChanges,
            changedTypes, categories(fileChanges, elementChanges, statuses), testClasses, impactList,
            unreached, unmapped, List.copyOf(problems), stats);
    }

    // ---------------------------------------------------------------- parsing

    private Map<String, JavaFileModel> parseAll(ProjectSnapshot snapshot, List<ParseProblem> problems) {
        Map<String, JavaFileModel> files = new TreeMap<>();
        for (String path : snapshot.paths()) {
            if (isJava(FileClassifier.classify(path, layout))) {
                parseOne(snapshot, path, problems).ifPresent(model -> files.put(path, model));
            }
        }
        return files;
    }

    private java.util.Optional<JavaFileModel> parseOne(ProjectSnapshot snapshot, String path,
                                                       List<ParseProblem> problems) {
        String cacheKey = path + "@" + snapshot.contentId(path);
        usedKeys.add(cacheKey);
        ParseResult result = parseCache.computeIfAbsent(cacheKey, key -> {
            String source = snapshot.readText(path).orElse("");
            SourceSet sourceSet = FileClassifier.classify(path, layout) == FileCategory.JAVA_TEST ? SourceSet.TEST : SourceSet.MAIN;
            return parser.parse(path, source, sourceSet);
        });
        if (!result.isOk()) {
            ParseProblem problem = new ParseProblem(path, snapshot.label(), result.problem());
            if (!problems.contains(problem)) {
                problems.add(problem);
            }
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(result.model());
    }

    private static void addTypes(JavaFileModel file, Map<String, Located> into) {
        for (TypeModel type : file.types()) {
            into.putIfAbsent(type.fqn(), new Located(type, file));
        }
    }

    // ---------------------------------------------------------------- summaries

    private static Map<String, ChangedType.Status> statuses(Map<String, Located> oldTypes,
                                                            Map<String, Located> newTypes,
                                                            Set<String> semanticallyChanged) {
        Map<String, ChangedType.Status> statuses = new TreeMap<>();
        for (String fqn : newTypes.keySet()) {
            if (!oldTypes.containsKey(fqn)) {
                statuses.put(fqn, ChangedType.Status.ADDED);
            } else {
                statuses.put(fqn, semanticallyChanged.contains(fqn)
                    ? ChangedType.Status.MODIFIED : ChangedType.Status.COSMETIC_ONLY);
            }
        }
        for (String fqn : oldTypes.keySet()) {
            if (!newTypes.containsKey(fqn)) {
                statuses.put(fqn, ChangedType.Status.DELETED);
            }
        }
        return statuses;
    }

    private static Set<ChangeCategory> categories(List<FileChange> files, List<ElementChange> elements,
                                                  Map<String, ChangedType.Status> statuses) {
        Set<ChangeCategory> categories = EnumSet.noneOf(ChangeCategory.class);
        for (FileChange file : files) {
            switch (file.category()) {
                case BUILD_FILE -> categories.add(ChangeCategory.BUILD_FILE);
                case CI_CONFIG -> categories.add(ChangeCategory.CI_CONFIG);
                case MAIN_RESOURCE -> categories.add(ChangeCategory.MAIN_RESOURCE);
                case TEST_RESOURCE -> categories.add(ChangeCategory.TEST_RESOURCE);
                case DOCUMENTATION -> categories.add(ChangeCategory.DOCUMENTATION);
                case OTHER -> categories.add(ChangeCategory.OTHER_FILE);
                case JAVA_MAIN, JAVA_TEST -> {
                    // Java files are summarised from element changes below.
                }
            }
        }
        if (statuses.containsValue(ChangedType.Status.COSMETIC_ONLY)) {
            categories.add(ChangeCategory.COSMETIC_ONLY);
        }
        for (ElementChange change : elements) {
            change.tags().forEach(tag -> categories.add(ChangeCategory.valueOf(tag)));
            if (change.sourceSet() == SourceSet.TEST) {
                categories.add(ChangeCategory.TEST_CODE);
                continue;
            }
            categories.add(categoryOf(change));
        }
        return categories;
    }

    private static ChangeCategory categoryOf(ElementChange change) {
        MemberModel.Kind member = change.memberKind();
        boolean callable = member == MemberModel.Kind.METHOD || member == MemberModel.Kind.CONSTRUCTOR
            || member == MemberModel.Kind.INITIALIZER;
        boolean field = member == MemberModel.Kind.FIELD || member == MemberModel.Kind.ENUM_CONSTANT;
        return switch (change.kind()) {
            case TYPE_ADDED -> ChangeCategory.CLASS_ADDED;
            case TYPE_REMOVED -> ChangeCategory.CLASS_REMOVED;
            case TYPE_HEADER_CHANGED, INITIALIZATION_ORDER_CHANGED -> ChangeCategory.CLASS_HEADER;
            case SIGNATURE_CHANGED -> ChangeCategory.METHOD_SIGNATURE;
            case BODY_CHANGED -> ChangeCategory.METHOD_BODY;
            case DECLARATION_CHANGED -> callable ? ChangeCategory.METHOD_SIGNATURE
                : field ? ChangeCategory.FIELD_CHANGED : ChangeCategory.CLASS_HEADER;
            case MEMBER_ADDED -> callable ? ChangeCategory.METHOD_ADDED
                : field ? ChangeCategory.FIELD_ADDED : ChangeCategory.CLASS_ADDED;
            case MEMBER_REMOVED -> callable ? ChangeCategory.METHOD_REMOVED
                : field ? ChangeCategory.FIELD_CHANGED : ChangeCategory.CLASS_REMOVED;
        };
    }

    /** New production methods (or fields), counting both additions to existing classes and members of new classes. */
    private static int countNewMembers(List<ElementChange> elements, Map<String, Located> newTypes, boolean methods) {
        int count = 0;
        for (ElementChange change : elements) {
            if (!isMain(change)) {
                continue;
            }
            if (change.kind() == ElementChange.Kind.MEMBER_ADDED && matches(change.memberKind(), methods)) {
                count++;
            } else if (change.kind() == ElementChange.Kind.TYPE_ADDED) {
                count += (int) newTypes.get(change.typeFqn()).type().members().values().stream()
                    .filter(m -> matches(m.kind(), methods)).count();
            }
        }
        return count;
    }

    private static boolean matches(MemberModel.Kind kind, boolean methods) {
        return methods
            ? kind == MemberModel.Kind.METHOD || kind == MemberModel.Kind.CONSTRUCTOR
            : kind == MemberModel.Kind.FIELD;
    }

    private static boolean isMain(ElementChange change) {
        return change.sourceSet() == SourceSet.MAIN;
    }

    private static boolean isJava(FileCategory category) {
        return category == FileCategory.JAVA_MAIN || category == FileCategory.JAVA_TEST;
    }
}
