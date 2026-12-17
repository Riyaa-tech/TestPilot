package com.testpilot.analyzer.analysis;

import com.testpilot.analyzer.java.JavaFileModel;
import com.testpilot.analyzer.java.MemberModel;
import com.testpilot.analyzer.java.TypeModel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Compares the old and new version of the changed types, member by member.
 *
 * <p>Example: {@code MoneyUtils.round(double)} becomes {@code round(double, int)}. The member key
 * {@code round(double)} disappears and {@code round(double,int)} appears; because exactly one
 * method called {@code round} was removed and one added, this is reported as a single
 * SIGNATURE_CHANGED instead of a removal plus an addition.
 */
final class StructuralDiff {

    private static final Set<String> ENDPOINT_ANNOTATIONS = Set.of(
        "RestController", "Controller", "RequestMapping", "GetMapping", "PostMapping", "PutMapping",
        "DeleteMapping", "PatchMapping", "Path", "GET", "POST", "PUT", "DELETE", "PATCH");
    private static final Set<String> DATA_TYPE_ANNOTATIONS =
        Set.of("Repository", "Entity", "Table", "Mapper", "Embeddable", "MappedSuperclass");
    private static final Set<String> DATA_MEMBER_ANNOTATIONS =
        Set.of("Query", "Modifying", "NamedQuery", "Select", "Insert", "Update", "Delete", "Column", "Id");

    /** A type together with its file. */
    record Located(TypeModel type, JavaFileModel file) {
    }

    private StructuralDiff() {
    }

    static List<ElementChange> diff(Map<String, Located> oldTypes, Map<String, Located> newTypes) {
        List<ElementChange> changes = new ArrayList<>();
        var allFqns = new TreeSet<String>();
        allFqns.addAll(oldTypes.keySet());
        allFqns.addAll(newTypes.keySet());

        for (String fqn : allFqns) {
            Located before = oldTypes.get(fqn);
            Located after = newTypes.get(fqn);
            if (before == null) {
                changes.add(typeLevel(after, ElementChange.Kind.TYPE_ADDED));
            } else if (after == null) {
                changes.add(typeLevel(before, ElementChange.Kind.TYPE_REMOVED));
            } else {
                diffType(before, after, changes);
            }
        }
        return changes;
    }

    private static void diffType(Located before, Located after, List<ElementChange> out) {
        TypeModel oldType = before.type();
        TypeModel newType = after.type();
        if (!oldType.header().equals(newType.header())) {
            out.add(typeLevel(after, ElementChange.Kind.TYPE_HEADER_CHANGED));
        }
        if (!initializationOrder(oldType).equals(initializationOrder(newType))
                && Set.copyOf(initializationOrder(oldType)).equals(Set.copyOf(initializationOrder(newType)))) {
            // Same initialisers, different order. (Added or removed ones are reported as members.)
            out.add(typeLevel(after, ElementChange.Kind.INITIALIZATION_ORDER_CHANGED));
        }

        Map<String, MemberModel> oldMembers = oldType.members();
        Map<String, MemberModel> newMembers = newType.members();
        Map<String, MemberModel> removed = new LinkedHashMap<>();
        Map<String, MemberModel> added = new LinkedHashMap<>();

        for (var entry : oldMembers.entrySet()) {
            MemberModel newMember = newMembers.get(entry.getKey());
            if (newMember == null) {
                removed.put(entry.getKey(), entry.getValue());
                continue;
            }
            MemberModel oldMember = entry.getValue();
            if (!oldMember.declaration().equals(newMember.declaration())) {
                out.add(member(after, newMember, null, ElementChange.Kind.DECLARATION_CHANGED));
            }
            if (!oldMember.body().equals(newMember.body())) {
                out.add(member(after, newMember, null, ElementChange.Kind.BODY_CHANGED));
            }
        }
        for (var entry : newMembers.entrySet()) {
            if (!oldMembers.containsKey(entry.getKey())) {
                added.put(entry.getKey(), entry.getValue());
            }
        }

        // Pair up "one removed + one added method with the same name" as a signature change.
        for (var removedEntry : new ArrayList<>(removed.entrySet())) {
            MemberModel oldMember = removedEntry.getValue();
            if (!isCallable(oldMember)) {
                continue;
            }
            String identity = callableIdentity(oldMember.key());
            List<MemberModel> sameNameRemoved = removed.values().stream()
                .filter(m -> isCallable(m) && callableIdentity(m.key()).equals(identity)).toList();
            List<MemberModel> sameNameAdded = added.values().stream()
                .filter(m -> isCallable(m) && callableIdentity(m.key()).equals(identity)).toList();
            if (sameNameRemoved.size() == 1 && sameNameAdded.size() == 1) {
                MemberModel newMember = sameNameAdded.get(0);
                out.add(member(after, newMember, oldMember.key(), ElementChange.Kind.SIGNATURE_CHANGED));
                removed.remove(oldMember.key());
                added.remove(newMember.key());
            }
        }

        removed.values().forEach(m -> out.add(member(before, m, null, ElementChange.Kind.MEMBER_REMOVED)));
        added.values().forEach(m -> out.add(member(after, m, null, ElementChange.Kind.MEMBER_ADDED)));
    }

