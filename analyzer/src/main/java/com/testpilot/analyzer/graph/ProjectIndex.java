package com.testpilot.analyzer.graph;

import com.testpilot.analyzer.java.JavaFileModel;
import com.testpilot.analyzer.java.MemberModel;
import com.testpilot.analyzer.java.TypeModel;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** All top-level types of one project version, by fully qualified name. */
public final class ProjectIndex {

    /** A type together with the file it was declared in. */
    public record IndexedType(TypeModel type, JavaFileModel file) {
    }

    private final Map<String, IndexedType> types = new LinkedHashMap<>();

    public ProjectIndex(Collection<JavaFileModel> files) {
        for (JavaFileModel file : files) {
            for (TypeModel type : file.types()) {
                // If two modules declare the same class name, the first one wins. This is rare
                // and is reported by tests of real projects, not silently hidden.
                types.putIfAbsent(type.fqn(), new IndexedType(type, file));
            }
        }
    }

    public boolean contains(String fqn) {
        return types.containsKey(fqn);
    }

    public Optional<IndexedType> get(String fqn) {
        return Optional.ofNullable(types.get(fqn));
    }

    public Map<String, IndexedType> all() {
        return Collections.unmodifiableMap(types);
    }

    /** True if {@code ownerFqn} declares a nested type called {@code simpleName}. */
    public boolean hasNestedType(String ownerFqn, String simpleName) {
        IndexedType owner = types.get(ownerFqn);
        if (owner == null) {
            return false;
        }
        MemberModel nested = owner.type().members().get(simpleName + "{}");
        return nested != null && nested.kind() == MemberModel.Kind.NESTED_TYPE;
    }
}
