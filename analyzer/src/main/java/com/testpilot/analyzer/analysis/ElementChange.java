package com.testpilot.analyzer.analysis;

import com.testpilot.analyzer.java.MemberModel;
import com.testpilot.analyzer.java.SourceSet;
import java.util.Set;

/**
 * One changed code element.
 *
 * @param memberKey  member key in the new version (e.g. {@code round(double,int)}), or null for
 *                   a change to the type itself
 * @param oldMemberKey member key in the old version when it differs (signature changes)
 * @param beginLine  line range in the new version (old version for removals)
 * @param tags       heuristic labels such as {@code API_ENDPOINT} or {@code DATA_ACCESS}
 */
public record ElementChange(
    String typeFqn,
    String path,
    SourceSet sourceSet,
    Kind kind,
    MemberModel.Kind memberKind,
    String memberKey,
    String oldMemberKey,
    int beginLine,
    int endLine,
    Set<String> tags) {

    public enum Kind {
        TYPE_ADDED,
        TYPE_REMOVED,
        /** Annotations, modifiers, extends/implements or record components changed. */
        TYPE_HEADER_CHANGED,
        MEMBER_ADDED,
        MEMBER_REMOVED,
        /** Only the body (method code, initialiser) changed. */
        BODY_CHANGED,
        /** Return type, modifiers, annotations, throws, or a field's type/initial value changed. */
        DECLARATION_CHANGED,
        /** Parameters changed: same name, different parameter list. */
        SIGNATURE_CHANGED,
        /**
         * Fields with initial values or initializer blocks were reordered. Java runs them in
         * source order, so the reordering can change behaviour even though no line of code changed.
         */
        INITIALIZATION_ORDER_CHANGED
    }
}