    /** Keys of members that run during initialisation, in source order, per nesting level. */
    private static List<String> initializationOrder(TypeModel type) {
        return type.members().values().stream()
            .filter(MemberModel::runsAtInit)
            .map(MemberModel::key)
            // Initializer blocks are keyed by position (#0, #1): compare their bodies instead.
            .map(key -> key.contains("#") ? key.substring(0, key.indexOf('#')) + "#" + type.members().get(key).body() : key)
            .toList();
    }

    private static boolean isCallable(MemberModel member) {
        return member.kind() == MemberModel.Kind.METHOD || member.kind() == MemberModel.Kind.CONSTRUCTOR;
    }

    /** "Inner.round(double)" → "Inner.round": the method name with its nesting, without parameters. */
    private static String callableIdentity(String key) {
        return key.substring(0, key.indexOf('('));
    }

    private static ElementChange typeLevel(Located located, ElementChange.Kind kind) {
        TypeModel type = located.type();
        return new ElementChange(type.fqn(), located.file().path(), located.file().sourceSet(), kind, null,
            null, null, type.beginLine(), type.endLine(), tags(type, null));
    }

    private static ElementChange member(Located located, MemberModel member, String oldKey, ElementChange.Kind kind) {
        TypeModel type = located.type();
        return new ElementChange(type.fqn(), located.file().path(), located.file().sourceSet(), kind,
            member.kind(), member.key(), oldKey, member.beginLine(), member.endLine(), tags(type, member));
    }

    static Set<String> tags(TypeModel type, MemberModel member) {
        Set<String> tags = new TreeSet<>();
        Set<String> memberAnnotations = member == null ? Set.of() : member.annotations();
        if (intersects(type.annotations(), ENDPOINT_ANNOTATIONS) && (member == null || isCallable(member))
                || intersects(memberAnnotations, ENDPOINT_ANNOTATIONS)) {
            tags.add(ChangeCategory.API_ENDPOINT.name());
        }
        String simpleName = type.simpleName();
        if (intersects(type.annotations(), DATA_TYPE_ANNOTATIONS) || intersects(memberAnnotations, DATA_MEMBER_ANNOTATIONS)
                || simpleName.endsWith("Repository") || simpleName.endsWith("Dao") || simpleName.endsWith("DAO")) {
            tags.add(ChangeCategory.DATA_ACCESS.name());
        }
        return tags;
    }

    private static boolean intersects(Set<String> a, Set<String> b) {
        return a.stream().anyMatch(b::contains);
    }
}
