package com.testpilot.analyzer.graph;

import com.testpilot.analyzer.java.JavaFileModel;
import com.testpilot.analyzer.java.SourceSet;
import com.testpilot.analyzer.java.TypeModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Builds a {@link DependencyGraph} from parsed files. */
public final class DependencyGraphBuilder {

    private DependencyGraphBuilder() {
    }

    public static DependencyGraph build(ProjectIndex index) {
        return build(index, true);
    }

    /**
     * @param subtypeEdges false gives a USES-only graph; used for the ablation that measures what
     *                     SUBTYPE edges add (research only, the product always uses them)
     */
    public static DependencyGraph build(ProjectIndex index, boolean subtypeEdges) {
        NameResolver resolver = new NameResolver(index);
        DependencyGraph graph = new DependencyGraph();

        for (ProjectIndex.IndexedType indexed : index.all().values()) {
            TypeModel type = indexed.type();
            JavaFileModel file = indexed.file();
            graph.addNode(type.fqn());

            for (String name : type.referencedNames()) {
                resolver.resolve(name, file).ifPresent(target -> graph.addEdge(type.fqn(), target,
                    DependencyGraph.EdgeKind.USES));
            }
            for (JavaFileModel.ImportModel imp : file.imports()) {
                if (imp.isStatic()) {
                    resolver.resolveStaticImport(imp).ifPresent(target -> graph.addEdge(type.fqn(), target,
                        DependencyGraph.EdgeKind.USES));
                }
            }
            // Subtype edges only for production subclasses: code that uses an interface may run
            // any production implementation. Test classes that extend a shared base test (or test
            // fakes implementing an interface) are never run by other code, so they get no subtype
            // edge; otherwise unrelated sibling tests would look affected by each other.
            if (subtypeEdges && file.sourceSet() == SourceSet.MAIN) {
                for (String supertype : type.supertypeNames()) {
                    resolver.resolve(supertype, file).ifPresent(parent -> graph.addEdge(parent, type.fqn(),
                        DependencyGraph.EdgeKind.SUBTYPE));
                }
            }
        }
        return graph;
    }

    /** Resolved supertypes of a type that are project classes (used for inherited test methods). */
    public static List<String> projectSupertypes(ProjectIndex index, String fqn) {
        NameResolver resolver = new NameResolver(index);
        Optional<ProjectIndex.IndexedType> indexed = index.get(fqn);
        List<String> result = new ArrayList<>();
        indexed.ifPresent(it -> it.type().supertypeNames().forEach(name ->
            resolver.resolve(name, it.file()).filter(p -> !p.equals(fqn)).ifPresent(result::add)));
        return result;
    }
}
